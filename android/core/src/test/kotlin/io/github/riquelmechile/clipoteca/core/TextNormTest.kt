package io.github.riquelmechile.clipoteca.core

import kotlin.test.*

class TextNormTest {
    @Test fun casesAndIdempotence() {
        val cases = listOf(
            "Tiene 21 años y 31 perros" to "Tiene veintiún años y treinta y un perros",
            "Pesa 1 kilo" to "Pesa un kilo",
            "Hay 101 especies" to "Hay ciento una especies",
            "31 personas" to "treinta y una personas",
            "21 mujeres" to "veintiuna mujeres",
            "21 horas" to "veintiuna horas",
            "21 veces" to "veintiuna veces",
            "21 semanas" to "veintiuna semanas",
            "21 toneladas" to "veintiuna toneladas",
            "21 millas" to "veintiuna millas",
            "21 hectáreas" to "veintiuna hectáreas",
            "21 libras" to "veintiuna libras",
            "21 calorías" to "veintiuna calorías",
            "21 páginas" to "veintiuna páginas",
            "21 ciudades" to "veintiuna ciudades",
            "21 niñas" to "veintiuna niñas",
            "21 casas" to "veintiuna casas",
            "21 cosas" to "veintiuna cosas",
            "21 partes" to "veintiuna partes",
            "21 vidas" to "veintiuna vidas",
            "21 islas" to "veintiuna islas",
            "21 lenguas" to "veintiuna lenguas",
            "21 estrellas" to "veintiuna estrellas",
            "21 galaxias" to "veintiuna galaxias",
            "21 noches" to "veintiuna noches",
            "31 mujeres" to "treinta y una mujeres",
            "101 casos" to "ciento un casos",
            "1001 años" to "mil un años",
            "11 años" to "once años",
            "1" to "uno",
            "21" to "veintiuno",
            "21," to "veintiuno,",
            "21. Y 31." to "veintiuno. Y treinta y uno.",
            "el 1 de mayo" to "el uno de mayo",
            "1.000.000" to "un millón",
            "3,14159" to "tres coma uno cuatro uno cinco nueve",
            "1,5" to "uno coma cinco",
            "2,50" to "dos coma cincuenta",
            "0,05" to "cero coma cero cinco",
            "12.34" to "doce coma treinta y cuatro",
            "14:30" to "catorce treinta",
            "14:00" to "catorce en punto",
            "14:05" to "catorce cero cinco",
            "00:01" to "cero cero uno",
            "23:59" to "veintitrés cincuenta y nueve",
            "12/02/1995" to "doce de febrero de mil novecientos noventa y cinco",
            "29/02/2024" to "veintinueve de febrero de dos mil veinticuatro",
            "1/2" to "un medio",
            "1/3" to "un tercio",
            "1/4" to "un cuarto",
            "3/4" to "tres cuartos",
            "2/3" to "dos sobre tres",
            "7/8" to "siete sobre ocho",
            "-5 grados" to "menos cinco grados",
            "Baja -21 grados" to "Baja menos veintiún grados",
            "\$1.500" to "mil quinientos pesos",
            "US\$20" to "veinte dólares",
            "USD 20" to "veinte dólares",
            "€20" to "veinte euros",
            "20 €" to "veinte euros",
            "USD 21" to "veintiún dólares",
            "1er lugar" to "primer lugar",
            "1º lugar" to "primero lugar",
            "1ª mujer" to "primera mujer",
            "2º lugar" to "segundo lugar",
            "3ª vez" to "tercera vez",
            "10º lugar" to "décimo lugar",
            "10ª página" to "décima página",
            "clip-000023" to "clip-000023",
            "rango 2-3 y 10-20 metros" to "rango dos a tres y diez a veinte metros",
            "entre 1990-2000" to "entre mil novecientos noventa a dos mil",
            "ganó 5-0" to "ganó cinco a cero",
            "dura 20-21 horas" to "dura veinte a veintiuna horas",
            "de 1,5-2,5 metros" to "de uno coma cinco a dos coma cinco metros",
            "COVID-19 y F-16" to "COVID-diecinueve y F-dieciséis",
            "el 2026-11-23" to "el 2026-11-23",
            "serie 001-002" to "serie 001-002",
            "lote A-007" to "lote A-007",
            "en 1/2 hora" to "en media hora",
            "1/2 kilo de pan" to "medio kilo de pan",
            "la razón es 1/2." to "la razón es un medio.",
            "-5%" to "menos cinco por ciento",
            "entre 10-20%" to "entre diez a veinte por ciento",
            "sube 5-10 %" to "sube cinco a diez por ciento",
            "bajó -12,5%" to "bajó menos doce coma cinco por ciento",
            "Cayó -5 %" to "Cayó menos cinco por ciento",
            "Hay 1 más" to "Hay uno más",
            "Quedó 1 también" to "Quedó uno también",
            "Faltan 21 menos" to "Faltan veintiuno menos",
            "cuesta \$1" to "cuesta un peso",
            "cuesta US\$1" to "cuesta un dólar",
            "cuesta €1" to "cuesta un euro",
            "vale \$1.500 pesos" to "vale mil quinientos pesos",
            "vale US\$20 dólares" to "vale veinte dólares",
            "H264" to "H264",
            "v2.0.6" to "v2.0.6",
            "v2.0.6 y clip-000023" to "v2.0.6 y clip-000023",
            "RT2/3" to "RT2/3",
            "24:60" to "24:60",
            "31/02/1995" to "31/02/1995",
            "12/13/2026" to "12/13/2026",
            "1/0" to "1/0",
            "-x" to "-x",
            "US\$beta" to "US\$beta",
            "tres" to "tres",
            "21!" to "veintiuno!",
            "ABC123" to "ABC123",
            "2026-11-23" to "2026-11-23",
        )
        for ((raw, expected) in cases) {
            assertEquals(expected, TextNorm.spellNumbers(raw), raw)
            assertEquals(expected, TextNorm.spellNumbers(expected), raw)
        }
    }

