package com.w3ir.notepad

import com.w3ir.notepad.util.TextUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextUtilsTest {

    @Test
    fun extractTags_supportsCyrillicAndLatin() {
        val text = "Купити молоко #покупки #Work та перевірити #ідеї_2026 і #покупки"
        val tags = TextUtils.extractTags(text)
        assertEquals(listOf("#покупки", "#work", "#ідеї_2026"), tags)
    }

    @Test
    fun computeStats_countsCorrectly() {
        val stats = TextUtils.computeStats("Привіт W3ir\nДругий рядок")
        assertEquals(24, stats.chars)
        assertEquals(21, stats.charsNoSpaces)
        assertEquals(4, stats.words)
        assertEquals(2, stats.lines)
    }

    @Test
    fun computeStats_emptyString() {
        val stats = TextUtils.computeStats("")
        assertEquals(0, stats.chars)
        assertEquals(0, stats.words)
        assertEquals(0, stats.lines)
    }

    @Test
    fun computeStats_whitespaceOnlyAndMultipleSpaces() {
        val onlySpaces = TextUtils.computeStats("   \t\n  ")
        assertEquals(7, onlySpaces.chars)
        assertEquals(0, onlySpaces.charsNoSpaces)
        assertEquals(0, onlySpaces.words)
        assertEquals(2, onlySpaces.lines)

        val padded = TextUtils.computeStats("  один\t\tдва \n\n три  ")
        assertEquals(3, padded.words)
        assertEquals(3, padded.lines)
    }

    @Test
    fun sanitizeFileName_removesIllegalChars() {
        assertEquals("Нотатка__1", TextUtils.sanitizeFileName("Нотатка:/1"))
        assertEquals("note", TextUtils.sanitizeFileName("   ", "note"))
    }

    @Test
    fun computeStats_ignoresChecklistMarkersInWordCount() {
        val open = TextUtils.computeStats("Покупки\n[ ] молоко\n[ ] хліб")
        val ticked = TextUtils.computeStats("Покупки\n[x] молоко\n[ ] хліб")
        assertEquals(3, open.words)
        assertEquals(open.words, ticked.words) // ticking an item must not change the count
        assertEquals(2, TextUtils.computeStats("- [✓] готово").words) // the bullet stays a token, the box does not
        assertEquals(3, TextUtils.computeStats("масив a[x] b").words) // only boxes at the start of a line
        assertEquals(open.chars, "Покупки\n[ ] молоко\n[ ] хліб".length) // characters are unchanged
    }

    @Test
    fun searchSnippet_showsMatchingLineWithPrettyCheckboxes() {
        val note = "Покупки\nхліб\n[x] молоко\n[ ] сир"
        assertEquals("☑ молоко", TextUtils.searchSnippet(note, "МОЛ"))
        assertEquals("☐ сир", TextUtils.searchSnippet(note, "сир"))
        assertEquals("хліб", TextUtils.searchSnippet(note, "Покупки")) // match in title: second line
        assertEquals("", TextUtils.searchSnippet("лише заголовок", "лише"))
        val long = "Title\n" + "a".repeat(60) + " needle end"
        val snip = TextUtils.searchSnippet(long, "needle")
        assertTrue(snip.startsWith("…") && snip.contains("needle"))
    }

    @Test
    fun linkDisplayText_dropsSchemeForPhonesAndEmails() {
        assertEquals("+380441234567", TextUtils.linkDisplayText("tel:+380441234567"))
        assertEquals("me@example.com", TextUtils.linkDisplayText("mailto:me@example.com"))
        assertEquals("https://example.com/a?b=1", TextUtils.linkDisplayText("https://example.com/a?b=1"))
    }

    @Test
    fun helpSections_everyLocaleHasHeadedSections() {
        val dirs = java.io.File("src/main/res").listFiles { f -> f.name == "values" || f.name.startsWith("values-") }!!
        val counts = dirs.mapNotNull { dir ->
            val xml = java.io.File(dir, "strings.xml").takeIf { it.exists() }?.readText() ?: return@mapNotNull null
            val raw = Regex("""<string name="help_content"[^>]*>([^<]*)</string>""").find(xml)?.groupValues?.get(1)
                ?: return@mapNotNull null
            val text = raw.replace("\\n", "\n").replace("&amp;", "&")
            val sections = TextUtils.helpSections(text)
            sections.forEach { (heading, body) ->
                assertTrue("${dir.name}: heading missing in \"${body.take(40)}\"", heading.isNotEmpty())
                assertTrue("${dir.name}: heading too long: $heading", heading.length <= 40)
                assertTrue("${dir.name}: empty body for $heading", body.isNotEmpty())
            }
            dir.name to sections.size
        }.toMap()
        assertEquals(7, counts.size)
        assertEquals("all locales have the same number of sections: $counts", 1, counts.values.toSet().size)
    }

    @Test
    fun helpSections_handlesFrenchSpaceBeforeColon() {
        val s = TextUtils.helpSections("• Liste : la première ligne.\n\n• Sans titre")
        assertEquals("Liste" to "la première ligne.", s[0])
        assertEquals("" to "Sans titre", s[1])
    }

    @Test
    fun joinNotesForShare_skipsBlankNotesAndTrimsEnds() {
        val joined = TextUtils.joinNotesForShare(listOf("Shopping\n- milk  \n", "   ", "Ideas"))
        assertEquals("Shopping\n- milk" + TextUtils.SHARE_SEPARATOR + "Ideas", joined)
        assertEquals("", TextUtils.joinNotesForShare(listOf(" ", "")))
    }

    @Test
    fun mergeSharedSubject_putsTitleFirstOnlyWhenMissing() {
        val url = "https://example.com/recipe"
        assertEquals("Pancakes recipe\n$url", TextUtils.mergeSharedSubject("  Pancakes\n recipe ", url))
        assertEquals("Pancakes recipe: $url", TextUtils.mergeSharedSubject("pancakes RECIPE", "Pancakes recipe: $url"))
        assertEquals(url, TextUtils.mergeSharedSubject(null, url))
        assertEquals(url, TextUtils.mergeSharedSubject("  ", url))
        assertEquals("Subject only", TextUtils.mergeSharedSubject("Subject only", ""))
    }

    @Test
    fun appendSharedText_addsAfterBlankLine() {
        assertEquals("Ideas\n- one\n\nnew link", TextUtils.appendSharedText("Ideas\n- one\n\n  ", "\nnew link\n"))
        assertEquals("new", TextUtils.appendSharedText("   ", "new"))
        assertEquals("keep", TextUtils.appendSharedText("keep", "\n"))
    }

    @Test
    fun prettifyCheckboxes_replacesLineStartMarkersOnly() {
        val raw = "Покупки\n[ ] молоко\n  - [x] хліб\n* [✓] кава\nтекст [x] всередині"
        assertEquals(
            "Покупки\n☐ молоко\n  - ☑ хліб\n* ☑ кава\nтекст [x] всередині",
            TextUtils.prettifyCheckboxes(raw)
        )
    }

    @Test
    fun tagPrefixBeforeCursor_detectsInlineTagOnlyAfterStartOrWhitespace() {
        assertEquals(0 to "#", TextUtils.tagPrefixBeforeCursor("#", 1))
        assertEquals(7 to "#роб", TextUtils.tagPrefixBeforeCursor("Купити #Роб", 11))
        assertEquals(7 to "#роб", TextUtils.tagPrefixBeforeCursor("Купити #роб зараз", 11))
        // Cursor inside a word or URL fragment must not trigger tag suggestions
        assertEquals(null, TextUtils.tagPrefixBeforeCursor("Купити #робота", 10))
        assertEquals(null, TextUtils.tagPrefixBeforeCursor("https://example.com/#sec", 24))
        assertEquals(null, TextUtils.tagPrefixBeforeCursor("C#", 2))
    }
}
