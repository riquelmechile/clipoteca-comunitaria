package io.github.riquelmechile.clipoteca.core

import java.security.MessageDigest
import kotlinx.serialization.Serializable

@Serializable
data class SceneClip(
    val credit: ClipCredit, val startMs: Long, val durationMs: Long,
    val textScore: Double? = null, val matchedWords: List<String> = emptyList(),
    val avoidedPhrases: List<String> = emptyList(),
    val visual: VisualEvidence? = null,
)

@Serializable
data class SceneResult(
    val id: String,
    val title: String,
    val startMs: Long,
    val durationMs: Long,
    val replaceable: Boolean,
    val clips: List<SceneClip>,
    val approximate: Boolean = false,
    val foundBy: String = "",
    val terms: Map<String, List<String>> = emptyMap(),
    val attemptedSteps: List<String> = emptyList(),
    val candidatesSeen: Int = 0,
    val rejectedByText: Int = 0,
    val inspections: List<ClipInspection> = emptyList(),
    val rejectedBlack: Int = 0,
    val rejectedFrozen: Int = 0,
    val rejectedRepeated: Int = 0,
    val rejectedByAvoid: Int = 0,
    val relatedTermsUsed: List<String> = emptyList(),
    val rejectedVisual: Int = 0,
    val visualMs: Long = 0,
)

object RenderReuse {
    fun fingerprint(vararg values: String): String {
        val bytes = values.joinToString("") { "${it.length}:$it" }.toByteArray(Charsets.UTF_8)
        return MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }

    fun discard(existing: Set<String>, clips: List<SceneClip>): Set<String> =
        existing + clips.map { it.credit.key }

    fun allowed(credit: ClipCredit, excluded: Set<String>): Boolean = credit.key !in excluded

    fun segmentMs(available: Long, remaining: Long): Long {
        val length = minOf(available, remaining)
        val tail = remaining - length
        return if (tail in 1..99 && length >= 200 - tail) remaining - 100 else length
    }

    fun archiveStart(durationMs: Long, remaining: Long): Long =
        if (durationMs > 60_000 && durationMs > remaining * 3) durationMs / 5 else 0

    /** Longest stretch a file without a seek index is read and thrown away before its segment. */
    const val UNSEEKABLE_PREROLL_MS = 30_000L

    /**
     * Start of the segment for a file that cannot be seeked: everything before it has to be read and
     * decoded, so a start far into the file is brought back to [UNSEEKABLE_PREROLL_MS].
     */
    fun unseekableStart(startMs: Long): Long = startMs.coerceIn(0L, UNSEEKABLE_PREROLL_MS)
}
