package io.github.riquelmechile.clipoteca.core

import kotlinx.serialization.Serializable
import kotlin.math.abs

@Serializable
data class QualityGate(val name: String, val passed: Boolean, val detail: String)

data class VideoProbe(
    val videoTracks: Int = 0, val audioTracks: Int = 0, val duration: Double = 0.0,
    val width: Int = 0, val height: Int = 0,
)

object FinalQuality {
    fun evaluate(
        probe: VideoProbe, cuts: List<Cut>, scenes: List<SceneResult>,
        lufs: Double?, peak: Double?, silenceEngine: Boolean,
        captionDetail: String = "Orden y límites temporales",
        visualEnabled: Boolean = false,
    ): List<QualityGate> {
        val byId = scenes.associateBy { it.id }
        val expected = cuts.sumOf { it.length }
        val tracks = probe.videoTracks == 1 && probe.audioTracks == 1
        val durationOk = probe.duration > 0 && abs(probe.duration - expected) <= .35
        val resolution = minOf(probe.width, probe.height) >= 720
        val audible = lufs != null && lufs.isFinite() && peak != null && peak.isFinite()
        val loudness = audible && abs(requireNotNull(lufs) + 14) <= 1 && requireNotNull(peak) <= -.9
        val silentAllowed = silenceEngine && lufs == null && peak == null
        val complete = cuts.isNotEmpty() && cuts.all { cut ->
            val scene = byId[cut.scene.id]
            scene != null && scene.inspections.isNotEmpty() &&
                (!scene.replaceable || scene.clips.isNotEmpty())
        }
        val conflicts = mutableSetOf<String>()
        val previous = mutableListOf<Pair<String, ClipInspection>>()
        for (scene in scenes) {
            for (item in scene.inspections) {
                if (item.repeated || previous.any { (id, other) ->
                        id != scene.id && ((item.key.isNotBlank() && item.key == other.key) ||
                            ClipQuality.repeats(item.hash, listOf(other)))
                    }) conflicts += scene.id
                previous += scene.id to item
            }
        }
        val unknown = scenes.count { s -> s.inspections.isEmpty() || s.inspections.any { it.hash == null } }
        val bad = scenes.count { s -> s.replaceable && s.inspections.any { it.black || it.frozen } }
        val subtitles = cuts.all { cut ->
            var last = 0.0
            cut.words.all { word ->
                val ok = word.start.isFinite() && word.end.isFinite() && word.start >= last - 1e-6 &&
                    word.end >= word.start && word.end <= cut.length + 1e-6
                last = word.end
                ok
            }
        }
        return listOf(
            QualityGate("Pistas", tracks, "${probe.videoTracks} video, ${probe.audioTracks} audio"),
            QualityGate("Duración", durationOk, "${probe.duration} s / $expected s"),
            QualityGate("Resolución", resolution, "${probe.width} × ${probe.height}"),
            QualityGate("Sonoridad y pico", loudness || silentAllowed, "${lufs ?: "N/D"} LUFS, ${peak ?: "N/D"} dBTP"),
            QualityGate("Audio no silencioso", audible || silenceEngine, if (audible) "Audio medido" else "Sin nivel"),
            QualityGate("Todas las escenas tienen clip", complete, "${scenes.size} / ${cuts.size} escenas"),
            QualityGate("Clips únicos", complete && conflicts.isEmpty(),
                "${conflicts.size} escenas repetidas; $unknown con algún clip sin revisar"),
            QualityGate("Clips automáticos sin negro ni congelado", bad == 0, "$bad escenas marcadas"),
            QualityGate("Subtítulos", subtitles, captionDetail),
        ) + if (visualEnabled) {
            val evidence = scenes.filter { it.replaceable }.flatMap { it.clips }.mapNotNull { it.visual }
            val badVisual = evidence.count { !it.related }
            val unreviewed = scenes.filter { it.replaceable }.sumOf { scene ->
                scene.clips.count { it.visual == null }
            }
            listOf(QualityGate("Clips relacionados con la escena", evidence.isNotEmpty() && badVisual == 0,
                "$badVisual no relacionados; ${evidence.size} revisados; $unreviewed sin revisar"))
        } else emptyList()
    }
}