    @Test fun lexiconAndLanguages() {
        assertEquals(setOf("4x4", "km/h"), TextNorm.DEFAULT_LEXICON.keys)
        assertEquals("RS3 V6 DTM TDI", TextNorm.applyLexicon("RS3 V6 DTM TDI"))
        assertEquals("cuatro por cuatro kilometros por hora", TextNorm.applyLexicon("4x4 km/h"))
        assertEquals("ve seis erre ese tres", TextNorm.applyLexicon("V6 RS3",
            mapOf("V6" to "ve seis", "RS3" to "erre ese tres")))
        for (lang in listOf("en", "ru", "zh", "fr")) {
            assertEquals("21 personas a las 14:30", TextNorm.spellNumbers("21 personas a las 14:30", lang))
        }
    }

    @Test fun correspondence() {
        val input = "\$1.500 12/02/1995 2-3 km/h"
        val result = TextNorm.normalize(input)
        assertEquals(listOf(3, 9, 3, 3), result.counts)
        assertEquals(TextNorm.words(result.text).size, result.counts.sum())
        val multi = TextNorm.normalize("USD 20 y 5 %")
        assertEquals(TextNorm.words(multi.text).size, multi.counts.sum())
        assertEquals("uve seis", TextNorm.normalize("V6", mapOf("V6" to "uve seis")).text)
    }

    @Test fun timings() {
        val spoken = TextNorm.normalize("\$1.500 hoy")
        val real = listOf(Word("mil", 0.0, 0.2), Word("quinientos", 0.2, 0.7),
            Word("pesos", 0.7, 1.0), Word("hoy", 1.0, 2.0))
        val pcm = Pcm(FloatArray(2000), 1000, real)
        val mapped = VoiceProcessing.captions("\$1.500 hoy", spoken, pcm, true)
        assertFalse(mapped.warning)
        assertEquals(listOf(Word("\$1.500", 0.0, 1.0), Word("hoy", 1.0, 2.0)), mapped.words)
        val weighted = VoiceProcessing.captions("\$1.500 hoy", spoken, pcm.copy(words = emptyList()), false)
        assertTrue(weighted.words.first().end > 1.0)
        val mismatch = VoiceProcessing.captions("\$1.500 hoy", spoken, pcm.copy(words = real.take(1)), true)
        assertTrue(mismatch.warning)
        assertEquals(1.0, mismatch.words.first().end)
    }

    @Test fun trimming() {
        val samples = FloatArray(1000) { if (it in 300 until 600) 0.2f else 0f }
        val pcm = Pcm(samples, 1000, listOf(Word("voz", 0.3, 0.6)))
        val result = VoiceProcessing.trim(pcm)
        assertEquals(480, result.pcm.samples.size)
        assertEquals(0.52, result.removedSeconds, 1e-9)
        assertEquals(0.1, result.pcm.words.single().start, 1e-9)
        assertEquals(0.4, result.pcm.words.single().end, 1e-9)
        assertTrue(VoiceProcessing.trim(Pcm(FloatArray(1000), 1000)).pcm.samples.isEmpty())
        val active = VoiceProcessing.trim(Pcm(FloatArray(1000) { 0.2f }, 1000))
        assertEquals(1000, active.pcm.samples.size)
        assertEquals(0f, active.pcm.samples.first())
        assertEquals(0.2f, active.pcm.samples[3])
    }

    @Test fun cacheKeyAndFormat() {
        fun key(text: String = "hola", lang: String = "es", voice: String = "F1",
                speed: Double = 1.2, steps: Int = 8, engine: String = "LOCAL",
                model: String = "model", version: String = "1") =
            VoiceLineFormat.key(text, lang, voice, speed, steps, engine, model, version)
        val original = key()
        assertEquals(original, key())
        assertEquals(64, original.length)
        for (changed in listOf(key(text = "adiós"), key(lang = "en"), key(voice = "M1"),
            key(speed = 1.0), key(steps = 5), key(engine = "ELEVEN"), key(model = "other"),
            key(version = "2"))) assertNotEquals(original, changed)
        val source = TrimmedVoice(Pcm(floatArrayOf(0.1f, 0.2f), 1000,
            listOf(Word("hola", 0.0, 0.002))), 0.1)
        val bytes = java.io.ByteArrayOutputStream()
        java.io.DataOutputStream(bytes).use { VoiceLineFormat.write(it, source) }
        val raw = bytes.toByteArray()
        val loaded = VoiceLineFormat.read(java.io.DataInputStream(raw.inputStream()), raw.size.toLong())
        assertContentEquals(source.pcm.samples, loaded.pcm.samples)
        assertEquals(source.pcm.words, loaded.pcm.words)
        assertEquals(source.removedSeconds, loaded.removedSeconds)
        assertFails { VoiceLineFormat.read(java.io.DataInputStream(raw.dropLast(1).toByteArray().inputStream()),
            raw.size.toLong() - 1) }
    }
}
