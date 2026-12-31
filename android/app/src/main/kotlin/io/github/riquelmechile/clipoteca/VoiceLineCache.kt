package io.github.riquelmechile.clipoteca

import android.content.Context
import io.github.riquelmechile.clipoteca.core.TrimmedVoice
import io.github.riquelmechile.clipoteca.core.VoiceLineFormat
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal object VoiceLineCache {
    private const val LIMIT = 200L * 1024 * 1024
    private fun directory(context: Context) = File(context.cacheDir, "voice-lines")

    @Synchronized
    fun get(context: Context, key: String): TrimmedVoice? {
        val file = File(directory(context), key)
        if (!file.isFile) return null
        return try {
            val value = DataInputStream(file.inputStream().buffered()).use { VoiceLineFormat.read(it, file.length()) }
            file.setLastModified(System.currentTimeMillis())
            value
        } catch (_: Exception) {
            file.delete()
            null
        }
    }

    @Synchronized
    fun put(context: Context, key: String, value: TrimmedVoice) {
        val dir = directory(context)
        runCatching {
            check(dir.mkdirs() || dir.isDirectory)
            val temp = File.createTempFile("line-", ".tmp", dir)
            try {
                DataOutputStream(temp.outputStream().buffered()).use { VoiceLineFormat.write(it, value) }
                if (temp.length() <= LIMIT) {
                    Files.move(temp.toPath(), File(dir, key).toPath(),
                        StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                }
            } finally {
                temp.delete()
            }
            val files = dir.listFiles().orEmpty().filter { it.isFile }.sortedBy { it.lastModified() }
            var bytes = files.sumOf { it.length() }
            for (file in files) {
                if (bytes <= LIMIT) break
                val length = file.length()
                if (file.delete()) bytes -= length
            }
        }
    }

    @Synchronized
    fun clear(context: Context) {
        directory(context).deleteRecursively()
    }
}
