package tech.musxi.player.ui.account

import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tech.musxi.accounts.AccountRepository
import tech.musxi.accounts.AccountVerification
import tech.musxi.core.account.AccountCoordinator
import tech.musxi.core.account.AccountError
import tech.musxi.core.account.AccountPhase
import tech.musxi.core.account.AccountProfile
import tech.musxi.core.account.AccountState
import tech.musxi.core.account.Platform
import tech.musxi.player.design.DesignTestApplication
import tech.musxi.player.ui.me.meAccountRowOf
import tech.musxi.player.ui.theme.MusxiTheme

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi", application = DesignTestApplication::class)
class AccountReauthCompletionUiTest {
    @get:Rule val compose = createComposeRule()

    private fun accountState(
        platform: Platform,
        phase: AccountPhase,
        name: String? = null,
        error: AccountError? = null,
    ) = AccountState(
        platform = platform,
        phase = phase,
        profile = name?.let { AccountProfile(platform, "sample-$it", it) },
        error = error,
    )

    private fun showDetail(
        platform: Platform,
        state: AccountState,
        verification: AccountVerification? = null,
        actions: AccountPageActions = AccountPageActions(),
    ) {
        compose.setContent {
            MusxiTheme {
                AccountDetailPage(
                    platform = platform,
                    row = state.toRowUi(verification),
                    identity = meAccountRowOf(state),
                    dark = false,
                    actions = actions,
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()
    }

    private fun awaitDisconnected(repository: AccountRepository, vararg platforms: Platform) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (platforms.all { repository.states.value.getValue(it).phase == AccountPhase.DISCONNECTED }) {
                return
            }
            Thread.sleep(10)
        }
        error("Timed out waiting for ${platforms.toList()} to become DISCONNECTED: ${repository.states.value}")
    }

    private fun coordinatorOf(repository: AccountRepository): AccountCoordinator {
        val field = AccountRepository::class.java.getDeclaredField("coordinator")
        field.isAccessible = true
        return field.get(repository) as AccountCoordinator
    }

    @Test fun connectReturnsTrueOnceAndRejectsConcurrentAttemptForQqAndKugou() {
        val repository = AccountRepository(RuntimeEnvironment.getApplication())
        awaitDisconnected(repository, Platform.QQ, Platform.KUGOU)
        val viewModel = AccountViewModel(repository)

        listOf(Platform.QQ, Platform.KUGOU).forEach { platform ->
            assertTrue(viewModel.connect(platform) {})
            assertFalse(viewModel.connect(platform) {})
            assertFalse(viewModel.reauthenticateOfficial(platform) {})
            viewModel.cancel(platform)
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun reauthenticateOfficialReturnsTrueOnceAndRejectsConcurrentAttemptForQqAndKugou() {
        val repository = AccountRepository(RuntimeEnvironment.getApplication())
        awaitDisconnected(repository, Platform.QQ, Platform.KUGOU)
        val coordinator = coordinatorOf(repository)
        val viewModel = AccountViewModel(repository)

        listOf(Platform.QQ, Platform.KUGOU).forEach { platform ->
            val token = coordinator.begin(platform)
            assertTrue(coordinator.connected(platform, token, AccountProfile(platform, "id-7", "阿青")))
            shadowOf(Looper.getMainLooper()).idle()

            assertEquals(
                AccountPhase.CONNECTED,
                viewModel.state.value.rows.first { it.platform == platform }.phase,
            )
            assertTrue(viewModel.reauthenticateOfficial(platform) {})
            assertFalse(viewModel.reauthenticateOfficial(platform) {})
            assertFalse(viewModel.connect(platform) {})
            viewModel.cancel(platform)
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun connectedManageMenuOffersInPlaceRelogin() {
        val relogged = mutableListOf<Platform>()
        val reverified = mutableListOf<Platform>()
        val signedOut = mutableListOf<Platform>()
        showDetail(
            platform = Platform.QQ,
            state = accountState(Platform.QQ, AccountPhase.CONNECTED, name = "阿青"),
            actions = AccountPageActions(
                onRelogin = { relogged += it },
                onReverify = { reverified += it },
                onSignOut = { signedOut += it },
            ),
        )

        compose.onNodeWithText("阿青").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("重新验证").assertExists()
        compose.onNodeWithText("重新登录").assertExists()
        compose.onNodeWithText("退出登录").assertExists()

        compose.onNodeWithText("重新登录").performClick()
        compose.waitForIdle()
        assertEquals(listOf(Platform.QQ), relogged)
        assertTrue(reverified.isEmpty())
        assertTrue(signedOut.isEmpty())
    }

    @Test fun retryableErrorShowsSecondaryReloginButtonAndLastFailureNote() {
        val relogged = mutableListOf<Platform>()
        val retried = mutableListOf<Platform>()
        showDetail(
            platform = Platform.KUGOU,
            state = accountState(Platform.KUGOU, AccountPhase.RETRYABLE_ERROR, name = "阿青", error = null),
            verification = AccountVerification(
                lastFailure = AccountError.TIMEOUT,
                lastFailureAtEpochMs = 100L,
            ),
            actions = AccountPageActions(
                onRetry = { retried += it },
                onRelogin = { relogged += it },
            ),
        )

        compose.onNodeWithText("上次失败原因：确认超时，可重试").assertIsDisplayed()
        compose.onNodeWithText("仍无法恢复？重新登录")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        compose.waitForIdle()

        assertEquals(listOf(Platform.KUGOU), relogged)
        assertTrue(retried.isEmpty())
    }

    @Test fun connectedDisplaysRecentVerificationFailureAndClearsAfterNewerSuccess() {
        var verification by mutableStateOf(
            AccountVerification(
                lastVerifiedAtEpochMs = 100L,
                lastFailure = AccountError.NETWORK,
                lastFailureAtEpochMs = 200L,
            ),
        )
        val state = accountState(Platform.QQ, AccountPhase.CONNECTED, name = "阿青")
        compose.setContent {
            MusxiTheme {
                AccountDetailPage(
                    platform = Platform.QQ,
                    row = state.toRowUi(verification),
                    identity = meAccountRowOf(state),
                    dark = false,
                    actions = AccountPageActions(),
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("最近一次验证未完成：暂时无法验证").assertIsDisplayed()

        verification = AccountVerification(lastVerifiedAtEpochMs = 300L)
        compose.waitForIdle()
        compose.onNodeWithText("最近一次验证未完成：暂时无法验证").assertDoesNotExist()
    }

    @Test fun reauthRequiredDisplaysLastFailureNote() {
        showDetail(
            platform = Platform.NETEASE,
            state = accountState(Platform.NETEASE, AccountPhase.REAUTH_REQUIRED, error = AccountError.EXPIRED),
            verification = AccountVerification(
                lastFailure = AccountError.EXPIRED,
                lastFailureAtEpochMs = 100L,
            ),
        )
        compose.onNodeWithText("上次失败原因：需要重新登录").assertIsDisplayed()
    }

    @Test fun accountManageMenuOmitsReloginWhenCallbackIsNull() {
        compose.setContent {
            MusxiTheme {
                Box {
                    AccountManageMenu(
                        expanded = true,
                        title = "阿青",
                        subtitle = "QQ音乐",
                        onDismiss = {},
                        onReverify = {},
                        onSignOut = {},
                        onRelogin = null,
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("重新验证").assertExists()
        compose.onNodeWithText("退出登录").assertExists()
        compose.onNodeWithText("重新登录").assertDoesNotExist()
    }

    @Test fun accountScreenManageMenuOffersRelogin() {
        val relogged = mutableListOf<Platform>()
        val state = accountState(Platform.QQ, AccountPhase.CONNECTED, name = "阿青")
        compose.setContent {
            MusxiTheme {
                AccountScreen(
                    state = AccountUiState(rows = listOf(state.toRowUi())),
                    identities = listOf(meAccountRowOf(state)),
                    dark = false,
                    onConnect = {},
                    onCancel = {},
                    onRetry = {},
                    onRelogin = { relogged += it },
                    onReverify = {},
                    onSignOut = {},
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("阿青").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("重新登录").performClick()
        compose.waitForIdle()

        assertEquals(listOf(Platform.QQ), relogged)
    }
}
