package com.bittool.signer.core.crypto.slip39

import com.bittool.signer.core.crypto.kdf.Pbkdf2
import com.bittool.signer.core.model.SecretText
import com.bittool.signer.core.model.SignerException
import com.bittool.signer.core.model.UiText
import com.bittool.signer.core.model.util.Hex
import com.bittool.signer.core.model.util.isUnicodeWhiteSpace
import com.bittool.signer.core.model.util.wipe
import java.util.Locale

/**
 * SLIP-39, Trezor's Shamir backup format, for one case: a backup that has a **single share** (Trezor's "single-share
 * backup", 20 or 33 words). Ported from Ownbit 5.0 Android (`io.ownbit.core.crypto.slip39.Slip39`), with the API and
 * rules of iOS `BitToolSigner/Core/SLIP39.swift` (Revision 19); both follow Trezor's reference implementation
 * python-shamir-mnemonic (`share.py`, `rs1024.py`, `cipher.py`) and are checked against its published vectors
 * (`Slip39Test`).
 *
 * - A share is: identifier (15 bits), extendable flag (1), iteration exponent (4) in the first two words; group index,
 *   group threshold, group count, member index and member threshold (4 bits each) in the next two; the share value —
 *   the encrypted master secret, left-padded to a multiple of 10 bits; and a 3-word RS1024 checksum. A 128-bit secret
 *   takes 20 words, 256 bits 33.
 * - One share restores the secret only when both thresholds are 1. The share value is then the encrypted master secret
 *   itself, with no interpolation. Backups that need several shares are refused: [Problem.MultiShare].
 * - Decryption is a four-round Feistel network whose round function is PBKDF2-HMAC-SHA256 with the round number and
 *   the passphrase as password, `(10000 shl e) / 4` iterations, and a salt of "shamir" + identifier — empty for an
 *   extendable backup, Trezor's default since 2024. The password goes in as **bytes** ([Pbkdf2.hmacSha256], native
 *   with a Kotlin fallback; never `PBEKeySpec`'s `char[]`), so the round byte 0–3 enters unchanged.
 * - The 16- or 32-byte master secret **is** the BIP32 seed (the engine takes 32 or 64 hex characters as such, iOS
 *   Revision 19 `keys.withSeedInput`). It is not stretched the BIP39 way, and every address is derived exactly as a
 *   Trezor derives it.
 * - Unlike Ownbit, the passphrase is printable ASCII only ([isAcceptablePassphrase]): Trezor's passphrase is ASCII, and
 *   ASCII has no normalization question, so the same characters open the same wallet everywhere.
 *
 * Secret hygiene, as `Pbkdf2Bip39Seed`: [seedHex] reads an ASCII phrase straight from the [SecretText] into word
 * indices, so no `String` copy of the words exists (other text goes through [normalizedWords], whose strings cannot be
 * wiped, as the BIP39 path accepts for non-ASCII phrases); the share value, the Feistel halves, every PBKDF2 password
 * and output are wiped. Nothing here logs, and [Share] and [Problem.InvalidWords] print no words.
 */
object Slip39 {
    /** Words in a share: 20 for a 128-bit master secret, 33 for 256 bits. */
    val VALID_WORD_COUNTS: Set<Int> = setOf(20, 33)

    /** iOS `isAcceptablePassphrase`: at most this many bytes (one byte per character, since it is ASCII). */
    const val MAXIMUM_PASSPHRASE_BYTES = 1_024

    /** The 1024 words, alphabetical. */
    val words: List<String> = Slip39Wordlist.TEXT.split(' ')

    private val wordIndex: Map<String, Int> = HashMap<String, Int>(2048).apply { words.forEachIndexed { i, w -> put(w, i) } }

    /** One decoded share, not decrypted. [value] is secret: the encrypted master secret of a single share. */
    class Share internal constructor(
        val identifier: Int,
        val extendable: Boolean,
        val iterationExponent: Int,
        val groupIndex: Int,
        val groupThreshold: Int,
        val groupCount: Int,
        val memberIndex: Int,
        val memberThreshold: Int,
        val value: ByteArray,
    ) {
        /** This one share restores the secret on its own. */
        val isSingleShare: Boolean get() = groupThreshold == 1 && memberThreshold == 1

        /** Zeroes [value]. */
        fun wipe() = value.wipe()

        override fun toString(): String = "Slip39.Share(<redacted>)"
    }

    /** iOS `SLIP39.Problem`: what is wrong with the words, for the import screen. */
    sealed interface Problem {
        /** Words not in the SLIP-39 wordlist, in input order, without repeats. */
        data class InvalidWords(val words: List<String>) : Problem {
            override fun toString(): String = "InvalidWords(${words.size})"
        }

