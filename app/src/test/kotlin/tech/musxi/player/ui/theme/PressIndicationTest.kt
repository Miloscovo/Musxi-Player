package tech.musxi.player.ui.theme

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.down
import androidx.compose.ui.test.up
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tech.musxi.player.design.DesignTestApplication

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi", application = DesignTestApplication::class)
class PressIndicationTest {
    @get:Rule val compose = createComposeRule()

    @Test fun musxiThemeProvidesPressIndicationInLightAndDark() {
        var lightIsPress = false
        var darkIsPress = false
        compose.setContent {
            MusxiTheme(mode = ThemeMode.LIGHT) {
                lightIsPress = LocalIndication.current is MusxiPressIndication
            }
            MusxiTheme(mode = ThemeMode.DARK) {
                darkIsPress = LocalIndication.current is MusxiPressIndication
            }
        }
        compose.waitForIdle()
        assertTrue("Expected MusxiPressIndication in light theme", lightIsPress)
        assertTrue("Expected MusxiPressIndication in dark theme", darkIsPress)
    }

    @Test fun pressAndReleaseUnderMusxiThemeCompletesCleanly() {
        var clicks = 0
        compose.setContent {
            MusxiTheme(mode = ThemeMode.LIGHT) {
                SampleRow { clicks++ }
            }
        }
        compose.onNodeWithText("按下反馈测试").assertIsDisplayed().performTouchInput {
            down(center)
            advanceEventTime(100)
            up()
        }
        compose.waitForIdle()
        assertTrue("Expected click to fire on release", clicks == 1)
    }
}

@Composable
private fun SampleRow(onClick: () -> Unit) {
    Box(Modifier.size(width = 160.dp, height = 48.dp).clickable(onClick = onClick)) {
        Text("按下反馈测试")
    }
}
