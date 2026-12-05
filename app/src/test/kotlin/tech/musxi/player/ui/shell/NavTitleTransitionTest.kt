package tech.musxi.player.ui.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tech.musxi.player.design.DesignTestApplication
import tech.musxi.player.ui.nav.NavStackHost
import tech.musxi.player.ui.nav.NavStackState
import tech.musxi.player.ui.nav.PageStack
import tech.musxi.player.ui.theme.MusxiTheme

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi", application = DesignTestApplication::class)
class NavTitleTransitionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun topBarTransitionCrossfadesAndSlidesBetweenPages() {
        val fg0 = TopBarTransition.foreground(0f)
        val ul0 = TopBarTransition.underlay(0f)
        assertEquals(1f, fg0.alpha, 0.001f)
        assertEquals(0f, fg0.translationXFraction, 0.001f)
        assertEquals(0f, ul0.alpha, 0.001f)
        assertEquals(-TopBarTransition.UnderlayShiftFraction, ul0.translationXFraction, 0.001f)

        val fg25 = TopBarTransition.foreground(0.25f)
        val ul25 = TopBarTransition.underlay(0.25f)
        assertTrue(fg25.alpha in 0.5f..0.7f)
        assertEquals(0f, ul25.alpha, 0.001f)

        val fg50 = TopBarTransition.foreground(0.5f)
        val ul50 = TopBarTransition.underlay(0.5f)
        assertTrue("Foreground alpha should stay positive at 0.5", fg50.alpha > 0.1f)
        assertTrue("Underlay alpha should enter by 0.5", ul50.alpha > 0.1f)
        assertTrue(fg50.translationXFraction > 0f)
        assertTrue(ul50.translationXFraction < 0f)

        val fg75 = TopBarTransition.foreground(0.75f)
        val ul75 = TopBarTransition.underlay(0.75f)
        assertEquals(0f, fg75.alpha, 0.001f)
        assertTrue(ul75.alpha > 0.5f)

        val fg1 = TopBarTransition.foreground(1f)
        val ul1 = TopBarTransition.underlay(1f)
        assertEquals(0f, fg1.alpha, 0.001f)
        assertEquals(1f, ul1.alpha, 0.001f)
        assertEquals(0f, ul1.translationXFraction, 0.001f)

        // Clamping outside 0..1
        assertEquals(1f, TopBarTransition.foreground(-0.4f).alpha, 0.001f)
        assertEquals(1f, TopBarTransition.underlay(1.5f).alpha, 0.001f)
        assertEquals(0.8f, TopBarTransition.combinedGlass(0.8f, 0.3f), 0.001f)
        assertEquals(1f, TopBarTransition.combinedGlass(0.9f, 1.4f), 0.001f)
    }

    @Test fun shellTopBarKeepsBothEntriesAcrossMidTransition() {
        lateinit var chrome: ScrollChrome
        lateinit var stack: NavStackState
        compose.setContent {
            MusxiTheme {
                chrome = remember { ScrollChrome() }
                val scope = rememberCoroutineScope()
                val holder = rememberSaveableStateHolder()
                stack = remember {
                    NavStackState(
                        scope = scope,
                        pageState = holder,
                        initialStack = PageStack.of("root").push("detail"),
                        initialExit = 0.5f,
                    )
                }
                CompositionLocalProvider(LocalScrollChrome provides chrome) {
                    Box(Modifier.fillMaxSize()) {
                        NavStackHost(stack) { key ->
                            val probe = rememberTitleProbe().apply { away = { true } }
                            if (key == "root") {
                                PageTopBar("曲库首页", probe, scrolled = { 48f })
                                Text("RootBody")
                            } else {
                                PageTopBar("歌单详情", probe, scrolled = { 48f })
                                Text("DetailBody")
                            }
                        }
                        ShellTopBar(chrome)
                    }
                }
            }
        }
        compose.waitForIdle()
        assertNotNull(chrome.bar)
        assertNotNull(chrome.underlayBar)
        assertEquals("歌单详情", chrome.bar?.title)
        assertEquals("曲库首页", chrome.underlayBar?.title)
        assertTrue(TopBarTransition.underlay(chrome.underlayBar!!.exit()).alpha > 0.1f)
        compose.onNodeWithText("歌单详情").assertIsDisplayed()
        // Underlay row stays out of accessibility tree until it becomes the top page.
        compose.onNodeWithText("曲库首页").assertDoesNotExist()

        compose.runOnUiThread { stack.pop() }
        compose.waitForIdle()
        assertEquals("曲库首页", chrome.bar?.title)
        assertNull(chrome.underlayBar)
        compose.onNodeWithText("曲库首页").assertIsDisplayed()
    }
}
