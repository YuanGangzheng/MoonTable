package com.moontable.app

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.moontable.game.*

internal val bg = Color(0xff100f19)
internal val panel = Color(0xff1e1b2c)
internal val ink = Color(0xfff4eef8)
internal val dim = Color(0xffb5aabe)
internal val lilac = Color(0xffe0bbf9)
internal val rose = Color(0xfff5a8ba)
internal val green = Color(0xffa8e4c4)
private val shape = RoundedCornerShape(24.dp)
private val colors = darkColorScheme(primary = lilac, onPrimary = Color(0xff271439), secondary = green,
    surface = panel, onSurface = ink, onSurfaceVariant = dim, background = bg, onBackground = ink, error = rose)

@Composable
internal fun MoonApp(model: RoomModel) {
    var leave by remember { mutableStateOf(false) }
    BackHandler(model.page != Page.HOME) {
        if (model.page == Page.ROOM && model.view?.stage !in listOf(null, Stage.FINISHED)) leave = true else model.leave()
    }
    MaterialTheme(colorScheme = colors) {
        Surface(color = bg, modifier = Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().background(
                Brush.verticalGradient(listOf(Color(0xff211931),bg,bg))
            ).safeDrawingPadding().imePadding()) {
                when (model.page) {
                    Page.HOME -> Home(model)
                    Page.CREATE -> Create(model)
                    Page.VALIDATE -> Create(model, validation = true)
                    Page.JOIN -> Join(model)
                    Page.ROOM -> Room(model) {
                        if (model.view?.stage in listOf(null, Stage.FINISHED)) model.leave() else leave = true
                    }
                }
                if (leave) AlertDialog(
                    onDismissRequest = { leave = false },
                    title = { Text("离开房间？") },
                    text = { Text(when {
                        model.validationMode -> "离开会结束当前校验桌。"
                        model.hosting -> "房主离开会结束整桌对局。"
                        else -> "对局会继续，当前座位将离线。"
                    }) },
                    confirmButton = { TextButton({ leave = false; model.leave() }) { Text("离开", color = rose) } },
                    dismissButton = { TextButton({ leave = false }) { Text("继续游戏") } }
                )
            }
        }
    }
}

@Composable
internal fun Flow(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp), content = content)
}

@Composable
internal fun CardBox(content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = shape, color = panel, modifier = Modifier.fillMaxWidth(),
        border = BorderStroke(1.dp, Color.White.copy(alpha = .055f))) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
internal fun Eyebrow(text: String, tint: Color = lilac) {
    Text(text, color = tint, fontWeight = FontWeight.Bold, letterSpacing = 2.sp, fontSize = 11.sp)
}

@Composable
internal fun Detail(text: String, tint: Color = dim) {
    Text(text, color = tint, fontSize = 14.sp, lineHeight = 21.sp)
}

@Composable
internal fun Head(label: String, title: String, onExit: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Eyebrow(label)
        TextButton(onExit) { Text("返回") }
    }
    Text(title, fontSize = 33.sp, fontWeight = FontWeight.Bold, lineHeight = 41.sp)
}

@Composable
internal fun Primary(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 49.dp), shape = CircleShape) {
        Text(label, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
    }
}

@Composable
internal fun AudioMixControls(model: RoomModel) {
    Text("主持人语音  ${(model.voiceVolume * 100).toInt()}%")
    Slider(model.voiceVolume, model::changeVoiceVolume, onValueChangeFinished = model::saveAudioSettings)
    Text("夜间背景音乐  ${(model.musicVolume * 100).toInt()}%")
    Slider(model.musicVolume, model::changeMusicVolume, onValueChangeFinished = model::saveAudioSettings)
}

