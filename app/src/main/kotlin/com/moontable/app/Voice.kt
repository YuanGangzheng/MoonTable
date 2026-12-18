package com.moontable.app

import android.content.res.AssetManager
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

internal class Voice(private val assets: AssetManager, private val error: (String) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private var media: MediaPlayer? = null
    private var music: MediaPlayer? = null
    private var queue = ArrayDeque<String>()
    private var voiceVolume = 1f
    private var musicVolume = .28f
    private val ms: Map<String, Long> = runCatching {
        assets.open("voice/durations.json").bufferedReader().use {
            Gson().fromJson<Map<String, Long>>(it, object : TypeToken<Map<String, Long>>() {}.type)
        }
    }.getOrDefault(emptyMap())
    private val words = assets.open("voice/captions.json").bufferedReader().use {
        Gson().fromJson<Map<String, String>>(it, object : TypeToken<Map<String, String>>() {}.type)
    }
    fun caption(clips: List<String>) = clips.joinToString(" ") { words.getValue(it) }

    private val gap = 180L

    fun duration(clips: List<String>) = clips.sumOf { (ms[it] ?: 1800L) + gap } + 260L

    fun setVoiceVolume(value: Float) {
        voiceVolume = value.coerceIn(0f, 1f)
        media?.setVolume(voiceVolume, voiceVolume)
    }

    fun setMusicVolume(value: Float) {
        musicVolume = value.coerceIn(0f, 1f)
        music?.setVolume(musicVolume, musicVolume)
    }

    fun setNightMusic(active: Boolean) {
        if (active) {
            if (music != null) return
            val player = MediaPlayer()
            music = player
            runCatching {
                player.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                assets.openFd("music/night.ogg").use {
                    player.setDataSource(it.fileDescriptor, it.startOffset, it.length)
                }
                player.isLooping = true
                player.setVolume(musicVolume, musicVolume)
                player.setOnPreparedListener { if (music === player) it.start() }
                player.setOnErrorListener { _, _, _ -> if (music === player) stopMusic(); true }
                player.prepareAsync()
            }.onFailure { stopMusic() }
        } else stopMusic()
    }

    private fun stopMusic() {
        music?.release()
        music = null
    }

    fun play(clips: List<String>) {
        main.removeCallbacksAndMessages(null)
        media?.release()
        media = null
        queue = ArrayDeque(clips)
        next()
    }

    private fun next() {
        val clip = queue.removeFirstOrNull() ?: return
        val player = MediaPlayer()
        media = player
        val setup = runCatching {
            player.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            assets.openFd("voice/$clip.ogg").use {
                player.setDataSource(it.fileDescriptor, it.startOffset, it.length)
            }
            player.setOnPreparedListener { it.start() }
            player.setOnCompletionListener {
                it.release()
                media = null
                main.postDelayed(::next, gap)
            }
            player.setOnErrorListener { _, _, _ -> fail(); true }
            player.setVolume(voiceVolume, voiceVolume)
            player.prepareAsync()
        }
        if (setup.isFailure) fail()
    }

    private fun fail() {
        play(emptyList())
        error("语音播放失败，请按屏幕上的主持字幕继续。")
    }
}
