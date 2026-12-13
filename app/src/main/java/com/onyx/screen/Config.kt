package com.onyx.screen

import android.content.Context
import android.media.MediaCodecList
import android.media.MediaRecorder

/** Todas as opções do app. Os índices apontam para as listas mostradas na tela de Ajustes. */
data class Config(
    val mode: Int = 1,          // 0 só tela, 1 tela + mic, 2 só áudio
    val resolution: Int = 1,    // 0 480p, 1 720p, 2 1080p, 3 nativa
    val fps: Int = 1,           // 0 24, 1 30, 2 60
    val quality: Int = 1,       // 0 econômica, 1 equilibrada, 2 alta, 3 máxima
    val hevc: Boolean = false,  // H.265
    val micSource: Int = 0,     // 0 padrão, 1 voz, 2 câmera
    val audioQuality: Int = 1,  // 0 64k, 1 128k, 2 192k
    val sampleRate: Int = 0,    // 0 44,1 kHz, 1 48 kHz
    val countdown: Int = 0,     // 0 off, 1 3s, 2 5s, 3 10s
    val vibrate: Boolean = true,
    val autoSpeaker: Boolean = true,
    val prefix: String = "Onyx"
) {
    val fpsValue: Int get() = intArrayOf(24, 30, 60)[fps.coerceIn(0, 2)]
    val countdownSeconds: Int get() = intArrayOf(0, 3, 5, 10)[countdown.coerceIn(0, 3)]
    val audioBitrate: Int get() = intArrayOf(64_000, 128_000, 192_000)[audioQuality.coerceIn(0, 2)]
    val sampleRateHz: Int get() = if (sampleRate == 1) 48_000 else 44_100

    fun audioSource(): Int = when (micSource) {
        1 -> MediaRecorder.AudioSource.VOICE_RECOGNITION
        2 -> MediaRecorder.AudioSource.CAMCORDER
        else -> MediaRecorder.AudioSource.MIC
    }

    /** Tamanho final do vídeo (sempre par), respeitando a resolução escolhida. */
    fun videoSize(screenW: Int, screenH: Int): Pair<Int, Int> {
        val curto = minOf(screenW, screenH)
        val alvo = when (resolution) {
            0 -> 480
            1 -> 720
            2 -> 1080
            else -> curto
        }
        val escala = minOf(1f, alvo.toFloat() / curto)
        val w = maxOf(2, ((screenW * escala).toInt() / 2) * 2)
        val h = maxOf(2, ((screenH * escala).toInt() / 2) * 2)
        return w to h
    }

    fun videoBitrate(w: Int, h: Int, usaHevc: Boolean): Int {
        val base = doubleArrayOf(4.0, 8.0, 12.0, 20.0)[quality.coerceIn(0, 3)]
        val pixels = (w.toDouble() * h) / (1920.0 * 1080.0)
        val fator = when (fpsValue) {
            60 -> 1.6
            24 -> 0.85
            else -> 1.0
        }
        var mbps = base * pixels * fator
        if (usaHevc) mbps *= 0.65
        mbps = mbps.coerceIn(1.0, 40.0)
        return (mbps * 1_000_000).toInt()
    }
}

fun hevcSuportado(): Boolean = try {
    MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
        info.isEncoder && info.supportedTypes.any { it.equals("video/hevc", ignoreCase = true) }
    }
} catch (e: Exception) {
    false
}

object Settings {
    private fun sp(c: Context) = c.getSharedPreferences("onyx_prefs", Context.MODE_PRIVATE)

    fun load(c: Context): Config {
        val p = sp(c)
        val d = Config()
        return Config(
            mode = p.getInt("mode", d.mode),
            resolution = p.getInt("resolution", d.resolution),
            fps = p.getInt("fps", d.fps),
            quality = p.getInt("quality", d.quality),
            hevc = p.getBoolean("hevc", d.hevc),
            micSource = p.getInt("micSource", d.micSource),
            audioQuality = p.getInt("audioQuality", d.audioQuality),
            sampleRate = p.getInt("sampleRate", d.sampleRate),
            countdown = p.getInt("countdown", d.countdown),
            vibrate = p.getBoolean("vibrate", d.vibrate),
            autoSpeaker = p.getBoolean("autoSpeaker", d.autoSpeaker),
            prefix = p.getString("prefix", d.prefix) ?: d.prefix
        )
    }

    fun save(c: Context, cfg: Config) {
        sp(c).edit()
            .putInt("mode", cfg.mode)
            .putInt("resolution", cfg.resolution)
            .putInt("fps", cfg.fps)
            .putInt("quality", cfg.quality)
            .putBoolean("hevc", cfg.hevc)
            .putInt("micSource", cfg.micSource)
            .putInt("audioQuality", cfg.audioQuality)
            .putInt("sampleRate", cfg.sampleRate)
            .putInt("countdown", cfg.countdown)
            .putBoolean("vibrate", cfg.vibrate)
            .putBoolean("autoSpeaker", cfg.autoSpeaker)
            .putString("prefix", cfg.prefix)
            .apply()
    }
}
