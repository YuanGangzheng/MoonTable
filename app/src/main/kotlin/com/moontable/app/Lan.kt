package com.moontable.app

import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.moontable.game.*
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.asn1.x500.X500Name
import org.java_websocket.WebSocket
import org.java_websocket.client.WebSocketClient
import org.java_websocket.handshake.ClientHandshake
import org.java_websocket.handshake.ServerHandshake
import org.java_websocket.server.DefaultSSLWebSocketServerFactory
import org.java_websocket.server.WebSocketServer
import java.math.BigInteger
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.URI
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.Date
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLParameters
import javax.net.ssl.X509TrustManager

internal data class Invite(val ip: String, val port: Int, val code: String) {
    val address get() = "$ip:$port"
    val link get() = "moontable://$address/$code"
    // One offline code contains the IPv4 address, port and room invitation.
    val manualCode: String get() {
        val packed = ip.split('.').joinToString("") { "%02x".format(it.toInt()) } + "%04x".format(port) + code
        return BigInteger(packed,16).toString(32).padStart(29,'0').uppercase().chunked(5).joinToString("-")
    }

    companion object {
        fun manual(input: String): Invite? {
            val compact = input.filterNot { it == '-' || it.isWhitespace() }.lowercase()
            if (!compact.matches(Regex("[0-9a-v]{29}"))) return null
            val hex = BigInteger(compact,32).toString(16).padStart(36,'0')
            if (hex.length != 36) return null
            val ip = hex.take(8).chunked(2).joinToString(".") { it.toInt(16).toString() }
            return parse("$ip:${hex.substring(8,12).toInt(16)}", hex.drop(12))
        }

        fun parse(address: String, code: String): Invite? {
            val parts = address.trim().split(':')
            if (parts.size != 2) return null
            val octets = parts[0].split('.').map { it.toIntOrNull() }
            if (octets.size != 4 || octets.any { it == null || it !in 0..255 }) return null
            val port = parts[1].toIntOrNull()?.takeIf { it in 1024..65535 } ?: return null
            val key = code.replace(Regex("[\\s-]"),"").lowercase()
            if (!key.matches(Regex("[0-9a-f]{24}"))) return null
            return Invite(octets.joinToString("."),port,key)
        }

        fun scan(text: String): Invite? {
            val match = Regex("moontable://([0-9.]+:[0-9]+)/([a-fA-F0-9]{24})").matchEntire(text.trim()) ?: return null
            return parse(match.groupValues[1],match.groupValues[2])
        }
    }
}

internal data class Wire(
    val type: String, val name: String? = null, val code: String? = null,
    val token: String? = null, val avatar: String? = null, val command: Command? = null,
    val player: PlayerView? = null, val detail: String? = null
)

private val codec = Gson()
private fun encode(w: Wire) = codec.toJson(w)
private fun decode(m: String): Wire? =
    if (m.length > 500_000) null else try { codec.fromJson(m,Wire::class.java) } catch (_: JsonParseException) { null }

private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
private fun pin(cert: X509Certificate) = MessageDigest.getInstance("SHA-256").digest(cert.encoded).hex().take(16)

internal fun localAddresses(): List<String> = NetworkInterface.getNetworkInterfaces().toList()
    .filter { it.isUp && !it.isLoopback }
    .sortedBy { if (it.name.startsWith("wlan") || it.name.contains("ap")) 0 else 1 }
    .flatMap { it.inetAddresses.toList().filterIsInstance<Inet4Address>() }
    .mapNotNull { it.hostAddress }
    .filter { !it.startsWith("169.254.") }.distinct()

private fun roomTls(): Pair<SSLContext, String> {
    val rng = SecureRandom()
    val generator = KeyPairGenerator.getInstance("EC")
    generator.initialize(ECGenParameterSpec("secp256r1"),rng)
    val keys = generator.generateKeyPair()
    val subject = X500Name("CN=MoonTable")
    val t = System.currentTimeMillis()
    val signer = JcaContentSignerBuilder("SHA256withECDSA").build(keys.private)
    val cert = JcaX509CertificateConverter().getCertificate(
        JcaX509v3CertificateBuilder(subject,BigInteger(80,rng).setBit(79),Date(t-86_400_000),
            Date(t+7*86_400_000L), subject,keys.public).build(signer)
    )
    val pass = CharArray(12) { 'm' }
    val store = KeyStore.getInstance("PKCS12").apply {
        load(null,null)
        setKeyEntry("room",keys.private,pass,arrayOf(cert))
    }
    val manager = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store,pass) }
    return SSLContext.getInstance("TLS").apply { init(manager.keyManagers,null,rng) } to
        (pin(cert) + ByteArray(4).also { rng.nextBytes(it) }.hex())
}

