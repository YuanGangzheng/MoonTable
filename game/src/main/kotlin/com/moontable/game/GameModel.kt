package com.moontable.game

/** Public role catalogue, never mapped to seats before the final reveal. */
fun interface TargetRule {
    fun eligible(actor: Int, living: List<Int>, previous: Int?): List<Int>
}

enum class Role(val title: String, val hint: String, val targeting: TargetRule? = null) {
    VILLAGER("村民", "白天根据发言判断，通过投票找出狼人。"),
    WOLF("狼人", "夜晚与队友商议并投票，白天隐藏身份。"),
    WHITE_WOLF("白狼王", "与狼人共同夜袭。白天投票前展开「查看身份与技能」可自爆带走一人。平票发言时不可发动。"),
    WOLF_BEAUTY("狼美人", "与狼人共同夜袭。每晚魅惑一名好人；狼美人出局时，当前魅惑对象殉情。"),
    GUARD("守卫", "每晚保护一人，可保护自己，不能连续两晚守同一人。", TargetRule { _, alive, last -> alive - setOfNotNull(last) }),
    WITCH("女巫", "解药与毒药各一次，每晚最多用一瓶。首夜可以自救。"),
    SEER("预言家", "每晚查验一名其他存活玩家，得知对方阵营。", TargetRule { actor, alive, _ -> alive - actor }),
    HUNTER("猎人", "夜间死亡或遭放逐时可开枪。中毒和被白狼王带走时不能开枪。"),
    IDIOT("白痴", "首次被放逐时翻牌免死；此后失去投票权。"),
    BEAR("熊", "每天清晨检查身旁最近的存活玩家；若有狼人，主持会公布熊咆哮。");
    val wolf get() = this == WOLF || this == WHITE_WOLF || this == WOLF_BEAUTY
    val god get() = !wolf && this != VILLAGER
}

enum class WinMode(val title: String) { EDGE("屠边"), CITY("屠城") }
enum class Winner { GOOD, WOLVES }
data class Board(val name: String, val roles: List<Role>, val winMode: WinMode = WinMode.EDGE, val sheriff: Boolean = true)

data class Times(
    val ready: Int = 30, val discussion: Int = 90, val skill: Int = 30,
    val sheriffSign: Int = 30, val sheriffSpeak: Int = 60, val daySpeak: Int = 60,
    val vote: Int = 30, val runoffSpeak: Int = 30, val runoffVote: Int = 30,
    val order: Int = 30, val badge: Int = 30
) {
    fun values() = listOf(ready, discussion, skill, sheriffSign, sheriffSpeak, daySpeak, vote, runoffSpeak, runoffVote, order, badge)
    companion object {
        val quick = Times(15,45,15,15,30,30,15,15,15,15,15)
        val standard = Times()
        val relaxed = Times(60,180,60,60,120,120,60,60,60,60,60)
        fun from(v: List<Int>) = Times(v[0],v[1],v[2],v[3],v[4],v[5],v[6],v[7],v[8],v[9],v[10])
    }
}

