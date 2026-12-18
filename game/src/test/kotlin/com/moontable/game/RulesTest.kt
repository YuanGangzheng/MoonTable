package com.moontable.game

import kotlin.random.Random
import kotlin.test.*

private val base = listOf(Role.WHITE_WOLF, Role.WOLF, Role.VILLAGER, Role.VILLAGER, Role.SEER, Role.GUARD)
private class Table(
    layout: List<Role> = RoomConfig.standardRoles,
    mode: WinMode = WinMode.EDGE,
    sheriff: Boolean = false,
    seed: Int = 13,
    duration: (List<String>) -> Long = { 0L }
) {
    var time = 0L
    val g = Game(RoomConfig(layout,mode,sheriff),{ time },duration,Random(seed))
    val ids = layout.indices.map { checkNotNull(g.join("玩家${it+1}")) }
    fun view(n: Int = 1) = g.view(n)
    val phase get() = view().stage
    val alive get() = view().seats.filter { it.alive }.map { it.number }
    fun role(n: Int) = view(n).role!!
    fun seat(r: Role) = ids.first { role(it)==r }
    val pack get() = alive.filter { role(it).wolf }
    fun move(n:Int, op:Op, target:Int=0) {
        assertTrue(g.submit(n, Command(view().turn,op,target)), "Failed $op from $n in $phase targeting $target")
    }
    fun elapse(ms:Long) { time += ms; g.tick() }
    fun expire() = elapse(ids.maxOf { view(it).remainingMs })
    fun until(to:Stage) {
        repeat(60) {
            if (phase==to) return
            expire()
        }
        error("Expected $to but got $phase")
    }
    fun knife(n:Int) {
        until(Stage.WOLF_VOTE)
        pack.forEach { move(it,Op.WOLF_VOTE,n) }
        pack.forEach { if (view(it).options.any { option -> option.op == Op.CLOSE_EYES }) move(it,Op.CLOSE_EYES) }
    }
    fun exile(n:Int) {
        until(Stage.VOTE)
        alive.filterNot { it == n }.forEach { move(it,Op.EXILE_VOTE,n) }
        expire()
    }
    init { move(1,Op.START) }
}

class RulesTest {
    @Test fun configAndSeatLimit() {
        assertNull(RoomConfig(base).error())
        assertNotNull(RoomConfig(base.drop(1)).error())
        assertNotNull(RoomConfig(base+Role.WHITE_WOLF).error())
        assertNotNull(RoomConfig(base, times=Times(skill=4)).error())
        assertNull(Game(RoomConfig(base), { 0L }).join(" \t "))
        val t = Table()
        assertEquals(12,t.ids.size)
        assertEquals("玩家1",t.view(1).seats.first().name)
        assertEquals("p0",t.view(1).seats.first().avatar)
        assertEquals(4,t.pack.size)
        assertNull(t.g.join("迟到玩家"))
        assertFalse(t.g.submit(1,Command(0L,Op.READY)))
    }

    @Test fun audioAndAllWolfConfirmationGate() = with(Table(base,duration={1000L})) {
        assertTrue(view().options.isEmpty())
        until(Stage.WOLF_READY)
        val (one,two) = pack
        val outsider = seat(Role.SEER)
        assertTrue(view(one).options.isEmpty())
        elapse(1000)
        move(one,Op.READY)
        assertFalse(g.submit(outsider, Command(view().turn,Op.READY)))
        elapse(9999)
        assertEquals("wolf_open",view().cue!!.clips.last())
        elapse(1)
        assertEquals("wolf_remind",view().cue!!.clips.single())
        val first = view().cue!!.id
        elapse(10_000)
        assertTrue(view().cue!!.id > first)
        move(two,Op.READY)
        assertEquals(Stage.WOLF_READY,phase)
        elapse(1000)
        assertEquals(Stage.WOLF_DISCUSS,phase)
        elapse(1000)
        move(one,Op.ARROW,outsider)
        assertEquals(listOf(Arrow(one,outsider)),view(two).arrows)
        assertTrue(view(outsider).arrows.isEmpty())
        move(one,Op.DISCUSSED)
        move(two,Op.DISCUSSED)
        assertEquals(Stage.WOLF_VOTE,phase)
        elapse(1000)
        assertFalse(g.submit(one,Command(view().turn,Op.WOLF_VOTE,two)))
        move(one,Op.WOLF_VOTE,outsider)
        expire()
        elapse(view().startsInMs)
        pack.forEach { if (view(it).options.any { option -> option.op == Op.CLOSE_EYES }) move(it,Op.CLOSE_EYES) }
        assertTrue(view(two).info.orEmpty().contains("${outsider}号"), "phase=$phase turn=${view().turn} two=${view(two).info} one=${view(one).info} options=${view(two).options}")
        assertNull(view(outsider).info)
        assertEquals(1,ids.map { view(it).cue }.distinct().size)
    }

