package com.bittool.signer.core.engine

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.bittool.signer.core.model.review.ContractNoticeKind
import com.bittool.signer.core.model.review.ReviewContract
import com.bittool.signer.core.model.review.ReviewPresentation
import com.bittool.signer.core.model.review.RiskLevel
import com.bittool.signer.core.model.review.TransactionReview
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import org.junit.runner.RunWith

/**
 * iOS Revision 18 on the bundled engine, on the device (iOS `KnownContractTests.aSolanaSwapNamesItsProgramInItsOwnCard`):
 * a real mainnet Jupiter v6 swap — a v0 message with an address lookup table and Compute Budget opcode 4
 * (`assets/fixtures/solana-mainnet-compute-budget-4.json`, copied by `tools/engine/sync-from-ios.sh`) — is reviewed, not
 * refused, and names its program in a card of its own: known, role contract, JUP6…, "Jupiter · aggregator".
 */
@RunWith(AndroidJUnit4::class)
class SolanaContractNoticeDeviceTest {
    private val engine = EngineModule.create(ApplicationProvider.getApplicationContext(), allowTestOperations = true)

    private fun fixture(): JsonObject =
        InstrumentationRegistry.getInstrumentation().context.assets.open("fixtures/solana-mainnet-compute-budget-4.json")
            .bufferedReader().use { Json.parseToJsonElement(it.readText()).jsonObject }

    @Test
    fun aSolanaSwapNamesItsProgramInItsOwnCard() = runBlocking {
        val message = fixture()["message"]!!.jsonPrimitive.content
        val request = JsonObject(mapOf("chain" to JsonPrimitive("solana"), "kind" to JsonPrimitive("transaction"), "message" to JsonPrimitive(message)))
        val review = TransactionReview.parse(engine.run(EngineOperation.Review, JsonObject(mapOf("request" to request))))

        val notice = assertNotNull(review.contract, "the swap carries a contract notice")
        assertTrue(notice.known)
        assertEquals(ReviewContract.Role.Contract, notice.role)
        assertEquals("JUP6LkbZbjS1jKKwapdHNy74zcZ3tLUZoi5QNyVTaV4", notice.address)
        assertEquals("Jupiter Aggregator v6 (swap program)", notice.name)
        assertEquals("Jupiter · aggregator", notice.subtitle())
        assertEquals(ContractNoticeKind.Known, notice.noticeKind)
        // A program is not the counterparty the summary shows, so the notice is a card of its own.
        assertFalse(ReviewPresentation.showsNoticeInSummary(review))

        // Compute Budget opcode 4 is decoded now (it used to refuse the whole transaction), and the lookup table keeps
        // the review high risk.
        assertTrue(review.fields.any { it.label.endsWith("Loaded accounts data size limit (bytes)") }, "opcode 4 is decoded")
        assertEquals(RiskLevel.High, review.riskLevel)
    }
}
