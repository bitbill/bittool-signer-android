package com.bittool.signer.core.crypto.slip39

import com.bittool.signer.core.model.RecoveryPhraseKind
import com.bittool.signer.core.model.SecretText
import com.bittool.signer.core.model.WalletBackupFacts

/**
 * Which kind of backup [phrase] is, told from the words themselves (iOS `RecoveryPhraseKind.of`): a SLIP-39 share that
 * restores the secret on its own is 20 or 33 words from its own list with a valid checksum; anything else is BIP39 (12
 * to 24 words from other lists, so no phrase can be both). The vault stores the words as written and needs no separate
 * record of the kind.
 */
fun RecoveryPhraseKind.Companion.of(phrase: CharSequence): RecoveryPhraseKind =
    if (Slip39.isSingleShare(phrase)) RecoveryPhraseKind.Slip39 else RecoveryPhraseKind.Bip39

/** [of] for a secret phrase, without a `String` copy of ASCII words. */
fun RecoveryPhraseKind.Companion.of(phrase: SecretText): RecoveryPhraseKind =
    if (Slip39.isSingleShare(phrase)) RecoveryPhraseKind.Slip39 else RecoveryPhraseKind.Bip39

/** iOS `WalletBackupFacts(mnemonic:passphrase:)`: from the stored words, which say what they are, and the passphrase. */
fun WalletBackupFacts.Companion.of(mnemonic: SecretText, passphrase: SecretText): WalletBackupFacts =
    WalletBackupFacts(RecoveryPhraseKind.of(mnemonic), passphrase.isNotEmpty())
