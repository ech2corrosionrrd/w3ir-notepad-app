package com.w3ir.notepad.util

import android.text.Spannable
import android.text.SpannableString
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class TextStats(
    val chars: Int,
    val charsNoSpaces: Int,
    val words: Int,
    val lines: Int
)

object TextUtils {

    // Matches #tag with Latin, Cyrillic, digits, underscores, hyphens
    private val TAG_REGEX = Regex("""(?<![\p{L}\p{N}_])#([\p{L}\p{N}_-]{1,32})""")

    fun extractTags(text: String): List<String> {
        return TAG_REGEX.findAll(text)
            .map { "#${it.groupValues[1].lowercase(Locale.ROOT)}" }
            .distinct()
            .toList()
    }

    /**
     * If [cursor] sits right at the end of a `#` or `#prefix` token (preceded by start-of-text or
     * whitespace), returns `(hashStartIndex, normalizedLowercasePrefix)` for inline tag completion.
     */
    fun tagPrefixBeforeCursor(text: String, cursor: Int): Pair<Int, String>? {
        if (cursor !in 1..text.length) return null
        if (cursor < text.length && isTagBodyChar(text[cursor])) return null
        var idx = cursor - 1
        var len = 0
        while (idx >= 0 && isTagBodyChar(text[idx])) {
            if (++len > 32) return null
            idx--
        }
        if (idx < 0 || text[idx] != '#') return null
        if (idx > 0 && !text[idx - 1].isWhitespace()) return null
        return idx to text.substring(idx, cursor).lowercase(Locale.ROOT)
    }

    private fun isTagBodyChar(c: Char): Boolean = c.isLetterOrDigit() || c == '_' || c == '-'

    /** A checklist box at the start of a line ("[ ]", "[x]", "[✓]", optionally after "- " / "* "). */
    private val CHECKBOX_MARKER = Regex("""(?m)^(\s*(?:[-*]\s+)?)\[[ xX✓]]""")

    fun computeStats(text: String): TextStats {
        if (text.isEmpty()) return TextStats(0, 0, 0, 0)
        val chars = text.length
        var charsNoSpaces = 0
        var lines = 1
        for (c in text) {
            if (c == '\n') lines++
            if (!c.isWhitespace()) charsNoSpaces++
        }
        // Checkbox markers are markup, not words: "[ ]" used to count as two words and "[x]" as one,
        // so ticking an item changed the word count.
        val words = countWords(CHECKBOX_MARKER.replace(text, "$1"))
        return TextStats(chars, charsNoSpaces, words, lines)
    }

    private fun countWords(text: String): Int {
        var words = 0
        var inWord = false
        for (c in text) {
            if (c.isWhitespace()) {
                inWord = false
            } else if (!inWord) {
                words++
                inWord = true
            }
        }
        return words
    }

    /**
     * Splits the Help text into (heading, body) pairs: paragraphs are separated by a blank line and
     * look like "• Heading: body" (French "Titre : texte"). A paragraph without a short heading
     * comes back with an empty heading.
     */
    fun helpSections(text: String): List<Pair<String, String>> =
        text.split("\n\n")
            .map { it.trim().removePrefix("•").trim() }
            .filter { it.isNotEmpty() }
            .map { p ->
                val colon = p.indexOf(':')
                if (colon in 1..60) p.substring(0, colon).trim() to p.substring(colon + 1).trim() else "" to p
            }

    /** What "Copy" puts on the clipboard for a link: the number or address, without tel:/mailto:. */
    fun linkDisplayText(url: String): String = when {
        url.startsWith("tel:", ignoreCase = true) -> url.substring(4)
        url.startsWith("mailto:", ignoreCase = true) -> url.substring(7)
        else -> url
    }

    /**
     * The line to show under the title while searching: the first line after the title that
     * contains [query] (else the second line), with checkbox markup shown as ☐ / ☑, and cut
     * around the match so it stays visible in a one-line preview.
     */
    fun searchSnippet(content: String, query: String, maxBefore: Int = 24): String {
        val lines = content.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (lines.size < 2) return ""
        val q = query.trim()
        val body = lines.drop(1)
        val line = body.firstOrNull { q.isNotEmpty() && it.contains(q, ignoreCase = true) } ?: body.first()
        val pretty = CHECKBOX_PRETTY.replace(line) { m ->
            m.groupValues[1] + if (m.groupValues[2] == " ") "☐" else "☑"
        }
        val at = if (q.isEmpty()) -1 else pretty.indexOf(q, ignoreCase = true)
        return if (at > maxBefore) "…" + pretty.substring(at - maxBefore / 2) else pretty
    }

