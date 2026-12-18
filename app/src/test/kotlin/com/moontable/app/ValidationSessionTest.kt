package com.moontable.app

import com.moontable.game.*
import org.junit.Assert.*
import org.junit.Test

class ValidationSessionTest {
    @Test fun offlineTableRunsACompleteInspectiveGame() {
        var now = 100_000L
        val updates = mutableListOf<PlayerView>()
        val session = ValidationSession(now = { now }, onUpdate = updates::add)

        assertEquals(Stage.LOBBY, session.view().stage)
        assertEquals(12, session.view().seats.size)
        assertEquals("体验者", session.view().seats.first().name)
        assertEquals("p0", session.view().seats.first().avatar)
        assertEquals("模拟玩家2", session.view().seats[1].name)
        assertTrue(session.view().seats.all { it.online })
        assertTrue(session.paused)

        session.completePhase()
        assertEquals(Stage.ROLE, session.view().stage)
        assertEquals(12, session.roster.size)
        assertEquals(RoomConfig.standardRoles.groupingBy { it }.eachCount(),
            session.roster.groupingBy { it.role }.eachCount())

        val wolf = session.roster.first { it.role.wolf }
        session.selectSeat(wolf.number)
        assertEquals(wolf.role, session.view().role)
        assertTrue(session.view().options.any { it.op == Op.READY })
        session.submit(Command(session.view().turn, Op.READY))
        assertEquals(Stage.ROLE, session.view().stage)
        assertFalse(session.view().options.any { it.op == Op.READY })

        session.completePhase()
        assertEquals(Stage.NIGHT, session.view().stage)
        session.selectSeat(1)

        val observed = mutableSetOf<Stage>()
        repeat(400) {
            val stage = session.view().stage
            observed += stage
            if (stage == Stage.FINISHED) return@repeat
            session.completePhase()
            now += 1
        }

        assertEquals(Stage.FINISHED, session.view().stage)
        assertTrue(observed.containsAll(setOf(
            Stage.WOLF_READY, Stage.WOLF_DISCUSS, Stage.WOLF_VOTE,
            Stage.WITCH, Stage.SEER, Stage.REACTION, Stage.DAWN,
            Stage.SIGN, Stage.CAMPAIGN, Stage.SHERIFF_VOTE,
            Stage.SPEECH, Stage.VOTE, Stage.DAY_RESULT
        )))
        assertEquals(12, session.view().secrets.size)
        assertTrue(session.view().secretLog.isNotEmpty())
        assertTrue(updates.any { it.stage == Stage.FINISHED })
    }

    @Test fun pausedClockAndSeatSwitchKeepActionsAvailable() {
        val session = ValidationSession(now = { 1_000L }, onUpdate = {})
        session.completePhase()
        val wolf = session.roster.first { it.role.wolf }
        session.selectSeat(wolf.number)
        val turn = session.view().turn
        session.pulse()
        assertEquals(Stage.ROLE, session.view().stage)
        assertEquals(turn, session.view().turn)
        assertTrue(session.view().options.any { it.op == Op.READY })
        session.togglePlayback()
        assertFalse(session.paused)
        session.togglePlayback()
        assertTrue(session.paused)
        assertEquals(Stage.ROLE, session.view().stage)
    }

    @Test fun advanceTimeChecksWolfReminderAndUnvotedKnife() {
        val config = RoomConfig(RoomConfig.standardRoles, WinMode.CITY, false, Times.standard)
        val session = ValidationSession(config, now = { 1_000L }, onUpdate = {})
        // Role confirmation is followed by the night-wide close-eyes gate and
        // the guard action/close-eyes windows before wolves are called.
        repeat(5) { session.completePhase() }
        assertEquals(WinMode.CITY, session.view().mode)
        assertFalse(session.view().sheriffMode)
        assertEquals(Stage.WOLF_READY, session.view().stage)
        val wolf = session.roster.first { it.role.wolf }
        session.selectSeat(wolf.number)

        session.advanceTime()
        assertEquals(listOf("wolf_remind"), session.view().cue?.clips)
        assertEquals(20_000L, session.view().remainingMs)
        assertTrue(session.view().options.any { it.op == Op.READY })
        session.advanceTime()
        session.advanceTime()
        assertEquals(Stage.WOLF_DISCUSS, session.view().stage)

        session.completePhase()
        assertEquals(Stage.WOLF_VOTE, session.view().stage)
        // The wolf vote is followed by the wolves' own close-eyes gate before
        // the witch is called.
        repeat(6) { session.advanceTime() }
        assertEquals(Stage.WITCH, session.view().stage)
        assertTrue(session.view().info.orEmpty().contains("（随机）"))
    }

    @Test fun validationModeCarriesSelectedNameAndAvatar() {
        val config = RoomConfig(listOf(Role.WHITE_WOLF, Role.WOLF, Role.SEER, Role.WITCH, Role.VILLAGER, Role.VILLAGER))
        val session = ValidationSession(config, "夜行者", "p5", now = { 0L }, onUpdate = {})
        assertEquals("夜行者", session.view().seats.first().name)
        assertEquals("p5", session.view().seats.first().avatar)
        assertTrue(session.view().seats.drop(1).all { it.avatar.orEmpty().startsWith("p") })
    }
}