    @Test fun nightAndIdentityWindowsRequireExplicitClosedEyes() = with(Table(base)) {
        until(Stage.NIGHT)
        assertTrue(alive.all { view(it).options.singleOrNull()?.op == Op.CLOSE_EYES })
        val first = alive.first()
        move(first, Op.CLOSE_EYES)
        assertEquals(Stage.NIGHT, phase)
        assertTrue(view(first).options.isEmpty())
        alive.drop(1).forEach { move(it, Op.CLOSE_EYES) }
        assertEquals(Stage.GUARD, phase)

        val guard = seat(Role.GUARD)
        val target = view(guard).options.single().targets.first()
        move(guard, Op.GUARD, target)
        assertEquals(Stage.GUARD, phase)
        elapse(view().startsInMs)
        assertEquals(listOf(Op.CLOSE_EYES), view(guard).options.map { it.op })
        assertTrue(view(alive.first { it != guard }).options.isEmpty())
        move(guard, Op.CLOSE_EYES)
        assertEquals(Stage.WOLF_READY, phase)
    }

    @Test fun timeoutsAndGuardConstraint() = with(Table()) {
        until(Stage.GUARD)
        val guard = seat(Role.GUARD)
        val seer = seat(Role.SEER)
        until(Stage.WITCH)
        val chosen = view(pack.first()).info!!
        assertTrue(ids.filterNot { it in pack }.any { chosen == "今晚狼刀 · ${it}号（随机）" })
        until(Stage.REACTION)
        assertTrue(view(seer).info!!.contains("随机查验"))
        until(Stage.GUARD)
        if (guard in alive) {
            val legal = view(guard).options.single().targets
            assertTrue(legal.size in (alive.size-1)..alive.size)
        }
    }

    @Test fun guardAndRescueCancelEachOtherAndHunterCanShoot() = with(Table()) {
        val hunter = seat(Role.HUNTER)
        val guard = seat(Role.GUARD)
        val witch = seat(Role.WITCH)
        until(Stage.GUARD)
        move(guard,Op.GUARD,hunter)
        knife(hunter)
        assertTrue(view(witch).options.any { it.op == Op.SAVE }, "before save phase=$phase turn=${view().turn} gate=${view(witch).info} options=${view(witch).options}")
        move(witch,Op.SAVE)
        assertEquals(listOf(Op.CLOSE_EYES), view(witch).options.map { it.op })
        until(Stage.REACTION)
        assertTrue(ids.all { view(it).secrets.isEmpty() })
        val wolf = pack.first()
        move(hunter,Op.SHOOT,wolf)
        expire()
        assertEquals(setOf(hunter,wolf),ids.toSet()-alive.toSet())
        assertEquals(12,view(hunter).secrets.size)
        assertTrue(view(hunter).secretLog.any { "狼人投票" in it })
        assertTrue(alive.all { view(it).secretLog.isEmpty() && view(it).secrets.isEmpty() })
        assertTrue(view().cue!!.clips.none { "hunter" in it || "wolf" in it })
        until(Stage.VOTE)
        assertTrue(view(hunter).options.isEmpty())
        until(Stage.GUARD)
        assertTrue(hunter !in view(guard).options.single().targets)
    }

    @Test fun poisonedHunterCannotAct() = with(Table()) {
        val hunter = seat(Role.HUNTER)
        knife(hunter)
        move(seat(Role.WITCH),Op.POISON,hunter)
        until(Stage.REACTION)
        assertTrue(view(hunter).options.isEmpty())
        expire()
        assertTrue(view(hunter).spectator)
        assertTrue(view(hunter).secretLog.any { "中毒" in it })
    }

    @Test fun selfRescueOnlyFirstNightAndNoConsecutiveGuard() = with(Table()) {
        val witch = seat(Role.WITCH)
        val guard = seat(Role.GUARD)
        until(Stage.GUARD)
        move(guard,Op.GUARD,witch)
        knife(witch)
        assertTrue(view(witch).options.any { it.op==Op.SAVE })
        move(witch,Op.WITCH_PASS)
        until(Stage.DAWN)
        assertEquals(12,alive.size)
        until(Stage.GUARD)
        assertFalse(g.submit(guard,Command(view().turn,Op.GUARD,witch)))
        knife(witch)
        assertFalse(view(witch).options.any { it.op==Op.SAVE })
    }

    @Test fun edgeAndCityAndEndReveal() {
        val layout = listOf(Role.WHITE_WOLF, Role.VILLAGER, Role.VILLAGER, Role.VILLAGER, Role.VILLAGER,Role.SEER)
        for (mode in WinMode.entries) with(Table(layout,mode)) {
            knife(seat(Role.SEER))
            until(Stage.DAWN)
            expire()
            if (mode==WinMode.EDGE) assertEquals(Winner.WOLVES,view().winner) else {
                assertEquals(Stage.SPEECH,phase)
                exile(pack.single())
                until(Stage.FINISHED)
                assertEquals(Winner.GOOD,view().winner)
            }
            assertTrue(ids.all { view(it).secrets.size==6 && view(it).secretLog.isNotEmpty() && view(it).options.isEmpty() })
        }
    }

