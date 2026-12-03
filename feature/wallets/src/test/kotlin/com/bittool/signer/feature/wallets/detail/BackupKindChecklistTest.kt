package com.bittool.signer.feature.wallets.detail

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.bittool.signer.core.designsystem.component.rememberStatusToastState
import com.bittool.signer.core.designsystem.theme.SignerColors
import com.bittool.signer.core.designsystem.theme.SignerTheme
import com.bittool.signer.core.model.RecoveryPhraseKind
import com.bittool.signer.core.model.WalletBackupFacts
import com.bittool.signer.feature.wallets.WalletFixtures
import com.bittool.signer.feature.wallets.common.WalletIdentity
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * iOS Revision 19 `BackupKindChecklist` (brief 04 §5.2): under "Security" and above "Show Recovery Phrase", the wallet
 * page shows which backup the wallet comes from as three grey ticks — BIP39 or SLIP-39, and Passphrase — read by a
 * screen reader as one element. A wallet saved before 1.3.0 shows BIP39 with the passphrase unknown. The names are never
 * translated; the passphrase sentence is.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w400dp-h1600dp-xhdpi")
class BackupKindChecklistTest {
    @get:Rule
    val compose = createComposeRule()

    private fun showPage(backup: WalletBackupFacts?, dark: Boolean = false) {
        val walletId = WalletFixtures.readyId
        val state = WalletFixtures.state()
        compose.setContent {
            SignerTheme(darkTheme = dark, applySystemBarAppearance = false) {
                WalletDetailContent(
                    uiState = WalletDetailUiState(walletId = walletId, identity = WalletIdentity.of(state, walletId), backup = backup),
                    actions = WalletDetailActions(),
                    toast = rememberStatusToastState(),
                    onCopyFingerprint = {},
                    onRename = {},
                )
            }
        }
        compose.waitForIdle()
    }

    private fun description(): String =
        compose.onNodeWithTag("detail.backupKind").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()

    @Test
    fun aSlip39WalletWithAPassphrase() {
        showPage(WalletBackupFacts(RecoveryPhraseKind.Slip39, hasPassphrase = true))
        assertEquals("SLIP-39, With a passphrase", description())
        // One element: the names are drawn but not read one by one, and it is not a control.
        compose.onNodeWithText("SLIP-39").assertDoesNotExist()
        compose.onNodeWithTag("detail.backupKind").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Role))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Text))
    }

    @Test
    fun aBip39WalletWithoutAPassphrase() {
        showPage(WalletBackupFacts(RecoveryPhraseKind.Bip39, hasPassphrase = false))
        assertEquals("BIP39, No passphrase", description())
    }

    @Test
    fun aWalletFromBefore130IsBip39WithThePassphraseUnknown() {
        showPage(null)
        assertEquals("BIP39, Whether there is a passphrase shows after the password is entered once", description())
    }

    @Test
    fun itSitsBetweenTheHeadingAndTheButtons() {
        showPage(WalletBackupFacts(RecoveryPhraseKind.Slip39, hasPassphrase = true))
        val heading = compose.onNodeWithText("Security").fetchSemanticsNode().boundsInRoot
        val ticks = compose.onNodeWithTag("detail.backupKind").fetchSemanticsNode().boundsInRoot
        val button = compose.onNodeWithTag("detail.recoveryPhrase").fetchSemanticsNode().boundsInRoot
        assertTrue(heading.bottom <= ticks.top && ticks.bottom <= button.top, "Security, then the ticks, then the buttons")
    }

    @Test
    fun theTicksAreGreyNotTheAccentInLight() = assertGrey(dark = false)

    @Test
    fun theTicksAreGreyNotTheAccentInDark() = assertGrey(dark = true)

    private fun assertGrey(dark: Boolean) {
        val colors = if (dark) SignerColors.Dark else SignerColors.Light
        showPage(WalletBackupFacts(RecoveryPhraseKind.Slip39, hasPassphrase = true), dark)
        val pixels = compose.onNodeWithTag("detail.backupKind").captureToImage().toPixelMap()
        fun near(a: Color, b: Color) = abs(a.red - b.red) < 0.06f && abs(a.green - b.green) < 0.06f && abs(a.blue - b.blue) < 0.06f
        var grey = false
        var accent = false
        for (x in 0 until pixels.width) for (y in 0 until pixels.height) {
            val pixel = pixels[x, y]
            if (near(pixel, colors.secondaryLabel.compositeOver(colors.page))) grey = true
            if (near(pixel, colors.accent)) accent = true
        }
        assertTrue(grey, "drawn in the secondary label grey (dark=$dark)")
        assertFalse(accent, "not in the accent (dark=$dark)")
    }

    @Test
    fun thePassphraseSentenceIsTranslatedAndTheNamesAreNot() {
        RuntimeEnvironment.setQualifiers("+b+zh+Hans")
        val translated = ApplicationProvider.getApplicationContext<Context>().getString(com.bittool.signer.core.l10n.R.string.with_a_passphrase)
        assertFalse(translated == "With a passphrase", "zh-Hans has its own sentence")
        showPage(WalletBackupFacts(RecoveryPhraseKind.Slip39, hasPassphrase = true))
        assertEquals("SLIP-39, $translated", description())
    }
}

private fun Color.compositeOver(background: Color): Color {
    val a = alpha
    return Color(red * a + background.red * (1 - a), green * a + background.green * (1 - a), blue * a + background.blue * (1 - a))
}
