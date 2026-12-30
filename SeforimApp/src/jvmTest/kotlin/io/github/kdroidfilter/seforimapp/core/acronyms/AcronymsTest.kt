package io.github.kdroidfilter.seforimapp.core.acronyms

import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class AcronymsTest {
    private val dictionary =
        AcronymDictionary(
            mapOf(
                "ע\"ש" to listOf("עיין שם", "ערב שבת"),
                "שו\"ע" to listOf("שולחן ערוך"),
                "רמב\"ם" to listOf("רבנו משה בן מימון"),
                "ב\"ה" to listOf("ברוך הוא", "בית הלל"),
                "ה\"ה" to listOf("הוא הדין"),
            ),
        )

    private fun meaning(text: String) = dictionary.lookup(text)?.meanings?.first()

    @Test
    fun `every way of writing the gershayim finds the acronym`() {
        for (text in listOf("ע\"ש", "ע״ש", "ע''ש", "ע׳׳ש", " (ע״ש). ", "עַ״שׁ")) assertEquals("עיין שם", meaning(text), text)
    }

    @Test
    fun `joined letters are left out only when the word itself isn't known`() {
        assertEquals(AcronymMeanings("שו״ע", listOf("שולחן ערוך")), dictionary.lookup("ובשו״ע"))
        assertEquals("רבנו משה בן מימון", meaning("להרמב״ם"))
        assertEquals("ברוך הוא", meaning("ב״ה"))
    }

    @Test
    fun `a plain word, several words or an unknown acronym find nothing`() {
        for (text in listOf("", "שלום", "עש", "ע״ש שו״ע", "ק״ץ", "ו״ה", "\"")) assertNull(dictionary.lookup(text), text)
    }

    @Test
    fun `a missing or broken list offers nothing`() {
        val file = createTempDirectory().resolve("acronyms.json").toFile()
        assertNull(Acronyms.read(file))
        file.writeText("not json")
        assertNull(Acronyms.read(file))
        file.writeText("""{"ע\"ש": ["עיין שם"]}""")
        assertEquals(listOf("עיין שם"), assertNotNull(Acronyms.read(file)).lookup("ע״ש")?.meanings)
    }
}