@Composable
internal fun ProfilePicker(avatar: String, onAvatar: (String) -> Unit) {
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { readAvatar(context, it) }?.let(onAvatar)
    }
    CardBox {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            AvatarView(avatar, size = 54)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Eyebrow("选择头像")
                Detail("头像会显示在房间和对局中。")
            }
            TextButton({ picker.launch("image/*") }) { Text("从相册选择") }
        }
        presetAvatarIds.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                row.forEach { id ->
                    FilterChip(
                        selected = avatar == id,
                        onClick = { onAvatar(id) },
                        label = { Text(avatarEmoji(id), fontSize = 20.sp) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun Home(model: RoomModel) = Flow {
    Eyebrow("月下狼局  /  MOONTABLE")
    Spacer(Modifier.height(14.dp))
    MoonGraphic(Modifier.align(Alignment.CenterHorizontally))
    Text("天黑之后", modifier = Modifier.align(Alignment.CenterHorizontally), fontSize = 36.sp, fontWeight = FontWeight.Bold)
    Text("每个人都有秘密", modifier = Modifier.align(Alignment.CenterHorizontally), color = dim, fontSize = 17.sp)
    Spacer(Modifier.height(22.dp))
    Primary("创建房间") { model.open(Page.CREATE) }
    OutlinedButton({ model.open(Page.JOIN) }, Modifier.fillMaxWidth().heightIn(min = 49.dp)) { Text("加入房间") }
    OutlinedButton({ model.open(Page.VALIDATE) }, Modifier.fillMaxWidth().heightIn(min = 49.dp)) {
        Text("功能校验模式")
    }
    Detail("单机检查角色界面、夜间流程、投票和主持提示；其他座位由模拟玩家操作。")
    model.lastRoom?.takeIf { model.savedName.isNotBlank() }?.let { link ->
        TextButton({ model.join(model.savedName, model.savedAvatar, link) }, Modifier.align(Alignment.CenterHorizontally)) { Text("重连上一局") }
    }
    TextButton({ model.preview() }, Modifier.align(Alignment.CenterHorizontally)) { Text("试听主持人") }
    CardBox {
        Eyebrow("声音设置")
        AudioMixControls(model)
        Detail("夜晚阶段会循环播放背景音乐；两种音量可以分别调整。")
    }
    model.warning?.let { Detail(it, rose) }
    HorizontalDivider(color = Color.White.copy(alpha = .12f))
    Detail("6–12 人 · 多种经典角色板子\n连接同一 Wi-Fi 或手机热点，无需互联网。")
}

@Composable
private fun MoonGraphic(modifier: Modifier) {
    Canvas(modifier.size(195.dp)) {
        val r = size.minDimension / 2
        drawCircle(Brush.radialGradient(listOf(Color(0xff7743a2).copy(alpha = .42f), Color.Transparent), center, r), r)
        listOf(.85f, .73f, .57f).forEach { drawCircle(lilac.copy(alpha = .13f), r * it, style = Stroke(1.dp.toPx())) }
        val disc = androidx.compose.ui.graphics.Path().apply { addOval(androidx.compose.ui.geometry.Rect(center,r * .43f)) }
        val shade = androidx.compose.ui.graphics.Path().apply {
            addOval(androidx.compose.ui.geometry.Rect(center + Offset(r*.19f,-r*.12f),r*.37f))
        }
        val crescent = androidx.compose.ui.graphics.Path.combine(androidx.compose.ui.graphics.PathOperation.Difference,disc,shade)
        drawPath(crescent,Brush.linearGradient(listOf(Color(0xffffe6e0),Color(0xffc28deb))))
        listOf(.17f to .31f,.78f to .21f,.82f to .64f,.32f to .83f,.68f to .82f).forEachIndexed { i, (x,y) ->
            drawCircle(lilac.copy(alpha = .6f), (if (i == 1) 2.4f else 1.5f).dp.toPx(), Offset(size.width*x,size.height*y))
        }
    }
}

private val timeNames = listOf("身份及狼人确认","狼人商议","单人技能","警长报名","竞选发言","白天发言",
    "投票","平票补充发言","平票复投","发言顺序选择","警徽处理")

@Composable
private fun Create(model: RoomModel, validation: Boolean = false) {
    var name by rememberSaveable { mutableStateOf(if (validation) "" else model.savedName) }
    var avatar by rememberSaveable { mutableStateOf(model.savedAvatar) }
    var mode by rememberSaveable { mutableStateOf(WinMode.EDGE) }
    var sheriff by rememberSaveable { mutableStateOf(true) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var counts by rememberSaveable { mutableStateOf(ArrayList(Role.entries.map { r -> RoomConfig.standardRoles.count { it == r } })) }
    var values by rememberSaveable {
        mutableStateOf(ArrayList((if (validation) Times.quick else Times.standard).values().map(Int::toString)))
    }
    val numbers = values.map { it.toIntOrNull() ?: 0 }
    val config = RoomConfig(Role.entries.flatMap { List(counts[it.ordinal]) { _ -> it } }, mode, sheriff, Times.from(numbers))
    val error = config.error()
    BackHandler(editing) { editing = false }
    key(editing) { Flow {
        Head(
            if (validation) "纯本机  /  功能校验" else "房主设置",
            if (editing) "时间规则" else if (validation) "功能校验模式" else "创建房间"
        ) {
            if (editing) editing = false else model.leave()
        }
        if (editing) {
            Detail("时长以秒为单位，范围 5–600。狼人未全部确认时，每 10 秒催促一次。")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("快速" to Times.quick, "标准" to Times.standard, "休闲" to Times.relaxed).forEach { (label,preset) ->
                    FilterChip(numbers == preset.values(), { values = ArrayList(preset.values().map(Int::toString)) }, { Text(label) })
                }
            }
            CardBox {
                timeNames.forEachIndexed { i, label ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(label, Modifier.weight(1f))
                        OutlinedTextField(values[i], { input ->
                            if (input.length <= 3 && input.all(Char::isDigit)) values = ArrayList(values).apply { this[i] = input }
                        }, modifier = Modifier.width(88.dp), singleLine = true,
                            isError = numbers[i] !in 5..600, suffix = { Text("秒") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    }
                }
            }
            Primary("完成", numbers.all { it in 5..600 }) { editing = false }
        } else {
            OutlinedTextField(name, { name = it.take(16) }, Modifier.fillMaxWidth(), label = { Text("昵称（必填）") }, singleLine = true,
                isError = name.isNotBlank() && name.trim().isEmpty())
            Detail("尽量用自己的名字，方便大家互认。")
            if (validation) Detail("其他座位会自动坐满。可切换每个角色，手动检查操作、主持播报和结算。")
            ProfilePicker(avatar, { avatar = it })
            CardBox {
                Eyebrow("对局规则")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    WinMode.entries.forEach { m -> FilterChip(mode == m, { mode = m }, { Text(m.title) }) }
                }
                Detail(if (mode == WinMode.EDGE) "狼人淘汰全部神职或全部村民即获胜。" else "狼人淘汰全部好人即获胜。")
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("首日警长竞选", Modifier.weight(1f))
                    Switch(sheriff, { sheriff = it })
                }
            }
            CardBox {
                Eyebrow("角色配置  /  ${counts.sum()} 人")
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("预设板子", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                    Text("${counts.sum()} 人 · 可继续微调")
                }
                RoomConfig.boards.chunked(2).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { board ->
                            FilterChip(counts.sum() == board.roles.size && Role.entries.all { r -> counts[r.ordinal] == board.roles.count { it == r } },
                                {
                                    counts = ArrayList(Role.entries.map { r -> board.roles.count { it == r } })
                                    mode = board.winMode
                                    sheriff = board.sheriff
                                }, { Text(board.name) })
                        }
                    }
                }
                Detail("任选一套后可调整角色数量。包含狼美人、白痴和熊等经典玩法。")
                Role.entries.forEach { role ->
                    val i = role.ordinal
                    val max = if (role == Role.VILLAGER || role == Role.WOLF) 10 else 1
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(role.title, Modifier.weight(1f), color = if (role.wolf) rose else ink)
                        OutlinedButton({ counts = ArrayList(counts).apply { this[i]-- } }, enabled = counts[i] > 0,
                            contentPadding = PaddingValues(0.dp), modifier = Modifier.size(46.dp,40.dp)) { Text("−") }
                        Text(counts[i].toString(), Modifier.width(39.dp), textAlign = TextAlign.Center)
                        OutlinedButton({ counts = ArrayList(counts).apply { this[i]++ } }, enabled = counts[i] < max && counts.sum() < 12,
                            contentPadding = PaddingValues(0.dp), modifier = Modifier.size(46.dp,40.dp)) { Text("+") }
                    }
                }
            }
            OutlinedButton({ editing = true }, Modifier.fillMaxWidth()) { Text("时间规则 · ${when(numbers) {
                Times.standard.values() -> "标准"; Times.quick.values() -> "快速"
                Times.relaxed.values() -> "休闲"; else -> "自定义" }}") }
            error?.let { Detail(it, rose) }
            model.warning?.let { Detail(it, rose) }
            val profileOk = name.trim().isNotEmpty()
            if (!profileOk) Detail("请输入昵称后继续。", rose)
            Primary(if (validation) "开启校验桌" else "开启局域网房间", error == null && profileOk) {
                if (validation) model.startValidation(name, avatar, config) else model.create(name, avatar, config)
            }
        }
    } }
}

