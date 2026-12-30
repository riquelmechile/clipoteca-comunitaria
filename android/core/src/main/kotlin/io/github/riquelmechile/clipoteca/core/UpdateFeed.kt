package io.github.riquelmechile.clipoteca.core

import java.net.URI
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

data class UpdateFeed(
    val versionCode: Int,
    val versionName: String,
    val notes: String,
    val apkUrl: String,
    val size: Long,
    val sha256: String
) {
    fun isNewerThan(installed: Int): Boolean = versionCode > installed

    companion object {
        const val MAX_FEED_BYTES = 64 * 1024
        const val MAX_APK_BYTES = 200L * 1024 * 1024

        fun parse(text: String, base: String): UpdateFeed {
            require(text.toByteArray(Charsets.UTF_8).size <= MAX_FEED_BYTES) { "Feed demasiado grande" }
            require(base.startsWith("https://") && base.endsWith("/")) { "Origen inválido" }
            val obj = Json.parseToJsonElement(text) as? JsonObject ?: error("Feed inválido")
            fun string(key: String): String {
                val value = obj[key] as? JsonPrimitive ?: error("Falta " + key)
                require(value.isString) { "Texto inválido: " + key }
                return value.content
            }
            fun number(key: String): Long {
                val value = obj[key] as? JsonPrimitive ?: error("Falta " + key)
                require(!value.isString && value.content.matches(Regex("[0-9]+"))) { "Número inválido: " + key }
                return value.content.toLongOrNull() ?: error("Número fuera de rango: " + key)
            }

            val code = number("versionCode")
            require(code in 1..Int.MAX_VALUE.toLong()) { "Versión inválida" }
            val name = string("versionName")
            require(name.length in 1..40) { "Nombre de versión inválido" }
            val notes = if ("notes" in obj) string("notes") else ""
            require(notes.length <= 2000) { "Notas demasiado largas" }
            val url = string("apkUrl")
            require(url.startsWith(base) && url.endsWith(".apk")) { "Origen del APK inválido" }
            val uri = URI(url)
            require(
                !url.contains("..") && !url.contains('?') && !url.contains('#') && !url.contains('\\') &&
                    !uri.path.contains("..") && !uri.path.contains('?') && !uri.path.contains('#') &&
                    !uri.path.contains('\\') && !uri.path.contains('%')
            ) { "Ruta del APK inválida" }
            val size = number("size")
            require(size in 1..MAX_APK_BYTES) { "Tamaño del APK inválido" }
            val hash = string("sha256")
            require(hash.matches(Regex("[a-f0-9]{64}"))) { "SHA-256 inválido" }
            return UpdateFeed(code.toInt(), name, notes, url, size, hash)
        }
    }
}
