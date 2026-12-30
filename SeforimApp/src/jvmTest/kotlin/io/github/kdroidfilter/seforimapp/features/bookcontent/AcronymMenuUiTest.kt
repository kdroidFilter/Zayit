package io.github.kdroidfilter.seforimapp.features.bookcontent

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.kdroidfilter.seforimapp.core.presentation.text.DiacriticsMode
import io.github.kdroidfilter.seforimapp.features.bookcontent.state.BookContentState
import io.github.kdroidfilter.seforimapp.features.bookcontent.state.BookTabUi
import io.github.kdroidfilter.seforimapp.framework.di.AppGraph
import io.github.kdroidfilter.seforimapp.framework.di.LocalAppGraph
import io.github.kdroidfilter.seforimapp.testAppGraph
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.databasesDir
import io.github.vinceglb.filekit.path
import io.mockk.every
import io.mockk.mockk
import org.jetbrains.jewel.intui.standalone.theme.IntUiTheme
import org.jetbrains.jewel.ui.component.Text
import java.io.File
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class AcronymMenuUiTest {
    @Test
    fun `a right click on an acronym tells what it stands for`() =
        runDesktopComposeUiTest(width = 700, height = 700) {
            val real = testAppGraph()
            // The menu holds the library's repository, whose DB the tests don't have
            val graph =
                mockk<AppGraph>(relaxed = true) {
                    every { selectionContext } returns real.selectionContext
                    every { highlightStore } returns real.highlightStore
                    every { appSettings } returns real.appSettings
                }
            val list = File(FileKit.databasesDir.path, "acronyms.json").apply { parentFile.mkdirs() }
            list.writeText("""{"ע\"ש": ["עיין שם", "ערב שבת", "על שם", "עולת שבת"]}""")
            try {
                setContent {
                    IntUiTheme(isDark = true) {
                        CompositionLocalProvider(LocalAppGraph provides graph, LocalLayoutDirection provides LayoutDirection.Rtl) {
                            BookTextMenus(BookContentState(tabId = "t"), {}, DiacriticsMode.All, BookTabUi()) {
                                SelectionContainer(Modifier.fillMaxSize().padding(80.dp)) { Text("וע״ש") }
                            }
                        }
                    }
                }
                onNodeWithText("וע״ש").performMouseInput { rightClick(center) }
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("ע״ש – עיין שם").fetchSemanticsNodes().isNotEmpty() }
                onNodeWithText("ע״ש – על שם").assertExists()
                onNodeWithText("ע״ש – עולת שבת").assertDoesNotExist()
                onNodeWithText("עוד פירושים").assertExists()
            } finally {
                list.delete()
            }
        }
}
