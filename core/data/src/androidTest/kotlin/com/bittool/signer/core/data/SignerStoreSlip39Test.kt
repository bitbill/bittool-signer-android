package com.bittool.signer.core.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.bittool.signer.core.crypto.slip39.Slip39
import com.bittool.signer.core.data.DeviceStore.Companion.PASSWORD
import com.bittool.signer.core.data.doubles.PublicFixtures
import com.bittool.signer.core.data.doubles.asSecret
import com.bittool.signer.core.engine.EngineOperation
import com.bittool.signer.core.model.AppIssue
import com.bittool.signer.core.model.Chain
import com.bittool.signer.core.model.RecoveryPhraseKind
import com.bittool.signer.core.model.WalletBackupFacts
import com.bittool.signer.core.model.WalletId
import com.bittool.signer.core.model.json.parseJsonObject
import com.bittool.signer.core.model.json.str
import java.util.Base64
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Test
import org.junit.runner.RunWith

/**
 * iOS Revision 19 through the whole store on the device — the bundled engine, the production vault, `DefaultWalletSeed`
 * and the authenticated sidecar: iOS `SLIP39Tests.aSLIP39BackupImportsAsAWallet` (official SLIP-39 vector 1 with
 * passphrase "TREZOR" is the wallet with fingerprint 828ECAB2, and it signs) and `theBackupKindIsRecordedWithThePublicData`
 * (the wallet page's ticks are written with the public data, kept when the index is rebuilt, and filled in for a wallet
 * saved before 1.3.0 once its password is entered). Public vectors only.
 */
@RunWith(AndroidJUnit4::class)
class SignerStoreSlip39Test {
    private val slip39 = WalletBackupFacts(RecoveryPhraseKind.Slip39, hasPassphrase = true)
    private val bip39 = WalletBackupFacts(RecoveryPhraseKind.Bip39, hasPassphrase = false)

    private suspend fun DeviceStore.existing(phrase: String, passphrase: String): WalletId? =
        phrase.asSecret { words -> passphrase.asSecret { store.existingWallet(words, it) } }

    private fun DeviceStore.body(id: WalletId): String =
        Base64.getDecoder().decode(assertNotNull(parseJsonObject(sidecar(id).readText())?.str("body"))).decodeToString()

    /** The sidecar as 1.2.0 and earlier wrote it: the same index, no identity, no backup facts. */
    private suspend fun DeviceStore.makeLegacy(id: WalletId) {
        val index = assertNotNull(state.publicMetadata(id))
        val name = state.displayName(id)
        fixture.publicRepository.remove(id)
        fixture.publicRepository.save(index, id, name, fixture.publicDataKey())
        store.reload()
        assertNull(state.walletBackups[id], "not known until the password is entered")
    }

    @Test
    fun aSlip39BackupImportsAsAWallet() = DeviceStore.run {
        store.reload()
        // A passphrase that is not printable ASCII is refused before anything is derived (the import screen refuses it
        // first; this is the store's own check).
        val derivations = engine.invocationCount(EngineOperation.DerivePublicIndex)
        assertFailsWith<Slip39.SeedError.PassphraseNotAscii> { createWallet("Trezor", passphrase = "café", phrase = VECTOR_1) }
        assertEquals(derivations, engine.invocationCount(EngineOperation.DerivePublicIndex))
        assertTrue(state.wallets.isEmpty())

        // Typed loosely, it is stored as its normalized words; its fingerprint is the vector's master key's.
        val wallet = createWallet("Trezor", passphrase = "TREZOR", phrase = "  " + VECTOR_1.uppercase().replace(" ", "  \n"))
        assertEquals("828ECAB2", state.fingerprint(wallet.id))
        assertNotNull(state.walletIdentities[wallet.id], "the identity signature for the wallet-level pairing code")
        assertTrue(store.walletPairing(wallet.id).frames.isNotEmpty(), "and its wallet-level pairing code needs no password")
        assertEquals(slip39, state.walletBackups[wallet.id])

        // The same share and passphrase are recognised as this wallet; without the passphrase it is another wallet.
        assertEquals(wallet.id, existing(VECTOR_1, "TREZOR"))
        assertNull(existing(VECTOR_1, ""))
        assertFailsWith<AppIssue> { createWallet("Again", passphrase = "TREZOR", phrase = VECTOR_1) }
        assertEquals(1, state.wallets.size)

        // It signs: an EVM transfer from its first account, through the stored 20 words and the 16-byte master secret.
        val account = store.addresses(wallet.id, Chain.Evm, "standard", 0, 1).single()
        store.prepare(evmRequest(account.address, "828ecab2"))
        val task = assertNotNull(state.pendingTasks.singleOrNull(), "${state.matchingIssue}")
        assertEquals(wallet.id, task.walletId)
        sign(task.id)
        assertTrue(state.hasSignedResponse)

        // The share resets a forgotten password, and the wallet still opens with the new one.
        VECTOR_1.asSecret { words -> "TREZOR".asSecret { pass -> NEW_PASSWORD.asSecret { store.resetPassword(wallet.id, words, pass, it) } } }
        NEW_PASSWORD.asSecret { vault.unlock(wallet.id, it) }.use { secret ->
            assertEquals(VECTOR_1, String(secret.mnemonic.chars()), "the vault keeps the normalized words")
            assertEquals("TREZOR", String(secret.passphrase.chars()))
        }
    }

