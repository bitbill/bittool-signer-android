package com.bittool.signer.feature.setup.phrase

import android.os.Build
import android.os.Bundle
import android.view.View
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.bittool.signer.core.crypto.testing.InMemoryDeviceKeyStore
import com.bittool.signer.core.data.testing.FakeSignerStore
import com.bittool.signer.core.designsystem.security.LocalScreenReaders
import com.bittool.signer.core.designsystem.security.ScreenReaders
import com.bittool.signer.core.model.RecoveryPhraseKind
import com.bittool.signer.core.model.UiText
import com.bittool.signer.core.navigation.SetupIntent
import com.bittool.signer.core.security.testing.FakeRecoverySessionFactory
import com.bittool.signer.core.ui.keyboard.Bip39KeyboardTags
import com.bittool.signer.feature.setup.Look
import com.bittool.signer.feature.setup.Phrases
import com.bittool.signer.feature.setup.SeededRandomSource
import com.bittool.signer.feature.setup.SetupTestHost
import com.bittool.signer.feature.setup.flow.SetupFlow
import com.bittool.signer.feature.setup.flow.WalletSetupViewModel
import com.bittool.signer.feature.setup.testBip39
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 2026-12-03 audit L-1: the import error can quote what was typed. Under the SLIP-39 tab a BIP39 phrase with one typo
 * has no BIP39 reading, so the error names the first three tokens that are not SLIP-39 words: three correct recovery
 * words ("Not in the SLIP-39 wordlist: “winner”, “wave”, “sausage”"). The callout is guarded like the editor: below
 * API 34 it leaves the accessibility tree while an untrusted service is on and no screen reader is, and on API 34+ it
 * keeps the window accessibility-sensitive while it shows, also once the editor is emptied. The real import page, driven
 * the way a person does; [LocalScreenReaders] stands in for `AccessibilityManager`. Words are never printed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.S_V2])
class ImportErrorScreenReaderTest {
    @get:Rule
    val compose = createComposeRule()

    private val factory = FakeRecoverySessionFactory()
    private val untrustedOnly = ScreenReaders(listOf("Battery Saver Pro"), screenReaderOn = false)
    private val untrustedWithTalkBack = ScreenReaders(listOf("Battery Saver Pro"), screenReaderOn = true)

    /** Test vector 1 with its last word mistyped: no BIP39 reading, and most words are not SLIP-39 words. */
    private val mistyped = Phrases.VECTOR_12.replace(" yellow", " yellov")
    private val typedWords = mistyped.split(' ').toSet()

    private lateinit var model: WalletSetupViewModel
    private lateinit var view: View

    /** The import page with [readers], SLIP-39 chosen, [mistyped] entered and Continue pressed. */
    private fun showTheSlip39Error(readers: ScreenReaders, look: Look = Look.Light) {
        model = WalletSetupViewModel(SetupIntent.Restore, FakeSignerStore(), testBip39, SeededRandomSource(), factory, Dispatchers.Unconfined, InMemoryDeviceKeyStore())
        compose.setContent {
            view = LocalView.current
            SetupTestHost(factory, look) {
                CompositionLocalProvider(LocalScreenReaders provides readers) { SetupFlow(model, onFinished = {}, onCancelled = {}) }
            }
        }
        compose.onNodeWithTag("setup.format.slip39").performClick()
        compose.runOnIdle { model.fields.phrase.setTextAndPlaceCursorAtEnd(mistyped) }
        compose.onNodeWithTag(CONTINUE).performClick()
        compose.waitForIdle()
        val error = compose.runOnIdle { model.uiState.value.error }
        // Precondition, checked without printing the words: the SLIP-39 word-list error, quoting typed words.
        assertTrue(error is UiText.Ios && error.english == "Not in the SLIP-39 wordlist: %@", "precondition: the SLIP-39 word-list error")
        val quoted = error.args.single().toString()
        assertEquals(3, typedWords.count { quoted.contains("“$it”") }, "precondition: three typed words are quoted")
        compose.onNodeWithTag(ERROR, useUnmergedTree = true).assertExists()
    }

