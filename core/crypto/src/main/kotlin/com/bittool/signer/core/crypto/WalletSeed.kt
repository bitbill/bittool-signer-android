package com.bittool.signer.core.crypto

import com.bittool.signer.core.crypto.slip39.Slip39
import com.bittool.signer.core.model.SecretText
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The BIP32 seed a wallet's recovery phrase stands for, as the engine takes it (iOS `WalletSeed`, Revision 19): the
 * one seed entry of `SignerStore`, for signing and for everything `withSeed` covers (creating a wallet, the duplicate
 * check, resetting a password, completing setup, the identity signature). The engine never receives a phrase.
 */
interface WalletSeed {
    /**
     * A SLIP-39 single share gives its master secret (16 or 32 bytes: 32 or 64 lowercase hex characters, `Slip39.seedHex`,
     * printable-ASCII passphrase only); any other phrase its BIP39 PBKDF2-stretched 64-byte seed (128 characters,
     * [Bip39Seed]). The caller owns the inputs and wipes the result after building the engine request.
     */
    fun hex(mnemonic: SecretText, passphrase: SecretText): CharArray
}

/** [WalletSeed] over [Slip39] and the native [Bip39Seed]. */
@Singleton
class DefaultWalletSeed @Inject constructor(private val bip39: Bip39Seed) : WalletSeed {
    override fun hex(mnemonic: SecretText, passphrase: SecretText): CharArray =
        if (Slip39.isSingleShare(mnemonic)) Slip39.seedHex(mnemonic, passphrase) else bip39.hex(mnemonic, passphrase)
}