    @Test
    fun theBackupKindIsRecordedWithThePublicData() = DeviceStore.run {
        store.reload()
        // Saved by 1.3.0: recorded at once, in the authenticated body, naming no word and no passphrase.
        val trezor = createWallet("Trezor", passphrase = "TREZOR", phrase = VECTOR_1)
        assertEquals(slip39, state.walletBackups[trezor.id])
        val body = body(trezor.id)
        assertTrue(body.contains(""""backup":{"format":"slip39","hasPassphrase":true}"""), "sorted keys, beside khV2")
        assertFalse(body.contains("TREZOR") || body.contains("duckling"))
        // Kept when the index is rebuilt (unlike the identity signature).
        val index = assertNotNull(state.publicMetadata(trezor.id))
        fixture.publicRepository.save(index, trezor.id, null, fixture.publicDataKey())
        store.reload()
        assertEquals(slip39, state.walletBackups[trezor.id])
        assertFalse(state.hasWalletIdentity(trezor.id))

        // Saved before 1.3.0: filled in by each operation that opens the wallet with its password, and written.
        val old = createWallet("Old")
        makeLegacy(old.id)
        PASSWORD.asSecret { store.reveal(old.id, it) }.close()
        assertEquals(bip39, state.walletBackups[old.id])
        store.reload()
        assertEquals(bip39, state.walletBackups[old.id], "and it was written")

        makeLegacy(old.id)
        PASSWORD.asSecret { store.authorizeWalletIdentity(old.id, it) }
        assertEquals(bip39, state.walletBackups[old.id], "the identity signature's password")

        makeLegacy(old.id)
        store.prepare(PublicFixtures.evmRequest())
        sign(assertNotNull(state.pendingTasks.singleOrNull(), "${state.matchingIssue}").id)
        assertTrue(state.hasSignedResponse, "recording it does not disturb the signing session")
        assertEquals(bip39, state.walletBackups[old.id], "the signing password")

        makeLegacy(old.id)
        PublicFixtures.PHRASE.asSecret { words -> "".asSecret { pass -> NEW_PASSWORD.asSecret { store.resetPassword(old.id, words, pass, it) } } }
        assertEquals(bip39, state.walletBackups[old.id], "a password reset")
        store.reload()
        assertEquals(bip39, state.walletBackups[old.id])
    }

    @Test
    fun repairRecordsTheBackupKind() = DeviceStore.run {
        val wallet = makeStore(complete = false)
        assertNull(state.walletBackups[wallet.id])
        PASSWORD.asSecret { store.completeSetup(wallet.id, it) }
        assertEquals(bip39, state.walletBackups[wallet.id])
        assertTrue(body(wallet.id).contains(""""backup":{"format":"bip39","hasPassphrase":false}"""))
    }

    private fun evmRequest(address: String, fingerprint: String) = buildJsonObject {
        val base = PublicFixtures.evmRequest()
        for ((key, value) in base) {
            when (key) {
                "address" -> put(key, address)
                "masterFingerprint" -> put(key, fingerprint)
                else -> put(key, value)
            }
        }
    }

    companion object {
        /** Official SLIP-39 vector 1 (python-shamir-mnemonic `vectors.json`), a 128-bit single share. Public. */
        const val VECTOR_1 = "duckling enlarge academic academic agency result length solution fridge kidney coal piece deal husband " +
            "erode duke ajar critical decision keyboard"
        const val NEW_PASSWORD = "Another-Password2"
    }
}