    /**
     * How many typed words an ordinary accessibility service gets, asked the way it asks: every semantics node's
     * `AccessibilityNodeInfo` from the view's provider, its text, content description, state description, hint, resource
     * id and extra data (as in `ScreenReaderProtectionTest`).
     */
    private fun typedWordsInTree(): Int {
        fun SemanticsNode.all() = generateSequence(listOf(this)) { level -> level.flatMap { it.children }.takeIf { it.isNotEmpty() } }.flatten()
        // The page's window, and any popup window above it (the caret handle while the editor has the focus).
        val roots = compose.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes()
        val page = roots.maxBy { it.size.width * it.size.height }
        val ids = page.all().map { it.id }.toList()
        val popups = (roots - page).flatMap { root ->
            root.all().flatMap { node ->
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
                    node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
                    listOfNotNull(node.config.getOrNull(SemanticsProperties.EditableText)?.text)
            }
        }
        val reported = popups + compose.runOnIdle {
            val provider = checkNotNull(view.accessibilityNodeProvider)
            ids.flatMap { id ->
                val info = provider.createAccessibilityNodeInfo(id) ?: return@flatMap emptyList()
                for (key in info.availableExtraData) provider.addExtraDataToAccessibilityNodeInfo(id, info, key, Bundle())
                val extras = info.extras.keySet().map { key -> info.extras.getString(key) ?: info.extras.getCharSequence(key)?.toString() }
                listOf(info.text, info.contentDescription, info.stateDescription, info.hintText, info.viewIdResourceName).map { it?.toString() } + extras
            }.filterNotNull()
        }
        return typedWords.sumOf { word -> reported.count { Regex("\\b${Regex.escape(word)}\\b").containsMatchIn(it) } }
    }

    /** The error as TalkBack reads it (the callout is one merged element), or "" when it is not in the tree. */
    private fun errorAsRead(): String = compose.onNodeWithTag(ERROR).fetchSemanticsNode().config
        .getOrNull(SemanticsProperties.Text).orEmpty().joinToString(" ") { it.text }

    @Test
    fun anUntrustedServiceWithoutAScreenReaderGetsNoTypedWordFromTheError() {
        showTheSlip39Error(untrustedOnly)
        assertEquals("", errorAsRead(), "the error is not in the accessibility tree")
        assertEquals(0, typedWordsInTree(), "no typed word is readable through accessibility, the error's included")
    }

    /**
     * The callout's other drawing: at font scale 2 on a Pixel 3a's window, the in-app keyboard shortens the error to two
     * lines (QA activity-keyboard-03, `ImportErrorKeyboardLayoutTest`). It is guarded the same way.
     */
    @Test
    @Config(qualifiers = "w393dp-h735dp-xhdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theShortenedErrorAboveTheKeyboardIsGuardedToo() {
        showTheSlip39Error(untrustedOnly, Look.FontScale2)
        val whole = compose.onNodeWithTag(ERROR, useUnmergedTree = true).fetchSemanticsNode().size.height
        compose.onNodeWithTag(EDITOR_TAG).performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(Bip39KeyboardTags.KEYBOARD, useUnmergedTree = true).assertExists()
        val shortened = compose.onNodeWithTag(ERROR, useUnmergedTree = true).fetchSemanticsNode().size.height
        assertTrue(shortened < whole, "precondition: the error is shortened above the keyboard ($shortened < $whole)")
        assertEquals("", errorAsRead())
        assertEquals(0, typedWordsInTree(), "no typed word is readable through accessibility")
    }

    @Test
    fun withAScreenReaderTheErrorIsReadWhole() {
        showTheSlip39Error(untrustedWithTalkBack)
        assertTrue(errorAsRead().startsWith("Not in the SLIP-39 wordlist"), "TalkBack reads the error")
        assertEquals(3, typedWords.count { errorAsRead().contains("“$it”") }, "with the words it names")
    }

    @Test
    fun withoutAnUntrustedServiceTheErrorIsReadAsBefore() {
        showTheSlip39Error(ScreenReaders.None)
        assertTrue(errorAsRead().startsWith("Not in the SLIP-39 wordlist"))
        // The check the first test relies on does see the error's words when they are there.
        assertTrue(typedWordsInTree() >= 3, "the quoted words reach accessibility below API 34 by default")
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
    fun onApi34TheErrorKeepsTheWindowSensitiveOnceTheEditorIsEmptied() {
        showTheSlip39Error(ScreenReaders.None)
        compose.runOnIdle { model.fields.phrase.clearText() }
        compose.waitForIdle()
        compose.runOnIdle {
            assertTrue(model.uiState.value.error != null, "precondition: emptying the editor leaves the error")
            assertTrue(view.isAccessibilityDataSensitive, "the error holds the marking the emptied editor gave up")
        }
        // The tab change clears the error, and with it the marking.
        compose.runOnIdle { model.setImportFormat(RecoveryPhraseKind.Bip39) }
        compose.waitForIdle()
        compose.runOnIdle { assertFalse(view.isAccessibilityDataSensitive, "nothing secret is left on the page") }
    }

    private companion object {
        const val CONTINUE = "setup.import"
        const val ERROR = "setup.error"
    }
}
