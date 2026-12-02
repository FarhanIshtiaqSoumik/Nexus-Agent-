package com.example.core.util

/**
 * Conservative local token estimator (~3.8 chars/token + message framing overhead).
 * Always presented in UI as an estimate, distinct from provider-reported token counts.
 */
object TokenEstimator {
    fun estimateTokens(text: String): Int {
        if (text.isEmpty()) return 0
        return ((text.length / 3.8).toInt() + 1).coerceAtLeast(1)
    }

    fun estimateMessageOverhead(): Int = 8

    fun estimateCostUsd(
        inputTokens: Int,
        outputTokens: Int,
        inputPricePerMillion: Double?,
        outputPricePerMillion: Double?,
    ): Double? {
        if (inputPricePerMillion == null && outputPricePerMillion == null) return null
        val inCost = (inputPricePerMillion ?: 0.0) * (inputTokens / 1_000_000.0)
        val outCost = (outputPricePerMillion ?: 0.0) * (outputTokens / 1_000_000.0)
        return inCost + outCost
    }
}
