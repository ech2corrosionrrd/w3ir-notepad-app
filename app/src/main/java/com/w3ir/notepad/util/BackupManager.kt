package com.w3ir.notepad.util

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.w3ir.notepad.data.NoteEntity
import com.w3ir.notepad.data.NoteRepository
import com.w3ir.notepad.security.BackupCipher
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Storage Access Framework (SAF) import/export for .txt, .zip (bulk .txt) and .json backups.
 * Export functions expect PLAINTEXT notes (decrypt private notes before calling).
 */
object BackupManager {

    /** Limit for one .txt; even encrypted (Base64) it stays under [NoteRepository.MAX_STORED_BYTES]. */
    const val MAX_TXT_MB = 1
    const val MAX_TXT_BYTES = MAX_TXT_MB * 1024 * 1024
    /** Typing limit in the editor. A longer imported note still opens and can be edited or shortened. */
    const val MAX_NOTE_CHARS = 500_000
    private const val MAX_JSON_BYTES = 64 * 1024 * 1024
    private const val MAX_ZIP_ENTRIES = 20_000
    /** All entries together: a huge or malicious archive must not exhaust memory. */
    private const val MAX_ZIP_TOTAL_MB = 64
    private const val JSON_FORMAT_VERSION = 3

    /** Notes read from a ZIP, plus how many entries were left out as too large for one note. */
    class ZipNotes(val notes: List<NoteEntity>, val oversized: Int)

    class TooLargeException(val limitMb: Int) : IOException("File exceeds $limitMb MB")

    private val FILE_STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmm")

    /**
     * "w3ir_notes_2026-11-26_2213.w3ir": a fixed default name made the system file picker replace
     * the previous backup without asking (seen on a Xiaomi phone).
     */
    fun datedFileName(
        base: String,
        extension: String,
        nowMillis: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault()
    ): String = "${base}_${FILE_STAMP.format(Instant.ofEpochMilli(nowMillis).atZone(zone))}.$extension"

    private fun openTruncatingOutputStream(context: Context, uri: Uri) =
        runCatching { context.contentResolver.openOutputStream(uri, "wt") }
            .getOrElse { context.contentResolver.openOutputStream(uri) }

    fun exportSingleTxt(context: Context, uri: Uri, content: String): Result<Unit> = runCatching {
        openTruncatingOutputStream(context, uri)?.use { out ->
            out.write(content.toByteArray(StandardCharsets.UTF_8))
        } ?: error("Cannot open file for writing")
    }

