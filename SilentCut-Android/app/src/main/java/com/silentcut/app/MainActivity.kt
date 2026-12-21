package com.silentcut.app

import android.Manifest
import android.app.StatusBarManager
import android.app.role.RoleManager
import android.content.ComponentName
import android.graphics.drawable.Icon
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.service.quicksettings.TileService
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.silentcut.app.core.AiRiskScorer
import com.silentcut.app.core.ScreeningDecision
import com.silentcut.app.core.SensitivityLevel
import com.silentcut.app.core.VerificationSignal
import com.silentcut.app.data.SilentCutDbHelper
import com.silentcut.app.data.FilterPreferences
import com.silentcut.app.network.CloudLookupClient
import com.silentcut.app.notify.GenuineCallerNotifier
import com.silentcut.app.service.DeliveryModeTileService
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.card.MaterialCardView
import com.google.android.material.switchmaterial.SwitchMaterial
import com.google.android.material.textfield.TextInputEditText
import com.google.firebase.messaging.FirebaseMessaging
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: FilterPreferences
    private lateinit var db: SilentCutDbHelper
    private val ioExecutor = Executors.newSingleThreadExecutor()

    private lateinit var tvShieldBadge: TextView
    private lateinit var tvShieldSubtitle: TextView
    private lateinit var tvStatBlocked: TextView
    private lateinit var tvStatVoice: TextView
    private lateinit var tvStatGenuine: TextView
    private lateinit var tvDeliveryStatus: TextView
    private lateinit var btnDelivery30m: MaterialButton
    private lateinit var btnDelivery60m: MaterialButton
    private lateinit var btnDeliveryOff: MaterialButton
    private lateinit var btnPinControlCenterTile: MaterialButton

    private lateinit var cardSetup: MaterialCardView
    private lateinit var btnEnableRole: MaterialButton
    private lateinit var btnGrantContacts: MaterialButton
    private lateinit var btnGrantNotifications: MaterialButton

    private lateinit var toggleSensitivity: MaterialButtonToggleGroup
    private lateinit var switchAllowContacts: SwitchMaterial
    private lateinit var switchBlock140: SwitchMaterial
    private lateinit var switchBlock160: SwitchMaterial
    private lateinit var switchBlockTollFree: SwitchMaterial
    private lateinit var switchVoiceAiMode: SwitchMaterial
    private lateinit var etTestNumber: TextInputEditText
    private lateinit var btnRunAiTest: MaterialButton
    private lateinit var tvAiTestResult: TextView

    private lateinit var etBackendUrl: TextInputEditText
    private lateinit var etForwardNumber: TextInputEditText
    private lateinit var btnSaveVoiceConfig: MaterialButton
    private lateinit var btnEnableForward67: MaterialButton
    private lateinit var btnDisableForward67: MaterialButton
    private lateinit var btnSyncGenuineAlerts: MaterialButton
    private lateinit var btnTestGenuineAlert: MaterialButton

    private lateinit var etPattern: TextInputEditText
    private lateinit var etLabel: TextInputEditText
    private lateinit var cbIsPrefix: CheckBox
    private lateinit var btnAddRule: MaterialButton

    private lateinit var rulesContainer: LinearLayout
    private lateinit var tvLogStorageInfo: TextView
    private lateinit var toggleLogFilter: MaterialButtonToggleGroup
    private lateinit var logContainer: LinearLayout
    private lateinit var btnClearLog: MaterialButton
    private var showOnlyCutCalls = true

    private val requestRoleLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { refreshStatusAndStats() }

    private val requestContactsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { refreshStatusAndStats() }

    private val requestNotificationsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { refreshStatusAndStats() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = FilterPreferences(this)
        db = SilentCutDbHelper.getInstance(this)
        GenuineCallerNotifier.ensureChannel(this)

        handleShortcutIntent(intent)
        bindViews()
        setupControls()
        setupActions()
        refreshStatusAndStats()
        refreshRulesList()
        refreshLogs()
        tryRegisterFcmToken()
    }

    private fun handleShortcutIntent(intent: Intent?) {
        when (intent?.action) {
            "com.silentcut.app.ACTION_DELIVERY_30M" -> {
                prefs.enableDeliveryPassMinutes(30)
                Toast.makeText(this, "Delivery Pass ON for 30 min!", Toast.LENGTH_SHORT).show()
            }
            "com.silentcut.app.ACTION_DELIVERY_60M" -> {
                prefs.enableDeliveryPassMinutes(60)
                Toast.makeText(this, "Delivery Pass ON for 1 hour!", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShortcutIntent(intent)
        syncControlCenterTile()
        refreshStatusAndStats()
    }

    private fun syncControlCenterTile() {
        runCatching {
            TileService.requestListeningState(
                this,
                ComponentName(this, DeliveryModeTileService::class.java)
            )
        }
    }

    override fun onResume() {
        super.onResume()
        refreshStatusAndStats()
        refreshLogs()
    }

    override fun onDestroy() {
        ioExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun bindViews() {
        tvShieldBadge = findViewById(R.id.tvShieldBadge)
        tvShieldSubtitle = findViewById(R.id.tvShieldSubtitle)
        tvStatBlocked = findViewById(R.id.tvStatBlocked)
        tvStatVoice = findViewById(R.id.tvStatVoice)
        tvStatGenuine = findViewById(R.id.tvStatGenuine)
        tvDeliveryStatus = findViewById(R.id.tvDeliveryStatus)
        btnDelivery30m = findViewById(R.id.btnDelivery30m)
        btnDelivery60m = findViewById(R.id.btnDelivery60m)
        btnDeliveryOff = findViewById(R.id.btnDeliveryOff)
        btnPinControlCenterTile = findViewById(R.id.btnPinControlCenterTile)

        cardSetup = findViewById(R.id.cardSetup)
        btnEnableRole = findViewById(R.id.btnEnableRole)
        btnGrantContacts = findViewById(R.id.btnGrantContacts)
        btnGrantNotifications = findViewById(R.id.btnGrantNotifications)

        toggleSensitivity = findViewById(R.id.toggleSensitivity)
        switchAllowContacts = findViewById(R.id.switchAllowContacts)
        switchBlock140 = findViewById(R.id.switchBlock140)
        switchBlock160 = findViewById(R.id.switchBlock160)
        switchBlockTollFree = findViewById(R.id.switchBlockTollFree)
        switchVoiceAiMode = findViewById(R.id.switchVoiceAiMode)
        etTestNumber = findViewById(R.id.etTestNumber)
        btnRunAiTest = findViewById(R.id.btnRunAiTest)
        tvAiTestResult = findViewById(R.id.tvAiTestResult)

        etBackendUrl = findViewById(R.id.etBackendUrl)
        etForwardNumber = findViewById(R.id.etForwardNumber)
        btnSaveVoiceConfig = findViewById(R.id.btnSaveVoiceConfig)
        btnEnableForward67 = findViewById(R.id.btnEnableForward67)
        btnDisableForward67 = findViewById(R.id.btnDisableForward67)
        btnSyncGenuineAlerts = findViewById(R.id.btnSyncGenuineAlerts)
        btnTestGenuineAlert = findViewById(R.id.btnTestGenuineAlert)

        etPattern = findViewById(R.id.etPattern)
        etLabel = findViewById(R.id.etLabel)
        cbIsPrefix = findViewById(R.id.cbIsPrefix)
        btnAddRule = findViewById(R.id.btnAddRule)

        rulesContainer = findViewById(R.id.rulesContainer)
        tvLogStorageInfo = findViewById(R.id.tvLogStorageInfo)
        toggleLogFilter = findViewById(R.id.toggleLogFilter)
        logContainer = findViewById(R.id.logContainer)
        btnClearLog = findViewById(R.id.btnClearLog)
    }

    private fun setupControls() {
        val current = prefs.load()
        switchAllowContacts.isChecked = current.allowSavedContacts
        switchBlock140.isChecked = current.blockTrai140
        switchBlock160.isChecked = current.blockTrai160
        switchBlockTollFree.isChecked = current.blockTollFree
        switchVoiceAiMode.isChecked = current.routeUncertainToVoiceAi
        etBackendUrl.setText(current.backendBaseUrl)
        etForwardNumber.setText(current.voiceForwardNumber)

        val checkedBtnId = when (current.sensitivity) {
            SensitivityLevel.LOW -> R.id.btnSensLow
            SensitivityLevel.MEDIUM -> R.id.btnSensMed
            SensitivityLevel.STRICT -> R.id.btnSensStrict
        }
        toggleSensitivity.check(checkedBtnId)

        toggleSensitivity.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val level = when (checkedId) {
                R.id.btnSensLow -> SensitivityLevel.LOW
                R.id.btnSensStrict -> SensitivityLevel.STRICT
                else -> SensitivityLevel.MEDIUM
            }
            prefs.setSensitivity(level)
        }

        switchAllowContacts.setOnCheckedChangeListener { _, checked -> prefs.setAllowSavedContacts(checked) }
        switchBlock140.setOnCheckedChangeListener { _, checked -> prefs.setBlockTrai140(checked) }
        switchBlock160.setOnCheckedChangeListener { _, checked -> prefs.setBlockTrai160(checked) }
        switchBlockTollFree.setOnCheckedChangeListener { _, checked -> prefs.setBlockTollFree(checked) }
        switchVoiceAiMode.setOnCheckedChangeListener { _, checked -> prefs.setRouteUncertainToVoiceAi(checked) }

        toggleLogFilter.check(R.id.btnFilterCutOnly)
        toggleLogFilter.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            showOnlyCutCalls = (checkedId == R.id.btnFilterCutOnly)
            refreshLogs()
        }
    }

    private fun setupActions() {
        btnDelivery30m.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            prefs.enableDeliveryPassMinutes(30)
            syncControlCenterTile()
            Toast.makeText(this, "Delivery Pass ON for 30 min — unknown callers ring normally!", Toast.LENGTH_SHORT).show()
            refreshStatusAndStats()
        }

        btnDelivery60m.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            prefs.enableDeliveryPassMinutes(60)
            syncControlCenterTile()
            Toast.makeText(this, "Delivery Pass ON for 1 hour — unknown callers ring normally!", Toast.LENGTH_SHORT).show()
            refreshStatusAndStats()
        }

        btnDeliveryOff.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            prefs.disableDeliveryPass()
            syncControlCenterTile()
            Toast.makeText(this, "Delivery Pass turned off", Toast.LENGTH_SHORT).show()
            refreshStatusAndStats()
        }

        btnRunAiTest.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            val sample = etTestNumber.text?.toString()?.trim().orEmpty()
            if (sample.isEmpty()) {
                Toast.makeText(this, "Type a number to simulate AI screening", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val decision = AiRiskScorer.evaluate(
                rawNumber = sample,
                isSavedContact = false,
                verification = VerificationSignal.NOT_VERIFIED,
                prefixBurstCount24h = 1,
                settings = prefs.load(),
                customRules = db.getAllRules()
            )
            tvAiTestResult.visibility = View.VISIBLE
            when (decision) {
                is ScreeningDecision.RejectSpam -> {
                    tvAiTestResult.text = "RESULT: AUTO-CUT • ${decision.reason}"
                    tvAiTestResult.setTextColor(ContextCompat.getColor(this, R.color.cg_red))
                }
                is ScreeningDecision.ForwardToVoiceAi -> {
                    tvAiTestResult.text = "RESULT: VOICE AI • ${decision.reason}"
                    tvAiTestResult.setTextColor(ContextCompat.getColor(this, R.color.cg_amber))
                }
                is ScreeningDecision.Allow -> {
                    tvAiTestResult.text = "RESULT: RINGS NORMALLY • ${decision.reason} (Risk ${decision.riskScore}%)"
                    tvAiTestResult.setTextColor(ContextCompat.getColor(this, R.color.cg_primary))
                }
            }
        }

        btnPinControlCenterTile.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val statusBarManager = getSystemService(StatusBarManager::class.java)
                statusBarManager?.requestAddTileService(
                    ComponentName(this, DeliveryModeTileService::class.java),
                    "Delivery Pass",
                    Icon.createWithResource(this, R.drawable.ic_delivery_tile),
                    mainExecutor
                ) { resultCode ->
                    val msg = when (resultCode) {
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> "Added to Control Center!"
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> "Already in your Control Center!"
                        else -> "Open Control Center -> Customize -> drag Delivery Pass up"
                    }
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                }
            } else {
                Toast.makeText(this, "Swipe down -> Customize -> drag Delivery Pass into your Control Center", Toast.LENGTH_LONG).show()
            }
        }

        btnEnableRole.setOnClickListener {
            val roleManager = getSystemService(Context.ROLE_SERVICE) as RoleManager
            if (roleManager.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING)) {
                requestRoleLauncher.launch(roleManager.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING))
            }
        }

        btnGrantContacts.setOnClickListener {
            requestContactsLauncher.launch(Manifest.permission.READ_CONTACTS)
        }

        btnGrantNotifications.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                requestNotificationsLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        btnSaveVoiceConfig.setOnClickListener {
            prefs.setBackendBaseUrl(etBackendUrl.text?.toString() ?: "")
            prefs.setVoiceForwardNumber(etForwardNumber.text?.toString() ?: "")
            tryRegisterFcmToken()
            Toast.makeText(this, "Voice AI & Firebase push config saved", Toast.LENGTH_SHORT).show()
        }

        btnEnableForward67.setOnClickListener {
            val forwardNum = etForwardNumber.text?.toString()?.trim().orEmpty()
            if (forwardNum.isEmpty()) {
                Toast.makeText(this, "Enter your AI virtual number first", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            prefs.setVoiceForwardNumber(forwardNum)
            val mmi = Uri.encode("*67*$forwardNum#")
            startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$mmi")))
        }

        btnDisableForward67.setOnClickListener {
            val mmi = Uri.encode("##67#")
            startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$mmi")))
        }

        btnSyncGenuineAlerts.setOnClickListener {
            val url = prefs.load().backendBaseUrl
            if (url.isBlank()) {
                Toast.makeText(this, "Save your AI Backend URL first", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            ioExecutor.execute {
                val alerts = CloudLookupClient.fetchPendingGenuineAlerts(url)
                runOnUiThread {
                    if (alerts.isEmpty()) {
                        Toast.makeText(this, "No pending genuine caller alerts", Toast.LENGTH_SHORT).show()
                    } else {
                        for (alert in alerts) {
                            GenuineCallerNotifier.showGenuineCallerAlert(this, alert.phoneNumber, alert.transcript)
                            db.logCallEvent(alert.phoneNumber, alert.transcript, "GENUINE")
                        }
                        refreshStatusAndStats()
                        refreshLogs()
                    }
                }
            }
        }

        btnTestGenuineAlert.setOnClickListener {
            GenuineCallerNotifier.showGenuineCallerAlert(
                this,
                "+91 98765 43210",
                "Bhaiya Blinkit delivery lekar gate pe khada hoon."
            )
            Toast.makeText(this, "Test alert sent (with Call Back & Save Contact)", Toast.LENGTH_SHORT).show()
        }

        btnAddRule.setOnClickListener {
            val pattern = etPattern.text?.toString()?.trim().orEmpty()
            val label = etLabel.text?.toString()?.trim().orEmpty()
            val isPrefix = cbIsPrefix.isChecked
            if (pattern.isEmpty()) {
                Toast.makeText(this, "Enter a number or prefix", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            db.addRule(pattern, label, isPrefix)
            etPattern.text?.clear()
            etLabel.text?.clear()
            cbIsPrefix.isChecked = false
            refreshRulesList()

            if (!isPrefix) {
                checkAndPromptSmartPrefix(pattern)
            }
        }

        btnClearLog.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Delete All Call Logs?")
                .setMessage("This will permanently delete all saved cut-call logs and compact the database to free phone storage.")
                .setPositiveButton("Delete & Free Storage") { _, _ ->
                    db.clearAllLogsAndFreeStorage()
                    refreshStatusAndStats()
                    refreshLogs()
                    Toast.makeText(this, "All call logs deleted — storage freed!", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    /** Smart Prefix Auto-Learning prompt when 2+ numbers share a 6-digit block */
    private fun checkAndPromptSmartPrefix(rawNumber: String) {
        val prefix6 = db.findSmartPrefixCandidate(rawNumber) ?: return
        AlertDialog.Builder(this)
            .setTitle("Smart Prefix Auto-Learning")
            .setMessage("You've blocked multiple numbers starting with $prefix6. Block the entire $prefix6* corporate block?")
            .setPositiveButton("Block $prefix6*") { _, _ ->
                db.addRule(prefix6, "Auto-learned prefix block", isPrefix = true)
                refreshRulesList()
                Toast.makeText(this, "Prefix $prefix6* blocked", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Not now", null)
            .show()
    }

    private fun tryRegisterFcmToken() {
        runCatching {
            FirebaseMessaging.getInstance().token.addOnSuccessListener { token ->
                if (!token.isNullOrBlank()) {
                    prefs.saveFcmToken(token)
                    val url = prefs.load().backendBaseUrl
                    if (url.isNotBlank()) {
                        ioExecutor.execute { CloudLookupClient.registerFcmToken(url, token) }
                    }
                }
            }
        }
    }

    private fun refreshStatusAndStats() {
        val roleManager = getSystemService(Context.ROLE_SERVICE) as RoleManager
        val roleActive = roleManager.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)
        val hasContacts = ContextCompat.checkSelfPermission(
            this, Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED
        val hasNotif = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                this, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED

        btnEnableRole.visibility = if (roleActive) View.GONE else View.VISIBLE
        btnGrantContacts.visibility = if (hasContacts) View.GONE else View.VISIBLE
        btnGrantNotifications.visibility = if (hasNotif) View.GONE else View.VISIBLE

        val allReady = roleActive && hasContacts && hasNotif
        cardSetup.visibility = if (allReady) View.GONE else View.VISIBLE

        if (prefs.isDeliveryPassActive()) {
            val mins = prefs.deliveryPassRemainingMinutes()
            tvDeliveryStatus.text = "Delivery Pass ACTIVE (${mins}m left) — unknown callers won't be cut"
            btnDeliveryOff.isEnabled = true
        } else {
            tvDeliveryStatus.text = "Ordering from Blinkit / Zepto? Allow unknown calls:"
            btnDeliveryOff.isEnabled = false
        }

        if (allReady) {
            tvShieldBadge.text = if (prefs.isDeliveryPassActive()) {
                "DELIVERY PASS • RIDERS RING"
            } else {
                "SHIELD ACTIVE • 0 MB IDLE"
            }
            tvShieldBadge.setBackgroundResource(
                if (prefs.isDeliveryPassActive()) R.drawable.bg_badge_amber else R.drawable.bg_badge_green
            )
            tvShieldSubtitle.text = "On-device AI + Hinglish Voice Screener ready. Saved contacts always ring."
        } else {
            tvShieldBadge.text = "SETUP REQUIRED"
            tvShieldBadge.setBackgroundResource(R.drawable.bg_badge_amber)
            tvShieldSubtitle.text = "Complete the quick permissions below to activate silent spam protection."
        }

        val stats = db.getStats()
        tvStatBlocked.text = stats.blockedCount.toString()
        tvStatVoice.text = stats.voiceScreenedCount.toString()
        tvStatGenuine.text = stats.genuineCount.toString()
    }

    private fun refreshRulesList() {
        rulesContainer.removeAllViews()
        val rules = db.getAllRules()
        if (rules.isEmpty()) {
            val empty = TextView(this).apply {
                text = "No custom rules yet. On-device AI & TRAI 140 protection is running."
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.cg_text_muted))
                textSize = 13f
            }
            rulesContainer.addView(empty)
            return
        }

        val inflater = LayoutInflater.from(this)
        for (rule in rules) {
            val row = inflater.inflate(R.layout.item_rule, rulesContainer, false)
            row.findViewById<TextView>(R.id.tvRuleTitle).text =
                "${rule.pattern}  •  ${if (rule.isPrefix) "Prefix" else "Exact"}"
            row.findViewById<TextView>(R.id.tvRuleSubtitle).text = rule.label
            row.findViewById<MaterialButton>(R.id.btnDeleteRule).setOnClickListener {
                db.deleteRule(rule.id)
                refreshRulesList()
            }
            rulesContainer.addView(row)
        }
    }

    private fun refreshLogs() {
        logContainer.removeAllViews()
        val bytes = db.getDatabaseStorageBytes()
        val kb = (bytes / 1024.0)
        val entries = if (showOnlyCutCalls) db.getCutCallLogs() else db.getRecentLogs()
        tvLogStorageInfo.text = String.format(
            Locale.getDefault(),
            "Saved logs storage: %.1f KB  •  Showing %d %s",
            kb,
            entries.size,
            if (showOnlyCutCalls) "cut calls" else "events"
        )
        if (entries.isEmpty()) {
            val empty = TextView(this).apply {
                text = if (showOnlyCutCalls) {
                    "No cut spam calls logged yet."
                } else {
                    "No screened calls yet. Blocked spam & verified humans will appear here."
                }
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.cg_text_muted))
                textSize = 13f
            }
            logContainer.addView(empty)
            return
        }

        val inflater = LayoutInflater.from(this)
        val fmt = SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault())
        for (entry in entries) {
            val row = inflater.inflate(R.layout.item_log, logContainer, false)
            val tvBadge = row.findViewById<TextView>(R.id.tvLogBadge)
            val tvNumber = row.findViewById<TextView>(R.id.tvLogNumber)
            val tvReason = row.findViewById<TextView>(R.id.tvLogReason)
            val tvTime = row.findViewById<TextView>(R.id.tvLogTime)
            val btnCallBack = row.findViewById<MaterialButton>(R.id.btnCallBackLog)
            val btnReport = row.findViewById<MaterialButton>(R.id.btnReportSpam)
            btnCallBack.setOnClickListener {
                startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:${entry.number}")))
            }

            tvNumber.text = entry.number
            tvReason.text = entry.reason
            tvTime.text = fmt.format(Date(entry.timestampMs))

            when (entry.action) {
                "BLOCKED" -> {
                    tvBadge.text = "CUT"
                    tvBadge.setBackgroundResource(R.drawable.bg_badge_red)
                }
                "VOICE_AI" -> {
                    tvBadge.text = "VOICE AI"
                    tvBadge.setBackgroundResource(R.drawable.bg_badge_amber)
                }
                else -> {
                    tvBadge.text = "GENUINE"
                    tvBadge.setBackgroundResource(R.drawable.bg_badge_green)
                }
            }

            btnReport.setOnClickListener {
                // Privacy-first crowdsourcing: add local block + send SHA-256 hash only
                db.addRule(entry.number, "Reported Company/Spam", isPrefix = false)
                refreshRulesList()
                checkAndPromptSmartPrefix(entry.number)
                val url = prefs.load().backendBaseUrl
                if (url.isNotBlank()) {
                    ioExecutor.execute {
                        val ok = CloudLookupClient.reportSpamHash(url, entry.number)
                        runOnUiThread {
                            val msg = if (ok) "Reported anonymously (SHA-256) & blocked locally"
                            else "Blocked locally (backend offline)"
                            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                        }
                    }
                } else {
                    Toast.makeText(this, "Blocked locally", Toast.LENGTH_SHORT).show()
                }
            }
            logContainer.addView(row)
        }
    }
}
