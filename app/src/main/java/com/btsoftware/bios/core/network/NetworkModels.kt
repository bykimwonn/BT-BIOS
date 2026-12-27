package com.btsoftware.bios.core.network

/** Platform-independent network sample used by scoring and unit tests. */
data class NetworkSample(
    val id: String,
    val ssid: String?,
    val transport: String, // WIFI, CELLULAR, ETHERNET, OTHER
    val signalRssi: Int?,
    val internet: Boolean,
    val validated: Boolean,
    val metered: Boolean,
)

data class ScoredNetwork(val sample: NetworkSample, val score: Int)

object NetworkScoring {
    fun score(sample: NetworkSample): Int {
        if (!sample.internet) return -10_000
        var value = 0
        if (sample.validated) value += 2_000
        if (!sample.metered) value += 500
        when (sample.transport.uppercase()) {
            "WIFI" -> value += 1_000
            "ETHERNET" -> value += 900
            "CELLULAR" -> value += 100
        }
        sample.signalRssi?.let { rssi ->
            value += when {
                rssi >= -55 -> 300
                rssi >= -65 -> 200
                rssi >= -75 -> 100
                else -> 0
            }
        }
        return value
    }

    fun rank(samples: List<NetworkSample>): List<ScoredNetwork> =
        samples.map { ScoredNetwork(it, score(it)) }.sortedByDescending { it.score }

    fun recommend(current: NetworkSample?, candidates: List<NetworkSample>): NetworkRecommendation {
        val ranked = rank(candidates.filter { it.internet && it.validated })
        val best = ranked.firstOrNull()
        val currentScore = current?.let { score(it) } ?: Int.MIN_VALUE
        val shouldRecommend = best != null && best.score > currentScore + 100
        return NetworkRecommendation(
            current = current,
            best = best?.sample,
            shouldRecommend = shouldRecommend,
            reason = when {
                best == null -> "No validated Internet network is visible"
                !shouldRecommend -> "Current network is equal or better by the local score"
                best.sample.metered -> "Best visible network is metered; user confirmation is required"
                else -> "A higher-scoring validated network is visible; Android must perform the switch"
            },
        )
    }
}

data class NetworkRecommendation(
    val current: NetworkSample?,
    val best: NetworkSample?,
    val shouldRecommend: Boolean,
    val reason: String,
)
