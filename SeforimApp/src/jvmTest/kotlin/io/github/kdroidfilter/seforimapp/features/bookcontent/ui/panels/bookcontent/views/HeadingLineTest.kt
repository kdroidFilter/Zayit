package io.github.kdroidfilter.seforimapp.features.bookcontent.ui.panels.bookcontent.views

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HeadingLineTest {
    @Test
    fun `only a line that is a heading is one`() {
        for (heading in listOf("<h1>בראשית</h1>", "<h4>א</h4>", "<H2 class=\"x\">דף ב.</H2>")) {
            assertTrue(isHeadingLine(heading), heading)
        }
        for (text in listOf("", "<h", "<hr>", "<b>א</b>", "text <h2>א</h2>", "<h7>א</h7>")) {
            assertFalse(isHeadingLine(text), text)
        }
    }
}
