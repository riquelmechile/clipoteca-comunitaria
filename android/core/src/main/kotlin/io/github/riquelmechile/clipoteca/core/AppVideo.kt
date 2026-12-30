package io.github.riquelmechile.clipoteca.core

import kotlin.math.ceil
import kotlin.math.roundToInt

enum class VideoFormat(val aspect: String, val width: Int, val height: Int, val bitrate: Int) {
    VERTICAL("9:16", 1080, 1920, 6_000_000),
    HORIZONTAL("16:9", 1920, 1080, 6_000_000),
    SQUARE("1:1", 1080, 1080, 4_000_000);

    val photoWidth: Int get() = ceil(width * 1.42).roundToInt()
    val photoHeight: Int get() = ceil(height * 1.42).roundToInt()

    companion object {
        fun of(aspect: String): VideoFormat = entries.first { it.aspect == aspect }
    }
}

object AppVideo {
    const val MAX_SCENES = 80
    const val MAX_SECONDS = 300.0
    const val AUDIO_BITRATE = 96_000

    fun position(scenes: List<Scene>): List<Scene> = scenes.mapIndexed { i, scene ->
        scene.copy(type = when (i) {
            0 -> "intro"
            scenes.lastIndex -> "outro"
            else -> "fact"
        })
    }

    fun estimate(script: Script): List<Double> = position(script.scenes).map { scene ->
        val words = scene.say.trim().split(Regex("\\s+")).count { it.isNotBlank() }
        val seconds = (words / (2.5 * script.voice.speed)).coerceAtLeast(0.3)
        Timeline.length(seconds, scene.type, 60.0 / script.music.bpm)
    }

    fun requiredBytes(seconds: Double, format: VideoFormat, modelMissing: Boolean): Long {
        // Prepared video at an estimated 20 Mbps, two final copies, audio, current source and cache.
        val perSecond = 20_000_000L / 8 + 2L * (format.bitrate + AUDIO_BITRATE) / 8 + 600_000
        val reserve = (if (modelMissing) 960L else 320L) * 1024 * 1024
        return (seconds * perSecond).toLong() + reserve
    }
}
