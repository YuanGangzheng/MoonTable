package com.moontable.game

import kotlin.random.Random

/** All calls run serially on the host. Each connection receives only its own projection. */
class Game(
    val config: RoomConfig, private val now: () -> Long,
    private val duration: (List<String>) -> Long = { 0 },
    private val random: Random = Random.Default
) {
    init { require(config.error() == null) { config.error().orEmpty() } }

    private data class Seat(val n: Int, var name: String, var avatar: String, var online: Boolean = true,
        var role: Role = Role.VILLAGER, var alive: Boolean = true, var deadPublic: Boolean = false,
        var idiotRevealed: Boolean = false)
    private enum class Cause { KNIFE, POISON, EXILE, SHOT, EXPLOSION, HEARTBREAK }
    private enum class EyeGate { NIGHT, GUARD, WOLF, BEAUTY, WITCH, SEER }
    private val seats = linkedMapOf<Int, Seat>()
    private val public = mutableListOf<String>()
    private val secret = mutableListOf<String>()
    private val pending = linkedMapOf<Int, Cause>()
    private val ready = mutableSetOf<Int>()
    private var eyeGate: EyeGate? = null
    private var eyeParticipants = emptySet<Int>()
    private val eyesClosed = mutableSetOf<Int>()
    private val arrows = mutableMapOf<Int, Int>()
    private val votes = mutableMapOf<Int, Int>()
    private val signups = mutableMapOf<Int, Boolean>()
    private var campaignElectors = emptySet<Int>()
    private var dayElectors = emptySet<Int>()
    private var phase = Stage.LOBBY
    private var startedAt = 0L
    private var deadline = 0L
    private var actionsPublished = false
    private var badgePublished = false
    private var remindAt = 0L
    private var cueEnd = 0L
    private var cue: Cue? = null
    private var cueSequence = 0L
    private var round = 0
    private var turn = 0L
    private var guard: Int? = null
    private var previousGuard: Int? = null
    private var knife: Int? = null
    private var charmed: Int? = null
    private var randomKnife = false
    private var save = false
    private var poison: Int? = null
    private var healLeft = true
    private var poisonLeft = true
    private var seerTarget: Int? = null
    private val checks = mutableListOf<String>()
    private var speech = emptyList<Int>()
    private var speechIndex = 0
    private var candidates = emptyList<Int>()
    private var sheriff: Int? = null
    private var hunterDone = false
    private var badgeDone = false
    private var hunted = false
    private var dawn = false
    private var winner: Winner? = null
    var version = 0L
        private set

    fun join(name: String, avatar: String = "p0"): Int? {
        if (phase != Stage.LOBBY) return null
        val n = (1..config.roles.size).firstOrNull { it !in seats } ?: return null
        val clean = name.trim().take(16).takeIf { it.isNotBlank() } ?: return null
        seats[n] = Seat(n, clean, avatar.take(24_000).ifBlank { "p0" })
        version++
        return n
    }

    fun updateProfile(n: Int, name: String, avatar: String): Boolean {
        val seat = seats[n] ?: return false
        val clean = name.trim().take(16).takeIf { it.isNotBlank() } ?: return false
        seat.name = clean
        seat.avatar = avatar.take(24_000).ifBlank { "p0" }
        version++
        return true
    }

    fun connected(n: Int, online: Boolean) {
        val s = seats[n] ?: return
        if (s.online != online) {
            s.online = online
            version++
        }
    }

    fun leaveLobby(n: Int): Boolean {
        if (n == 1 || phase != Stage.LOBBY) return false
        if (seats.remove(n) != null) version++
        return true
    }

    private fun alive() = seats.values.filter { it.alive }.map { it.n }.sorted()
    private fun voters() = alive().filterNot { seats.getValue(it).idiotRevealed }
    private fun exileCandidates() = alive().filterNot { seats.getValue(it).idiotRevealed }
    private fun wolves() = alive().filter { seats.getValue(it).role.wolf }
    private fun wolfTargets() = alive().filterNot { seats.getValue(it).role.wolf }
    private fun actor(role: Role) = seats.values.firstOrNull { it.alive && it.role == role }?.n
    private fun skillTargets(role: Role, owner: Int) = checkNotNull(role.targeting).eligible(owner,alive(),previousGuard)
    private fun persons(ids: List<Int>) = ids.joinToString("、") { "${it}号" }

    private fun say(clips: List<String>, text: String) {
        cue = Cue(++cueSequence, clips, text)
        cueEnd = now() + duration(clips)
    }

    private fun go(
        to: Stage,
        seconds: Int = 0,
        clips: List<String> = emptyList(),
        text: String = to.title,
        gate: EyeGate? = null,
        participants: Collection<Int> = emptyList()
    ) {
        phase = to
        turn++
        eyeGate = gate
        eyeParticipants = participants.toSet()
        eyesClosed.clear()
        cue = null
        if (clips.isNotEmpty()) say(clips, text) else cueEnd = now()
        startedAt = cueEnd
        actionsPublished = false
        badgePublished = false
        deadline = startedAt + seconds * 1000L
        version++
    }

    private fun night() {
        round++
        candidates = emptyList()
        ready.clear()
        arrows.clear()
        votes.clear()
        guard = null
        knife = null
        save = false
        poison = null
        seerTarget = null
        go(Stage.NIGHT, config.times.ready, listOf("night"), gate = EyeGate.NIGHT, participants = alive())
    }

    private fun startEyeClose(gate: EyeGate, participants: Collection<Int>, clips: List<String>) {
        go(phase, config.times.ready, clips, gate = gate, participants = participants)
    }

    private fun finishEyeGate(timedOut: Boolean) {
        val gate = eyeGate ?: return
        val missing = eyeParticipants - eyesClosed
        if (timedOut && missing.isNotEmpty()) {
            eyesClosed += missing
            secret += "第${round}夜${gate.name}闭眼确认超时，已自动确认：${persons(missing.sorted())}"
        }
        eyeGate = null
        eyeParticipants = emptySet()
        eyesClosed.clear()
        when (gate) {
            EyeGate.NIGHT -> go(Stage.GUARD, config.times.skill, listOf("guard_open"))
            EyeGate.GUARD -> {
                go(Stage.WOLF_READY, config.times.ready, listOf("wolf_open"))
                remindAt = startedAt + 10_000L
            }
            EyeGate.WOLF -> if (actor(Role.WOLF_BEAUTY) == null)
                go(Stage.WITCH, config.times.skill, listOf("witch_open"))
            else go(Stage.WOLF_BEAUTY, config.times.skill, listOf("beauty_open"))
            EyeGate.BEAUTY -> go(Stage.WITCH, config.times.skill, listOf("witch_open"))
            EyeGate.WITCH -> go(Stage.SEER, config.times.skill, listOf("seer_open"))
            EyeGate.SEER -> nightEnd()
        }
    }

    private fun wolfDiscuss() {
        secret += "第${round}夜 狼队睁眼确认 · ${persons(ready.sorted()).ifBlank { "无人" }}"
        ready.clear()
        go(Stage.WOLF_DISCUSS, config.times.discussion, listOf("wolf_discuss"))
    }
    private fun wolfVote() {
        secret += "第${round}夜 最终箭头 · ${ballots(arrows)}"
        votes.clear()
        go(Stage.WOLF_VOTE, config.times.vote, listOf("wolf_vote"))
    }

    private fun resolveKnife() {
        val legal = wolfTargets()
        val leaders = leaders(votes, legal, false)
        // A submitted majority takes priority. Autofill from tied leaders or the entire legal set.
        val pool = leaders.ifEmpty { legal }
        val missing = wolves().filterNot { it in votes }
        missing.forEach { votes[it] = pool.random(random) }
        knife = leaders(votes, legal, false).random(random)
        randomKnife = leaders.size != 1
        val auto = if (missing.isEmpty()) "" else "（${persons(missing)}超时补票）"
        secret += "第${round}夜 狼人投票 ${ballots(votes)}$auto，${if (randomKnife) "随机" else ""}目标 ${knife}号"
        startEyeClose(EyeGate.WOLF, wolves(), listOf("wolf_close"))
    }

    private fun charm(target: Int, automatic: Boolean) {
        charmed = target
        secret += "第${round}夜 · 狼美人${if (automatic) "超时随机" else "魅惑"}${target}号"
        actor(Role.WOLF_BEAUTY)?.let { startEyeClose(EyeGate.BEAUTY, listOf(it), listOf("beauty_close")) }
            ?: go(Stage.WITCH, config.times.skill, listOf("witch_open"))
    }

    private fun eliminate(n: Int?, cause: Cause) {
        val s = seats[n] ?: return
        if (s.alive) {
            s.alive = false
            pending[s.n] = cause
            if (s.role == Role.WOLF_BEAUTY) {
                val lover = charmed
                charmed = null
                if (lover != s.n) eliminate(lover, Cause.HEARTBREAK)
            }
        }
    }

    private fun bearGrowls(): Boolean {
        val living = alive()
        return living.any { bear ->
            seats.getValue(bear).role == Role.BEAR &&
                listOf(living.filter { it < bear }.lastOrNull() ?: living.lastOrNull(),
                    living.firstOrNull { it > bear } ?: living.firstOrNull())
                    .filterNotNull().any { seats.getValue(it).role.wolf }
        }
    }

    private fun nightEnd() {
        val guarded = guard != null && guard == knife
        val survives = guarded xor save
        if (!survives) eliminate(knife, Cause.KNIFE)
        eliminate(poison, Cause.POISON)
        if (poison != null && pending.containsKey(poison)) pending[poison!!] = Cause.POISON
        previousGuard = guard
        reactions(true)
    }

    private fun reactions(fromNight: Boolean) {
        dawn = fromNight
        hunterDone = false
        badgeDone = false
        announcedSheriff = sheriff
        // Every night has the same hidden reaction windows, even with no deaths.
        val tally = if (phase == Stage.VOTE || phase == Stage.RUNOFF) listOf("tally") else emptyList()
        go(Stage.REACTION, config.times.skill + if (config.sheriff) config.times.badge else 0,
            if (fromNight) listOf("settle") else tally + "settle",
            "请大家低头看手机，若有操作提示，请悄悄完成。")
    }

    private fun finishDeaths() {
        val dead = pending.keys.sorted()
        for ((n, reason) in pending) {
            seats.getValue(n).deadPublic = true
            secret += "${n}号出局 · ${when(reason) {
                Cause.KNIFE -> "夜袭"; Cause.POISON -> "中毒"; Cause.EXILE -> "放逐"
                Cause.SHOT -> "猎人开枪"; Cause.EXPLOSION -> "白狼王自爆结算"; Cause.HEARTBREAK -> "狼美人殉情"
            }}"
        }
        if (sheriff in pending.keys) {
            sheriff = null
            secret += "警徽超时撕毁。"
        }
        if (sheriff != announcedSheriff) public += sheriff?.let { "${it}号接任警长。" } ?: "警徽已撕毁。"
        pending.clear()
        winner = when {
            wolves().isEmpty() -> Winner.GOOD
            config.winMode == WinMode.CITY && alive().all { it in wolves() } -> Winner.WOLVES
            config.winMode == WinMode.EDGE && (alive().none { seats.getValue(it).role.god } ||
                alive().none { seats.getValue(it).role == Role.VILLAGER }) -> Winner.WOLVES
            else -> null
        }
        val prefix = if (dawn) "第${round}天" else "白天"
        val result = if (dead.isEmpty()) {
            if (dawn) "昨夜是平安夜。" else "无人出局。"
        } else "${persons(dead)}出局。"
        val bear = dawn && bearGrowls()
        val text = result + if (bear) " 熊发出咆哮，身旁有狼人。" else ""
        public += "$prefix · $text"
        val clips = (if (dawn) listOf("dawn") else emptyList()) +
            (if (bear) listOf("bear_growl") else emptyList()) +
            (if (dead.isEmpty()) listOf(if (dawn) "peace" else "no_exile")
             else listOf("out_open") + dead.map { "seat_$it" } + "out_end")
        go(if (dawn) Stage.DAWN else Stage.DAY_RESULT, clips = clips, text = text)
    }

    private fun end() {
        val text = if (winner == Winner.GOOD) "好人阵营获胜。" else "狼人阵营获胜。"
        public += text
        go(Stage.FINISHED, clips = listOf(if (winner == Winner.GOOD) "good_win" else "wolves_win"), text = text)
    }

    private fun day() {
        if (round == 1 && config.sheriff) {
            signups.clear()
            go(Stage.SIGN, config.times.sheriffSign, listOf("sign"))
        } else order()
    }

    private fun speak(stage: Stage, list: List<Int>) {
        speech = list
        speechIndex = 0
        nextSpeech(stage)
    }

    private fun nextSpeech(stage: Stage) {
        val n = speech.getOrNull(speechIndex)
        if (n == null) {
            when (stage) {
                Stage.CAMPAIGN -> startSheriffVote(false)
                Stage.SHERIFF_PK -> startSheriffVote(true)
                Stage.EXILE_PK -> startExileVote(true)
                else -> { candidates = exileCandidates(); dayElectors = voters().toSet(); startExileVote(false) }
            }
            return
        }
        val key = when (stage) {
            Stage.CAMPAIGN -> "campaign_speak"
            Stage.SHERIFF_PK, Stage.EXILE_PK -> "pk_speak"
            else -> "day_speak"
        }
        val seconds = when (stage) {
            Stage.CAMPAIGN -> config.times.sheriffSpeak
            Stage.SPEECH -> config.times.daySpeak
            else -> config.times.runoffSpeak
        }
        val prefix = if (speechIndex == 0 && key == "pk_speak") listOf("tie") else emptyList()
        go(stage, seconds, prefix + listOf("seat_$n", key), "${n}号 · ${stage.title}")
    }

    private fun startSheriffVote(runoff: Boolean) {
        votes.clear()
        val voters = if (campaignElectors.isEmpty()) alive().toSet() else campaignElectors
        campaignElectors = voters
        go(if (runoff) Stage.SHERIFF_RUNOFF else Stage.SHERIFF_VOTE,
            if (runoff) config.times.runoffVote else config.times.vote,
            listOf(if (runoff) "sheriff_runoff" else "sheriff_vote"))
    }

    private fun startExileVote(runoff: Boolean) {
        votes.clear()
        if (runoff) dayElectors = voters().toSet() - candidates.toSet()
        go(if (runoff) Stage.RUNOFF else Stage.VOTE, if (runoff) config.times.runoffVote else config.times.vote,
            listOf(if (runoff) "exile_runoff" else "exile_vote"))
    }

    private fun leaders(ballots: Map<Int, Int>, legal: List<Int>, weight: Boolean): List<Int> {
        val totals = tally(ballots, weight)
        val peak = legal.maxOfOrNull { totals[it] ?: 0L } ?: 0L
        return if (peak == 0L) emptyList() else legal.filter { totals[it] == peak }
    }

    private fun tally(ballots: Map<Int, Int>, weight: Boolean) =
        ballots.entries.filter { it.value != 0 }.groupBy { it.value }.mapValues { (_, rows) ->
            rows.sumOf { if (weight && it.key == sheriff) 3.toLong() else 2.toLong() }
        }

    private fun ballots(ballots: Map<Int, Int>) = ballots.toSortedMap().entries.joinToString("，") {
        "${it.key}号→${if (it.value == 0) "弃权" else "${it.value}号"}"
    }.ifBlank { "无人提交" }

    private fun publicTally(label: String, weight: Boolean) {
        val details = tally(votes, weight).toSortedMap().entries.joinToString("，") {
            "${it.key}号 ${it.value / 2}${if (it.value % 2 == 1L) ".5" else ""}票"
        }.ifBlank { "无有效票" }
        // A half vote identifies the sheriff's ballot, even without a voter list.
        val summary = if (weight && sheriff != null) {
            "有效票 ${votes.values.count { it != 0 }} 张，已按警长票权结算"
        } else details
        public += "$label · $summary"
        secret += "$label · ${ballots(votes)} · $details"
    }

    private fun sheriffResult(n: Int?) {
        sheriff = n
        candidates = emptyList()
        public += if (n == null) "本局无警长。" else "${n}号当选警长。"
        order(listOf("sign_end") + if (n == null) listOf("no_sheriff") else listOf("seat_$n","elected"))
    }

    private fun order(announcement: List<String> = emptyList()) {
        candidates = emptyList()
        if (sheriff in alive()) go(Stage.ORDER, config.times.order, announcement + "choose_order")
        else if (announcement.isNotEmpty()) go(Stage.ORDER, clips = announcement)
        else daySpeech()
    }

    private fun daySpeech(direction: Int = 1) {
        val everyone = alive()
        val n = sheriff
        val order = if (n == null || n !in everyone) everyone else {
            val i = everyone.indexOf(n)
            (1..everyone.size).map { everyone[(i + it * direction + everyone.size) % everyone.size] }
        }
        speak(Stage.SPEECH, order)
    }

    private fun eligibleHunter() = pending.entries.firstOrNull { (n, reason) ->
        !hunted && !hunterDone && seats.getValue(n).role == Role.HUNTER &&
            (reason == Cause.EXILE || reason == Cause.KNIFE)
    }?.key

    private fun badgeStartsAt() = startedAt + config.times.skill * 1000L
    private fun eligibleBadge() = sheriff?.takeIf { !badgeDone && it in pending }

    fun tick() {
        val t = now()
        if (phase == Stage.WOLF_READY && t >= remindAt && t < deadline && t >= cueEnd && !ready.containsAll(wolves())) {
            say(listOf("wolf_remind"), "狼人请睁眼，并在手机上确认。")
            remindAt = startedAt + ((t - startedAt) / 10_000 + 1) * 10_000
            version++
        }
        if (phase == Stage.LOBBY || phase == Stage.FINISHED || t < startedAt || t < cueEnd) return
        if (!actionsPublished) {
            actionsPublished = true
            version++
        }
        if (phase == Stage.REACTION && !badgePublished && t >= badgeStartsAt()) {
            badgePublished = true
            version++
        }
        val complete = if (eyeGate != null) {
            eyeParticipants.all { it in eyesClosed }
        } else when (phase) {
            Stage.ROLE -> ready.containsAll(seats.keys)
            Stage.WOLF_READY -> ready.containsAll(wolves())
            Stage.WOLF_DISCUSS -> ready.containsAll(wolves())
            Stage.WOLF_VOTE -> votes.keys.containsAll(wolves())
            Stage.SIGN -> signups.keys.containsAll(alive())
            Stage.SHERIFF_VOTE, Stage.SHERIFF_RUNOFF -> votes.keys.containsAll(campaignElectors)
            Stage.VOTE, Stage.RUNOFF -> votes.keys.containsAll(dayElectors)
            else -> false
        }
        if (!complete && t < deadline) return
        if (eyeGate != null) {
            finishEyeGate(t >= deadline)
            return
        }
        when (phase) {
            Stage.ROLE -> night()
            Stage.NIGHT -> go(Stage.GUARD, config.times.skill, listOf("guard_open"))
            Stage.GUARD -> {
                val auto = guard == null
                if (auto) actor(Role.GUARD)?.let { guard = skillTargets(Role.GUARD,it).randomOrNull(random) }
                guard?.let { secret += "第${round}夜 ${if (auto) "随机" else ""}守护 · ${it}号" }
                startEyeClose(EyeGate.GUARD, actor(Role.GUARD)?.let(::listOf).orEmpty(), listOf("guard_close"))
            }
            Stage.WOLF_READY -> wolfDiscuss()
            Stage.WOLF_DISCUSS -> wolfVote()
            Stage.WOLF_VOTE -> resolveKnife()
            Stage.WOLF_BEAUTY -> {
                val beauty = actor(Role.WOLF_BEAUTY)
                if (beauty == null) go(Stage.WITCH, config.times.skill, listOf("witch_open"))
                else charm((alive() - beauty).randomOrNull(random) ?: beauty, true)
            }
            Stage.WITCH -> {
                if (actor(Role.WITCH) != null) secret += "第${round}夜 女巫 · 解药 ${if (save) "已使用" else "未使用"} · 毒药 ${poison ?: "无"}"
                if (actor(Role.WITCH) != null && !save && poison == null && witchPassedRound != round) witchPassedRound = round
                startEyeClose(EyeGate.WITCH, actor(Role.WITCH)?.let(::listOf).orEmpty(), listOf("witch_close"))
            }
            Stage.SEER -> {
                val seer = actor(Role.SEER)
                if (seer != null && seerTarget == null) {
                    skillTargets(Role.SEER,seer).randomOrNull(random)?.let { check(it, true) }
                }
                startEyeClose(EyeGate.SEER, seer?.let(::listOf).orEmpty(), listOf("seer_close"))
            }
            Stage.REACTION -> {
                eligibleHunter()?.let { secret += "${it}号猎人开枪超时。" }
                finishDeaths()
            }
            Stage.DAWN -> if (winner != null) end() else day()
            Stage.DAY_RESULT -> if (winner != null) end() else night()
            Stage.SIGN -> {
                candidates = signups.filterValues { it }.keys.sorted()
                secret += "警长报名 · ${persons(candidates).ifBlank { "无人" }}"
                campaignElectors = voters().toSet() - candidates.toSet()
                when (candidates.size) {
                    0 -> sheriffResult(null)
                    1 -> sheriffResult(candidates.single())
                    else -> speak(Stage.CAMPAIGN, candidates)
                }
            }
            Stage.CAMPAIGN, Stage.SHERIFF_PK, Stage.SPEECH, Stage.EXILE_PK -> {
                speechIndex++
                nextSpeech(phase)
            }
            Stage.SHERIFF_VOTE, Stage.SHERIFF_RUNOFF -> {
                publicTally("警长投票", false)
                val top = leaders(votes, candidates, false)
                if (top.size > 1 && phase == Stage.SHERIFF_VOTE) {
                    candidates = top
                    speak(Stage.SHERIFF_PK, top)
                } else sheriffResult(top.singleOrNull())
            }
            Stage.ORDER -> daySpeech()
            Stage.VOTE, Stage.RUNOFF -> {
                publicTally("放逐投票", true)
                val top = leaders(votes, candidates, true)
                if (top.size > 1 && phase == Stage.VOTE) {
                    candidates = top
                    speak(Stage.EXILE_PK, top)
                } else {
                    val exile = top.singleOrNull()
                    if (exile != null && seats.getValue(exile).role == Role.IDIOT && !seats.getValue(exile).idiotRevealed) {
                        seats.getValue(exile).idiotRevealed = true
                        public += "${exile}号白痴翻牌，免于本次放逐；之后失去投票权。"
                    } else eliminate(exile, Cause.EXILE)
                    if (pending.isEmpty()) { dawn = false; announcedSheriff = sheriff; finishDeaths() } else reactions(false)
                }
            }
            else -> Unit
        }
    }

    private fun check(n: Int, automatic: Boolean) {
        seerTarget = n
        val result = if (seats.getValue(n).role.wolf) "狼人阵营" else "好人阵营"
        val line = "第${round}夜 · ${n}号属于$result${if (automatic) "（随机查验）" else ""}"
        checks += line
        secret += "预言家查验 · $line"
    }

    fun submit(n: Int, command: Command): Boolean {
        tick()
        if (command.turn != turn || n !in seats) return false
        val opt = options(n).firstOrNull { it.op == command.op } ?: return false
        val target = command.target
        if ((opt.targets.isEmpty() && target != 0) || (opt.targets.isNotEmpty() && target !in opt.targets)) return false
        when (command.op) {
            Op.START -> {
                config.roles.shuffled(random).zip(seats.values.sortedBy { it.n }).forEach { (role, s) -> s.role = role }
                go(Stage.ROLE, config.times.ready, listOf("roles"))
            }
            Op.READY, Op.DISCUSSED -> ready += n
            Op.CLOSE_EYES -> eyesClosed += n
            Op.GUARD -> {
                guard = target
                startEyeClose(EyeGate.GUARD, listOf(n), listOf("guard_close"))
            }
            Op.ARROW -> { if (target == 0) arrows.remove(n) else arrows[n] = target }
            Op.CHARM -> charm(target, false)
            Op.BEAUTY_PASS -> {
                secret += "第${round}夜 · 狼美人放弃魅惑"
                startEyeClose(EyeGate.BEAUTY, listOf(n), listOf("beauty_close"))
            }
            Op.WOLF_VOTE, Op.SHERIFF_VOTE, Op.EXILE_VOTE -> votes[n] = target
            Op.SAVE -> {
                save = true
                healLeft = false
                startEyeClose(EyeGate.WITCH, listOf(n), listOf("witch_close"))
            }
            Op.POISON -> {
                poison = target
                poisonLeft = false
                startEyeClose(EyeGate.WITCH, listOf(n), listOf("witch_close"))
            }
            Op.WITCH_PASS -> {
                witchPassedRound = round
                startEyeClose(EyeGate.WITCH, listOf(n), listOf("witch_close"))
            }
            Op.CHECK -> {
                check(target, false)
                startEyeClose(EyeGate.SEER, listOf(n), listOf("seer_close"))
            }
            Op.SHOOT -> {
                hunterDone = true
                hunted = true
                secret += "${n}号猎人开枪带走${target}号。"
                eliminate(target, Cause.SHOT)
            }
            Op.HUNTER_PASS -> { hunterDone = true; secret += "${n}号猎人放弃开枪。" }
            Op.BADGE -> {
                badgeDone = true
                secret += "${n}号移交警徽给${target}号。"
                sheriff = target
            }
            Op.DESTROY -> { badgeDone = true; sheriff = null; secret += "${n}号撕毁警徽。" }
            Op.SIGN, Op.DECLINE -> signups[n] = command.op == Op.SIGN
            Op.DONE_SPEAK -> { speechIndex++; nextSpeech(phase) }
            Op.ORDER -> {
                secret += "第${round}天 警长选择${if (target == 1) "升序" else "降序"}发言。"
                daySpeech(if (target == 1) 1 else -1)
            }
            Op.EXPLODE -> { secret += "白狼王 ${n}号自爆带走${target}号。"; eliminate(n, Cause.EXPLOSION); eliminate(target, Cause.EXPLOSION); reactions(false) }
        }
        version++
        tick()
        return true
    }

    private var witchPassedRound = -1

    private fun options(n: Int): List<Option> = buildList {
        val seat = seats.getValue(n)
        val t = now()
        if (t < startedAt || (phase != Stage.LOBBY && t >= deadline)) return@buildList
        fun on(op: Op, label: String) { add(Option(op, label)) }
        fun targets(op: Op, label: String, choices: List<Int>) { if (choices.isNotEmpty()) add(Option(op,label,choices)) }
        val role = seat.role
        val others = alive().filter { it != n }
        if (eyeGate != null) {
            if (n in eyeParticipants && n !in eyesClosed && seat.alive) on(Op.CLOSE_EYES, "我已闭眼")
            return@buildList
        }
        when (phase) {
            Stage.LOBBY -> if (n == 1 && seats.size == config.roles.size && seats.values.all { it.online }) on(Op.START,"发牌并开始")
            Stage.ROLE -> if (n !in ready) on(Op.READY,"我已查看身份")
            Stage.GUARD -> if (seat.alive && role == Role.GUARD && guard == null) targets(Op.GUARD,"守护",skillTargets(role,n))
            Stage.WOLF_READY -> if (seat.alive && role.wolf && n !in ready) on(Op.READY,"我已睁眼")
            Stage.WOLF_DISCUSS -> if (seat.alive && role.wolf) {
                targets(Op.ARROW,"拖动箭头示意",listOf(0) + wolfTargets())
                if (n !in ready) on(Op.DISCUSSED,"结束商议，等待同伴")
            }
            Stage.WOLF_VOTE -> if (seat.alive && role.wolf && n !in votes) targets(Op.WOLF_VOTE,"锁定狼刀票",wolfTargets())
            Stage.WOLF_BEAUTY -> if (seat.alive && role == Role.WOLF_BEAUTY) {
                targets(Op.CHARM,"魅惑",alive().filter { it != n })
                on(Op.BEAUTY_PASS,"本夜不魅惑")
            }
            Stage.WITCH -> if (seat.alive && role == Role.WITCH && !save && poison == null && witchPassedRound != round) {
                if (healLeft && knife != null && (knife != n || round == 1)) on(Op.SAVE,"使用解药")
                if (poisonLeft) targets(Op.POISON,"使用毒药",others)
                on(Op.WITCH_PASS,"本夜不用药")
            }
            Stage.SEER -> if (seat.alive && role == Role.SEER && seerTarget == null) targets(Op.CHECK,"查验阵营",skillTargets(role,n))
            Stage.REACTION -> {
                if (eligibleHunter() == n && t < startedAt + config.times.skill * 1000L) {
                    targets(Op.SHOOT,"开枪带走",others)
                    on(Op.HUNTER_PASS,"放弃开枪")
                }
                if (eligibleBadge() == n && t >= badgeStartsAt()) {
                    targets(Op.BADGE,"移交警徽",others)
                    on(Op.DESTROY,"撕毁警徽")
                }
            }
            Stage.SIGN -> if (seat.alive && !seat.idiotRevealed && n !in signups) { on(Op.SIGN,"竞选警长"); on(Op.DECLINE,"不参选") }
            Stage.SHERIFF_VOTE, Stage.SHERIFF_RUNOFF -> if (n in campaignElectors && n !in votes && !seat.idiotRevealed)
                targets(Op.SHERIFF_VOTE,"投票选警长", listOf(0) + candidates)
            Stage.ORDER -> if (n == sheriff) targets(Op.ORDER,"决定发言顺序",listOf(1,2))
            Stage.CAMPAIGN, Stage.SHERIFF_PK, Stage.SPEECH, Stage.EXILE_PK -> {
                if (n == speech.getOrNull(speechIndex)) on(Op.DONE_SPEAK,"结束发言")
            }
            Stage.VOTE, Stage.RUNOFF -> if (n in dayElectors && n !in votes && !seat.idiotRevealed)
                targets(Op.EXILE_VOTE,"投票放逐",listOf(0) + candidates.filter { it != n })
            else -> Unit
        }
        if (seat.alive && role == Role.WHITE_WOLF && phase in listOf(Stage.SIGN, Stage.CAMPAIGN, Stage.ORDER, Stage.SPEECH))
            targets(Op.EXPLODE,"自爆并带走",others)
    }

    fun view(n: Int): PlayerView {
        val s = seats.getValue(n)
        val assigned = phase != Stage.LOBBY
        val full = s.deadPublic || phase == Stage.FINISHED
        val isWolf = assigned && !s.deadPublic && s.role.wolf
        val wolfPhase = phase in listOf(Stage.WOLF_READY,Stage.WOLF_DISCUSS,Stage.WOLF_VOTE)
        val info = when {
            !assigned -> null
            eyeGate != null && s.alive && n in eyeParticipants && n !in eyesClosed -> "请保持闭眼，确认“我已闭眼”"
            eyeGate != null && s.alive && n in eyeParticipants -> "已确认闭眼，请等待下一阶段"
            eyeGate != null && s.alive -> "请保持闭眼，等待下一阶段"
            isWolf && phase == Stage.WITCH && knife != null -> "今晚狼刀 · ${knife}号" + if (randomKnife) "（随机）" else ""
            isWolf && phase == Stage.WOLF_DISCUSS -> "已结束商议 ${ready.size}/${wolves().size}"
            isWolf && phase == Stage.WOLF_READY -> "已确认 ${ready.size}/${wolves().size}"
            s.role == Role.WITCH && s.alive && phase == Stage.WITCH && now() >= startedAt ->
                (if (healLeft && knife != null) "今晚受袭 · ${knife}号" else "当前无可用解药情报") +
                    " · 解药${if (healLeft) "可用" else "已用"} · 毒药${if (poisonLeft) "可用" else "已用"}"
            s.role == Role.SEER && checks.isNotEmpty() -> checks.joinToString("\n")
            else -> null
        }
        val actionDeadline = if (phase == Stage.REACTION && eligibleHunter() == n && now() < badgeStartsAt()) badgeStartsAt() else deadline
        val publicSheriff = if (phase == Stage.REACTION) announcedSheriff else sheriff
        return PlayerView(n, n == 1, phase, turn, round, if (phase in listOf(Stage.LOBBY,Stage.FINISHED)) 0 else (actionDeadline-now()).coerceAtLeast(0),
            (startedAt-now()).coerceAtLeast(0), config.roles.size, config.winMode, config.sheriff,
            config.roles.sortedBy { it.ordinal }, seats.values.sortedBy { it.n }.map {
                SeatView(it.n,it.name,it.avatar,!it.deadPublic,it.online,it.role.takeIf { roleSeat -> it.deadPublic || it.idiotRevealed })
            },
            s.role.takeIf { assigned }, s.deadPublic, options(n),
            if (isWolf && (round > 1 || phase >= Stage.WOLF_READY)) seats.values.filter { it.role.wolf }.map { it.n }.sorted() else emptyList(),
            if ((isWolf && wolfPhase) || full) arrows.map { Arrow(it.key,it.value) } else emptyList(),
            if (isWolf && phase == Stage.WOLF_VOTE) votes[n] else null,
            info, if (phase in listOf(Stage.CAMPAIGN,Stage.SHERIFF_PK,Stage.SPEECH,Stage.EXILE_PK)) speech.getOrNull(speechIndex) else null,
            publicSheriff, candidates.takeIf { phase in listOf(Stage.CAMPAIGN,Stage.SHERIFF_PK,Stage.SHERIFF_VOTE,Stage.SHERIFF_RUNOFF,Stage.EXILE_PK,Stage.RUNOFF) }.orEmpty(),
            winner.takeIf { phase == Stage.FINISHED }, cue, public.toList(),
            if (full) seats.values.sortedBy { it.n }.map { SecretSeat(it.n,it.role,it.alive) } else emptyList(),
            if (full) privateTimeline() else emptyList())
    }

    private var announcedSheriff: Int? = null
    private fun privateTimeline(): List<String> = secret.toList() + when (phase) {
        Stage.GUARD -> guard?.let { listOf("本夜守护 · ${it}号") }.orEmpty()
        Stage.SIGN -> listOf("当前报名 · ${persons(signups.filterValues { it }.keys.sorted())}")
        Stage.WOLF_DISCUSS -> listOf("当前箭头 · ${ballots(arrows)}")
        Stage.WOLF_READY -> listOf("已睁眼 · ${persons(ready.sorted())}")
        Stage.WOLF_VOTE, Stage.VOTE, Stage.RUNOFF, Stage.SHERIFF_VOTE, Stage.SHERIFF_RUNOFF -> listOf("当前投票 · ${ballots(votes)}")
        Stage.WITCH -> listOf("本夜 · 解药 ${if (save) "已使用" else "未使用"} · 毒药 ${poison ?: "无"}")
        Stage.REACTION -> pending.map { (n,reason) ->
            val label = when (reason) {
                Cause.KNIFE -> "夜袭"; Cause.POISON -> "中毒"; Cause.EXILE -> "放逐"
                Cause.SHOT -> "猎人开枪"; Cause.EXPLOSION -> "白狼王自爆"; Cause.HEARTBREAK -> "狼美人殉情"
            }
            "${n}号待结算 · $label"
        }
        else -> emptyList()
    }
}
