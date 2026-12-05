package com.w3ir.notepad

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The app addresses the user consistently: German uses «Sie», French uses «vous».
 * Strings translated at different times tend to mix forms, and that is invisible in review.
 *
 * Word boundaries via `\p{L}` rather than `\b`: since Java 19 `\b` treats «ê» as a non-letter,
 * so «êtes» would match «tes».
 */
class FormalAddressTest {

    private fun words(vararg w: String, ignoreCase: Boolean) = Regex(
        """(?<!\p{L})(${w.joinToString("|")})(?!\p{L})""",
        if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet()
    )

    private val du = words("du", "dich", "dir", "dein", "deine", "deinen", "deinem", "deiner", "deines", ignoreCase = true)
    private val tu = words("tu", "toi", "ton", "ta", "tes", ignoreCase = false)

    private fun uiStrings(dir: String): List<String> =
        File("src/main/res/$dir/strings.xml").readLines().filter { "<string" in it || "<item" in it }

    private fun assertNone(what: String, lines: List<String>, informal: Regex) {
        val bad = lines.filter { informal.containsMatchIn(it) }
        assertTrue("$what:\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    @Test
    fun germanUsesSie() = assertNone("German strings using «du»", uiStrings("values-de"), du)

    @Test
    fun frenchUsesVous() = assertNone("French strings using «tu»", uiStrings("values-fr"), tu)

    @Test
    fun patternsMatchOnlyWholeWords() {
        assertTrue(du.containsMatchIn("Ordner deiner Wahl"))
        assertTrue(du.containsMatchIn("Du kannst"))
        assertTrue(!du.containsMatchIn("Fügen Sie dudelnd Dürer hinzu"))
        assertTrue(tu.containsMatchIn("ton dossier"))
        assertTrue(!tu.containsMatchIn("vous vous êtes arrêté"))
        assertTrue(!tu.containsMatchIn("Lecture automatique, tuile"))
    }
}
