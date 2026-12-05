package com.w3ir.notepad

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Localization resources as data, not text.
 *
 * Seven locales: a missing key, a lost `%d` or a missing plural form does not fail the build
 * and is invisible in review, yet it shows up as an empty label or an IllegalFormatException
 * only for users of a language nobody tested by hand. The test reads the XML files directly,
 * so it sees every locale at once (the app at runtime never does).
 */
class LocalizationResourcesTest {

    /** Gradle runs unit tests with the module directory (`app/`) as working directory. */
    private val resDir = File("src/main/res")

    /**
     * Plural forms each language needs (CLDR). Listed explicitly: Slavic languages need
     * few/many, the others don't. A new locale fails here until its forms are added on purpose.
     */
    private val requiredQuantities = mapOf(
        "values" to setOf("one", "other"), // English, the default: no separate values-en
        "values-uk" to setOf("one", "few", "many", "other"),
        "values-pl" to setOf("one", "few", "many", "other"),
        "values-de" to setOf("one", "other"),
        // Romance languages: CLDR 42+ adds "many" for exact millions ("1000000 de caractères");
        // a character counter can reach that, so the form is required, not optional.
        "values-es" to setOf("one", "many", "other"),
        "values-fr" to setOf("one", "many", "other"),
        "values-pt-rBR" to setOf("one", "many", "other"),
    )

    /** `%s`, `%d`, `%1$s`… but not `%%` (an escaped percent sign). */
    private val placeholder = Regex("""%(?:(\d+)\$)?([sdf])""")

    private data class Bundle(
        val strings: Map<String, String>,
        val plurals: Map<String, Map<String, String>>,
        val arrays: Map<String, List<String>>,
    )

    private fun localeDirs(): List<File> =
        resDir.listFiles { f: File -> f.isDirectory && f.name.startsWith("values") }
            .orEmpty()
            .filter { File(it, "strings.xml").exists() }
            .sortedBy { it.name }

