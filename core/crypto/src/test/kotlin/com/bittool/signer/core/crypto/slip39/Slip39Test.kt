package com.bittool.signer.core.crypto.slip39

import com.bittool.signer.core.crypto.DefaultWalletSeed
import com.bittool.signer.core.crypto.Pbkdf2Bip39Seed
import com.bittool.signer.core.model.RecoveryPhraseKind
import com.bittool.signer.core.model.SecretText
import com.bittool.signer.core.model.WalletBackupFacts
import java.security.MessageDigest
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test

/**
 * SLIP-39 single-share backups (iOS Revision 19, brief 04 §2.4): Ownbit 5.0 Android's `Slip39Test` — the wordlist's
 * SHA-256 and every vector of python-shamir-mnemonic 0.3.0 `vectors.json` (public test data,
 * `src/test/resources/slip39/vectors.json`) — and iOS `SLIP39Tests`: the four vectors with passphrase "TREZOR", each
 * problem the import screen reports, the printable-ASCII passphrase rule, and [WalletSeed] choosing the right seed.
 */
class Slip39Test {
    private val walletSeed = DefaultWalletSeed(Pbkdf2Bip39Seed())

    private fun seedHex(mnemonic: String, passphrase: String): String =
        SecretText.of(mnemonic).use { m -> SecretText.of(passphrase).use { p -> String(Slip39.seedHex(m, p)) } }

    private fun walletSeedHex(mnemonic: String, passphrase: String): String =
        SecretText.of(mnemonic).use { m -> SecretText.of(passphrase).use { p -> String(walletSeed.hex(m, p)) } }

    private fun sha256(text: String): String = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    @Test
    fun theWordlistIsTheOfficialOne() {
        assertEquals(1024, Slip39.words.size)
        assertEquals("b19efd8b03b0b388c8ffd0dbff50b468b3daeb454666bebbe20d5cc9006a3620", sha256(Slip39.words.joinToString(" ")))
        assertEquals(Slip39.words.sorted(), Slip39.words, "alphabetical: the in-place lookup searches it")
        assertEquals(1024, Slip39.words.map { it.take(4) }.toSet().size, "every word's first four letters are unique")
    }

    @Test
    fun theFourVectorsGiveTheirMasterSecret() {
        for ((name, words, secret) in VECTORS) {
            assertEquals(RecoveryPhraseKind.Slip39, RecoveryPhraseKind.of(words), name)
            SecretText.of(words).use { assertEquals(RecoveryPhraseKind.Slip39, RecoveryPhraseKind.of(it), name) }
            assertEquals(words, Slip39.canonicalSingleShare(words), name)
            assertNull(Slip39.problem(words), name)
            assertEquals(secret, seedHex(words, "TREZOR"), name)
            assertEquals(secret, walletSeedHex(words, "TREZOR"), name)
        }
        // Typed loosely: capitals, doubled spaces, a line break.
        val loose = "  DUCKLING enlarge  academic\nacademic " + VECTORS[0].second.split(' ').drop(4).joinToString(" ")
        assertEquals(VECTORS[0].second, Slip39.canonicalSingleShare(loose))
        assertEquals(VECTORS[0].third, seedHex(loose, "TREZOR"))
        // Not ASCII (a byte-order mark, full-width spaces, tabs): the general path gives the same secret.
        val messy = "﻿" + VECTORS[0].second.uppercase().replace(" ", "　\n\t ") + "  "
        assertEquals(VECTORS[0].second, Slip39.canonicalSingleShare(messy))
        assertEquals(VECTORS[0].third, seedHex(messy, "TREZOR"))
        // The passphrase selects the wallet: none gives another secret.
        assertNotEquals(VECTORS[0].third, seedHex(VECTORS[0].second, ""))
        assertEquals(32, seedHex(VECTORS[0].second, "").length)
        assertEquals(64, seedHex(VECTORS[1].second, "").length)
    }

