package ru.agimate.mobile.core.ui.text

import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Lint покрывает только androidApp-шелл: у KMP-модуля `:shared` своей lint-задачи нет, поэтому
 * `MissingTranslation` по его ресурсам не отрабатывает. Этот тест закрывает ту же дыру: набор
 * переводимых ключей в базовых ресурсах и в `values-ru` обязан совпадать в обе стороны.
 */
class TranslationParityTest {

    @Test
    fun `russian resources cover every translatable base key`() {
        val base = translatableKeys("src/commonMain/composeResources/values/strings.xml")
        val ru = translatableKeys("src/commonMain/composeResources/values-ru/strings.xml")

        val missingInRu = (base - ru).sorted()
        val extraInRu = (ru - base).sorted()

        assertTrue(
            "values-ru/strings.xml missing translatable keys: $missingInRu",
            missingInRu.isEmpty(),
        )
        assertTrue(
            "values-ru/strings.xml has keys absent or non-translatable in values/strings.xml: " +
                "$extraInRu",
            extraInRu.isEmpty(),
        )
    }

    private fun translatableKeys(relativePath: String): Set<String> {
        // Рабочий каталог хост-тестов — каталог модуля `:shared`, но на всякий случай ищем и от корня.
        val file = listOf(
            File(relativePath),
            File("shared/$relativePath"),
        ).firstOrNull { it.exists() }
            ?: error("$relativePath не найден от ${File(".").absolutePath}")

        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val resources = document.documentElement.childNodes
        val keys = mutableSetOf<String>()
        for (i in 0 until resources.length) {
            val node = resources.item(i)
            if (node !is Element) continue
            if (node.tagName !in TRANSLATABLE_TAGS) continue
            if (node.getAttribute("translatable") == "false") continue
            val name = node.getAttribute("name")
            check(name.isNotEmpty()) { "$relativePath: ${node.tagName} без name" }
            keys += name
        }
        return keys
    }

    private companion object {
        val TRANSLATABLE_TAGS = setOf("string", "plurals", "string-array")
    }
}
