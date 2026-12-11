package com.meteocool.app

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Every translation has every English string and plural, with the same format arguments, and nothing
 * English doesn't have. Covers the shared UI strings and the Android widget strings.
 */
class StringResourcesTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }
        .firstOrNull { File(it, "settings.gradle.kts").exists() }
        ?: fail("repository root not found")

    private val resourceDirs = listOf(
        File(root, "composeApp/src/commonMain/composeResources"),
        File(root, "androidApp/src/main/res"),
    )

    private val stringPattern = Regex("""<string name="([^"]+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
    private val pluralsPattern = Regex("""<plurals name="([^"]+)"[^>]*>(.*?)</plurals>""", RegexOption.DOT_MATCHES_ALL)
    private val itemPattern = Regex("""<item quantity="([^"]+)"[^>]*>(.*?)</item>""", RegexOption.DOT_MATCHES_ALL)

    /**
     * A format specifier: optional position, flags, width, precision, conversion; `%%` included. No space
     * flag, so literal text like "100 % des" or "80% chance" is not read as a specifier.
     */
    // Compose resources do not unescape `%%`, so translators write a plain `%`.
    private val placeholderPattern = Regex("""%(\d+\$)?[-#+0,(]*\d*(\.\d+)?[a-zA-Z%]""")
    private val quantities = setOf("zero", "one", "two", "few", "many", "other")

    private class Resources(val strings: Map<String, String>, val plurals: Map<String, Map<String, String>>) {
        val isEmpty get() = strings.isEmpty() && plurals.isEmpty()
    }

    private fun stringFiles(dir: File): List<File> =
        dir.listFiles { f -> f.name.startsWith("strings") && f.extension == "xml" }.orEmpty().sorted()

    private fun resources(files: List<File>): Resources {
        val texts = files.map { it.readText() }
        return Resources(
            strings = texts.flatMap { text -> stringPattern.findAll(text).map { it.groupValues[1] to it.groupValues[2] } }.toMap(),
            plurals = texts.flatMap { text ->
                pluralsPattern.findAll(text).map { m ->
                    m.groupValues[1] to itemPattern.findAll(m.groupValues[2]).associate { it.groupValues[1] to it.groupValues[2] }
                }
            }.toMap(),
        )
    }

    private fun placeholders(value: String) = placeholderPattern.findAll(value).map { it.value }.sorted().toList()

    @Test
    fun everyLocaleMatchesEnglish() {
        val problems = mutableListOf<String>()
        for (base in resourceDirs) {
            val english = resources(stringFiles(File(base, "values")))
            assertTrue(!english.isEmpty, "no English strings in $base")
            var locales = 0
            base.listFiles { f -> f.isDirectory && f.name.startsWith("values-") }.orEmpty().sorted().forEach { dir ->
                // Qualifier folders without strings (values-night, values-v31) are not translations.
                val files = stringFiles(dir)
                if (files.isEmpty()) return@forEach
                locales++
                val name = "${base.name}/${dir.name}"
                val translated = resources(files)
                if (translated.isEmpty) {
                    problems += "$name: ${files.joinToString { it.name }} hold no strings"
                    return@forEach
                }
                checkStrings(name, english.strings, translated.strings, problems)
                checkPlurals(name, english.plurals, translated.plurals, problems)
            }
            assertTrue(locales >= 1, "expected at least one translation in $base")
        }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    /**
     * Compose resources show text as written: `\'` would appear with its backslash. Android's own
     * `res/values` needs the escape, so only the shared UI strings are checked.
     */
    @Test
    fun composeStringsHaveNoAndroidEscapes() {
        val composeResources = resourceDirs.first()
        val problems = composeResources.listFiles { f -> f.isDirectory && f.name.startsWith("values") }.orEmpty().sorted()
            .flatMap { dir -> stringFiles(dir).map { dir to it } }
            .flatMap { (dir, file) ->
                file.readLines().withIndex()
                    .filter { (_, line) -> "\\'" in line || "\\\"" in line }
                    .map { (index, _) -> "${dir.name}/${file.name}:${index + 1} has an Android escape (\\' or \\\")" }
            }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    private fun checkStrings(name: String, english: Map<String, String>, translated: Map<String, String>, problems: MutableList<String>) {
        for ((key, value) in english) {
            val other = translated[key]
            when {
                other == null -> problems += "$name: missing $key"
                placeholders(other) != placeholders(value) ->
                    problems += "$name: $key has ${placeholders(other)}, English ${placeholders(value)}"
            }
        }
        (translated.keys - english.keys).forEach { problems += "$name: $it is not in English" }
    }

    /**
     * Languages use different quantity sets (Polish has few and many, English has neither), so only
     * `other` is required. Each quantity may drop arguments ("one minute" needs no number) but must not
     * add any English doesn't use, and `other` carries exactly the English `other`'s arguments.
     */
    private fun checkPlurals(
        name: String,
        english: Map<String, Map<String, String>>,
        translated: Map<String, Map<String, String>>,
        problems: MutableList<String>,
    ) {
        for ((key, items) in english) {
            val other = translated[key]
            if (other == null) {
                problems += "$name: missing plurals $key"
                continue
            }
            val allowed = items.values.flatMap(::placeholders).toSet()
            (other.keys - quantities).forEach { problems += "$name: plurals $key has unknown quantity $it" }
            if ("other" !in other) problems += "$name: plurals $key has no other quantity"
            for ((quantity, value) in other) {
                (placeholders(value).toSet() - allowed).forEach { problems += "$name: plurals $key/$quantity has $it, not in English" }
            }
            val englishOther = items["other"]
            val translatedOther = other["other"]
            if (englishOther != null && translatedOther != null && placeholders(translatedOther) != placeholders(englishOther)) {
                problems += "$name: plurals $key/other has ${placeholders(translatedOther)}, English ${placeholders(englishOther)}"
            }
        }
        (translated.keys - english.keys).forEach { problems += "$name: plurals $it is not in English" }
    }
}