private fun playerTls(expected: String): SSLContext {
    val trust = object : X509TrustManager {
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = throw CertificateException("client")
        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
            val cert = chain.firstOrNull() ?: throw CertificateException("missing room certificate")
            if (pin(cert) != expected) throw CertificateException("room certificate mismatch")
        }
    }
    return SSLContext.getInstance("TLS").apply { init(null,arrayOf(trust),null) }
}

internal class HostRoom(
    config: RoomConfig, name: String, avatar: String, private val addresses: List<String>,
    now: () -> Long, durations: (List<String>) -> Long,
    private val receive: (PlayerView) -> Unit, private val invited: (List<Invite>) -> Unit,
    private val failure: (String) -> Unit
) {
    private data class Guest(val seat: Int, var socket: WebSocket?, var waiting: Long = 0)
    private val timer = Executors.newSingleThreadScheduledExecutor()
    private val guests = mutableMapOf<String,Guest>()
    private val game = Game(config,now,durations)
    private val me = checkNotNull(game.join(name, avatar))
    private val tls = roomTls()
    private var published = -1L
    private val server = object : WebSocketServer(InetSocketAddress(0), 2) {
        override fun onStart() {
            invited(addresses.map { Invite(it,port,tls.second) })
        }
        override fun onOpen(conn: WebSocket, handshake: ClientHandshake) = Unit
        override fun onClose(conn: WebSocket, code: Int, reason: String, remote: Boolean) {
            enqueue {
                guests.values.firstOrNull { it.socket === conn }?.let {
                    it.socket = null
                    it.waiting = now()
                    game.connected(it.seat,false)
                }
                publish()
            }
        }
        override fun onMessage(conn: WebSocket, message: String) {
            if (message.length > 64_000) { conn.close(1009); return }
            val w = decode(message) ?: run { conn.close(1007); return }
            enqueue {
                val guest = guests.values.firstOrNull { it.socket === conn }
                when {
                    w.type == "join" && guest == null -> {
                        if (w.code != tls.second.takeLast(8)) reject(conn,"房间码不匹配。")
                        else if (w.token != null) {
                            val prior = guests[w.token]
                            if (prior == null) reject(conn,"原座位已释放，请返回重新扫码。") else {
                                if (!game.updateProfile(prior.seat,w.name.orEmpty(),w.avatar.orEmpty())) reject(conn,"请填写有效昵称。")
                                else {
                                    prior.socket?.close(1000)
                                    prior.socket = conn
                                    game.connected(prior.seat,true)
                                    conn.send(encode(Wire("joined",token=w.token,player=game.view(prior.seat))))
                                }
                            }
                        } else {
                            val n = game.join(w.name.orEmpty(), w.avatar.orEmpty())
                            if (n == null) reject(conn,"房间已满或对局已经开始。") else {
                                val token = UUID.randomUUID().toString()
                                guests[token] = Guest(n,conn)
                                conn.send(encode(Wire("joined",token=token,player=game.view(n))))
                            }
                        }
                    }
                    w.type == "command" && guest != null && w.command != null ->
                        if (!game.submit(guest.seat,w.command)) conn.send(encode(Wire("invalid",player=game.view(guest.seat))))
                    w.type == "profile" && guest != null ->
                        if (!game.updateProfile(guest.seat,w.name.orEmpty(),w.avatar.orEmpty()))
                            conn.send(encode(Wire("invalid",player=game.view(guest.seat))))
                    w.type == "leave" && guest != null -> {
                        if (game.leaveLobby(guest.seat)) guests.entries.removeIf { it.value === guest }
                        conn.close(1000)
                    }
                    else -> conn.close(1008)
                }
                publish()
            }
        }
        override fun onError(conn: WebSocket?, ex: Exception) {
            if (conn == null && !timer.isShutdown) failure("房间服务无法启动或已停止。")
        }
    }

    init {
        server.setWebSocketFactory(DefaultSSLWebSocketServerFactory(tls.first))
        server.connectionLostTimeout = 10
        server.start()
        timer.scheduleAtFixedRate({
            guests.entries.removeIf { (_, g) -> g.socket == null && now() - g.waiting > 120_000 && game.leaveLobby(g.seat) }
            game.tick()
            publish()
        },0,100,TimeUnit.MILLISECONDS)
    }

    private fun enqueue(action: () -> Unit) {
        try { timer.execute(action) } catch (_: RejectedExecutionException) { /* Room closed. */ }
    }

    private fun reject(s: WebSocket, message: String) {
        s.send(encode(Wire("rejected",detail=message)))
        s.close(1008)
    }

    private fun publish() {
        if (published == game.version) return
        published = game.version
        receive(game.view(me))
        guests.values.forEach { g ->
            g.socket?.takeIf { it.isOpen }?.let { s ->
                try { s.send(encode(Wire("state",player=game.view(g.seat)))) }
                catch (_: org.java_websocket.exceptions.WebsocketNotConnectedException) { /* Connection closed after check. */ }
            }
        }
    }

    fun command(c: Command) = enqueue { game.submit(me,c); publish() }

    fun updateProfile(name: String, avatar: String) = enqueue { game.updateProfile(me,name,avatar); publish() }

    fun close() {
        timer.shutdownNow()
        Executors.newSingleThreadExecutor().also { closer ->
            closer.execute { server.stop(350) }; closer.shutdown()
        }
    }
}