    @Test
    fun theOfficialVectors() {
        val text = checkNotNull(javaClass.classLoader?.getResource("slip39/vectors.json")).readText()
        val vectors = Json.parseToJsonElement(text).jsonArray
        assertEquals(45, vectors.size)
        var singles = 0
        var refused = 0
        for (vector in vectors) {
            val item = vector as JsonArray
            val name = item[0].jsonPrimitive.content
            val mnemonics = item[1].jsonArray.map { it.jsonPrimitive.content }
            val secret = item[2].jsonPrimitive.content
            if (mnemonics.size == 1) {
                val words = mnemonics.single()
                if (secret.isNotEmpty()) {
                    // A valid single-share backup: exactly the listed master secret.
                    assertTrue(Slip39.isSingleShare(words), name)
                    assertNull(Slip39.problem(words), name)
                    assertEquals(secret, seedHex(words, "TREZOR"), name)
                    singles++
                } else {
                    // Broken (checksum, padding, length) or one share of a bigger backup: never a seed.
                    assertFalse(Slip39.isSingleShare(words), name)
                    assertTrue(Slip39.problem(words) != null, name)
                    assertFailsWith<Slip39.SeedError.NotASingleShare>(name) { seedHex(words, "TREZOR") }
                    refused++
                }
            } else {
                // Shares of a multi-share backup: refused unless a share is itself a 1-of-1 (a backup of its own, which
                // the reference implementation would also restore alone).
                for (words in mnemonics) {
                    val share = (Slip39.decode(Slip39.normalizedWords(words)) as? Slip39.Decoded.Ok)?.share
                    if (share?.isSingleShare == true) continue
                    assertTrue(Slip39.problem(words) != null, name)
                    assertFailsWith<Slip39.SeedError.NotASingleShare>(name) { seedHex(words, "TREZOR") }
                    refused++
                }
            }
        }
        assertEquals(4, singles) // vectors 1, 20, 42, 44
        assertTrue(refused > 60, "refused $refused")
    }

    @Test
    fun aBip39PhraseIsNeverTakenForSlip39() {
        assertEquals(RecoveryPhraseKind.Bip39, RecoveryPhraseKind.of(BIP39))
        SecretText.of(BIP39).use { assertEquals(RecoveryPhraseKind.Bip39, RecoveryPhraseKind.of(it)) }
        assertNull(Slip39.canonicalSingleShare(BIP39))
        assertEquals(Slip39.Problem.InvalidWords(listOf("abandon", "about")), Slip39.problem(BIP39))
        // And it still gives the published BIP39 seed.
        assertTrue(walletSeedHex(BIP39, "").startsWith("5eb00bbddcf069084889a8ab9155568165f5c453ccb85e70811aaed6f6da5fc1"))
        // 24 words, and a phrase in another language, are BIP39 too.
        val bip39Of24 = List(23) { "zoo" }.joinToString(" ") + " vote"
        assertEquals(RecoveryPhraseKind.Bip39, RecoveryPhraseKind.of(bip39Of24))
        SecretText.of("的 的 的 的 的 的 的 的 的 的 的 在").use { assertEquals(RecoveryPhraseKind.Bip39, RecoveryPhraseKind.of(it)) }
    }

