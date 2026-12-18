package com.moontable.app

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.moontable.game.*
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
internal fun Room(model: RoomModel, exit: () -> Unit) {
    val v = model.view
    if (v == null) {
        Flow {
            Head("局域网房间", if (model.hosting) "创建房间" else "加入房间", exit)
            CardBox { Detail(model.connection ?: "正在同步房间…") }
        }
        return
    }
    if (v.stage == Stage.LOBBY) Lobby(v, model, exit)
    else Match(v, model, exit)
}

@Composable
private fun Lobby(v: PlayerView, model: RoomModel, exit: () -> Unit) {
    var profileOpen by rememberSaveable { mutableStateOf(false) }
    var profileDraft by remember(v.me) { mutableStateOf(v.seats.firstOrNull { it.number == v.me }?.avatar ?: "p0") }
    Flow {
    val kind = if (model.validationMode) "功能校验桌" else "局域网房间"
    val canStart = model.connection == null && v.options.any { it.op == Op.START }
    Head("$kind  /  ${v.seats.size} / ${v.seatLimit}", if (model.validationMode) "测试座位已就绪" else "等候入座", exit)
    Detail("你是 ${v.me} 号 · ${v.mode.title} · ${if (v.sheriffMode) "有警长" else "无警长"}")
    CardBox {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AvatarView(v.seats.firstOrNull { it.number == v.me }?.avatar ?: "p0", size = 44)
            Text("${v.me}号-${v.seats.firstOrNull { it.number == v.me }?.name.orEmpty()}", Modifier.weight(1f))
            TextButton({ profileDraft = v.seats.firstOrNull { it.number == v.me }?.avatar ?: "p0"; profileOpen = true }) { Text("更换头像") }
        }
    }
    if (model.validationMode) CardBox {
        Eyebrow("功能校验 · 纯本机")
        Detail("房间中其余座位由模拟玩家占用，无需其他手机或网络。开始后可切换体验座位，逐项检查各角色功能。")
        Primary("发牌并开始", canStart) { model.send(v, Op.START) }
    }
    model.connection?.let { Detail(it, rose) }
    if (v.host) {
        val links = model.invites
        var index by remember { mutableIntStateOf(0) }
        links.getOrNull(index)?.let { link ->
            val context = LocalContext.current
            CardBox {
                Eyebrow("邀请同桌玩家")
                val qr = remember(link.link) {
                    val matrix = QRCodeWriter().encode(link.link, BarcodeFormat.QR_CODE, 360, 360)
                    val pixels = IntArray(360 * 360) { i ->
                        if (matrix[i % 360,i / 360]) android.graphics.Color.BLACK else android.graphics.Color.WHITE
                    }
                    Bitmap.createBitmap(pixels, 360, 360, Bitmap.Config.ARGB_8888).asImageBitmap()
                }
                Image(qr, "房间二维码", Modifier.size(176.dp).clip(RoundedCornerShape(14.dp)).align(Alignment.CenterHorizontally))
                Detail("房间码（无需另输地址）")
                Text(link.manualCode, color = ink, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                Detail("当前地址  ·  ${link.address}")
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton({
                        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("月下狼局房间",link.link))
                    }) { Text("复制完整邀请") }
                    if (links.size > 1) TextButton({ index = (index + 1) % links.size }) { Text("切换地址 ${index+1}/${links.size}") }
                }
                Detail("扫码或手输房间码。无法连接时，可切换二维码对应的网络地址。")
            }
        }
    }
    CardBox {
        Eyebrow("本局配置")
        Detail(v.setup.groupingBy { it }.eachCount().entries.joinToString("  ·  ") { "${it.key.title} × ${it.value}" })
        Eyebrow("入座名单")
        v.seats.forEach {
            SeatLine(it, v)
        }
    }
    if (v.host && !model.validationMode) {
        Primary(if (canStart) "发牌并开始" else "等待全员在线入座", canStart) { model.send(v,Op.START) }
        Detail("主持语音只由这台手机播放。请调高媒体音量，保持本应用在前台。")
    } else if (!v.host) Detail("房主会在全员入座后发牌。")
    }
    if (profileOpen) AlertDialog(
        onDismissRequest = { profileOpen = false },
        title = { Text("更换头像") },
        text = { ProfilePicker(profileDraft) { profileDraft = it } },
        confirmButton = { TextButton({ model.changeAvatar(profileDraft); profileOpen = false }) { Text("完成") } }
    )
}

