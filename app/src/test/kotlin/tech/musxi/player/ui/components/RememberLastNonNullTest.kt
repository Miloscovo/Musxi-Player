package tech.musxi.player.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import androidx.compose.ui.test.junit4.v2.createComposeRule
import tech.musxi.player.design.DesignTestApplication

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi", application = DesignTestApplication::class)
class RememberLastNonNullTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun retainsLastNonNullAcrossNullAndUpdatesOnNewValue() {
        var input by mutableStateOf<String?>(null)
        var observed: String? = "initial"

        compose.setContent {
            observed = rememberLastNonNull(input)
        }
        compose.waitForIdle()
        assertNull(observed)

        input = "first"
        compose.waitForIdle()
        assertEquals("first", observed)

        input = null
        compose.waitForIdle()
        assertEquals("first", observed)

        input = "second"
        compose.waitForIdle()
        assertEquals("second", observed)
    }
}
