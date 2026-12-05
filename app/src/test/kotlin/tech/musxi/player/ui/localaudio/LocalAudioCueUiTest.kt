package tech.musxi.player.ui.localaudio

import android.content.Intent
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tech.musxi.core.localaudio.CueAssociationStatus
import tech.musxi.core.localaudio.CueAudioCandidate
import tech.musxi.core.localaudio.CueImportPreview
import tech.musxi.core.localaudio.CueIssue
import tech.musxi.core.localaudio.CueIssueCode
import tech.musxi.core.localaudio.CuePreviewError
import tech.musxi.core.localaudio.CuePreviewIssue
import tech.musxi.core.localaudio.CuePreviewIssueCode
import tech.musxi.core.localaudio.CuePreviewPlanner
import tech.musxi.core.localaudio.CuePreviewState
import tech.musxi.core.localaudio.CueSheetParser
import tech.musxi.core.localaudio.LocalAudioError
import tech.musxi.core.localaudio.LocalAudioFailure
import tech.musxi.core.localaudio.LocalImportMode
import tech.musxi.player.design.DesignTestApplication
import tech.musxi.player.ui.theme.Accent
import tech.musxi.player.ui.theme.MusxiTheme
import tech.musxi.player.ui.theme.ThemeMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi", application = DesignTestApplication::class)
class LocalAudioCueUiTest {
    @get:Rule val compose = createComposeRule()

    private val singleFlacCueBytes = """
        TITLE "Album One"
        PERFORMER "Artist A"
        FILE "album.flac" WAVE
          TRACK 01 AUDIO
            TITLE "First Track"
            INDEX 01 00:00:00
          TRACK 02 AUDIO
            TITLE "Second Track"
            INDEX 01 03:20:00
    """.trimIndent().toByteArray(Charsets.UTF_8)

    private val multiFileCueBytes = """
        FILE "disc1.flac" WAVE
          TRACK 01 AUDIO
            TITLE "One"
            INDEX 01 00:00:00
        FILE "disc2.flac" WAVE
          TRACK 02 AUDIO
            TITLE "Two"
            INDEX 01 00:00:00
    """.trimIndent().toByteArray(Charsets.UTF_8)

    private fun validCandidate(index: Int, name: String = "album.flac"): CueAudioCandidate = CueAudioCandidate(
        index = index,
        name = name,
        sampleRate = 44_100,
        totalSamples = 44_100L * 400L,
        channels = 2,
        bitsPerSample = 16,
    )

    private fun invalidCandidate(index: Int, name: String = "broken.mp3"): CueAudioCandidate = CueAudioCandidate(
        index = index,
        name = name,
        error = CuePreviewError.UNSUPPORTED_AUDIO,
    )

    private fun planSingle(
        candidates: List<CueAudioCandidate>,
        bindings: Map<Int, Int> = emptyMap(),
    ): CueImportPreview = CuePreviewPlanner.plan(
        sheet = CueSheetParser.parse(singleFlacCueBytes),
        candidates = candidates,
        bindings = bindings,
    )

    @Test fun allCueErrorAndIssueEnumsMapToFriendlyChineseCopy() {
        CuePreviewError.entries.forEach { err ->
            val msg = cuePreviewErrorText(err)
            assertTrue("Blank error text for $err", msg.isNotBlank())
            assertFalse("Raw enum leaked in $msg", msg.contains(err.name))
        }
        CueIssueCode.entries.forEach { code ->
            val msg = cueParseIssueText(CueIssue(code, line = 4))
            assertTrue("Blank parse issue text for $code", msg.isNotBlank())
            assertTrue(msg.startsWith("第 4 行："))
            assertFalse("Raw enum leaked in $msg", msg.contains(code.name))
        }
        CuePreviewIssueCode.entries.forEach { code ->
            val msg = cuePreviewIssueText(CuePreviewIssue(code, trackNumber = 2))
            assertTrue("Blank preview issue text for $code", msg.isNotBlank())
            assertFalse("Raw enum leaked in $msg", msg.contains(code.name))
        }
        CueAssociationStatus.entries.forEach { status ->
            val msg = cueAssociationStatusText(status)
            assertTrue("Blank status text for $status", msg.isNotBlank())
            assertFalse("Raw enum leaked in $msg", msg.contains(status.name))
        }
    }

    @Test fun canCommitCuePreviewRejectsIncompleteAndMultiFileStates() {
        val readyPreview = planSingle(listOf(validCandidate(0)))
        assertTrue(canCommitCuePreview(CuePreviewState(revision = 1, completed = true, preview = readyPreview)))
        assertFalse(canCommitCuePreview(CuePreviewState(revision = 1, running = true, preview = readyPreview)))
        assertFalse(canCommitCuePreview(CuePreviewState(revision = 1, completed = true, preview = readyPreview, error = CuePreviewError.READ_FAILED)))

        val missingPreview = planSingle(emptyList())
        assertFalse(canCommitCuePreview(CuePreviewState(revision = 1, completed = true, preview = missingPreview)))

        val multiSheet = CueSheetParser.parse(multiFileCueBytes)
        val multiPreview = CuePreviewPlanner.plan(
            multiSheet,
            listOf(validCandidate(0, "disc1.flac"), validCandidate(1, "disc2.flac")),
        )
        assertFalse(canCommitCuePreview(CuePreviewState(revision = 1, completed = true, preview = multiPreview)))
    }

