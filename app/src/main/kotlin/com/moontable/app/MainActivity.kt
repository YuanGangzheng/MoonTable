package com.moontable.app

import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import com.moontable.game.*
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_SECURE)
        val app = ViewModelProvider(this)[RoomModel::class.java]
        setContent { MoonApp(app) }
    }
}

internal enum class Page { HOME, CREATE, VALIDATE, JOIN, ROOM }

internal class RoomModel(application: Application) : AndroidViewModel(application) {
    private val previousRoom = application.getSharedPreferences("previous_room",0)
    var lastRoom by mutableStateOf(previousRoom.getString("invite",null)?.let(Invite::scan))
        private set
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val voice = Voice(application.assets) { message -> warning = message }
    var voiceVolume by mutableFloatStateOf(previousRoom.getFloat("voice_volume", 1f))
        private set
    var musicVolume by mutableFloatStateOf(previousRoom.getFloat("music_volume", .28f))
        private set
    val savedName get() = previousRoom.getString("name", "").orEmpty()
    val savedAvatar get() = previousRoom.getString("avatar", "p0").orEmpty()
    private var host: HostRoom? = null
    private var guest: GuestRoom? = null
    private var validation: ValidationSession? = null
    private var generation = 0
    var validationMode by mutableStateOf(false)
        private set
    val validationRoster get() = validation?.roster.orEmpty()
    var validationPaused by mutableStateOf(true)
        private set
    private val validationPulse = object : Runnable {
        override fun run() {
            val active = validation ?: return
            active.pulse()
            main.postDelayed(this, 200)
        }
    }

    var page by mutableStateOf(Page.HOME)
        private set
    var view by mutableStateOf<PlayerView?>(null)
        private set
    var received by mutableLongStateOf(0L)
        private set
    var invites by mutableStateOf(emptyList<Invite>())
        private set
    var warning by mutableStateOf<String?>(null)
        private set
    var connection by mutableStateOf<String?>(null)
        private set
    var hosting by mutableStateOf(false)
        private set

    init {
        voice.setVoiceVolume(voiceVolume)
        voice.setMusicVolume(musicVolume)
    }

    fun open(target: Page) {
        voice.play(emptyList())
        voice.setNightMusic(false)
        warning = null
        page = target
    }

    fun startValidation(name: String, avatar: String, config: RoomConfig) {
        if (name.trim().isBlank()) { warning = "请先填写昵称。"; return }
        saveProfile(name, avatar)
        enter(true)
        validationMode = true
        val id = generation
        validation = ValidationSession(config, name, avatar, SystemClock::elapsedRealtime, voice::duration) { v ->
            if (id == generation) accept(v)
        }
        connection = null
        main.postDelayed(validationPulse, 200)
    }

    fun selectValidationSeat(n: Int) {
        validation?.selectSeat(n)
    }

    fun changeAvatar(avatar: String) {
        val player = view ?: return
        val name = player.seats.firstOrNull { it.number == player.me }?.name ?: return
        if (validationMode) validation?.updateProfile(name,avatar)
        else if (hosting) host?.updateProfile(name,avatar)
        else guest?.updateProfile(name,avatar)
        if (!validationMode || player.me == 1) saveProfile(name,avatar)
    }

    fun completeValidationPhase() {
        validation?.completePhase()
    }

    fun advanceValidationTime() {
        validation?.advanceTime()
    }

    fun toggleValidationPlayback() {
        validation?.togglePlayback()
    }

    fun create(name: String, avatar: String, config: RoomConfig) {
        if (name.trim().isBlank()) { warning = "请先填写昵称。"; return }
        config.error()?.let { warning = it; return }
        saveProfile(name, avatar)
        enter(true)
        val id = generation
        worker.execute {
            val result = runCatching {
                val addresses = localAddresses()
                require(addresses.isNotEmpty()) { "未找到局域网地址。请先连接 Wi-Fi 或开启手机热点。" }
                HostRoom(config, name, avatar, addresses, SystemClock::elapsedRealtime, voice::duration,
                    { v -> update(id) { accept(v) } },
                    { links -> update(id) { invites = links; connection = null } },
                    { message -> update(id) { connection = message } })
            }
            main.post {
                val room = result.getOrNull()
                if (id != generation) room?.close()
                else if (room == null) connection = result.exceptionOrNull()?.message?.takeIf {
                    it.startsWith("未找到")
                } ?: "无法创建房间，请检查网络后重试。"
                else host = room
            }
        }
    }

