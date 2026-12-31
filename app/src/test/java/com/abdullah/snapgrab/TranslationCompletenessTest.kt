package com.abdullah.snapgrab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Reads the two strings.xml files directly, so a gap shows up in the unit tests and not
 * only in lint: every English string has a Bengali one with the same placeholders, and
 * none of them is English copied across by mistake.
 */
class TranslationCompletenessTest {

    private val english = load("src/main/res/values/strings.xml")
    private val bengali = load("src/main/res/values-bn/strings.xml")

    /**
     * Strings that are the same in both languages on purpose: units and separators with
     * nothing to translate.
     */
    private val sameInBoth = setOf("settings_speed_kb", "settings_speed_mb", "downloads_filter_count")

    @Test
    fun `every english string has a bengali one`() {
        val missing = english.keys.filter { english.getValue(it).translatable } - bengali.keys
        assertTrue("Missing from values-bn: $missing", missing.isEmpty())
    }

    @Test
    fun `bengali has nothing english does not`() {
        val extra = bengali.keys - english.keys
        assertTrue("Only in values-bn (renamed or removed in values?): $extra", extra.isEmpty())
    }

    @Test
    fun `untranslatable strings are not copied into bengali`() {
        val copied = english.filterValues { !it.translatable }.keys.intersect(bengali.keys)
        assertTrue("translatable=\"false\" but also in values-bn: $copied", copied.isEmpty())
    }

    @Test
    fun `placeholders are the same in both languages`() {
        bengali.forEach { (name, bn) ->
            val en = english[name] ?: return@forEach
            en.texts.forEach { (quantity, text) ->
                val bnText = bn.texts[quantity] ?: bn.texts.getValue("other")
                assertEquals(
                    "Placeholders of $name${quantity.let { if (it.isEmpty()) "" else " ($it)" }}",
                    placeholders(text),
                    placeholders(bnText),
                )
            }
        }
    }

    @Test
    fun `no bengali string is english left as it was`() {
        val untranslated = bengali.filter { (name, bn) ->
            name !in sameInBoth && english[name]?.texts == bn.texts
        }.keys
        assertTrue("Same as English in values-bn: $untranslated", untranslated.isEmpty())
    }

    /** Bengali has two plural forms, and Android picks "one" for 0 and 1. */
    @Test
    fun `bengali plurals have both forms`() {
        bengali.filterValues { it.isPlural }.forEach { (name, bn) ->
            assertEquals("Quantities of $name", setOf("one", "other"), bn.texts.keys)
        }
    }

    /**
     * Words written straight into a screen never reach values-bn, and lint's HardcodedText
     * only looks at XML layouts, which this app has none of. Symbols (★) are fine.
     */
    @Test
    fun `screens take their words from string resources`() {
        val literal = Regex("""(\bText\(\s*(text\s*=\s*)?|contentDescription\s*=\s*)"[^"]*\p{L}""")
        val offenders = File("src/main/java").walkTopDown()
            .filter { it.extension == "kt" }
            .flatMap { file ->
                file.readLines().mapIndexedNotNull { i, line ->
                    "${file.name}:${i + 1}: ${line.trim()}".takeIf { literal.containsMatchIn(line) }
                }
            }
            .toList()
        assertTrue("Write these through strings.xml:\n${offenders.joinToString("\n")}", offenders.isEmpty())
    }

    private class Entry(val translatable: Boolean, val isPlural: Boolean, val texts: Map<String, String>)

    /** `%1$s`, `%2$d`, `%%`, in order of appearance and counted, ignoring position. */
    private fun placeholders(text: String): List<String> =
        PLACEHOLDER.findAll(text).map { it.value }.sorted().toList()

    private fun load(path: String): Map<String, Entry> {
        val file = File(path)
        assertTrue("Run from the app module: ${file.absolutePath} not found", file.exists())
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement
        val entries = linkedMapOf<String, Entry>()
        val children = root.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i) as? Element ?: continue
            val name = node.getAttribute("name")
            val translatable = node.getAttribute("translatable") != "false"
            when (node.tagName) {
                "string" -> entries[name] = Entry(translatable, false, mapOf("" to node.textContent))
                "plurals" -> {
                    val items = node.getElementsByTagName("item")
                    val texts = (0 until items.length).associate {
                        val item = items.item(it) as Element
                        item.getAttribute("quantity") to item.textContent
                    }
                    entries[name] = Entry(translatable, true, texts)
                }
            }
        }
        return entries
    }

    private companion object {
        val PLACEHOLDER = Regex("""%(\d+\$)?[sd]|%%""")
    }
}