    private val CHECKBOX_PRETTY = Regex("""^((?:[-*]\s+)?)\[([ xX✓])]""")
    private val CHECKBOX_PRETTY_MULTILINE = Regex("""(?m)^(\s*(?:[-*]\s+)?)\[([ xX✓])]""")

    /** Replaces plain-text `[ ]` / `[x]` line prefixes with `☐` / `☑` for read-only previews (widget). */
    fun prettifyCheckboxes(text: String): String =
        CHECKBOX_PRETTY_MULTILINE.replace(text) { m ->
            m.groupValues[1] + if (m.groupValues[2] == " ") "☐" else "☑"
        }

    fun highlightQuery(
        text: String,
        query: String,
        highlightBgColor: Int,
        highlightTextColor: Int
    ): CharSequence {
        val q = query.trim()
        if (q.isEmpty() || text.isEmpty()) return text
        val spannable = SpannableString(text)
        var startIndex = text.indexOf(q, 0, ignoreCase = true)
        while (startIndex >= 0) {
            val endIndex = (startIndex + q.length).coerceAtMost(spannable.length)
            if (endIndex > startIndex) {
                spannable.setSpan(
                    BackgroundColorSpan(highlightBgColor),
                    startIndex,
                    endIndex,
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                spannable.setSpan(
                    ForegroundColorSpan(highlightTextColor),
                    startIndex,
                    endIndex,
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
            startIndex = text.indexOf(q, endIndex, ignoreCase = true)
        }
        return spannable
    }

    /**
     * Compact retro-style timestamp:
     * - Today: HH:mm (or h:mm a in 12h mode)
     * - This year: dd.MM HH:mm (or dd.MM h:mm a in 12h mode)
     * - Older: dd.MM.yy
     */
    fun formatTimestamp(
        timestampMillis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        nowMillis: Long = System.currentTimeMillis(),
        is24Hour: Boolean = true,
        locale: Locale = Locale.getDefault()
    ): String {
        // Called for every visible list row: java.time formatters are immutable and cached,
        // instead of two Calendars and a new SimpleDateFormat per row.
        val target = Instant.ofEpochMilli(timestampMillis).atZone(zone)
        val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        val formatter = when {
            target.toLocalDate() == today -> if (is24Hour) TIME_FORMAT_24 else TIME_FORMAT_12.withLocale(locale)
            target.year == today.year -> if (is24Hour) DAY_TIME_FORMAT_24 else DAY_TIME_FORMAT_12.withLocale(locale)
            else -> DATE_FORMAT
        }
        return formatter.format(target)
    }

    // Digits-only patterns for 24h; localized AM/PM for 12h
    private val TIME_FORMAT_24: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    private val DAY_TIME_FORMAT_24: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM HH:mm")
    private val TIME_FORMAT_12: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a")
    private val DAY_TIME_FORMAT_12: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM h:mm a")
    private val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yy")

    /** Separator between notes shared together: plain ASCII, so it survives SMS and e-mail. */
    const val SHARE_SEPARATOR = "\n\n----------\n\n"

    /** Several notes as one text for "Share": blank notes are skipped, trailing spaces trimmed. */
    fun joinNotesForShare(texts: List<String>): String =
        texts.map { it.trimEnd() }.filter { it.isNotEmpty() }.joinToString(SHARE_SEPARATOR)

    /**
     * Text shared into W3ir. Browsers and mail apps put the page title or the subject into
     * EXTRA_SUBJECT and only the link or body into EXTRA_TEXT: the subject becomes the first line
     * (the note title) unless the text already contains it.
     */
    fun mergeSharedSubject(subject: String?, text: String): String {
        val s = subject?.replace(Regex("""\s+"""), " ")?.trim().orEmpty()
        if (s.isEmpty() || text.contains(s, ignoreCase = true)) return text
        return if (text.isBlank()) s else "$s\n$text"
    }

    /** Shared text added to the end of an existing note, after a blank line. */
    fun appendSharedText(existing: String, addition: String): String {
        val head = existing.trimEnd()
        val tail = addition.trim('\n', '\r')
        return when {
            head.isEmpty() -> tail
            tail.isBlank() -> existing
            else -> "$head\n\n$tail"
        }
    }

    fun sanitizeFileName(rawTitle: String, fallback: String = "note"): String {
        val cleaned = rawTitle
            .replace(Regex("""[\\/:*?"<>|\r\n\t]"""), "_")
            .trim()
            .take(48)
        return if (cleaned.isEmpty()) fallback else cleaned
    }
}