    fun importSingleTxt(context: Context, uri: Uri): Result<String> = runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            decodeText(input.readLimited(MAX_TXT_BYTES))
        } ?: error("Cannot read file")
    }

    fun exportAllToZip(context: Context, uri: Uri, notes: List<NoteEntity>): Result<Int> = runCatching {
        openTruncatingOutputStream(context, uri)?.use { rawOut ->
            ZipOutputStream(BufferedOutputStream(rawOut)).use { zos ->
                val usedNames = mutableSetOf<String>()
                notes.forEachIndexed { index, note ->
                    val base = TextUtils.sanitizeFileName(note.displayTitle("note_${index + 1}"))
                    var candidate = "$base.txt"
                    var counter = 2
                    while (!usedNames.add(candidate.lowercase(Locale.ROOT))) {
                        candidate = "${base}_$counter.txt"
                        counter++
                    }
                    // Entry time carries the note's modification date across devices
                    zos.putNextEntry(ZipEntry(candidate).apply { time = note.updatedAt })
                    zos.write(note.content.toByteArray(StandardCharsets.UTF_8))
                    zos.closeEntry()
                }
            }
        } ?: error("Cannot create ZIP")
        notes.size
    }

    fun exportAllToJson(context: Context, uri: Uri, notes: List<NoteEntity>): Result<Int> = runCatching {
        openTruncatingOutputStream(context, uri)?.use { out ->
            out.write(toJsonBackup(notes).toByteArray(StandardCharsets.UTF_8))
        } ?: error("Cannot write JSON")
        notes.size
    }

    fun exportAllEncrypted(context: Context, uri: Uri, notes: List<NoteEntity>, password: String): Result<Int> = runCatching {
        val encrypted = BackupCipher.encrypt(toJsonBackup(notes), password)
        openTruncatingOutputStream(context, uri)?.use { out ->
            out.write(encrypted.toByteArray(StandardCharsets.UTF_8))
        } ?: error("Cannot write encrypted backup")
        notes.size
    }

    /**
     * Removes the placeholder the system picker created for a cancelled export. The user may have
     * picked an existing backup to overwrite instead, so anything not provably empty is kept.
     */
    fun deleteIfEmpty(context: Context, uri: Uri) {
        if (isEmptyFile(context, uri)) {
            runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
        }
    }

    fun isEmptyFile(context: Context, uri: Uri): Boolean = runCatching {
        context.contentResolver.openInputStream(uri)?.use { it.read() == -1 } ?: false
    }.getOrDefault(false)

    fun readBackupText(context: Context, uri: Uri): Result<String> = runCatching {
        context.contentResolver.openInputStream(uri)?.use {
            decodeText(it.readLimited(MAX_JSON_BYTES))
        } ?: error("Cannot read backup")
    }

    /** Detects a ZIP archive by its magic header (PK\x03\x04 or empty archive PK\x05\x06). */
    fun isZipFile(context: Context, uri: Uri): Boolean = runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val header = ByteArray(4)
            var read = 0
            while (read < 4) {
                val n = input.read(header, read, 4 - read)
                if (n <= 0) break
                read += n
            }
            read == 4 && isZipHeader(header)
        } ?: false
    }.getOrDefault(false)

    fun isZipHeader(bytes: ByteArray): Boolean =
        bytes.size >= 4 &&
            bytes[0] == 0x50.toByte() &&
            bytes[1] == 0x4B.toByte() &&
            ((bytes[2] == 0x03.toByte() && bytes[3] == 0x04.toByte()) ||
                (bytes[2] == 0x05.toByte() && bytes[3] == 0x06.toByte()))

    fun importFromJson(context: Context, uri: Uri): Result<List<NoteEntity>> =
        readBackupText(context, uri).mapCatching { parseJsonBackup(it) }

    fun importFromZip(context: Context, uri: Uri): Result<ZipNotes> = runCatching {
        context.contentResolver.openInputStream(uri)?.use { readZipNotes(it) } ?: error("Cannot open ZIP")
    }

    // ---- Pure (unit-tested) ----------------------------------------------------------------

    /** Reads every .txt entry; one oversized entry is counted and skipped, the rest still imports. */
    fun readZipNotes(input: InputStream, now: Long = System.currentTimeMillis()): ZipNotes {
        val notes = mutableListOf<NoteEntity>()
        var oversized = 0
        ZipInputStream(BufferedInputStream(input)).use { zis ->
            var entry = zis.nextEntry
            var count = 0
            var budget = MAX_ZIP_TOTAL_MB * 1024L * 1024L
            while (entry != null) {
                if (++count > MAX_ZIP_ENTRIES) error("Too many entries")
                if (!entry.isDirectory && entry.name.endsWith(".txt", ignoreCase = true)) {
                    val (bytes, size) = zis.readEntry(NoteRepository.MAX_STORED_BYTES, budget)
                    budget -= size
                    if (bytes == null) {
                        oversized++
                    } else {
                        val time = entry.time.takeIf { it > 0L } ?: now
                        notes.add(NoteEntity(content = decodeText(bytes), createdAt = time, updatedAt = time))
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return ZipNotes(notes, oversized)
    }

    /**
     * Entry bytes (null when longer than [maxBytes]) and the full unpacked size. Skipped bytes also
     * count against [budget], so a decompression bomb still stops the import.
     */
    private fun ZipInputStream.readEntry(maxBytes: Int, budget: Long): Pair<ByteArray?, Long> {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val n = read(buf)
            if (n < 0) break
            total += n
            if (total > budget) throw TooLargeException(MAX_ZIP_TOTAL_MB)
            if (total <= maxBytes) out.write(buf, 0, n)
        }
        return (if (total <= maxBytes) out.toByteArray() else null) to total
    }

    fun toJsonBackup(notes: List<NoteEntity>, exportedAt: Long = System.currentTimeMillis()): String {
        val arr = JSONArray()
        notes.forEach { note ->
            arr.put(JSONObject().apply {
                put("content", note.content)
                put("createdAt", note.createdAt)
                put("updatedAt", note.updatedAt)
                put("isPinned", note.isPinned)
                put("isLocked", note.isLocked)
                put("colorLabel", note.colorLabel)
                note.reminderAt?.let { put("reminderAt", it) }
                if (note.reminderRepeat != 0) put("reminderRepeat", note.reminderRepeat)
                note.reminderAnchor?.let { put("reminderAnchor", it) }
            })
        }
        return JSONObject().apply {
            put("app", "W3irNotepad")
            put("version", JSON_FORMAT_VERSION)
            put("exportedAt", exportedAt)
            put("notes", arr)
        }.toString(2)
    }

    /** Accepts format versions 1–3 (v3 adds repeating reminders). */
    fun parseJsonBackup(raw: String, now: Long = System.currentTimeMillis()): List<NoteEntity> {
        val arr = JSONObject(raw).getJSONArray("notes")
        return (0 until arr.length()).map { i ->
            val obj = arr.getJSONObject(i)
            NoteEntity(
                content = obj.optString("content", ""),
                createdAt = obj.optLong("createdAt", now),
                updatedAt = obj.optLong("updatedAt", now),
                isPinned = obj.optBoolean("isPinned", false),
                isLocked = obj.optBoolean("isLocked", false),
                colorLabel = obj.optInt("colorLabel", 0).coerceIn(0, 5),
                reminderAt = obj.optLongOrNull("reminderAt"),
                reminderRepeat = obj.optInt("reminderRepeat", 0).coerceIn(0, 4),
                reminderAnchor = obj.optLongOrNull("reminderAnchor")
            )
        }
    }

    private fun JSONObject.optLongOrNull(key: String): Long? =
        if (has(key) && !isNull(key)) optLong(key) else null

    /** UTF-8 with an optional BOM removed and CRLF/CR line endings normalized to LF. */
    fun decodeText(bytes: ByteArray): String =
        String(bytes, StandardCharsets.UTF_8)
            .removePrefix(UTF8_BOM)
            .replace("\r\n", "\n")
            .replace('\r', '\n')

    private val UTF8_BOM = 0xFEFF.toChar().toString()

    private fun InputStream.readLimited(maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val n = read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes) throw TooLargeException(maxBytes / (1024 * 1024))
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}
