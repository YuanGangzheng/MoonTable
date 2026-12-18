package com.moontable.app

import com.moontable.game.*
import kotlin.random.Random

/** Offline QA table: one game engine with switchable seats and simulated actions. */
internal class ValidationSession(
    private val config: RoomConfig = RoomConfig(RoomConfig.standardRoles, times = Times.quick),
    playerName: String = "体验者",
    playerAvatar: String = "p0",
    private val now: () -> Long,
    voiceDuration: (List<String>) -> Long = { 0L },
    private val onUpdate: (PlayerView) -> Unit
) {
    private var clockOffset = 0L
    private var frozenAt: Long? = now()
    private fun gameTime() = frozenAt ?: (now() + clockOffset)
    private val game = Game(config, ::gameTime, { if (paused) 0L else voiceDuration(it) }, Random(20261217))
    private var lastVersion = -1L
    private var lastSeat = 0
    private var botCursor = 1

    var selectedSeat = 1
        private set
    val paused get() = frozenAt != null

    init {
        (1..config.roles.size).forEach { n ->
            checkNotNull(game.join(if (n == 1) playerName else "模拟玩家$n", if (n == 1) playerAvatar else "p${(n - 1) % 8}"))
        }
        publish(force = true)
    }

    val roster: List<SecretSeat>
        get() = (1..config.roles.size).mapNotNull { n ->
            val view = game.view(n)
            view.role?.let { SecretSeat(n, it, view.seats[n - 1].alive) }
        }

    fun view() = game.view(selectedSeat)

    fun selectSeat(n: Int) {
        require(n in 1..config.roles.size)
        selectedSeat = n
        publish(force = true)
    }

    fun updateProfile(name: String, avatar: String) {
        game.updateProfile(selectedSeat, name, avatar)
        publish(force = true)
    }

    fun togglePlayback() {
        frozenAt = if (frozenAt == null) {
            now() + clockOffset
        } else {
            clockOffset = frozenAt!! - now()
            null
        }
        publish(force = true)
    }

    fun submit(command: Command) {
        game.submit(selectedSeat, command)
        if (!paused) driveBot()
        publish(force = true)
    }

    fun pulse() {
        if (paused) return
        game.tick()
        driveBot()
        publish()
    }

    /** Run the game clock without simulated decisions to check reminders and fallbacks. */
    fun advanceTime() {
        frozenAt = gameTime() + 10_000L
        game.tick()
        publish(force = true)
    }

    /** Run exactly one phase with simulated actions, then stop so it can be inspected. */
    fun completePhase() {
        val current = view()
        frozenAt = gameTime() + current.startsInMs
        if (current.stage == Stage.LOBBY) {
            game.submit(selectedSeat, Command(current.turn, Op.START))
        } else if (current.stage != Stage.FINISHED) {
            for (n in 1..config.roles.size) {
                if (view().turn != current.turn) break
                act(n, game.view(n))
            }
            if (view().turn == current.turn) {
                // A hunter may have an earlier deadline than the rest of the table.
                val remaining = (1..config.roles.size).maxOf { game.view(it).remainingMs }
                frozenAt = gameTime() + remaining + 1
                game.tick()
            } else if (view().stage == current.stage && view().options.any { it.op == Op.CLOSE_EYES }) {
                // An action and its private "close eyes" confirmation use the same
                // public stage. Let the simulated table finish that gate as well.
                val remaining = (1..config.roles.size).maxOf { game.view(it).remainingMs }
                frozenAt = gameTime() + remaining + 1
                game.tick()
            }
        }
        publish(force = true)
    }

    private fun publish(force: Boolean = false) {
        if (!force && lastVersion == game.version && lastSeat == selectedSeat) return
        lastVersion = game.version
        lastSeat = selectedSeat
        onUpdate(view())
    }

    /** Advance one simulated player's decision per pulse, keeping each phase inspectable. */
    private fun driveBot() {
        repeat(config.roles.size) {
            val n = botCursor
            botCursor = botCursor % config.roles.size + 1
            if (n == selectedSeat) return@repeat
            val before = game.version
            act(n, game.view(n))
            if (game.version != before) return
        }
    }

    private fun act(n: Int, player: PlayerView) {
        val option = player.options.firstOrNull { it.op == Op.CLOSE_EYES } ?: when (player.stage) {
            Stage.LOBBY -> player.options.firstOrNull { it.op == Op.START }
            Stage.ROLE, Stage.WOLF_READY -> player.options.firstOrNull { it.op == Op.READY }
            Stage.GUARD -> player.options.firstOrNull { it.op == Op.GUARD }
            Stage.WOLF_DISCUSS -> player.options.firstOrNull { it.op == Op.DISCUSSED }
            Stage.WOLF_VOTE -> player.options.firstOrNull { it.op == Op.WOLF_VOTE }
            Stage.WITCH -> player.options.firstOrNull { it.op == Op.WITCH_PASS }
            Stage.SEER -> player.options.firstOrNull { it.op == Op.CHECK }
            Stage.REACTION -> player.options.firstOrNull {
                it.op == Op.HUNTER_PASS || it.op == Op.BADGE || it.op == Op.DESTROY
            }
            Stage.SIGN -> player.options.firstOrNull {
                it.op == if (n in 2..3) Op.SIGN else Op.DECLINE
            }
            Stage.CAMPAIGN, Stage.SHERIFF_PK, Stage.SPEECH, Stage.EXILE_PK ->
                player.options.firstOrNull { it.op == Op.DONE_SPEAK }
            Stage.SHERIFF_VOTE, Stage.SHERIFF_RUNOFF, Stage.VOTE, Stage.RUNOFF ->
                player.options.firstOrNull {
                    it.op == Op.SHERIFF_VOTE || it.op == Op.EXILE_VOTE
                }
            Stage.ORDER -> player.options.firstOrNull { it.op == Op.ORDER }
            else -> null
        } ?: return

        val target = when (option.op) {
            Op.GUARD, Op.CHECK, Op.WOLF_VOTE -> option.targets.firstOrNull() ?: 0
            Op.SHERIFF_VOTE -> {
                val candidates = player.candidates
                if (player.stage == Stage.SHERIFF_VOTE && n % 2 == 0 && candidates.size > 1)
                    candidates.last()
                else candidates.firstOrNull() ?: 0
            }
            Op.EXILE_VOTE -> {
                val wolves = roster.filter { it.role.wolf }.map { it.number }
                val choices = option.targets.filter { it != 0 }
                when {
                    choices.isEmpty() -> 0
                    player.stage == Stage.RUNOFF -> choices.first()
                    player.role?.wolf == true -> choices.firstOrNull { it !in wolves } ?: choices.first()
                    else -> choices.firstOrNull { it in wolves } ?: choices.first()
                }
            }
            Op.BADGE -> option.targets.firstOrNull() ?: 0
            Op.ORDER -> option.targets.firstOrNull() ?: 1
            else -> 0
        }
        game.submit(n, Command(player.turn, option.op, target))
    }
}
