package com.meteocool.app

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Every translation has every English string, with the same format arguments, and no string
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
    private val placeholderPattern = Regex("""%(\d+\$)?[sd]""")

    private fun strings(dir: File): Map<String, String> =
        dir.listFiles { f -> f.name.startsWith("strings") && f.extension == "xml" }.orEmpty()
            .flatMap { stringPattern.findAll(it.readText()).map { m -> m.groupValues[1] to m.groupValues[2] } }
            .toMap()

    private fun placeholders(value: String) = placeholderPattern.findAll(value).map { it.value }.sorted().toList()

    @Test
    fun everyLocaleMatchesEnglish() {
        val problems = mutableListOf<String>()
        var locales = 0
        for (base in resourceDirs) {
            val english = strings(File(base, "values"))
            assertTrue(english.isNotEmpty(), "no English strings in $base")
            base.listFiles { f -> f.isDirectory && f.name.startsWith("values-") }.orEmpty().sorted().forEach { dir ->
                val translated = strings(dir)
                if (translated.isEmpty()) return@forEach
                locales++
                for ((key, value) in english) {
                    val other = translated[key]
                    when {
                        other == null -> problems += "${dir.name}: missing $key"
                        placeholders(other) != placeholders(value) ->
                            problems += "${dir.name}: $key has ${placeholders(other)}, English ${placeholders(value)}"
                    }
                }
                (translated.keys - english.keys).forEach { problems += "${dir.name}: $it is not in English" }
            }
        }
        assertTrue(locales >= 2, "expected translations, found $locales")
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }
}
