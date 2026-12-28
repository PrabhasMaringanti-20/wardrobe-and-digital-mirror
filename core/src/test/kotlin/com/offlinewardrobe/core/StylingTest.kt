package com.offlinewardrobe.core

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class StylingTest {
    private val wardrobe = acceptanceWardrobe().map { it.copy(name = "Private name", tags = listOf("work", "gift from Asha")) }
    private val pool = WardrobePool.of(wardrobe, emptySet())
    private val ledger = CallLedger()
    private val fake = LocalFakeStylingService(ledger)

    @Test fun `the payload holds tags only`() {
        val payload = PreparedSuggest.from(pool, "work", SharedFields()).payload
        assertTrue("\"ref\": \"top-1\"" in payload)
        for (secret in listOf("Private name", "Asha", "shirt-1", ".jpg", "createdAt")) assertFalse(secret, secret in payload)
    }

    @Test fun `fields the owner turned off are absent`() {
        val request = PreparedSuggest.from(pool, "work", SharedFields(colours = false, tags = false, occasion = false)).request
        assertEquals(null, request.occasion)
        assertTrue(request.items.all { it.colour == null && it.tags.isEmpty() })
    }

    @Test fun `only the exact text that was shown can be approved`() {
        val prepared = PreparedSuggest.from(pool, null, SharedFields())
        assertThrows(IllegalArgumentException::class.java) { ApprovedTransfer.byOwner(prepared, "{}") }
        assertEquals(prepared.payload, ApprovedTransfer.byOwner(prepared, prepared.payload).payload)
    }

    @Test fun `the local fake answers without an external call`() = runTest {
        val prepared = PreparedSuggest.from(pool, "work", SharedFields())
        val result = fake.suggest(ApprovedTransfer.byOwner(prepared, prepared.payload)) as StylingResult.Success
        val ideas = prepared.resolve(result.response)
        assertEquals(5, ideas.size)
        assertTrue(ideas.all { it.second.startsWith("Simulated") })
        assertEquals(CallLedger.Counts(external = 0, simulated = 1), ledger.counts)
    }

    @Test fun `no network and unusable answers are handled`() = runTest {
        val prepared = PreparedSuggest.from(pool, null, SharedFields())
        val approved = ApprovedTransfer.byOwner(prepared, prepared.payload)
        fake.mode = LocalFakeStylingService.Mode.OFFLINE
        assertTrue(fake.suggest(approved) is StylingResult.Unavailable)
        fake.mode = LocalFakeStylingService.Mode.BAD_ANSWER
        assertEquals(0, prepared.resolve((fake.suggest(approved) as StylingResult.Success).response).size)
        assertEquals(0, ledger.counts.external)
    }

    @Test fun `answers with missing or doubled slots are dropped and notes are plain text`() {
        val prepared = PreparedSuggest.from(pool, null, SharedFields())
        val ideas = prepared.resolve(
            SuggestResponse(
                suggestions = listOf(
                    SuggestedOutfit(listOf("top-1", "footwear-1")),
                    SuggestedOutfit(listOf("top-1", "top-2", "bottom-1", "footwear-1")),
                    SuggestedOutfit(listOf("top-1", "bottom-1", "footwear-1"), "Nice\nmix\u0007"),
                ),
            ),
        )
        assertEquals(listOf("Nice mix"), ideas.map { it.second })
    }
}