    @Test
    fun eachProblemIsReported() {
        val words = VECTORS[0].second.split(' ').toMutableList()
        words[5] = "acid"
        assertEquals(Slip39.Problem.Checksum, Slip39.problem(words.joinToString(" ")), "one wrong word")
        assertEquals(Slip39.Problem.InvalidWords(listOf("zebra")), Slip39.problem(VECTORS[0].second + " zebra"))
        assertEquals(Slip39.Problem.WordCount(19), Slip39.problem(words.dropLast(1).joinToString(" ")))
        // Unknown words come first, in input order, once each; then the count.
        assertEquals(Slip39.Problem.InvalidWords(listOf("zzz", "qqq")), Slip39.problem("duckling zzz enlarge zzz qqq"))
        assertEquals(Slip39.Problem.WordCount(12), Slip39.problem(words.take(12).joinToString(" ")))
        assertEquals(Slip39.Problem.WordCount(0), Slip39.problem("  "))
        // One share of a 2-of-n backup, checksum and all: it cannot restore anything alone.
        val share = share(VECTORS[0].second, memberThreshold = 2)
        assertEquals(Slip39.Problem.MultiShare, Slip39.problem(share))
        assertEquals(RecoveryPhraseKind.Bip39, RecoveryPhraseKind.of(share), "not a single share, so not decoded as one")
        assertNull(Slip39.canonicalSingleShare(share))
        assertFailsWith<Slip39.SeedError.NotASingleShare> { seedHex(share, "") }
        // Vector 4, "Basic sharing 2-of-3": a real share of a 2-of-3 backup.
        val official = "shadow pistol academic always adequate wildlife fancy gross oasis cylinder mustang wrist rescue view " +
            "short owner flip making coding armed"
        assertEquals(Slip39.Problem.MultiShare, Slip39.problem(official))
        assertFailsWith<Slip39.SeedError.NotASingleShare> { seedHex(official, "TREZOR") }
    }

    @Test
    fun aSlip39PassphraseIsPrintableAscii() {
        assertTrue(Slip39.isAcceptablePassphrase("TREZOR"))
        assertTrue(Slip39.isAcceptablePassphrase("a b ~ !"))
        assertTrue(Slip39.isAcceptablePassphrase(""))
        assertTrue(Slip39.isAcceptablePassphrase("a".repeat(1_024)))
        assertFalse(Slip39.isAcceptablePassphrase("a".repeat(1_025)))
        assertFalse(Slip39.isAcceptablePassphrase("café"))
        assertFalse(Slip39.isAcceptablePassphrase("tab\there"))
        assertFalse(Slip39.isAcceptablePassphrase("密码"))
        assertFalse(Slip39.isAcceptablePassphrase("line\n"))
        assertFailsWith<Slip39.SeedError.PassphraseNotAscii> { seedHex(VECTORS[0].second, "密码") }
        assertFailsWith<Slip39.SeedError.PassphraseNotAscii> { walletSeedHex(VECTORS[0].second, "café") }
        // The message is the catalogue's.
        assertEquals(
            "A SLIP-39 passphrase can use only English letters, digits, spaces and common symbols.",
            (Slip39.SeedError.PassphraseNotAscii().text as com.bittool.signer.core.model.UiText.Ios).english,
        )
        // A BIP39 passphrase is not held to it.
        assertEquals(128, walletSeedHex(BIP39, "密码").length)
    }

    @Test
    fun theBackupFactsComeFromTheWords() {
        // iOS theBackupKindIsRecordedWithThePublicData, the model half: what the wallet page shows, from the vault's words.
        val slip39 = SecretText.of(VECTORS[0].second).use { m -> SecretText.of("TREZOR").use { p -> WalletBackupFacts.of(m, p) } }
        assertEquals(WalletBackupFacts(RecoveryPhraseKind.Slip39, hasPassphrase = true), slip39)
        val bip39 = SecretText.of(BIP39).use { m -> SecretText.empty().use { p -> WalletBackupFacts.of(m, p) } }
        assertEquals(WalletBackupFacts(RecoveryPhraseKind.Bip39, hasPassphrase = false), bip39)
        for (facts in listOf(slip39, bip39)) assertEquals(facts, WalletBackupFacts.parse(facts.raw))
        assertEquals("""{"format":"slip39","hasPassphrase":true}""", slip39.raw.toString())
        // A damaged or unknown record is "not recorded yet".
        for (stored in listOf("""{"format":"electrum","hasPassphrase":false}""", """{"format":"bip39"}""", """{"format":"bip39","hasPassphrase":"true"}""", "[]", "1")) {
            assertNull(WalletBackupFacts.parse(Json.parseToJsonElement(stored)), stored)
        }
        assertNull(WalletBackupFacts.parse(null))
    }

