package com.moontable.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
import androidx.compose.ui.unit.sp
import java.io.ByteArrayOutputStream

internal val presetAvatars = listOf("🐺", "🌙", "🦊", "🐈", "🦉", "🕯️", "🃏", "🌹")
internal val presetAvatarIds = presetAvatars.indices.map { "p$it" }

internal fun avatarEmoji(value: String): String =
    value.removePrefix("p").toIntOrNull()?.let { presetAvatars.getOrNull(it) } ?: "🌙"

internal fun readAvatar(context: Context, uri: Uri): String? = runCatching {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    var sample = 1
    while (maxOf(options.outWidth, options.outHeight) / (sample * 2) >= 96) sample *= 2
    options.inJustDecodeBounds = false
    options.inSampleSize = sample
    val source = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        ?: return@runCatching null
    val scale = minOf(1f, 96f / maxOf(source.width, source.height).toFloat())
    val bitmap = if (scale < 1f) Bitmap.createScaledBitmap(source,
        (source.width * scale).toInt().coerceAtLeast(1),
        (source.height * scale).toInt().coerceAtLeast(1), true) else source
    ByteArrayOutputStream().use { out ->
        bitmap.compress(Bitmap.CompressFormat.JPEG, 62, out)
        "img:" + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }
}.getOrNull()

@Composable
internal fun AvatarView(value: String, modifier: Modifier = Modifier, size: Int = 38) {
    val custom = remember(value) {
        if (!value.startsWith("img:")) null else runCatching {
            Base64.decode(value.removePrefix("img:"), Base64.DEFAULT)
        }.getOrNull()?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }
    }
    Box(modifier.size(size.dp).clip(CircleShape).background(Color(0xff382b4b)), contentAlignment = Alignment.Center) {
        if (custom != null) Image(custom, "头像", Modifier.fillMaxSize())
        else Text(avatarEmoji(value), fontSize = (size * .52f).sp)
    }
}