@Composable
private fun SeatLine(s: SeatView, v: PlayerView, role: SecretSeat? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        AvatarView(s.avatar ?: "p0", size = 36)
        Box(Modifier.size(31.dp).background(if (s.alive) Color(0xff372943) else bg, CircleShape),
            contentAlignment = Alignment.Center) { Text(s.number.toString(), color = if (s.alive) lilac else dim, fontSize = 13.sp) }
        Text(s.name + if (s.number == v.me) " · 你" else "", Modifier.weight(1f), fontSize = 14.sp)
        if (v.sheriff == s.number) Text("警长", color = lilac, fontSize = 12.sp)
        val shownRole = role?.role ?: s.publicRole
        if (shownRole != null) Text(shownRole.title, color = if (shownRole.wolf) rose else green, fontSize = 12.sp)
        Text(when {
            role?.alive == false || !s.alive -> "出局"
            !s.online -> "离线"
            else -> "在场"
        }, color = if (s.alive && s.online && role?.alive != false) green else dim, fontSize = 12.sp)
    }
}

@Composable
private fun Match(v: PlayerView, model: RoomModel, exit: () -> Unit) {
    var roleOpen by remember(v.me, v.turn) { mutableStateOf(false) }
    var history by rememberSaveable { mutableStateOf(false) }
    var profileOpen by rememberSaveable { mutableStateOf(false) }
    var audioOpen by rememberSaveable { mutableStateOf(false) }
    var profileDraft by remember(v.me) { mutableStateOf(v.seats.firstOrNull { it.number == v.me }?.avatar ?: "p0") }
    var selection by remember(v.me, v.turn) { mutableStateOf<Pair<Op,Int>?>(null) }
    val options = v.options.takeIf { model.connection == null }.orEmpty()
        .filter { it.op != Op.EXPLODE || roleOpen }
    val showChecks = v.role == Role.SEER && v.stage !in listOf(Stage.SEER, Stage.REACTION)
    val full = v.secrets.isNotEmpty()
    val night = v.stage in Stage.NIGHT..Stage.REACTION
    val phaseHeading = when (v.winner) {
        Winner.GOOD -> "好人阵营获胜"
        Winner.WOLVES -> "狼人阵营获胜"
        null -> v.stage.title
    }
    key(v.turn) {
        Flow {
            if (night) Eyebrow("请保持安静，留意私人提示", dim)
            val meName = v.seats.firstOrNull { it.number == v.me }?.name.orEmpty()
            Head(if (v.round == 0) "座位 ${v.me}号-${meName}  /  身份发放" else "第 ${v.round} 轮  /  ${v.me}号-${meName}", phaseHeading, exit)
            if (model.validationMode) ValidationControls(v, model)
            CardBox {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AvatarView(v.seats.firstOrNull { it.number == v.me }?.avatar ?: "p0", size = 44)
                    Text("${v.me}号-${meName}", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                    TextButton({ profileDraft = v.seats.firstOrNull { it.number == v.me }?.avatar ?: "p0"; profileOpen = true }) { Text("更换头像") }
                }
            }
            model.connection?.let { Detail(it, rose) }
            model.warning?.let { Detail(it, rose) }
            CardBox {
                Eyebrow(if (model.validationMode) "功能校验  /  本机播放" else if (v.host) "电子主持  /  本机播放" else "电子主持  /  房主播放")
                Text(v.cue?.let(model::caption) ?: phaseHeading, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                if (v.stage != Stage.FINISHED) {
                    Clock(v, model.received, model.connection != null, model.validationMode && model.validationPaused)
                }
                if (model.validationMode && model.validationPaused) v.cue?.let { cue ->
                    TextButton({ model.replayValidationCue(cue) }) { Text("重播本段语音") }
                }
                if (v.host) {
                    TextButton({ audioOpen = !audioOpen }) { Text(if (audioOpen) "收起声音设置" else "声音设置") }
                    if (audioOpen) AudioMixControls(model)
                }
            }
            if (v.role != null && !full) {
                CardBox {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Eyebrow("仅你可见", if (roleOpen) lilac else dim)
                        Spacer(Modifier.weight(1f))
                        TextButton({ roleOpen = !roleOpen }) { Text(if (roleOpen) "收起身份" else if (v.stage == Stage.ROLE) "查看身份" else "查看身份与技能") }
                    }
                    if (roleOpen) {
                        Text(v.role?.title.orEmpty(), fontSize = 24.sp, fontWeight = FontWeight.Bold,
                            color = if (v.role?.wolf == true) rose else ink)
                        Detail(v.role?.hint.orEmpty())
                        if (showChecks) v.info?.let { Detail(it, lilac) }
                        if (v.allies.any { it != v.me }) Detail("狼队同伴：${v.allies.filter { it != v.me }.joinToString("、") { "${it}号" }}", rose)
                    }
                    if (v.stage == Stage.ROLE && options.any { it.op == Op.READY }) {
                        Primary("我已查看身份", roleOpen) { model.send(v,Op.READY); roleOpen = false }
                    }
                }
            }
            if (v.stage == Stage.ROLE && options.isEmpty() && v.startsInMs == 0L) Detail("已确认，等待其他玩家。",green)
            if (v.stage != Stage.ROLE) {
                if (!showChecks) v.info?.let { CardBox { Eyebrow("私人提示"); Detail(it,lilac) } }
                if (v.arrows.isNotEmpty() && (full || v.stage == Stage.WOLF_VOTE)) {
                    CardBox { Eyebrow("狼队示意"); Detail(v.arrows.joinToString("  ·  ") { "${it.from}号 → ${it.to}号" },rose) }
                }
                if (options.any { it.op == Op.ARROW }) ArrowBoard(v, options.first { it.op == Op.ARROW }.targets) {
                    model.send(v,Op.ARROW,it)
                }
                val commands = options.filterNot { it.op == Op.ARROW }
                val closeEyes = commands.firstOrNull { it.op == Op.CLOSE_EYES }
                if (closeEyes != null) CardBox {
                    Eyebrow("闭眼确认", lilac)
                    Detail("请保持闭眼，确认后主持人才能进入下一个身份环节。")
                    Primary(closeEyes.label, true) { model.send(v, closeEyes.op) }
                }
                val actions = commands.filterNot { it.op == Op.CLOSE_EYES }
                if (actions.isNotEmpty()) CardBox {
                    Eyebrow("轮到你操作")
                    actions.forEach { option ->
                        if (option.targets.isEmpty()) {
                            OutlinedButton({
                                if (option.op in listOf(Op.SAVE,Op.DESTROY)) selection = option.op to 0
                                else model.send(v,option.op)
                            }, Modifier.fillMaxWidth()) { Text(option.label) }
                        } else {
                            Text(option.label, color = if (option.op == Op.EXPLODE) rose else ink, fontWeight = FontWeight.SemiBold)
                            TargetButtons(option) { selection = option.op to it }
                        }
                    }
                }
                if (v.selected != null) Detail("狼刀票已锁定：${v.selected}号", rose)
                if (v.stage == Stage.REACTION && v.publicLog.lastOrNull()?.startsWith("放逐投票") == true)
                    Detail(v.publicLog.last(), lilac)
                CardBox {
                    Eyebrow(if (full) "上帝视角  /  完整身份" else "在场座位")
                    v.seats.forEach { s -> SeatLine(s,v,v.secrets.firstOrNull { it.number == s.number }) }
                    if (v.candidates.isNotEmpty()) Detail("本阶段候选：${v.candidates.joinToString("、") { "${it}号" }}")
                }
                if (v.publicLog.isNotEmpty() || full) CardBox {
                    Eyebrow(if (full) "全局行动记录" else "公开记录")
                    (if (full) v.secretLog else v.publicLog).takeLast(3).forEach { Detail(it) }
                    OutlinedButton({ history = true }, Modifier.fillMaxWidth()) { Text("查看完整记录") }
                }
            }
        }
    }
    val pending = selection
    if (profileOpen) AlertDialog(
        onDismissRequest = { profileOpen = false },
        title = { Text("更换头像") },
        text = { ProfilePicker(profileDraft) { profileDraft = it } },
        confirmButton = { TextButton({ model.changeAvatar(profileDraft); profileOpen = false }) { Text("完成") } }
    )
    if (pending != null) {
        val option = options.firstOrNull { it.op == pending.first }
        if (option != null) {
            AlertDialog(
                onDismissRequest = { selection = null },
                title = { Text(option.label) },
                text = { Text(if (option.targets.isEmpty()) "确认执行此操作？" else "确认选择${targetName(option.op,pending.second)}？") },
                confirmButton = { TextButton({ model.send(v,pending.first,pending.second); selection = null }) { Text("确认") } },
                dismissButton = { TextButton({ selection = null }) { Text("取消") } }
            )
        }
    }
    if (history) AlertDialog(
        onDismissRequest = { history = false },
        title = { Text(if (full) "对局记录" else "公开记录") },
        text = {
            LazyColumn(Modifier.heightIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                if (v.publicLog.isNotEmpty()) {
                    item { Eyebrow("公开播报") }
                    items(v.publicLog) { Detail(it) }
                }
                if (full) {
                    item { Eyebrow("全部行动") }
                    items(v.secretLog) { Detail(it) }
                }
            }
        }, confirmButton = { TextButton({ history = false }) { Text("关闭") } }
    )
}