    @Test
    fun suggestionsUseTheSlip39List() {
        assertEquals(listOf("academic", "acid", "acne", "acquire", "acrobat"), Slip39.suggestions("ac", 5))
        assertEquals(listOf("duckling"), Slip39.suggestions("DUCK", 5))
        assertTrue(Slip39.suggestions("", 5).isEmpty())
        assertTrue(Slip39.suggestions("abandon", 5).isEmpty())
        assertTrue(Slip39.isWord("duckling"))
        assertFalse(Slip39.isWord("abandon"))
    }

    @Test
    fun secretsAreNotPrinted() {
        val share = (Slip39.decode(Slip39.normalizedWords(VECTORS[0].second)) as Slip39.Decoded.Ok).share
        assertEquals("Slip39.Share(<redacted>)", share.toString())
        assertFalse(Slip39.Problem.InvalidWords(listOf("secretword")).toString().contains("secretword"))
        share.wipe()
        assertTrue(share.value.all { it.toInt() == 0 })
    }

    companion object {
        const val BIP39 = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"

        /** iOS `SLIP39Tests.vectors`: official vectors 1 and 2 (128 and 256 bits) and their extendable counterparts. */
        val VECTORS: List<Triple<String, String, String>> = listOf(
            Triple(
                "20 words",
                "duckling enlarge academic academic agency result length solution fridge kidney coal piece deal husband " +
                    "erode duke ajar critical decision keyboard",
                "bb54aac4b89dc868ba37d9cc21b2cece",
            ),
            Triple(
                "33 words",
                "theory painting academic academic armed sweater year military elder discuss acne wildlife boring " +
                    "employer fused large satoshi bundle carbon diagnose anatomy hamster leaves tracks paces beyond " +
                    "phantom capital marvel lips brave detect luck",
                "989baf9dcaad5b10ca33dfd8cc75e42477025dce88ae83e75a230086a0e00e92",
            ),
            Triple(
                "20 words, extendable",
                "testify swimming academic academic column loyalty smear include exotic bedroom exotic wrist lobe cover " +
                    "grief golden smart junior estimate learn",
                "1679b4516e0ee5954351d288a838f45e",
            ),
            Triple(
                "33 words, extendable",
                "impulse calcium academic academic alcohol sugar lyrics pajamas column facility finance tension extend " +
                    "space birthday rainbow swimming purple syndrome facility trial warn duration snapshot shadow " +
                    "hormone rhyme public spine counter easy hawk album",
                "8340611602fe91af634a5f4608377b5235fa2d757c51d720c0c7656249a3035f",
            ),
        )

        /**
         * iOS `SLIP39Tests.share(of:memberThreshold:)`: a share of the same backup with another member threshold and a
         * valid checksum, which is what one share of a multi-share backup looks like.
         */
        fun share(words: String, memberThreshold: Int): String {
            val indices = words.split(' ').map { Slip39.words.indexOf(it) }.toMutableList()
            val params = ((indices[2] shl 10 or indices[3]) and 0xF.inv()) or (memberThreshold - 1)
            indices[2] = params shr 10
            indices[3] = params and 0x3FF
            val data = indices.dropLast(3)
            val customization = if (((indices[0] shl 10 or indices[1]) shr 4) and 1 == 1) "shamir_extendable" else "shamir"
            val check = polymod(customization.map { it.code } + data + listOf(0, 0, 0)) xor 1
            return (data + listOf((check shr 20) and 0x3FF, (check shr 10) and 0x3FF, check and 0x3FF)).joinToString(" ") { Slip39.words[it] }
        }

        private fun polymod(values: List<Int>): Int {
            val generator = intArrayOf(0xE0E040, 0x1C1C080, 0x3838100, 0x7070200, 0xE0E0009, 0x1C0C2412, 0x38086C24, 0x3090FC48, 0x21B1F890, 0x3F3F120)
            var check = 1
            for (value in values) {
                val top = check shr 20
                check = ((check and 0xFFFFF) shl 10) xor value
                for (i in 0 until 10) if ((top shr i) and 1 == 1) check = check xor generator[i]
            }
            return check
        }
    }
}