        data class WordCount(val count: Int) : Problem

        /** The checksum, the padding or the group parameters are wrong. */
        data object Checksum : Problem

        /** One share of a backup that needs several. */
        data object MultiShare : Problem
    }

    /** The result of [decode]: a share, or why the words are not one. */
    sealed interface Decoded {
        class Ok(val share: Share) : Decoded
        data class Failed(val problem: Problem) : Decoded
    }

    /** iOS `SLIP39.SeedError`; thrown by [seedHex]. Carries no secret. */
    sealed class SeedError(text: UiText) : SignerException(text) {
        /** Not one share that restores the secret alone (normally unreachable: the import screen checks first). */
        class NotASingleShare : SeedError(UiText.Ios("These words are not a SLIP-39 backup with a single share."))

        /** The passphrase is not printable ASCII, or longer than [MAXIMUM_PASSPHRASE_BYTES]. */
        class PassphraseNotAscii :
            SeedError(UiText.Ios("A SLIP-39 passphrase can use only English letters, digits, spaces and common symbols."))
    }

    // region Words

    /** Lowercased words, split on any whitespace (full-width spaces and line breaks included) and U+FEFF. */
    fun normalizedWords(text: CharSequence): List<String> {
        val lowered = text.toString().lowercase(Locale.ROOT)
        val out = ArrayList<String>()
        val current = StringBuilder()
        var i = 0
        while (i < lowered.length) {
            val codePoint = lowered.codePointAt(i)
            if (isUnicodeWhiteSpace(codePoint) || codePoint == 0xFEFF) {
                if (current.isNotEmpty()) {
                    out += current.toString()
                    current.setLength(0)
                }
            } else {
                current.appendCodePoint(codePoint)
            }
            i += Character.charCount(codePoint)
        }
        if (current.isNotEmpty()) out += current.toString()
        return out
    }

    fun isWord(word: String): Boolean = wordIndex.containsKey(word)

    /** Completions for a typed prefix. Every word's first four letters are unique. */
    fun suggestions(prefix: String, limit: Int): List<String> {
        val lowered = prefix.lowercase(Locale.ROOT)
        if (lowered.isEmpty() || limit <= 0) return emptyList()
        return words.asSequence().filter { it.startsWith(lowered) }.take(limit).toList()
    }

    /**
     * The share's normalized words, joined by single spaces, when they form one share that restores the secret on its
     * own; null otherwise. No BIP39 phrase is ever one: BIP39 has 12 to 24 words from other lists.
     */
    fun canonicalSingleShare(text: CharSequence): String? {
        val words = normalizedWords(text)
        val decoded = decode(words) as? Decoded.Ok ?: return null
        val single = decoded.share.isSingleShare
        decoded.share.wipe()
        return if (single) words.joinToString(" ") else null
    }

    fun isSingleShare(text: CharSequence): Boolean = canonicalSingleShare(text) != null

    /** What is wrong with the words, if anything, in the reference order: wordlist, length, checksum, then multi-share. */
    fun problem(text: CharSequence): Problem? = when (val decoded = decode(normalizedWords(text))) {
        is Decoded.Ok -> decoded.share.let { share -> share.wipe(); if (share.isSingleShare) null else Problem.MultiShare }
        is Decoded.Failed -> decoded.problem
    }

    /**
     * Decodes one share without decrypting it, checking in the reference implementation's order: wordlist, length,
     * padding length, checksum, group parameters, and that the padding bits are zero. The caller wipes the share.
     */
    fun decode(words: List<String>): Decoded {
        val invalid = ArrayList<String>()
        val indices = IntArray(words.size)
        words.forEachIndexed { i, word ->
            val index = wordIndex[word]
            if (index != null) indices[i] = index else if (word !in invalid) invalid += word
        }
        if (invalid.isNotEmpty()) return Decoded.Failed(Problem.InvalidWords(invalid))
        return try {
            decodeIndices(indices)
        } finally {
            indices.fill(0)
        }
    }