    @Test fun explosionOnlyBeforeVoting() = with(Table()) {
        val king = seat(Role.WHITE_WOLF)
        val hunter = seat(Role.HUNTER)
        until(Stage.GUARD)
        move(seat(Role.GUARD),Op.GUARD,hunter)
        knife(hunter)
        until(Stage.SPEECH)
        move(king,Op.EXPLODE,hunter)
        assertTrue(view(hunter).options.isEmpty())
        until(Stage.NIGHT)
        assertTrue(king !in alive && hunter !in alive)
    }

    @Test fun doubleTiesLeadToNoSheriffAndNoExile() = with(Table(base,sheriff=true)) {
        val choices = ids.filter { role(it)==Role.VILLAGER }
        until(Stage.GUARD)
        move(seat(Role.GUARD),Op.GUARD,choices.first())
        knife(choices.first())
        until(Stage.SIGN)
        ids.forEach { move(it, if (it in choices) Op.SIGN else Op.DECLINE) }
        until(Stage.SHERIFF_VOTE)
        fun split(op:Op) {
            (ids-choices.toSet()).forEachIndexed { i,n -> move(n,op,choices[i%2]) }
        }
        split(Op.SHERIFF_VOTE)
        assertEquals(Stage.SHERIFF_PK,phase)
        until(Stage.SHERIFF_RUNOFF)
        split(Op.SHERIFF_VOTE)
        assertNull(view().sheriff)
        until(Stage.VOTE)
        assertFalse(view(seat(Role.WHITE_WOLF)).options.any { it.op==Op.EXPLODE })
        split(Op.EXILE_VOTE)
        expire()
        assertEquals(Stage.EXILE_PK,phase)
        until(Stage.RUNOFF)
        split(Op.EXILE_VOTE)
        assertEquals(Stage.DAY_RESULT,phase)
        assertEquals(6,alive.size)
        assertTrue(view().publicLog.none { "→" in it })
    }

    @Test fun sheriffVoteWeightAndBadgeTransfer() = with(Table(sheriff=true)) {
        val leader = seat(Role.SEER)
        val next = seat(Role.GUARD)
        until(Stage.GUARD)
        move(next,Op.GUARD,leader)
        knife(leader)
        until(Stage.SIGN)
        ids.forEach { move(it, if (it == leader) Op.SIGN else Op.DECLINE) }
        move(leader,Op.ORDER,2)
        assertEquals(if (leader==1) 12 else leader-1,view().speaker)
        until(Stage.VOTE)
        val wolf = pack.first()
        move(leader,Op.EXILE_VOTE,wolf)
        move(wolf,Op.EXILE_VOTE,leader)
        expire()
        assertTrue(view().publicLog.any { "有效票 2 张" in it })
        assertTrue(ids.all { p -> view(p).publicLog.none { ".5票" in it || "→" in it } })
        until(Stage.NIGHT)
        assertFalse(wolf in alive)
        assertTrue(view(wolf).secretLog.any { "${wolf}号 1.5票" in it })
        knife(leader)
        until(Stage.REACTION)
        assertTrue(view(leader).options.isEmpty())
        elapse(30_000L)
        move(leader,Op.BADGE,next)
        assertEquals(leader,view(next).sheriff)
        expire()
        assertEquals(next,view(next).sheriff)
    }

    @Test fun randomizedFullGamesAndTimeouts() {
        repeat(60) { seed ->
            val layout = if (seed%2==0) RoomConfig.standardRoles else base
            val t = Table(layout,WinMode.entries[(seed/2)%2],seed%3!=0,seed)
            with(t) {
                val rng = Random(seed)
                var steps = 0
                while (phase!=Stage.FINISHED && steps++<600) {
                    val turn = view().turn
                    val caption = view().cue
                    for (n in ids) {
                        if (view().turn!=turn) break
                        val p = view(n)
                        assertEquals(caption,p.cue)
                        if (p.spectator) {
                            assertTrue(p.options.isEmpty())
                            assertEquals(ids.size,p.secrets.size)
                        } else {
                            assertTrue(p.secrets.isEmpty() && p.secretLog.isEmpty())
                            if (!role(n).wolf) assertTrue(p.allies.isEmpty() && p.arrows.isEmpty())
                        }
                        if (seed%7==0 || rng.nextInt(4)==0) continue
                        val opt = p.options.filter { it.op!=Op.ARROW }.randomOrNull(rng) ?: continue
                        move(n,opt.op,opt.targets.randomOrNull(rng) ?: 0)
                    }
                    if (view().turn==turn) expire()
                }
                assertNotNull(view().winner,"seed $seed stuck at $phase")
            }
        }
    }
}