    @Test fun cueImportResultNoticeCoversSuccessAndFailureCodes() {
        val ok = cueImportResultNotice(Result.success(listOf(localItem(1, "T1"), localItem(2, "T2"))), LocalImportMode.COPY)
        assertTrue(ok.contains("2 首"))
        assertTrue(ok.contains("复制"))

        val stale = cueImportResultNotice(Result.failure(LocalAudioFailure(LocalAudioError.STALE_STATE)), LocalImportMode.COPY)
        assertTrue(stale.contains("刷新预览"))

        val changed = cueImportResultNotice(Result.failure(LocalAudioFailure(LocalAudioError.SOURCE_CHANGED)), LocalImportMode.COPY)
        assertTrue(changed.contains("重新选择"))

        val unsupported = cueImportResultNotice(Result.failure(LocalAudioFailure(LocalAudioError.UNSUPPORTED_AUDIO)), LocalImportMode.COPY)
        assertTrue(unsupported.contains("单 FLAC"))

        val limit = cueImportResultNotice(Result.failure(LocalAudioFailure(LocalAudioError.LIMIT_REACHED)), LocalImportMode.COPY)
        assertTrue(limit.contains("上限"))
    }

    @Test fun dialogBlocksCommitWhenMissingAudioAndPromptsToPickFlac() {
        val missingPreview = planSingle(emptyList())
        var picked = 0
        compose.setContent {
            MusxiTheme(accent = Accent.MIST, mode = ThemeMode.LIGHT) {
                LocalCueImportDialog(
                    visible = true,
                    previewState = CuePreviewState(revision = 1, completed = true, preview = missingPreview),
                    hasAudioSelection = false,
                    audioCount = 0,
                    mode = LocalImportMode.COPY,
                    importing = false,
                    onPickCue = {},
                    onPickAudio = { picked++ },
                    onBindFile = { _, _ -> },
                    onToggleMode = {},
                    onRefreshPreview = {},
                    onDismiss = {},
                    onConfirm = {},
                )
            }
        }
        compose.onNodeWithText("选择 FLAC 文件").assertExists()
        compose.onNodeWithText("待选择 FLAC").assertExists().performClick()
        assertEquals(1, picked)
        compose.onNodeWithText("导入（2 首）").assertIsNotEnabled()
    }

    @Test fun cueAudioPickerShowsAllFileTypesForOemFlacCompatibility() {
        val intent = pickerIntentFor(PickTarget(PickKind.IMPORT_CUE_AUDIO, id = "folder-1"))
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, intent.action)
        assertEquals("*/*", intent.type)
        assertNull(intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES))
        assertTrue(intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
        assertTrue((intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
        assertTrue((intent.flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION) != 0)
    }

    @Test fun dialogAllowsManualBindingForAmbiguousCandidatesAndBlocksInvalidCandidate() {
        val ambiguousPreview = planSingle(
            listOf(validCandidate(0, "album.flac"), invalidCandidate(1, "album.flac")),
        )
        var bound: Pair<Int, Int>? = null
        compose.setContent {
            MusxiTheme(accent = Accent.MIST, mode = ThemeMode.LIGHT) {
                LocalCueImportDialog(
                    visible = true,
                    previewState = CuePreviewState(revision = 2, completed = true, preview = ambiguousPreview),
                    hasAudioSelection = true,
                    audioCount = 2,
                    mode = LocalImportMode.COPY,
                    importing = false,
                    onPickCue = {},
                    onPickAudio = {},
                    onBindFile = { f, c -> bound = f to c },
                    onToggleMode = {},
                    onRefreshPreview = {},
                    onDismiss = {},
                    onConfirm = {},
                )
            }
        }
        compose.onNodeWithText("需手动选择").assertExists()
        compose.onNodeWithText("仅支持 FLAC 整轨音频文件").assertIsNotEnabled()
        compose.onNodeWithText("44.1 kHz · 16 bit · 立体声 · 6:40").performClick()
        assertEquals(0 to 0, bound)
    }

    @Test fun dialogEnablesCommitWhenSingleFlacPreviewIsReady() {
        val readyPreview = planSingle(listOf(validCandidate(0)))
        var confirmed = 0
        compose.setContent {
            MusxiTheme(accent = Accent.MIST, mode = ThemeMode.DARK) {
                LocalCueImportDialog(
                    visible = true,
                    previewState = CuePreviewState(revision = 3, completed = true, preview = readyPreview),
                    hasAudioSelection = true,
                    audioCount = 1,
                    mode = LocalImportMode.COPY,
                    importing = false,
                    onPickCue = {},
                    onPickAudio = {},
                    onBindFile = { _, _ -> },
                    onToggleMode = {},
                    onRefreshPreview = {},
                    onDismiss = {},
                    onConfirm = { confirmed++ },
                )
            }
        }
        compose.onNodeWithText("01. First Track").assertExists()
        compose.onNodeWithText("02. Second Track").assertExists()
        compose.onNodeWithText("导入（2 首）").assertIsEnabled().performClick()
        assertEquals(1, confirmed)
    }
}