    private fun decodeIndices(indices: IntArray): Decoded {
        val n = indices.size
        if (n !in VALID_WORD_COUNTS) return Decoded.Failed(Problem.WordCount(n))
        // The share value occupies 10 * (n - 7) bits; what exceeds a multiple of 16 is padding (2 or 4 bits).
        val paddingBits = (10 * (n - 7)) % 16
        if (paddingBits > 8) return Decoded.Failed(Problem.Checksum)
        val first = indices[0] shl 10 or indices[1]
        val identifier = first shr 5
        val extendable = (first shr 4) and 1 == 1
        val exponent = first and 0xF
        if (!rs1024Verify(indices, if (extendable) "shamir_extendable" else "shamir")) return Decoded.Failed(Problem.Checksum)
        val params = indices[2] shl 10 or indices[3]
        val groupIndex = (params shr 16) and 0xF
        val groupThreshold = ((params shr 12) and 0xF) + 1
        val groupCount = ((params shr 8) and 0xF) + 1
        val memberIndex = (params shr 4) and 0xF
        val memberThreshold = (params and 0xF) + 1
        if (groupCount < groupThreshold) return Decoded.Failed(Problem.Checksum)

        // The share value: the 10-bit words big-endian, minus the leading padding bits (which must be 0).
        val bits = ByteArray((n - 7) * 10)
        try {
            var k = 0
            for (j in 4 until n - 3) {
                val index = indices[j]
                for (shift in 9 downTo 0) bits[k++] = ((index shr shift) and 1).toByte()
            }
            for (p in 0 until paddingBits) if (bits[p].toInt() != 0) return Decoded.Failed(Problem.Checksum)
            val payload = bits.size - paddingBits
            if (payload % 8 != 0) return Decoded.Failed(Problem.Checksum)
            val value = ByteArray(payload / 8)
            var byte = 0
            for (q in 0 until payload) {
                byte = byte shl 1 or bits[paddingBits + q].toInt()
                if (q % 8 == 7) {
                    value[q / 8] = byte.toByte()
                    byte = 0
                }
            }
            return Decoded.Ok(
                Share(
                    identifier = identifier,
                    extendable = extendable,
                    iterationExponent = exponent,
                    groupIndex = groupIndex,
                    groupThreshold = groupThreshold,
                    groupCount = groupCount,
                    memberIndex = memberIndex,
                    memberThreshold = memberThreshold,
                    value = value,
                ),
            )
        } finally {
            bits.wipe()
        }
    }

    // endregion

    // region Master secret

    /**
     * SLIP-39 recommends a passphrase of printable ASCII only, used as its bytes with no normalization. Keeping to ASCII
     * (U+0020–U+007E, at most [MAXIMUM_PASSPHRASE_BYTES]) means every implementation (Trezor, its reference code, other
     * wallets) reads the same bytes, so the same backup always opens the same wallet. Empty is fine.
     */
    fun isAcceptablePassphrase(passphrase: CharSequence): Boolean =
        passphrase.length <= MAXIMUM_PASSPHRASE_BYTES && passphrase.all { it.code in 0x20..0x7E }

    /**
     * The BIP32 seed of a single-share backup, as lowercase hex: the decrypted master secret, 16 or 32 bytes, so 32 or
     * 64 characters. The passphrase may be empty. The caller owns both inputs and wipes the result.
     *
     * @throws SeedError.NotASingleShare the words are not one share that restores the secret on its own.
     * @throws SeedError.PassphraseNotAscii the passphrase is not printable ASCII.
     */
    fun seedHex(mnemonic: SecretText, passphrase: SecretText): CharArray {
        val indices = secretIndices(mnemonic) ?: throw SeedError.NotASingleShare()
        val share = try {
            (decodeIndices(indices) as? Decoded.Ok)?.share ?: throw SeedError.NotASingleShare()
        } finally {
            indices.fill(0)
        }
        try {
            if (!share.isSingleShare) throw SeedError.NotASingleShare()
            val chars = passphrase.chars()
            if (!isAcceptablePassphrase(passphrase.view())) throw SeedError.PassphraseNotAscii()
            val bytes = ByteArray(chars.size) { chars[it].code.toByte() }
            val secret = try {
                decrypt(share.value, bytes, share.iterationExponent, share.identifier, share.extendable)
            } finally {
                bytes.wipe()
            }
            try {
                return Hex.encodeToChars(secret)
            } finally {
                secret.wipe()
            }
        } finally {
            share.wipe()
        }
    }

    /** The reference implementation's `cipher.decrypt`: four Feistel rounds, run backwards. The caller wipes the result. */
    internal fun decrypt(encrypted: ByteArray, passphrase: ByteArray, iterationExponent: Int, identifier: Int, extendable: Boolean): ByteArray {
        val half = encrypted.size / 2
        var left = encrypted.copyOfRange(0, half)
        var right = encrypted.copyOfRange(half, encrypted.size)
        val saltPrefix = if (extendable) {
            ByteArray(0)
        } else {
            "shamir".toByteArray(Charsets.US_ASCII) + byteArrayOf(((identifier shr 8) and 0xFF).toByte(), (identifier and 0xFF).toByte())
        }
        val iterations = (10_000 shl iterationExponent) / 4
        try {
            for (round in 3 downTo 0) {
                val password = ByteArray(1 + passphrase.size).also {
                    it[0] = round.toByte()
                    passphrase.copyInto(it, 1)
                }
                val salt = saltPrefix + right
                val f = try {
                    Pbkdf2.hmacSha256(password, salt, iterations, right.size)
                } finally {
                    password.wipe()
                    salt.wipe()
                }
                val next = ByteArray(left.size) { j -> (left[j].toInt() xor f[j].toInt()).toByte() }
                f.wipe()
                left.wipe()
                left = right
                right = next
            }
            return right + left
        } finally {
            left.wipe()
            right.wipe()
        }
    }

