package com.silentcut.app.data

import android.content.Context
import com.silentcut.app.core.FilterSettings
import com.silentcut.app.core.SensitivityLevel

class FilterPreferences(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("silentcut_pro_prefs", Context.MODE_PRIVATE)

    fun load(): FilterSettings {
        val levelName = prefs.getString(KEY_SENSITIVITY, SensitivityLevel.MEDIUM.name)
        val sensitivity = runCatching {
            SensitivityLevel.valueOf(levelName ?: SensitivityLevel.MEDIUM.name)
        }.getOrDefault(SensitivityLevel.MEDIUM)

        return FilterSettings(
            blockTrai140 = prefs.getBoolean(KEY_BLOCK_140, true),
            blockTrai160 = prefs.getBoolean(KEY_BLOCK_160, false),
            blockTollFree = prefs.getBoolean(KEY_BLOCK_TOLL_FREE, false),
            allowSavedContacts = prefs.getBoolean(KEY_ALLOW_CONTACTS, true),
            sensitivity = sensitivity,
            routeUncertainToVoiceAi = prefs.getBoolean(KEY_ROUTE_VOICE_AI, false),
            backendBaseUrl = prefs.getString(KEY_BACKEND_URL, "") ?: "",
            voiceForwardNumber = prefs.getString(KEY_VOICE_NUMBER, "") ?: "",
            deliveryPassActive = isDeliveryPassActive()
        )
    }

    /** Zero-battery Delivery Pass: stores expiry timestamp, no background timers needed! */
    fun enableDeliveryPassMinutes(minutes: Int) {
        val until = System.currentTimeMillis() + minutes.toLong() * 60_000L
        prefs.edit()
            .putLong(KEY_DELIVERY_UNTIL_MS, until)
            .putInt(KEY_DELIVERY_SELECTED_MIN, minutes)
            .apply()
    }

    fun getDeliveryPassSelectedMinutes(): Int {
        return if (isDeliveryPassActive()) prefs.getInt(KEY_DELIVERY_SELECTED_MIN, 30) else 0
    }

    fun disableDeliveryPass() {
        prefs.edit()
            .putLong(KEY_DELIVERY_UNTIL_MS, 0L)
            .putInt(KEY_DELIVERY_SELECTED_MIN, 0)
            .apply()
    }

    fun isDeliveryPassActive(): Boolean {
        return System.currentTimeMillis() < prefs.getLong(KEY_DELIVERY_UNTIL_MS, 0L)
    }

    fun deliveryPassRemainingMinutes(): Int {
        val diff = prefs.getLong(KEY_DELIVERY_UNTIL_MS, 0L) - System.currentTimeMillis()
        return if (diff > 0L) ((diff / 60_000L) + 1L).toInt() else 0
    }

    fun saveFcmToken(token: String) = prefs.edit().putString(KEY_FCM_TOKEN, token).apply()
    fun getFcmToken(): String = prefs.getString(KEY_FCM_TOKEN, "") ?: ""

    fun setBlockTrai140(enabled: Boolean) = prefs.edit().putBoolean(KEY_BLOCK_140, enabled).apply()
    fun setBlockTrai160(enabled: Boolean) = prefs.edit().putBoolean(KEY_BLOCK_160, enabled).apply()
    fun setBlockTollFree(enabled: Boolean) = prefs.edit().putBoolean(KEY_BLOCK_TOLL_FREE, enabled).apply()
    fun setAllowSavedContacts(enabled: Boolean) = prefs.edit().putBoolean(KEY_ALLOW_CONTACTS, enabled).apply()
    fun setSensitivity(level: SensitivityLevel) = prefs.edit().putString(KEY_SENSITIVITY, level.name).apply()
    fun setRouteUncertainToVoiceAi(enabled: Boolean) = prefs.edit().putBoolean(KEY_ROUTE_VOICE_AI, enabled).apply()
    fun setBackendBaseUrl(url: String) = prefs.edit().putString(KEY_BACKEND_URL, url.trim().trimEnd('/')).apply()
    fun setVoiceForwardNumber(num: String) = prefs.edit().putString(KEY_VOICE_NUMBER, num.trim()).apply()

    companion object {
        private const val KEY_BLOCK_140 = "block_trai_140"
        private const val KEY_BLOCK_160 = "block_trai_160"
        private const val KEY_BLOCK_TOLL_FREE = "block_toll_free"
        private const val KEY_ALLOW_CONTACTS = "allow_saved_contacts"
        private const val KEY_SENSITIVITY = "ai_sensitivity"
        private const val KEY_ROUTE_VOICE_AI = "route_uncertain_voice_ai"
        private const val KEY_BACKEND_URL = "backend_base_url"
        private const val KEY_VOICE_NUMBER = "voice_forward_number"
        private const val KEY_DELIVERY_UNTIL_MS = "delivery_pass_until_ms"
        private const val KEY_DELIVERY_SELECTED_MIN = "delivery_pass_selected_min"
        private const val KEY_FCM_TOKEN = "fcm_device_token"
    }
}