@Composable
private fun Join(model: RoomModel) {
    var name by rememberSaveable { mutableStateOf(model.savedName) }
    var avatar by rememberSaveable { mutableStateOf(model.savedAvatar) }
    var code by rememberSaveable { mutableStateOf("") }
    var problem by rememberSaveable { mutableStateOf<String?>(null) }
    val scan = rememberLauncherForActivityResult(ScanContract()) { result ->
        result.contents?.let { text ->
            val invite = Invite.scan(text)
            if (invite == null) problem = "这不是月下狼局的房间二维码。"
            else if (name.trim().isBlank()) problem = "请先输入昵称。" else model.join(name, avatar, invite)
        }
    }
    Flow {
        Head("局域网连接", "加入房间", model::leave)
        Detail("请先连接与房主相同的 Wi-Fi 或热点。")
        OutlinedTextField(name, { name = it.take(16) }, Modifier.fillMaxWidth(), label = { Text("昵称（必填）") }, singleLine = true,
            isError = name.isNotBlank() && name.trim().isEmpty())
        Detail("尽量用自己的名字，方便大家互认。")
        ProfilePicker(avatar, { avatar = it })
        Primary("扫描房间二维码") {
            scan.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                .setPrompt("扫描房主的入房码").setBeepEnabled(false).setOrientationLocked(false))
        }
        CardBox {
            Eyebrow("手动加入")
            OutlinedTextField(code, { code = it.take(88) }, Modifier.fillMaxWidth(), label = { Text("房间码或完整邀请") }, maxLines = 3)
            Detail("可忽略分隔符和大小写。")
            OutlinedButton({
                val invite = Invite.scan(code) ?: Invite.manual(code)
                when {
                    name.trim().isBlank() -> problem = "请先输入昵称。"
                    invite == null -> problem = "请填写完整房间码。"
                    else -> model.join(name, avatar, invite)
                }
            }, Modifier.fillMaxWidth()) { Text("连接房间") }
            problem?.let { Detail(it, rose) }
        }
    }
}
