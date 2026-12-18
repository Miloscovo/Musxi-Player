package tech.musxi.player.ui.me

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.test.assertCountEquals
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
    fun licenseSummaryAndFamilyCoverEveryCatalogLicense() {
        for (entry in OpenSourceCatalog) {
            assertTrue(
                "Missing Chinese summary for ${entry.id} (${entry.license})",
                licenseSummaryZh(entry.license) != LicenseSummaryFallback,
            )
            assertTrue(
                "Unexpected OTHER license family for ${entry.id} (${entry.license})",
                licenseFamily(entry.license) != LicenseFamily.OTHER,
            )
        }
        assertEquals("允许自由使用、修改与分发，需保留版权与声明。", licenseSummaryZh("Apache-2.0"))
        assertEquals("宽松许可，允许自由使用与修改，需保留版权声明。", licenseSummaryZh("MIT"))
        assertEquals("强传染性自由软件许可，衍生作品需以同协议开源。", licenseSummaryZh("GPL-3.0-only"))
        assertEquals(LicenseFamily.APACHE, licenseFamily("Apache-2.0 / BSD-3-Clause"))
        assertEquals(LicenseFamily.PERMISSIVE, licenseFamily("MIT"))
        assertEquals(LicenseFamily.GPL, licenseFamily("GPL-3.0-or-later"))
    }

    @Test
    fun noticesListExpandsInPlaceAndOpensLicenseOnRequest() {
        val selected = mutableListOf<OpenSourceEntry>()
        val opened = mutableListOf<String>()
        compose.setContent {
            MusxiTheme {
                OpenSourceLicensesPage(
                    onSelectEntry = { selected += it },
                    onBack = {},
                    onOpenUrl = { opened += it },
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText(openSourceCountText()).assertExists()
        for (category in OpenSourceCategory.entries) {
            compose.onNodeWithText(category.title).performScrollTo().assertExists()
        }

        compose.onNodeWithText("Backdrop").performScrollTo().performClick()
        compose.waitForIdle()
        assertTrue("Expanding in place should not navigate immediately", selected.isEmpty())
        compose.onNodeWithText(licenseSummaryZh("Apache-2.0")).performScrollTo().assertExists()
        compose.onAllNodesWithText("Kyant").assertCountEquals(1)

        compose.onNodeWithText("查看许可原文").performScrollTo().performClick()
        assertEquals(listOf("backdrop"), selected.map { it.id })

        compose.onNodeWithText("Haze").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onAllNodesWithText("Kyant").assertCountEquals(0)
        compose.onNodeWithText("Chris Banes").performScrollTo().assertExists()
        compose.onAllNodesWithText("查看许可原文").assertCountEquals(1)

        compose.onNodeWithText("访问主页").performScrollTo().performClick()
        assertEquals(listOf("https://github.com/chrisbanes/haze"), opened)

        compose.onNodeWithText("MeiloX").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("查看致谢说明").performScrollTo().assertExists()
        compose.onAllNodesWithText("查看许可原文").assertCountEquals(0)
        compose.onNodeWithText("查看致谢说明").performScrollTo().performClick()
        assertEquals("meilox", selected.last().id)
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
        compose.onNodeWithText("项目声明 / NOTICE").assertExists()
        compose.onNodeWithText("完整许可原文").assertExists()
        compose.onNodeWithText("Musxi Player KuGou Android Login PoC", substring = true, useUnmergedTree = true).assertExists()
        compose.onNodeWithText("MIT License", substring = true, useUnmergedTree = true).assertExists()

        compose.onNodeWithText("复制原文").performScrollTo().performClick()
        compose.waitForIdle()
        val clipboard = ApplicationProvider.getApplicationContext<Context>()
            .getSystemService(ClipboardManager::class.java)
        val copiedText = clipboard.primaryClip!!.getItemAt(0).text.toString()
        assertTrue("Copied license text should include MIT License", "MIT License" in copiedText)
        assertFalse(
            "Copied license text should exclude NOTICE header",
            "Musxi Player KuGou Android Login PoC" in copiedText,
        )

        compose.onNodeWithText("访问项目主页").performScrollTo().performClick()
        assertEquals(listOf("https://github.com/MakcRe/KuGouMusicApi"), openedUrls)
    }

    @Test
    fun designReferenceDetailShowsAcknowledgmentWithoutFullLicense() {
        val entry = openSourceEntryById("meilox")!!
        compose.setContent {
            MusxiTheme {
                OpenSourceLicenseDetailPage(
                    entry = entry,
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("致谢说明").assertExists()
        compose.onNodeWithText(entry.fallbackNotice).assertExists()
        compose.onAllNodesWithText("完整许可原文").assertCountEquals(0)
        compose.onAllNodesWithText("复制原文").assertCountEquals(0)
        compose.onAllNodesWithText("GNU GENERAL PUBLIC LICENSE", substring = true, useUnmergedTree = true)
            .assertCountEquals(0)
    }
}
