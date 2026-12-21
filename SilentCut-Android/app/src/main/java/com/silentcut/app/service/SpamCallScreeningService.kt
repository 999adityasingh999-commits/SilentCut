package com.silentcut.app.service

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.telecom.Call
import android.telecom.CallScreeningService
import android.telecom.Connection
import androidx.core.content.ContextCompat
import com.silentcut.app.core.AiRiskScorer
import com.silentcut.app.core.ScreeningDecision
import com.silentcut.app.core.VerificationSignal
import com.silentcut.app.data.SilentCutDbHelper
import com.silentcut.app.data.FilterPreferences
import com.silentcut.app.network.CloudLookupClient
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class SpamCallScreeningService : CallScreeningService() {

    private var cloudExecutor: ExecutorService? = null

    override fun onDestroy() {
        cloudExecutor?.shutdownNow()
        cloudExecutor = null
        super.onDestroy()
    }

    override fun onScreenCall(callDetails: Call.Details) {
        if (callDetails.callDirection != Call.Details.DIRECTION_INCOMING) {
            respondAllow(callDetails)
            return
        }

        val rawNumber = callDetails.handle?.schemeSpecificPart
        val prefs = FilterPreferences(applicationContext).load()
        val db = SilentCutDbHelper.getInstance(applicationContext)

        val isContact = !rawNumber.isNullOrBlank() && isNumberInContacts(rawNumber)
        val normalized = if (!rawNumber.isNullOrBlank()) {
            AiRiskScorer.stripLeadingZero(AiRiskScorer.normalizeNumber(rawNumber))
        } else {
            ""
        }

        val burstCount = if (!isContact && normalized.isNotEmpty()) {
            db.recordAndCountPrefixBurst24h(normalized)
        } else {
            0
        }

        val verification = extractVerificationSignal(callDetails)
        val decision = AiRiskScorer.evaluate(
            rawNumber = rawNumber,
            isSavedContact = isContact,
            verification = verification,
            prefixBurstCount24h = burstCount,
            settings = prefs,
            customRules = db.getAllRules()
        )

        when (decision) {
            is ScreeningDecision.RejectSpam -> {
                db.logCallEvent(rawNumber ?: "Unknown", decision.reason, "BLOCKED")
                respondReject(callDetails)
                return
            }

            is ScreeningDecision.Allow -> {
                // Skip cloud lookup for contacts or when Delivery Pass is active
                if (isContact || prefs.deliveryPassActive || prefs.backendBaseUrl.isBlank() || rawNumber.isNullOrBlank()) {
                    respondAllow(callDetails)
                    return
                }
            }

            is ScreeningDecision.ForwardToVoiceAi -> {
                if (prefs.backendBaseUrl.isBlank() || rawNumber.isNullOrBlank()) {
                    db.logCallEvent(rawNumber ?: "Unknown", decision.reason, "VOICE_AI")
                    respondReject(callDetails)
                    return
                }
            }
        }

        val executor = cloudExecutor ?: Executors.newSingleThreadExecutor().also { cloudExecutor = it }
        executor.execute {
            val verdict = CloudLookupClient.lookupNumber(prefs.backendBaseUrl, rawNumber!!)
            if (verdict != null && verdict.isCompanyOrSpam && verdict.confidence >= prefs.sensitivity.blockThreshold) {
                db.logCallEvent(rawNumber, "${verdict.label} (Crowd ${verdict.confidence}%)", "BLOCKED")
                respondReject(callDetails)
            } else if (prefs.routeUncertainToVoiceAi) {
                db.logCallEvent(rawNumber, "Routed to Hinglish Voice AI (*67*)", "VOICE_AI")
                respondReject(callDetails)
            } else {
                respondAllow(callDetails)
            }
        }
    }

    private fun respondAllow(callDetails: Call.Details) {
        val response = CallResponse.Builder()
            .setDisallowCall(false)
            .setRejectCall(false)
            .setSkipCallLog(false)
            .setSkipNotification(false)
            .build()
        respondToCall(callDetails, response)
    }

    private fun respondReject(callDetails: Call.Details) {
        val response = CallResponse.Builder()
            .setDisallowCall(true)
            .setRejectCall(true)
            .setSkipCallLog(false)
            .setSkipNotification(true)
            .build()
        respondToCall(callDetails, response)
    }

    private fun extractVerificationSignal(callDetails: Call.Details): VerificationSignal {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return VerificationSignal.NOT_VERIFIED
        return when (callDetails.callerNumberVerificationStatus) {
            Connection.VERIFICATION_STATUS_PASSED -> VerificationSignal.PASSED
            Connection.VERIFICATION_STATUS_FAILED -> VerificationSignal.FAILED
            else -> VerificationSignal.NOT_VERIFIED
        }
    }

    private fun isNumberInContacts(phoneNumber: String): Boolean {
        val hasPermission = ContextCompat.checkSelfPermission(
            applicationContext,
            Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPermission) return false

        val lookupUri = Uri.withAppendedPath(
            ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
            Uri.encode(phoneNumber)
        )
        return try {
            contentResolver.query(lookupUri, arrayOf(ContactsContract.PhoneLookup._ID), null, null, null)
                ?.use { it.moveToFirst() } ?: false
        } catch (_: Exception) {
            false
        }
    }
}
