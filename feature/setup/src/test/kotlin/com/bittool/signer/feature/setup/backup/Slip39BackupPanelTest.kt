package com.bittool.signer.feature.setup.backup

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.assert
import com.bittool.signer.core.l10n.R as L10n
import com.bittool.signer.core.security.testing.FakeRecoverySessionFactory
import com.bittool.signer.feature.setup.Phrases
import com.bittool.signer.feature.setup.SetupTestHost
import com.bittool.signer.feature.setup.flow.RecoveryWords
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * iOS Revision 19 (brief 04 §6): the Recovery Phrase page of a SLIP-39 wallet. The note card under Words / QR Code on
 * both tabs, no recovery cards, "Passphrase · back up separately" and the SLIP-39 QR note, and seven security tips
 * (no recovery cards; the passphrase tip names a Trezor hidden wallet). A BIP39 wallet's page is unchanged.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h2400dp-xhdpi")
class Slip39BackupPanelTest {
    @get:Rule
    val compose = createComposeRule()

    private val factory = FakeRecoverySessionFactory()

    private fun show(words: String, passphrase: String = "") {
        compose.setContent {
            SetupTestHost(factory) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    RecoveryBackupPanel(RecoveryWords(words.split(' ')), displayedPassphrase = passphrase, hasPassphrase = passphrase.isNotEmpty())
                }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun aSlip39ShareHasTheNoteNoCardsAndItsOwnPassphraseWording() {
        show(SLIP39_VECTOR_1, passphrase = "TREZOR")
        compose.onNodeWithTag("backup.slip39Note").assert(hasText("SLIP-39 backup", substring = true))
            .assert(hasText("Only a wallet that supports SLIP-39 can restore it", substring = true))
        compose.onNodeWithTag("backup.cards").assertDoesNotExist()
        compose.onNodeWithTag("recovery.reveal").performScrollTo().performClick()
        compose.onNodeWithText("Passphrase · back up separately").assertExists()
        compose.onNodeWithText("BIP39 passphrase · back up separately").assertDoesNotExist()

        compose.onNodeWithText("QR Code").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("backup.slip39Note").assertExists()
        compose.onNodeWithText("It contains the 20 words only. Your passphrase is not included", substring = true).assertExists()
        compose.onNodeWithText("Your BIP39 passphrase", substring = true).assertDoesNotExist()
    }

    @Test
    fun aBip39PhraseIsUnchanged() {
        show(Phrases.VECTOR_12, passphrase = "Public alternate test wallet")
        compose.onNodeWithTag("backup.slip39Note").assertDoesNotExist()
        compose.onNodeWithTag("backup.cards").assertExists()
        compose.onNodeWithTag("recovery.reveal").performScrollTo().performClick()
        compose.onNodeWithText("BIP39 passphrase · back up separately").assertExists()
        compose.onNodeWithText("QR Code").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Your BIP39 passphrase is not included", substring = true).assertExists()
    }

    @Test
    fun theSlip39TipsDropTheCardsAndNameATrezorHiddenWallet() {
        assertEquals(8, SecurityTips.size)
        assertEquals(7, Slip39SecurityTips.size)
        assertFalse(Slip39SecurityTips.any { it.id == "rectangle.split.3x1" }, "no recovery cards")
        val key = Slip39SecurityTips.single { it.id == "key" }
        assertEquals(L10n.string.back_up_the_passphrase_separately, key.title)
        assertEquals(L10n.string.if_this_wallet_uses_a_passphrase_a_trezor_hidden_wallet, key.detail)
        // The other six, in the same order.
        assertEquals(SecurityTips.filter { it.id != "rectangle.split.3x1" && it.id != "key" }, Slip39SecurityTips.filter { it.id != "key" })
        assertEquals(SecurityTips.filter { it.id != "rectangle.split.3x1" }.map { it.id }, Slip39SecurityTips.map { it.id })

        show(SLIP39_VECTOR_1)
        compose.onNodeWithTag("backup.tips").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Back up the passphrase separately").assertExists()
        compose.onNodeWithText("If this wallet uses a passphrase (a Trezor hidden wallet)", substring = true).assertExists()
        compose.onNodeWithText("Recovery cards: any two restore").assertDoesNotExist()
        compose.onNodeWithText("Write it on paper").assertExists()
    }

    private companion object {
        /** Official SLIP-39 vector 1 (python-shamir-mnemonic `vectors.json`). Public. */
        const val SLIP39_VECTOR_1 = "duckling enlarge academic academic agency result length solution fridge kidney coal piece deal " +
            "husband erode duke ajar critical decision keyboard"
    }
}
