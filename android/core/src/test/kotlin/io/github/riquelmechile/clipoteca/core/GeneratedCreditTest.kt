package io.github.riquelmechile.clipoteca.core

import kotlin.test.*
import kotlinx.serialization.json.Json

class GeneratedCreditTest {
    @Test fun generatedCreditRoundTrip() {
        val credit = ClipCredit("Neodragon", "file", generatedPrompt = "a lake", generatedSeed = 4)
        assertEquals(credit, Json.decodeFromString(ClipCredit.serializer(), Json.encodeToString(ClipCredit.serializer(), credit)))
        assertNull(Json.decodeFromString(ClipCredit.serializer(), """{"source":"NASA","id":"7"}""").generatedPrompt)
    }
}
