package com.silentcut.app.service

import com.silentcut.app.data.SilentCutDbHelper
import com.silentcut.app.data.FilterPreferences
import com.silentcut.app.network.CloudLookupClient
import com.silentcut.app.notify.GenuineCallerNotifier
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import java.util.concurrent.Executors

/**
 * Receives instant Firebase Push Notifications when the Hinglish AI Voice Screener
 * verifies a genuine human called you (0 idle battery/RAM).
 */
class SilentCutMessagingService : FirebaseMessagingService() {

    private val executor = Executors.newSingleThreadExecutor()

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        val prefs = FilterPreferences(applicationContext)
        prefs.saveFcmToken(token)
        val baseUrl = prefs.load().backendBaseUrl
        if (baseUrl.isNotBlank()) {
            executor.execute {
                CloudLookupClient.registerFcmToken(baseUrl, token)
            }
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        val data = message.data
        val phoneNumber = data["phone_number"] ?: return
        val transcript = data["transcript"] ?: ""

        SilentCutDbHelper.getInstance(applicationContext)
            .logCallEvent(phoneNumber, transcript.ifBlank { "Verified genuine human" }, "GENUINE")

        GenuineCallerNotifier.showGenuineCallerAlert(
            context = applicationContext,
            phoneNumber = phoneNumber,
            transcript = transcript
        )
    }
}