data class RoomConfig(
    val roles: List<Role>, val winMode: WinMode = WinMode.EDGE,
    val sheriff: Boolean = true, val times: Times = Times.standard
) {
    fun error(): String? = when {
        roles.size !in 6..12 -> "请配置 6–12 个座位。"
        roles.count { it.wolf } !in 1..(roles.size-1)/2 -> "请至少配置一名狼人，好人须多于狼人。"
        roles.count { it == Role.VILLAGER } == 0 -> "至少需要一名村民。"
        roles.count { it.god } == 0 && winMode == WinMode.EDGE -> "屠边模式至少需要一名神职。"
        roles.filter { it != Role.VILLAGER && it != Role.WOLF }.distinct().size != roles.count { it != Role.VILLAGER && it != Role.WOLF } ->
            "每种特殊角色最多一名。"
        times.values().any { it !in 5..600 } -> "各阶段时长须在 5–600 秒之间。"
        else -> null
    }
    companion object {
    val standardRoles = List(3) { Role.WOLF } + listOf(Role.WHITE_WOLF, Role.SEER, Role.WITCH, Role.HUNTER, Role.GUARD) + List(4) { Role.VILLAGER }
        val boards = listOf(
            Board("12人·白狼王守卫", standardRoles),
            Board("12人·狼美人守卫", List(3) { Role.WOLF } + listOf(Role.WOLF_BEAUTY, Role.SEER, Role.WITCH, Role.HUNTER, Role.GUARD) + List(4) { Role.VILLAGER }),
            Board("12人·熊与白痴", List(4) { Role.WOLF } + listOf(Role.SEER, Role.WITCH, Role.HUNTER, Role.BEAR, Role.IDIOT) + List(3) { Role.VILLAGER }),
            Board("10人·狼美人白痴", List(3) { Role.WOLF } + listOf(Role.WOLF_BEAUTY, Role.SEER, Role.WITCH, Role.HUNTER, Role.IDIOT) + List(2) { Role.VILLAGER }),
            Board("9人·预女猎守", List(3) { Role.WOLF } + listOf(Role.SEER, Role.WITCH, Role.HUNTER, Role.GUARD) + List(2) { Role.VILLAGER }),
            Board("6人·快速基础局", List(2) { Role.WOLF } + listOf(Role.SEER, Role.WITCH) + List(2) { Role.VILLAGER }, sheriff = false)
        )
    }
}

enum class Stage(val title: String) {
    LOBBY("等候入座"), ROLE("查看自己的身份"), NIGHT("天黑请闭眼"), GUARD("守卫行动"),
    WOLF_READY("等待狼人确认"), WOLF_DISCUSS("狼人商议"), WOLF_VOTE("狼人投票"), WOLF_BEAUTY("狼美人行动"),
    WITCH("女巫行动"), SEER("预言家行动"), REACTION("正在结算"), DAWN("天亮了"),
    SIGN("警长报名"), CAMPAIGN("警长竞选发言"), SHERIFF_VOTE("警长投票"),
    SHERIFF_PK("警长平票发言"), SHERIFF_RUNOFF("警长复投"), ORDER("确定发言顺序"),
    SPEECH("白天发言"), VOTE("放逐投票"), EXILE_PK("平票补充发言"), RUNOFF("放逐复投"),
    DAY_RESULT("白天结算"), FINISHED("游戏结束")
}

enum class Op {
    START, READY, CLOSE_EYES, GUARD, ARROW, DISCUSSED, WOLF_VOTE, CHARM, BEAUTY_PASS, SAVE, POISON, WITCH_PASS, CHECK,
    SHOOT, HUNTER_PASS, BADGE, DESTROY,
    SIGN, DECLINE, DONE_SPEAK, SHERIFF_VOTE, EXILE_VOTE, ORDER, EXPLODE
}

data class Command(val turn: Long, val op: Op, val target: Int = 0)
data class Option(val op: Op, val label: String, val targets: List<Int> = emptyList())
data class Cue(val id: Long, val clips: List<String>, val caption: String)
data class SeatView(val number: Int, val name: String, val avatar: String?, val alive: Boolean, val online: Boolean, val publicRole: Role? = null)
data class SecretSeat(val number: Int, val role: Role, val alive: Boolean)
data class Arrow(val from: Int, val to: Int)
data class PlayerView(
    val me: Int, val host: Boolean, val stage: Stage, val turn: Long, val round: Int,
    val remainingMs: Long, val startsInMs: Long, val seatLimit: Int, val mode: WinMode, val sheriffMode: Boolean,
    val setup: List<Role>, val seats: List<SeatView>, val role: Role?, val spectator: Boolean, val options: List<Option>,
    val allies: List<Int>, val arrows: List<Arrow>, val selected: Int?, val info: String?,
    val speaker: Int?, val sheriff: Int?, val candidates: List<Int>, val winner: Winner?,
    val cue: Cue?, val publicLog: List<String>, val secrets: List<SecretSeat>, val secretLog: List<String>
)
