package com.btsoftware.bios.core.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkScoringTest {
    private fun sample(id: String, transport: String, validated: Boolean = true, metered: Boolean = false) =
        NetworkSample(id, id, transport, -60, true, validated, metered)

    @Test
    fun validatedWifiRanksAboveCellular() {
        val ranked = NetworkScoring.rank(listOf(sample("cell", "CELLULAR"), sample("wifi", "WIFI")))
        assertEquals("wifi", ranked.first().sample.id)
    }

    @Test
    fun unvalidatedNetworkIsNotRecommended() {
        val recommendation = NetworkScoring.recommend(
            sample("old", "WIFI"),
            listOf(sample("new", "WIFI", validated = false)),
        )
        assertEquals(null, recommendation.best)
        assertEquals(false, recommendation.shouldRecommend)
    }

    @Test
    fun betterValidatedNetworkIsRecommendedButNotGuaranteed() {
        val recommendation = NetworkScoring.recommend(
            sample("old", "CELLULAR", metered = true),
            listOf(sample("old", "CELLULAR", metered = true), sample("new", "WIFI")),
        )
        assertTrue(recommendation.shouldRecommend)
        assertEquals("new", recommendation.best?.id)
    }
}
