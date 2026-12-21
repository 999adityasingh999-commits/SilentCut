package com.silentcut.app.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.silentcut.app.core.AiRiskScorer
import com.silentcut.app.core.CustomBlockRule

data class CallLogEntry(
    val id: Long,
    val number: String,
    val reason: String,
    val action: String,
    val timestampMs: Long
)

data class DashboardStats(
    val blockedCount: Int,
    val voiceScreenedCount: Int,
    val genuineCount: Int
)

class SilentCutDbHelper private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    private val appContext = context.applicationContext

    @Volatile
    private var cachedRules: List<CustomBlockRule>? = null

    init {
        setWriteAheadLoggingEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE custom_rules (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                pattern TEXT NOT NULL,
                label TEXT NOT NULL,
                is_prefix INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE screened_log (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                phone_number TEXT NOT NULL,
                reason TEXT NOT NULL,
                action TEXT NOT NULL,
                timestamp_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE prefix_activity (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                prefix6 TEXT NOT NULL,
                timestamp_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_prefix_ts ON prefix_activity(prefix6, timestamp_ms)")
        db.execSQL("CREATE INDEX idx_log_action ON screened_log(action)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS custom_rules")
        db.execSQL("DROP TABLE IF EXISTS screened_log")
        db.execSQL("DROP TABLE IF EXISTS prefix_activity")
        onCreate(db)
    }

    fun recordAndCountPrefixBurst24h(normalizedNumber: String): Int {
        if (normalizedNumber.length < 6) return 0
        val prefix6 = normalizedNumber.substring(0, 6)
        val now = System.currentTimeMillis()
        val cutoff = now - 24L * 60L * 60L * 1000L

        val db = writableDatabase
        db.delete("prefix_activity", "timestamp_ms < ?", arrayOf(cutoff.toString()))
        val values = ContentValues(2).apply {
            put("prefix6", prefix6)
            put("timestamp_ms", now)
        }
        db.insert("prefix_activity", null, values)

        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM prefix_activity WHERE prefix6 = ? AND timestamp_ms >= ?",
            arrayOf(prefix6, cutoff.toString())
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }

    /**
     * Smart Prefix Auto-Learning:
     * Returns the 6-digit prefix if >= 2 blocked/custom numbers share it
     * and no prefix rule exists for it yet.
     */
    fun findSmartPrefixCandidate(rawNumber: String): String? {
        val norm = AiRiskScorer.stripLeadingZero(AiRiskScorer.normalizeNumber(rawNumber))
        if (norm.length < 6) return null
        val prefix6 = norm.substring(0, 6)

        val rules = getAllRules()
        // Already covered by a prefix rule?
        if (rules.any { it.isPrefix && AiRiskScorer.stripLeadingZero(AiRiskScorer.normalizeNumber(it.pattern)) == prefix6 }) {
            return null
        }

        val matchingExactRules = rules.count {
            !it.isPrefix && AiRiskScorer.stripLeadingZero(AiRiskScorer.normalizeNumber(it.pattern)).startsWith(prefix6)
        }
        if (matchingExactRules >= 2) return prefix6

        val matchingBlockedLogs = getRecentLogs(100).count {
            it.action == "BLOCKED" &&
                AiRiskScorer.stripLeadingZero(AiRiskScorer.normalizeNumber(it.number)).startsWith(prefix6)
        }
        return if (matchingExactRules + matchingBlockedLogs >= 2) prefix6 else null
    }

    fun getAllRules(): List<CustomBlockRule> {
        cachedRules?.let { return it }
        val list = mutableListOf<CustomBlockRule>()
        readableDatabase.query(
            "custom_rules",
            arrayOf("id", "pattern", "label", "is_prefix"),
            null, null, null, null,
            "id DESC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                list.add(
                    CustomBlockRule(
                        id = cursor.getLong(0),
                        pattern = cursor.getString(1),
                        label = cursor.getString(2),
                        isPrefix = cursor.getInt(3) == 1
                    )
                )
            }
        }
        cachedRules = list
        return list
    }

    fun addRule(pattern: String, label: String, isPrefix: Boolean): Long {
        val values = ContentValues(3).apply {
            put("pattern", pattern.trim())
            put("label", label.trim().ifEmpty { "Company / Spam" })
            put("is_prefix", if (isPrefix) 1 else 0)
        }
        val id = writableDatabase.insert("custom_rules", null, values)
        cachedRules = null
        return id
    }

    fun deleteRule(id: Long) {
        writableDatabase.delete("custom_rules", "id = ?", arrayOf(id.toString()))
        cachedRules = null
    }

    fun logCallEvent(number: String, reason: String, action: String) {
        val db = writableDatabase
        val values = ContentValues(4).apply {
            put("phone_number", number)
            put("reason", reason)
            put("action", action)
            put("timestamp_ms", System.currentTimeMillis())
        }
        db.insert("screened_log", null, values)
        db.execSQL(
            "DELETE FROM screened_log WHERE id NOT IN (SELECT id FROM screened_log ORDER BY id DESC LIMIT 150)"
        )
    }

    fun getStats(): DashboardStats {
        var blocked = 0
        var voiceAi = 0
        var genuine = 0
        readableDatabase.rawQuery(
            "SELECT action, COUNT(*) FROM screened_log GROUP BY action",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                when (cursor.getString(0)) {
                    "BLOCKED" -> blocked = cursor.getInt(1)
                    "VOICE_AI" -> voiceAi = cursor.getInt(1)
                    "GENUINE" -> genuine = cursor.getInt(1)
                }
            }
        }
        return DashboardStats(blocked, voiceAi, genuine)
    }

    fun getRecentLogs(limit: Int = 25): List<CallLogEntry> {
        val list = mutableListOf<CallLogEntry>()
        readableDatabase.query(
            "screened_log",
            arrayOf("id", "phone_number", "reason", "action", "timestamp_ms"),
            null, null, null, null,
            "id DESC",
            limit.toString()
        ).use { cursor ->
            while (cursor.moveToNext()) {
                list.add(
                    CallLogEntry(
                        id = cursor.getLong(0),
                        number = cursor.getString(1),
                        reason = cursor.getString(2),
                        action = cursor.getString(3),
                        timestampMs = cursor.getLong(4)
                    )
                )
            }
        }
        return list
    }

    fun getCutCallLogs(limit: Int = 50): List<CallLogEntry> {
        val list = mutableListOf<CallLogEntry>()
        readableDatabase.query(
            "screened_log",
            arrayOf("id", "phone_number", "reason", "action", "timestamp_ms"),
            "action = ?",
            arrayOf("BLOCKED"),
            null, null,
            "id DESC",
            limit.toString()
        ).use { cursor ->
            while (cursor.moveToNext()) {
                list.add(
                    CallLogEntry(
                        id = cursor.getLong(0),
                        number = cursor.getString(1),
                        reason = cursor.getString(2),
                        action = cursor.getString(3),
                        timestampMs = cursor.getLong(4)
                    )
                )
            }
        }
        return list
    }

    fun getDatabaseStorageBytes(): Long {
        val dbFile = appContext.getDatabasePath(DB_NAME)
        val walFile = java.io.File("${dbFile.path}-wal")
        val shmFile = java.io.File("${dbFile.path}-shm")
        var total = 0L
        if (dbFile.exists()) total += dbFile.length()
        if (walFile.exists()) total += walFile.length()
        if (shmFile.exists()) total += shmFile.length()
        return total
    }

    /** Deletes all saved call logs + activity history and physically shrinks SQLite files via VACUUM. */
    fun clearAllLogsAndFreeStorage() {
        val db = writableDatabase
        db.delete("screened_log", null, null)
        db.delete("prefix_activity", null, null)
        try {
            db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
            db.execSQL("VACUUM")
        } catch (_: Exception) {
            // Safe fallback if another reader briefly holds a lock
        }
    }

    companion object {
        private const val DB_NAME = "silentcut_pro_v4.db"
        private const val DB_VERSION = 4

        @Volatile
        private var instance: SilentCutDbHelper? = null

        fun getInstance(context: Context): SilentCutDbHelper {
            return instance ?: synchronized(this) {
                instance ?: SilentCutDbHelper(context).also { instance = it }
            }
        }
    }
}
