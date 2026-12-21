package com.silentcut.app.core

enum class SensitivityLevel(val blockThreshold: Int) {
    LOW(80),
    MEDIUM(60),
    STRICT(40)
}

enum class VerificationSignal {
    PASSED,
    FAILED,
    NOT_VERIFIED
}

data class FilterSettings(
    val blockTrai140: Boolean = true,
    val blockTrai160: Boolean = false,
    val blockTollFree: Boolean = false,
    val allowSavedContacts: Boolean = true,
    val sensitivity: SensitivityLevel = SensitivityLevel.MEDIUM,
    val routeUncertainToVoiceAi: Boolean = false,
    val backendBaseUrl: String = "",
    val voiceForwardNumber: String = "",
    val deliveryPassActive: Boolean = false
)

data class CustomBlockRule(
    val id: Long = 0,
    val pattern: String,
    val label: String,
    val isPrefix: Boolean
)

data class RiskAssessment(
    val score: Int,
    val primaryReason: String
)

sealed class ScreeningDecision {
    data class Allow(val reason: String, val riskScore: Int = 0) : ScreeningDecision()
    data class RejectSpam(val reason: String, val riskScore: Int) : ScreeningDecision()
    data class ForwardToVoiceAi(val reason: String, val riskScore: Int) : ScreeningDecision()
}

object AiRiskScorer {

    private val CORPORATE_PRI_PREFIXES = arrayOf(
        "0114", "0116",   // Delhi NCR
        "01204", "01206", // Noida
        "01244", "01246", // Gurugram
        "0224", "0226",   // Mumbai
        "0804", "0806",   // Bengaluru
        "0404", "0406",   // Hyderabad
        "0444", "0446",   // Chennai
        "0204", "0206",   // Pune
        "0334", "0336"    // Kolkata
    )

    fun normalizeNumber(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (i in 0 until raw.length) {
            val ch = raw[i]
            if (ch in '0'..'9') sb.append(ch)
        }
        val digits = sb.toString()
        return if (digits.length > 10 && digits.startsWith("91")) {
            digits.substring(2)
        } else {
            digits
        }
    }

    fun stripLeadingZero(normalized: String): String {
        return if (normalized.length > 10 && normalized[0] == '0') {
            normalized.substring(1)
        } else {
            normalized
        }
    }

    fun scoreCall(
        rawNumber: String,
        verification: VerificationSignal,
        prefixBurstCount24h: Int,
        settings: FilterSettings
    ): RiskAssessment {
        val normalized = normalizeNumber(rawNumber)
        val noZero = stripLeadingZero(normalized)
        var score = 0
        var topReason = ""

        if (noZero.length >= 10 && noZero.startsWith("140")) {
            score += if (settings.blockTrai140) 95 else 55
            topReason = "TRAI 140 telemarketer"
        } else if (noZero.length >= 10 && noZero.startsWith("160")) {
            score += if (settings.blockTrai160) 85 else 25
            topReason = "TRAI 160 enterprise/service"
        } else if (noZero.startsWith("1800") || noZero.startsWith("1860")) {
            score += if (settings.blockTollFree) 85 else 30
            topReason = "Corporate 1800/1860"
        }

        val withZero = if (normalized.isNotEmpty() && normalized[0] == '0') normalized else "0$normalized"
        for (i in CORPORATE_PRI_PREFIXES.indices) {
            if (withZero.startsWith(CORPORATE_PRI_PREFIXES[i])) {
                score += 45
                if (topReason.isEmpty()) topReason = "Corporate PRI/call-center range"
                break
            }
        }

        when (verification) {
            VerificationSignal.FAILED -> {
                score += 45
                if (topReason.isEmpty()) topReason = "Failed carrier verification"
            }
            VerificationSignal.NOT_VERIFIED -> score += 10
            VerificationSignal.PASSED -> score = (score - 10).coerceAtLeast(0)
        }

        if (prefixBurstCount24h >= 3) {
            score += 40
            if (topReason.isEmpty()) topReason = "Prefix burst ($prefixBurstCount24h calls/24h)"
        } else if (prefixBurstCount24h == 2) {
            score += 20
            if (topReason.isEmpty()) topReason = "Repeated prefix activity"
        }

        if (hasHighDigitRepetition(noZero)) {
            score += 15
            if (topReason.isEmpty()) topReason = "Corporate/virtual digit pattern"
        }

        return RiskAssessment(
            score = score.coerceIn(0, 100),
            primaryReason = if (topReason.isEmpty()) "AI company/spam pattern" else topReason
        )
    }

    fun evaluate(
        rawNumber: String?,
        isSavedContact: Boolean,
        verification: VerificationSignal,
        prefixBurstCount24h: Int,
        settings: FilterSettings,
        customRules: List<CustomBlockRule>
    ): ScreeningDecision {
        // 1. Saved contacts ("feed numbers") always ring immediately
        if (settings.allowSavedContacts && isSavedContact) {
            return ScreeningDecision.Allow("Saved contact", 0)
        }

        if (rawNumber.isNullOrBlank()) {
            return if (settings.routeUncertainToVoiceAi && !settings.deliveryPassActive) {
                ScreeningDecision.ForwardToVoiceAi("Hidden caller -> Voice AI", 50)
            } else {
                ScreeningDecision.Allow("Private/hidden number", 30)
            }
        }

        val normalized = stripLeadingZero(normalizeNumber(rawNumber))
        if (normalized.isEmpty()) {
            return ScreeningDecision.Allow("Unparseable number", 0)
        }

        // 2. Explicit custom block rules always enforced
        for (i in customRules.indices) {
            val rule = customRules[i]
            val cleanPattern = stripLeadingZero(normalizeNumber(rule.pattern))
            if (cleanPattern.isEmpty()) continue
            val matched = if (rule.isPrefix) {
                normalized.startsWith(cleanPattern)
            } else {
                normalized == cleanPattern
            }
            if (matched) {
                val tag = rule.label.ifBlank { "Custom rule" }
                return ScreeningDecision.RejectSpam("Blocked: $tag", 100)
            }
        }

        // 3. On-Device AI Risk Scorer
        val assessment = scoreCall(rawNumber, verification, prefixBurstCount24h, settings)

        // Delivery Pass (30m / 1h): lets ALL unknown numbers (Blinkit/Zepto/masked cloud numbers)
        // ring straight through without cutting or routing to Voice AI!
        if (settings.deliveryPassActive) {
            return ScreeningDecision.Allow("Delivery Pass active — unknown caller allowed", assessment.score)
        }

        if (assessment.score >= settings.sensitivity.blockThreshold) {
            return ScreeningDecision.RejectSpam(
                reason = "${assessment.primaryReason} (${assessment.score}%)",
                riskScore = assessment.score
            )
        }

        // 4. Uncertain unknown caller
        if (settings.routeUncertainToVoiceAi) {
            return ScreeningDecision.ForwardToVoiceAi(
                reason = "Uncertain (${assessment.score}%) -> Voice AI",
                riskScore = assessment.score
            )
        }

        return ScreeningDecision.Allow("Unknown non-spam caller", assessment.score)
    }

    private fun hasHighDigitRepetition(digits: String): Boolean {
        if (digits.length < 8) return false
        val counts = IntArray(10)
        var maxCount = 0
        for (i in 0 until digits.length) {
            val d = digits[i] - '0'
            if (d in 0..9) {
                val c = ++counts[d]
                if (c > maxCount) maxCount = c
            }
        }
        return maxCount >= digits.length - 3
    }
}