internal class GuestRoom(
    private val invite: Invite, private val name: String, private val avatar: String,
    private val receive: (PlayerView) -> Unit,
    private val status: (String?) -> Unit,
    resume: String? = null, private val seated: (String) -> Unit = {}
) {
    private val queue = Executors.newSingleThreadScheduledExecutor()
    @Volatile private var client: WebSocketClient? = null
    @Volatile private var closed = false
    @Volatile private var token: String? = resume
    @Volatile private var rejected = false
    private val tls = playerTls(invite.code.take(16))
    private var tries = 0

    init { queue.execute { connect() } }
    private fun connect() {
        if (closed || rejected) return
        tries++
        val conn = object : WebSocketClient(URI("wss://${invite.address}/"), org.java_websocket.drafts.Draft_6455(), emptyMap(), 4000) {
            override fun onSetSSLParameters(parameters: SSLParameters) {
                // The room invitation pins the peer certificate instead of a DNS name.
                parameters.endpointIdentificationAlgorithm = null
            }
            override fun onOpen(handshake: ServerHandshake) {
                if (closed) { close(); return }
                send(encode(Wire("join",name=name,code=invite.code.takeLast(8),token=token,avatar=avatar)))
            }
            override fun onMessage(message: String) {
                if (closed) return
                val w = decode(message) ?: return
                when (w.type) {
                    "joined" -> {
                        token = w.token
                        w.token?.let(seated)
                        tries = 0
                        status(null)
                        w.player?.let(receive)
                    }
                    "state", "invalid" -> w.player?.let(receive)
                    "rejected" -> { rejected = true; status(w.detail ?: "无法加入房间。") }
                }
            }
            override fun onClose(code: Int, reason: String, remote: Boolean) {
                if (closed || rejected) return
                if (token == null && tries >= 3) {
                    status("连接失败。请核对房间码，确认连接到同一 Wi‑Fi 或热点。")
                } else {
                    status(if (token != null) "连接中断，正在重连…" else "正在连接房间…")
                    try { queue.schedule({connect()},1200,TimeUnit.MILLISECONDS) }
                    catch (_: RejectedExecutionException) { /* Leaving room. */ }
                }
            }
            override fun onError(ex: Exception) = Unit
        }
        conn.setSocketFactory(tls.socketFactory)
        conn.connectionLostTimeout = 10
        client = conn
        conn.connect()
        queue.schedule({ if (client === conn && token == null && !conn.isClosed) conn.closeConnection(1006,"join timeout") },7000,TimeUnit.MILLISECONDS)
    }

    fun command(c: Command) {
        client?.takeIf { it.isOpen && token != null }?.let {
            try { it.send(encode(Wire("command",command=c))) }
            catch (_: org.java_websocket.exceptions.WebsocketNotConnectedException) { /* Reconnecting. */ }
        }
    }

    fun updateProfile(name: String, avatar: String) {
        client?.takeIf { it.isOpen && token != null }?.let {
            try { it.send(encode(Wire("profile",name=name,avatar=avatar))) }
            catch (_: org.java_websocket.exceptions.WebsocketNotConnectedException) { /* Reconnecting. */ }
        }
    }

    fun close() {
        closed = true
        client?.let {
            if (it.isOpen) {
                try { it.send(encode(Wire("leave"))) }
                catch (_: org.java_websocket.exceptions.WebsocketNotConnectedException) { /* Already disconnected. */ }
            }
            it.close(1000)
        }
        queue.shutdownNow()
    }
}
