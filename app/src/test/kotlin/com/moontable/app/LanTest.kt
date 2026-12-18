package com.moontable.app

import com.moontable.game.*
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test

class LanTest {
    @Test fun roomInvites() {
        val invite = Invite("192.168.1.8",44223,"1234567890abcdef12345678")
        assertEquals(invite, Invite.scan(invite.link))
        assertEquals(invite,Invite.manual(invite.manualCode.lowercase().replace("-","")))
        assertNull(Invite.manual("invalid"))
        assertEquals(invite,Invite.parse(invite.address,invite.code.chunked(4).joinToString("-")))
        assertNull(Invite.scan("https://192.168.1.8:4444/"+invite.code))
        assertNull(Invite.parse("192.168.999.1:5555",invite.code))
    }

    @Test(timeout=45000) fun multiClientRoom() {
        val links = LinkedBlockingQueue<Invite>()
        val owner = AtomicReference<PlayerView>()
        val errors = LinkedBlockingQueue<String>()
        val seats = (1..5).map { AtomicReference<PlayerView>() }
        val clock = AtomicLong()
        val room = HostRoom(RoomConfig(listOf(Role.WHITE_WOLF, Role.WOLF,Role.SEER, Role.WITCH,Role.VILLAGER,Role.VILLAGER)),
            "甲", "p0", listOf("127.0.0.1"), clock::get, { 0L },owner::set, { links.add(it.single()) }, errors::add)
        val guests = mutableListOf<GuestRoom>()
        fun until(test: () -> Boolean) {
            repeat(300) {
                if (test()) return
                Thread.sleep(25)
            }
            fail("Timeout: ${errors.toList()} host=${owner.get()?.stage} guests=${seats.map { it.get()?.stage }}")
        }
        try {
            val link = links.poll(6,TimeUnit.SECONDS) ?: error("failed to start")
            val saved = AtomicReference<String>()
            repeat(5) { i ->
                guests += GuestRoom(link,"玩家$i","p${i+1}",seats[i]::set,{ if (it != null) errors.add(it) }, seated = { if(i==0) saved.set(it) })
            }
            until { owner.get()?.seats?.size == 6 && seats.all { it.get()?.seats?.size == 6 } }
            room.command(Command(owner.get().turn,Op.START))
            until { owner.get()?.role != null && seats.all { it.get()?.role != null } }
            val players = seats.map { it.get() } + owner.get()
            assertEquals((1..6).toSet(),players.map { it.me }.toSet())
            assertEquals(2,players.count { it.role!!.wolf })
            assertTrue(players.all { it.secrets.isEmpty() && it.secretLog.isEmpty() })
            room.command(Command(owner.get().turn,Op.READY))
            guests.forEachIndexed { i, client -> client.command(Command(seats[i].get().turn,Op.READY)) }
            // The night now starts with a table-wide closed-eyes gate. Once it
            // times out, the guard action opens, followed by the guard close-eyes
            // gate (the test room has no guard, so both guard windows are automatic).
            until { seats.all { it.get()?.stage == Stage.NIGHT } }
            clock.addAndGet(31_000)
            until { seats.all { it.get()?.stage == Stage.GUARD } }
            clock.addAndGet(31_000)
            until { seats.all { it.get()?.stage == Stage.WOLF_READY } }
            val original = seats.first().get()
            val customAvatar = "img:" + java.util.Base64.getEncoder().encodeToString(ByteArray(4096) { it.toByte() })
            guests.first().updateProfile("夜行者", customAvatar)
            until { owner.get().seats.any { it.number == original.me && it.name == "夜行者" && it.avatar == customAvatar } }
            guests.first().close()
            until { owner.get().seats.any { it.number == original.me && !it.online } }
            val resumed = AtomicReference<PlayerView>()
            guests += GuestRoom(link,"新昵称","p1",resumed::set,{},saved.get())
            until { resumed.get()?.stage == Stage.WOLF_READY }
            assertEquals(original.me,resumed.get().me)
            assertEquals(original.role,resumed.get().role)
            assertEquals("新昵称",resumed.get().seats.first { it.number == resumed.get().me }.name)
            assertEquals("p1",resumed.get().seats.first { it.number == resumed.get().me }.avatar)
            val all = seats.map { it.get() } + owner.get()
            assertTrue(all.all { p -> p.options.any { it.op==Op.READY } == p.role!!.wolf })
            assertTrue(all.none { !it.role!!.wolf && it.allies.isNotEmpty() })
        } finally {
            guests.forEach { it.close() }
            room.close()
        }
    }
}