@Composable
private fun ValidationControls(v: PlayerView, model: RoomModel) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    val paused = model.validationPaused
    CardBox {
        Eyebrow(if (v.stage == Stage.FINISHED) "功能校验 · 已结束"
            else if (paused) "功能校验 · 计时已暂停" else "功能校验 · 自动演练")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton({ choosing = true }, Modifier.weight(1f)) { Text("切换座位") }
            if (v.stage != Stage.FINISHED) {
                OutlinedButton(model::toggleValidationPlayback, Modifier.weight(1f)) {
                    Text(if (paused) "连续演练" else "暂停演练")
                }
            }
        }
        if (v.stage != Stage.FINISHED) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(model::completeValidationPhase, Modifier.weight(1f)) { Text("补齐本阶段") }
            OutlinedButton(model::advanceValidationTime, Modifier.weight(1f)) { Text("计时 +10 秒") }
        }
    }
    if (choosing) AlertDialog(
        onDismissRequest = { choosing = false },
        title = { Text("切换体验座位") },
        text = {
            LazyColumn(Modifier.heightIn(max = 390.dp)) {
                items(model.validationRoster) { seat ->
                    FilterChip(
                        selected = v.me == seat.number,
                        onClick = { model.selectValidationSeat(seat.number); choosing = false },
                        label = {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                AvatarView(v.seats.first { it.number == seat.number }.avatar ?: "p0", size = 30)
                                Text("${seat.number}号-${v.seats.first { it.number == seat.number }.name} · ${seat.role.title}${if (seat.alive) "" else " · 已出局"}")
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = { TextButton({ choosing = false }) { Text("关闭") } }
    )
}

@Composable
private fun Clock(v: PlayerView, received: Long, disconnected: Boolean, frozen: Boolean) {
    var elapsed by remember(received) { mutableLongStateOf(0L) }
    LaunchedEffect(received, frozen) {
        if (frozen) {
            elapsed = 0L
            return@LaunchedEffect
        }
        while (true) {
            elapsed = SystemClock.elapsedRealtime() - received
            delay(200)
        }
    }
    val running = (v.remainingMs - elapsed).coerceAtLeast(0)
    val seconds = (running + 999)/1000
    if (v.startsInMs > elapsed) Detail("请聆听主持提示")
    else if (running > 0 && !disconnected) Text("%02d:%02d".format(seconds/60,seconds%60), color = lilac, fontSize = 31.sp)
}

private fun targetName(op: Op, n: Int) = when {
    op == Op.ORDER -> if (n == 1) "按座位升序发言" else "按座位降序发言"
    n == 0 -> "弃权"
    else -> "${n}号"
}

@Composable
private fun TargetButtons(option: Option, select: (Int) -> Unit) {
    option.targets.chunked(if (option.op == Op.ORDER) 1 else 4).forEach { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            row.forEach { n ->
                OutlinedButton({ select(n) }, Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 3.dp)) {
                    Text(if (option.op == Op.ORDER || n == 0) targetName(option.op,n) else n.toString(), textAlign = TextAlign.Center)
                }
            }
            repeat((if (option.op == Op.ORDER) 1 else 4) - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

private fun position(i: Int, count: Int): Offset {
    val a = PI * 2 * i / count - PI / 2
    return Offset(.5f + .36f*cos(a).toFloat(), .5f + .36f*sin(a).toFloat())
}

@Composable
private fun ArrowBoard(v: PlayerView, targets: List<Int>, send: (Int) -> Unit) = CardBox {
    Eyebrow("狼队密谈  /  仅狼队可见", rose)
    Detail("从座位盘拖向目标，松开后同伴就能看到你的箭头。这里仅作示意，正式决定在下一段投票。")
    val seated = v.seats
    val positions = remember(seated.map { it.number }) { seated.mapIndexed { i,s -> s.number to position(i,seated.size) }.toMap() }
    var drag by remember { mutableStateOf<Offset?>(null) }
    val sendCurrent by rememberUpdatedState(send)
    BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(1f).pointerInput(targets, positions) {
            fun nearest(p: Offset): Int? {
                if (p.x !in 0f..size.width.toFloat() || p.y !in 0f..size.height.toFloat()) return null
                return targets.filter { it != 0 }.minByOrNull { (positions.getValue(it) -
                    Offset(p.x/size.width,p.y/size.height)).getDistanceSquared() }
                    ?.takeIf { (positions.getValue(it) - Offset(p.x/size.width,p.y/size.height)).getDistance() <= .16f }
            }
            detectDragGestures(
                onDragStart = { drag = it },
                onDragEnd = { drag?.let { nearest(it)?.let(sendCurrent) }; drag = null },
                onDragCancel = { drag = null }
            ) { event, _ -> event.consume(); drag = event.position }
        }) {
        Canvas(Modifier.matchParentSize()) {
            drawCircle(lilac.copy(alpha=.16f),size.minDimension*.36f,style=Stroke(1.dp.toPx()))
            fun point(n: Int) = positions[n]?.let { Offset(it.x*size.width,it.y*size.height) }
            fun arrow(a: Offset, b: Offset, color: Color) {
                val d = b-a
                val length = d.getDistance()
                if (length < 1f) return
                val u = d/length
                val p = Offset(-u.y,u.x)
                drawLine(color,a,b,2.dp.toPx())
                drawLine(color,b,b-u*13.dp.toPx()+p*5.dp.toPx(),2.dp.toPx())
                drawLine(color,b,b-u*13.dp.toPx()-p*5.dp.toPx(),2.dp.toPx())
            }
            v.arrows.forEach { a ->
                val from = point(a.from)
                val to = point(a.to)
                if (from != null && to != null) {
                    val path = to - from
                    val tip = to - path / path.getDistance() * 15.dp.toPx()
                    arrow(from,tip,if (a.from == v.me) lilac else rose)
                }
            }
            drag?.let { p -> point(v.me)?.let { arrow(it,p,lilac) } }
        }
        for (s in seated) {
            val p = positions.getValue(s.number)
            val selectable = s.number in targets
            Box(Modifier.offset(maxWidth*p.x-15.dp,maxHeight*p.y-15.dp).size(30.dp)
                .clip(CircleShape)
                .background(if (s.number in v.allies) Color(0xff69394f) else Color(0xff393048))
                .clickable(enabled = selectable) { send(s.number) }, contentAlignment = Alignment.Center) {
                Text(s.number.toString(), color = if (selectable || s.number in v.allies) ink else dim, fontSize = 12.sp)
            }
        }
    }
    if (v.arrows.isNotEmpty()) Detail(v.arrows.joinToString("  ·  ") { "${it.from}号 → ${it.to}号" }, rose)
    TextButton({ send(0) }) { Text("撤回我的箭头") }
}