    fun join(name: String, avatar: String, invite: Invite) {
        if (name.trim().isBlank()) { warning = "请先填写昵称。"; return }
        saveProfile(name, avatar)
        enter(false)
        val id = generation
        val token = if (lastRoom?.code == invite.code) previousRoom.getString("seat",null) else null
        guest = GuestRoom(invite, name, avatar, { v -> update(id) { accept(v) } },
            { message -> update(id) {
                connection = message
                if (token != null && message?.startsWith("原座位") == true) forget()
            } }, token, { seat ->
                update(id) {
                    previousRoom.edit().putString("seat",seat).putString("invite",invite.link)
                        .putString("name",name.trim().take(16)).putString("avatar",avatar).apply()
                    lastRoom = invite
                }
            })
    }

    private fun forget() {
        previousRoom.edit().clear().apply()
        lastRoom = null
    }

    private fun saveProfile(name: String, avatar: String) {
        previousRoom.edit().putString("name", name.trim().take(16)).putString("avatar", avatar).apply()
    }

    private fun enter(asHost: Boolean) {
        main.removeCallbacks(validationPulse)
        validation = null
        validationMode = false
        validationPaused = true
        generation++
        voice.play(emptyList())
        voice.setNightMusic(false)
        hosting = asHost
        view = null
        invites = emptyList()
        warning = null
        connection = if (asHost) "正在创建房间…" else "正在连接房间…"
        page = Page.ROOM
    }

    private fun update(id: Int, action: () -> Unit) {
        main.post { if (id == generation) action() }
    }

    private fun accept(v: PlayerView) {
        val previous = view?.cue?.id
        validationPaused = validation?.paused ?: true
        received = SystemClock.elapsedRealtime()
        view = v
        voice.setNightMusic(hosting && v.stage >= Stage.NIGHT && v.stage <= Stage.REACTION)
        if (v.stage == Stage.FINISHED && !hosting) forget()
        v.cue?.let { if (hosting && it.id != previous) voice.play(it.clips) }
    }

    fun send(v: PlayerView, op: Op, target: Int = 0) {
        if (connection != null || view?.turn != v.turn) return
        val command = Command(v.turn, op, target)
        validation?.submit(command) ?: run {
            host?.command(command)
            guest?.command(command)
        }
    }

    fun caption(cue: Cue) = voice.caption(cue.clips)

    fun replayValidationCue(cue: Cue) {
        voice.play(cue.clips)
    }

    fun preview() {
        warning = null
        voice.setNightMusic(false)
        voice.play(listOf("sample"))
    }

    fun changeVoiceVolume(value: Float) {
        voiceVolume = value.coerceIn(0f, 1f)
        voice.setVoiceVolume(voiceVolume)
    }

    fun changeMusicVolume(value: Float) {
        musicVolume = value.coerceIn(0f, 1f)
        voice.setMusicVolume(musicVolume)
    }

    fun saveAudioSettings() {
        previousRoom.edit().putFloat("music_volume", musicVolume).putFloat("voice_volume", voiceVolume).apply()
    }

    fun leave() {
        main.removeCallbacks(validationPulse)
        validation = null
        validationMode = false
        generation++
        if (!hosting && view?.stage == Stage.LOBBY) forget()
        host?.close()
        guest?.close()
        host = null
        guest = null
        voice.play(emptyList())
        voice.setNightMusic(false)
        view = null
        invites = emptyList()
        warning = null
        connection = null
        hosting = false
        page = Page.HOME
    }

    override fun onCleared() {
        leave()
        worker.shutdown()
    }
}