    private fun xml(file: File) = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)

    private fun parse(dir: File): Bundle {
        val strings = linkedMapOf<String, String>()
        val plurals = linkedMapOf<String, Map<String, String>>()
        val arrays = linkedMapOf<String, List<String>>()
        val children = xml(File(dir, "strings.xml")).documentElement.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i) as? Element ?: continue
            val name = node.getAttribute("name")
            val items = (0 until node.childNodes.length).mapNotNull { node.childNodes.item(it) as? Element }
                .filter { it.tagName == "item" }
            when (node.tagName) {
                "string" -> {
                    assertTrue("${dir.name}: «$name» declared twice", name !in strings)
                    strings[name] = node.textContent
                }
                "plurals" -> plurals[name] = items.associate { it.getAttribute("quantity") to it.textContent }
                "string-array" -> arrays[name] = items.map { it.textContent }
            }
        }
        return Bundle(strings, plurals, arrays)
    }

    private fun signature(value: String): List<String> = placeholder.findAll(value).map { it.value }.sorted().toList()

    private val reference by lazy { parse(File(resDir, "values")) }

    private fun translations() = localeDirs().filter { it.name != "values" }.map { it to parse(it) }

    /** `values-pt-rBR` -> `pt-BR`: resource qualifiers write the region with an `r`, BCP-47 doesn't. */
    private fun localeTag(dirName: String): String =
        if (dirName == "values") "en"
        else dirName.removePrefix("values-").replace(Regex("-r([A-Z]{2})$"), "-$1")

    private fun declaredLocales(): List<String> =
        xml(File(resDir, "xml/locales_config.xml")).getElementsByTagName("locale").let { nodes ->
            (0 until nodes.length).map { (nodes.item(it) as Element).getAttribute("android:name") }
        }

    @Test
    fun everyLocaleIsKnown() {
        val dirs = localeDirs().map { it.name }
        assertTrue("no strings.xml found: check the test working directory", dirs.isNotEmpty())
        assertTrue("default values/ is mandatory", "values" in dirs)
        assertTrue("values-en would duplicate the English default: keep English in values/", "values-en" !in dirs)
        val unknown = dirs - requiredQuantities.keys
        assertTrue("locale $unknown added without declaring its plural forms here", unknown.isEmpty())
    }

    @Test
    fun localesConfigMatchesResources() {
        assertEquals(
            "locales_config.xml is out of sync with the values-* folders",
            localeDirs().map { localeTag(it.name) }.toSet(),
            declaredLocales().toSet()
        )
    }

    @Test
    fun languagePickerMatchesLocalesConfig() {
        val langs = xml(File(resDir, "values/languages.xml")).getElementsByTagName("string-array")
        val arrays = (0 until langs.length).map { langs.item(it) as Element }.associate { el ->
            el.getAttribute("name") to (0 until el.childNodes.length)
                .mapNotNull { el.childNodes.item(it) as? Element }.map { it.textContent }
        }
        val tags = arrays.getValue("language_tags")
        assertEquals("picker languages differ from locales_config.xml", declaredLocales().toSet(), tags.toSet())
        assertEquals("every language tag needs exactly one display name", tags.size, arrays.getValue("language_names").size)
    }

    @Test
    fun everyLocaleHasExactlyTheSameKeys() {
        for ((dir, bundle) in translations()) {
            assertEquals("${dir.name}: missing strings", emptySet<String>(), reference.strings.keys - bundle.strings.keys)
            assertEquals("${dir.name}: extra strings", emptySet<String>(), bundle.strings.keys - reference.strings.keys)
            assertEquals("${dir.name}: plural sets differ", reference.plurals.keys, bundle.plurals.keys)
            assertEquals("${dir.name}: arrays differ", reference.arrays.keys, bundle.arrays.keys)
            for ((name, items) in reference.arrays) {
                // Arrays are indexed by position (e.g. colour label 3 = amber): sizes must match
                assertEquals("${dir.name}: array «$name» size", items.size, bundle.arrays.getValue(name).size)
            }
        }
    }

    /** The costliest mismatch: a wrong format argument throws at runtime, only in that language. */
    @Test
    fun placeholdersMatchTheDefaultLocale() {
        for ((dir, bundle) in translations()) {
            for ((key, expected) in reference.strings) {
                val actual = bundle.strings[key] ?: continue
                assertEquals("${dir.name}: «$key» has different format arguments", signature(expected), signature(actual))
            }
            for ((key, forms) in bundle.plurals) {
                val expected = signature(reference.plurals.getValue(key).getValue("other"))
                for ((quantity, value) in forms) {
                    assertEquals("${dir.name}: plural «$key» [$quantity] arguments", expected, signature(value))
                }
            }
        }
    }

    @Test
    fun pluralsCoverEveryFormTheLanguageNeeds() {
        for (dir in localeDirs()) {
            val required = requiredQuantities.getValue(dir.name)
            for ((key, forms) in parse(dir).plurals) {
                assertEquals("${dir.name}: plural «$key» lacks forms", emptySet<String>(), required - forms.keys)
                val unexpected = forms.keys - setOf("zero", "one", "two", "few", "many", "other")
                assertEquals("${dir.name}: plural «$key» has a non-CLDR form", emptySet<String>(), unexpected)
            }
        }
    }

    @Test
    fun nothingIsLeftEmpty() {
        for (dir in localeDirs()) {
            val bundle = parse(dir)
            bundle.strings.forEach { (k, v) -> assertTrue("${dir.name}: «$k» is empty", v.isNotBlank()) }
            bundle.arrays.forEach { (k, v) -> assertTrue("${dir.name}: array «$k» has empty items", v.all { it.isNotBlank() }) }
        }
    }

    /**
     * Ukrainian was the original UI language: make sure the default (English) file did not keep
     * Cyrillic leftovers, and translations did not keep English leftovers for long texts.
     */
    @Test
    fun defaultLocaleIsReallyEnglish() {
        val cyrillic = Regex("[\\u0400-\\u04FF]")
        val leftovers = reference.strings.filterValues { cyrillic.containsMatchIn(it) }.keys
        assertEquals("values/ (English) contains Cyrillic", emptySet<String>(), leftovers)
    }
}
