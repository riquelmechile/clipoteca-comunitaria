package io.github.riquelmechile.clipoteca.core

import java.io.File
import kotlin.test.*

class AndroidRegexTest {
    @Test fun literalBracesAreEscaped() {
        val roots = listOf(File("src/main"), File("../app/src/main"))
        assertTrue(roots.all { it.isDirectory }, "Ejecutar desde el módulo core")
        val literal = Regex("Regex\\s*\\(\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
        val quantifier = Regex("\\{\\d+(?:,\\d*)?\\}")
        val property = Regex("[pP]\\{[^{}]+\\}")
        val failures = mutableListOf<String>()
        for (root in roots) for (file in root.walkTopDown().filter { it.extension == "kt" }) {
            val text = file.readText()
            for (match in literal.findAll(text)) {
                // Convert Kotlin string backslashes into the backslashes seen by the regex engine.
                val regex = match.groupValues[1].replace("\\\\", "\\")
                var i = 0
                while (i < regex.length) {
                    if (regex[i] == '\\') {
                        val p = property.find(regex, i + 1)
                        i = if (p != null && p.range.first == i + 1) p.range.last + 1 else i + 2
                        continue
                    }
                    if (regex[i] == '{') {
                        val q = quantifier.find(regex, i)
                        if (q != null && q.range.first == i) {
                            i = q.range.last + 1
                            continue
                        }
                    }
                    if (regex[i] == '{' || regex[i] == '}') {
                        val line = text.take(match.range.first).count { it == '\n' } + 1
                        failures += file.path + ":" + line + " · " + regex
                        break
                    }
                    i++
                }
            }
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }
}
