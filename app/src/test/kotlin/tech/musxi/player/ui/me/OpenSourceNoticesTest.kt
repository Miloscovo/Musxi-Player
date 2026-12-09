package tech.musxi.player.ui.me

import android.content.Context
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tech.musxi.player.design.DesignTestApplication
import tech.musxi.player.ui.theme.MusxiTheme

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h1500dp-xhdpi", application = DesignTestApplication::class)
class OpenSourceNoticesTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun catalogHasUniqueIdsValidEntriesAndReadableMergedLicenseAssets() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val ids = HashSet<String>()
        assertTrue("Catalog should not be empty", OpenSourceCatalog.isNotEmpty())
        assertNotNull("Kyant Shapes notice should be registered", openSourceEntryById("kyant-shapes"))

        for (entry in OpenSourceCatalog) {
            assertTrue("Duplicate entry id: ${entry.id}", ids.add(entry.id))
            assertTrue("Blank name for ${entry.id}", entry.name.isNotBlank())
            assertTrue("Blank author for ${entry.id}", entry.author.isNotBlank())
            assertTrue("Blank license for ${entry.id}", entry.license.isNotBlank())
            assertTrue("Blank summary for ${entry.id}", entry.summary.isNotBlank())
            assertTrue("Blank fallback for ${entry.id}", entry.fallbackNotice.isNotBlank())
            val homepage = entry.homepageUrl
            if (homepage != null) {
                assertTrue("Untrusted homepage for ${entry.id}: $homepage", isTrustedOpenSourceUrl(homepage))
            }
            val path = entry.licenseAssetPath
            assertNotNull("Missing asset path for ${entry.id}", path)
            val text = context.assets.open(path!!).bufferedReader().use { it.readText() }
            assertTrue("Empty license asset $path for ${entry.id}", text.isNotBlank())
            entry.noticeAssetPath?.let { notice ->
                assertTrue("Empty notice $notice for ${entry.id}", context.assets.open(notice).bufferedReader().use { it.readText().isNotBlank() })
            }
        }
    }

    @Test
    fun trustedUrlFilterRejectsUntrustedOrInsecureLinks() {
        assertTrue(isTrustedOpenSourceUrl("https://github.com/chrisbanes/haze"))
        assertFalse(isTrustedOpenSourceUrl("http://github.com/chrisbanes/haze"))
        assertFalse(isTrustedOpenSourceUrl("https://github.com/chrisbanes/haze?evil=1"))
        assertFalse(isTrustedOpenSourceUrl("https://evil.example.com/"))
        assertFalse(isTrustedOpenSourceUrl("javascript:alert(1)"))
    }

    @Test
    fun noticesListRendersCategoriesAndReportsSelectedEntry() {
        val selected = mutableListOf<OpenSourceEntry>()
        compose.setContent {
            MusxiTheme {
                OpenSourceLicensesPage(
                    onSelectEntry = { selected += it },
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()

        for (category in OpenSourceCategory.entries) {
            compose.onNodeWithText(category.title).performScrollTo().assertExists()
        }
        compose.onNodeWithText("Backdrop").performScrollTo().performClick()
        assertEquals(listOf("backdrop"), selected.map { it.id })
    }

    @Test
    fun licenseDetailLoadsPackagedAssetTextAndOpensTrustedHomepage() {
        val entry = openSourceEntryById("kugou-api")!!
        val openedUrls = mutableListOf<String>()
        compose.setContent {
            MusxiTheme {
                OpenSourceLicenseDetailPage(
                    entry = entry,
                    onBack = {},
                    onOpenUrl = { openedUrls += it },
                )
            }
        }
        compose.waitUntil(timeoutMillis = 5_000L) {
            compose.onAllNodesWithText("Musxi Player KuGou Android Login PoC", substring = true, useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }

        compose.onNodeWithText("KuGouMusicApi").assertExists()
        compose.onNodeWithText("Musxi Player KuGou Android Login PoC", substring = true, useUnmergedTree = true).assertExists()
        compose.onNodeWithText("MIT License", substring = true, useUnmergedTree = true).assertExists()
        compose.onNodeWithText("访问项目主页").performScrollTo().performClick()
        assertEquals(listOf("https://github.com/MakcRe/KuGouMusicApi"), openedUrls)
    }
}
