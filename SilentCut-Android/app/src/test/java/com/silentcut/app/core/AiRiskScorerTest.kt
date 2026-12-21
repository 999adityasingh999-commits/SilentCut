package com.silentcut.app.core

import org.junit.Assert.assertTrue
import org.junit.Test

class AiRiskScorerTest {

    @Test
    fun deliveryPassAllowsUnknownDeliveryAndCloudNumbers() {
        val decision = AiRiskScorer.evaluate(
            rawNumber = "08045678901",
            isSavedContact = false,
            verification = VerificationSignal.NOT_VERIFIED,
            prefixBurstCount24h = 1,
            settings = FilterSettings(routeUncertainToVoiceAi = true, deliveryPassActive = true),
            customRules = emptyList()
        )
        assertTrue(decision is ScreeningDecision.Allow)
    }

    @Test
    fun normalModeBlocksTrai140Spam() {
        val decision = AiRiskScorer.evaluate(
            rawNumber = "+911408801234",
            isSavedContact = false,
            verification = VerificationSignal.NOT_VERIFIED,
            prefixBurstCount24h = 1,
            settings = FilterSettings(blockTrai140 = true, deliveryPassActive = false),
            customRules = emptyList()
        )
        assertTrue(decision is ScreeningDecision.RejectSpam)
    }
}