    /**
     * [isSingleShare] for a secret phrase, as [WalletSeed] asks it before every derivation: an ASCII phrase (every BIP39
     * phrase in English, every SLIP-39 share) is checked without a `String` copy of its words.
     */
    fun isSingleShare(mnemonic: SecretText): Boolean {
        val indices = secretIndices(mnemonic) ?: return false
        val decoded = try {
            decodeIndices(indices)
        } finally {
            indices.fill(0)
        }
        val share = (decoded as? Decoded.Ok)?.share ?: return false
        share.wipe()
        return share.isSingleShare
    }

    /** The word indices of a secret phrase, or null when a word is not listed. The caller wipes the result. */
    private fun secretIndices(mnemonic: SecretText): IntArray? {
        val chars = mnemonic.chars()
        return if (chars.all { it.code < 0x80 }) asciiIndices(chars) else wordIndices(normalizedWords(mnemonic.view()))
    }

    /**
     * The word indices of an ASCII phrase read in place (no `String` of the words): lowercase A–Z, split on whitespace,
     * each word found by binary search in the alphabetical list. Null when a word is not listed.
     */
    private fun asciiIndices(chars: CharArray): IntArray? {
        var count = 0
        var inWord = false
        for (c in chars) {
            val blank = isUnicodeWhiteSpace(c.code)
            if (!blank && !inWord) count++
            inWord = !blank
        }
        val out = IntArray(count)
        var n = 0
        var start = -1
        for (i in 0..chars.size) {
            val blank = i == chars.size || isUnicodeWhiteSpace(chars[i].code)
            if (!blank && start < 0) start = i
            if (blank && start >= 0) {
                val index = binarySearch(chars, start, i)
                if (index < 0) {
                    out.fill(0)
                    return null
                }
                out[n++] = index
                start = -1
            }
        }
        return out
    }

    private fun wordIndices(words: List<String>): IntArray? {
        val out = IntArray(words.size)
        words.forEachIndexed { i, word ->
            out[i] = wordIndex[word] ?: run {
                out.fill(0)
                return null
            }
        }
        return out
    }

    /** The index of `lowercase(chars[from until to])` in [words], or -1. */
    private fun binarySearch(chars: CharArray, from: Int, to: Int): Int {
        var low = 0
        var high = words.size - 1
        while (low <= high) {
            val mid = (low + high) ushr 1
            val word = words[mid]
            var cmp = 0
            var i = 0
            val length = to - from
            while (cmp == 0 && i < minOf(word.length, length)) {
                val c = chars[from + i].let { if (it in 'A'..'Z') it + 32 else it }
                cmp = word[i].compareTo(c)
                i++
            }
            if (cmp == 0) cmp = word.length.compareTo(length)
            when {
                cmp < 0 -> low = mid + 1
                cmp > 0 -> high = mid - 1
                else -> return mid
            }
        }
        return -1
    }

    // endregion

    // region RS1024

    private val GENERATOR = intArrayOf(
        0xE0E040, 0x1C1C080, 0x3838100, 0x7070200, 0xE0E0009,
        0x1C0C2412, 0x38086C24, 0x3090FC48, 0x21B1F890, 0x3F3F120,
    )

    private fun polymod(values: IntArray): Int {
        var check = 1
        for (value in values) {
            val top = check shr 20
            check = ((check and 0xFFFFF) shl 10) xor value
            for (i in 0 until 10) if ((top shr i) and 1 == 1) check = check xor GENERATOR[i]
        }
        return check
    }

    internal fun rs1024Verify(data: IntArray, customization: String): Boolean {
        val prefix = customization.toByteArray(Charsets.US_ASCII)
        val values = IntArray(prefix.size + data.size)
        prefix.forEachIndexed { i, b -> values[i] = b.toInt() and 0xFF }
        data.copyInto(values, prefix.size)
        return try {
            polymod(values) == 1
        } finally {
            values.fill(0)
        }
    }

    // endregion
}
