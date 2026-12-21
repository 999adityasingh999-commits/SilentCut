package com.silentcut.app.network

import com.silentcut.app.core.AiRiskScorer
import com.silentcut.app.core.HashUtil
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class CloudSpamVerdict(
    val isCompanyOrSpam: Boolean,
    val confidence: Int,
    val label: String
)

data class GenuineCallerAlert(
    val id: String,
    val phoneNumber: String,
    val transcript: String,
    val summary: String
)

/**
 * Zero-dependency HTTP client using HttpURLConnection.
 * Sends only SHA-256 hashes for privacy-first spam lookups & crowd reports.
 */
object CloudLookupClient {

    fun lookupNumber(baseUrl: String, phoneNumber: String): CloudSpamVerdict? {
        if (baseUrl.isBlank()) return null
        var conn: HttpURLConnection? = null
        return try {
            val norm = AiRiskScorer.stripLeadingZero(AiRiskScorer.normalizeNumber(phoneNumber))
            val hash = HashUtil.sha256(norm)
            val encodedHash = URLEncoder.encode(hash, "UTF-8")
            conn = (URL("$baseUrl/screen/lookup?number_hash=$encodedHash").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 1500
                readTimeout = 1800
            }
            if (conn.responseCode == 200) {
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(body)
                CloudSpamVerdict(
                    isCompanyOrSpam = json.optBoolean("is_company_or_spam", false),
                    confidence = json.optInt("confidence", 0),
                    label = json.optString("label", "Community Spam")
                )
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    /** Privacy-first crowd report: sends only SHA-256(number) + category, never contacts. */
    fun reportSpamHash(baseUrl: String, phoneNumber: String, category: String = "Company/Spam"): Boolean {
        if (baseUrl.isBlank()) return false
        var conn: HttpURLConnection? = null
        return try {
            val norm = AiRiskScorer.stripLeadingZero(AiRiskScorer.normalizeNumber(phoneNumber))
            val payload = JSONObject().apply {
                put("number_hash", HashUtil.sha256(norm))
                put("category", category)
            }.toString()

            conn = (URL("$baseUrl/community/report").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 2500
                readTimeout = 2500
                setRequestProperty("Content-Type", "application/json")
            }
            OutputStreamWriter(conn.outputStream).use { it.write(payload) }
            conn.responseCode in 200..299
        } catch (_: Exception) {
            false
        } finally {
            conn?.disconnect()
        }
    }

    fun registerFcmToken(baseUrl: String, token: String): Boolean {
        if (baseUrl.isBlank() || token.isBlank()) return false
        var conn: HttpURLConnection? = null
        return try {
            val payload = JSONObject().apply { put("fcm_token", token) }.toString()
            conn = (URL("$baseUrl/devices/register").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 2500
                readTimeout = 2500
                setRequestProperty("Content-Type", "application/json")
            }
            OutputStreamWriter(conn.outputStream).use { it.write(payload) }
            conn.responseCode in 200..299
        } catch (_: Exception) {
            false
        } finally {
            conn?.disconnect()
        }
    }

    fun fetchPendingGenuineAlerts(baseUrl: String): List<GenuineCallerAlert> {
        if (baseUrl.isBlank()) return emptyList()
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL("$baseUrl/alerts/pending").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 2500
                readTimeout = 2500
            }
            if (conn.responseCode != 200) return emptyList()
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val arr = JSONArray(body)
            val result = ArrayList<GenuineCallerAlert>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                result.add(
                    GenuineCallerAlert(
                        id = obj.optString("id"),
                        phoneNumber = obj.optString("phone_number"),
                        transcript = obj.optString("transcript"),
                        summary = obj.optString("summary", "Genuine human caller")
                    )
                )
            }
            result
        } catch (_: Exception) {
            emptyList()
        } finally {
            conn?.disconnect()
        }
    }
}
