package io.github.riquelmechile.clipoteca

import android.content.Context
import io.github.riquelmechile.clipoteca.core.*
import java.io.File

internal data class CachedAudio(
    val cuts: List<Cut>,
    val label: String,
    val level: Double?,
    val peak: Double?,
    val timings: List<VoiceTiming>,
    val keyName: String = "",
    val mode: String = "",
    val tempo: String = "",
    val voiceGainDb: Double = 0.0,
    val synthesized: Int = 0,
    val cacheHits: Int = 0,
    val removedSeconds: Double = 0.0,
    val voiceWarnings: List<String> = emptyList(),
    val alignedLines: Int = 0,
    val weightedLines: Int = 0,
    val retriedLines: Int = 0,
)

internal data class CachedPart(
    val scene: String,
    val name: String,
    val offsetMs: Long,
    val durationMs: Long,
    val beginMs: Long,
    val clip: String,
    val aspect: String,
) {
    val fingerprint get() = RenderReuse.fingerprint(clip, beginMs.toString(), durationMs.toString(), aspect)
}

internal fun renderKey(req: Request, context: Context): String = RenderReuse.fingerprint(
    visualAudioKey(req, context), req.settings.musicKind, req.settings.effectiveGenre, req.effectiveSeed().toString(),
    req.settings.musicEnabled.toString(), req.settings.musicVolume.toString(),
)

internal fun visualAudioKey(req: Request, context: Context): String {
    val settings = EngineSettings(context)
    val voice = if (req.voiceEngine == "ELEVEN") {
        settings.get("ELEVEN", "voice") + ":" + settings.get("ELEVEN", "model")
    } else MODEL_SHA + ":" + VoiceModel(context).ready().toString()
    return RenderReuse.fingerprint(
        req.inputs.map { listOf(it.scene.id, it.scene.say, it.scene.caption) }.toString(),
        req.settings.music.bpm.toString(), req.settings.voice.toString(), req.voiceEngine, req.allowSilence.toString(),
        voice, VoiceLineFormat.VERSION,
        if (req.voiceEngine == "ELEVEN" || !exactCaptions(settings)) "letters-default"
        else "exact:" + AlignerModel(context).ready(req.rawScript().language),
    )
}

internal fun visualKeys(req: Request, visualEnabled: Boolean = false): Map<String, String> {
    // The search order of a scene depends on the scenes before it, so it is part of the key.
    val spread = SearchTerms.spread(req.inputs.map(::searchTermsFor))
    return req.inputs.withIndex().associate { (i, input) ->
        input.scene.id to RenderReuse.fingerprint(
            input.copy(excluded = emptySet()).toString(), input.excluded.sorted().toString(), req.settings.aspect,
            req.settings.titleStyle, input.scene.sub, "composition-v1", spread[i].toString(),
            *(if (visualEnabled) arrayOf("visual-clip-v1") else emptyArray()),
        )
    }
}

internal data class LastRender(
    val dir: File,
    val key: String,
    val visualAudioKey: String,
    val audio: CachedAudio,
    val parts: List<CachedPart>,
    val scenes: List<SceneResult>,
    val fingerprints: Map<String, String>,
    val visualKeys: Map<String, String>,
)

internal object LastRenderCache {
    private var last: LastRender? = null
    private fun directory(context: Context) = File(context.cacheDir, "last-render")

    fun clear(context: Context) {
        last = null
        directory(context).deleteRecursively()
        File(context.cacheDir, "stock-search-v1").deleteRecursively()
        File(context.cacheDir, "clips").deleteRecursively()
        VoiceLineCache.clear(context)
    }

    fun find(context: Context, visualKey: String, replacing: Boolean): LastRender? {
        val current = last
        if (current == null || current.visualAudioKey != visualKey) {
            last = null
            directory(context).deleteRecursively()
            return null
        }
        if (!replacing) return null
        if (!File(current.dir, "voice.mp4").let { it.isFile && it.length() > 0 }) return null
        if (current.parts.any {
                current.fingerprints[it.name] != it.fingerprint ||
                    !File(current.dir, it.name).let { file -> file.isFile && file.length() > 0 }
            }) return null
        return current
    }

    fun store(
        context: Context, source: File, key: String, visualKey: String, audio: CachedAudio,
        parts: List<CachedPart>, scenes: List<SceneResult>, visualKeys: Map<String, String>,
    ) {
        val target = directory(context)
        val keep = parts.map { it.name }.toSet() + "voice.mp4"
        source.listFiles().orEmpty().filterNot { it.name in keep }.forEach { it.deleteRecursively() }
        last = null
        target.deleteRecursively()
        if (source.renameTo(target)) {
            last = LastRender(target, key, visualKey, audio, parts, scenes, parts.associate { it.name to it.fingerprint }, visualKeys)
        }
    }
}
