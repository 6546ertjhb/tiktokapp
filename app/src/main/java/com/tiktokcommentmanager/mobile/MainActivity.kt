package com.tiktokcommentmanager.mobile

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.WindowManager
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.tiktokcommentmanager.mobile.accessibility.RealTikTokEngine
import com.tiktokcommentmanager.mobile.data.VisitDatabaseHelper
import com.tiktokcommentmanager.mobile.databinding.ActivityMainBinding
import com.tiktokcommentmanager.mobile.overlay.FloatingControlService
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity(), RealTikTokEngine.Listener {

    private lateinit var binding: ActivityMainBinding
    private lateinit var db: VisitDatabaseHelper

    private var isRestoringUi = false
    private val logLines = ArrayDeque<String>()

    private val statusHandler = Handler(Looper.getMainLooper())
    private val statusPoller = object : Runnable {
        override fun run() {
            refreshStatus()
            statusHandler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.rootLayout) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        db = VisitDatabaseHelper.getInstance(this)
        RealTikTokEngine.addListener(this)

        restoreSavedState()
        setupListeners()
        refreshStatus()
        statusHandler.postDelayed(statusPoller, 1000L)
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    override fun onEngineStateChanged() {
        refreshStatus()
    }

    override fun onEngineLog(level: String, message: String) {
        appendLog(level, message)
    }

    private fun restoreSavedState() {
        isRestoringUi = true
        try {
            val savedTarget = db.getSetting("target_visits", "250").ifBlank { "250" }
            val savedMinutes = db.getSetting("duration_minutes", "60").ifBlank { "60" }
            binding.etTargetVisits.setText(savedTarget)
            binding.etDurationMinutes.setText(savedMinutes)

            val t = savedTarget.toIntOrNull()?.coerceIn(1, 10_000) ?: 250
            val m = savedMinutes.toDoubleOrNull()?.coerceIn(1.0, 1440.0) ?: 60.0
            RealTikTokEngine.targetVisits = t
            RealTikTokEngine.durationMinutes = m
            if (!RealTikTokEngine.isRunning) {
                RealTikTokEngine.remainingMs = (m * 60_000.0).toLong()
            }
            updateScheduleRateText(t, m)
        } finally {
            isRestoringUi = false
        }
    }

    private fun setupListeners() {
        binding.btnAllowOverlay.setOnClickListener {
            if (Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Floating Icon permission is already ON ✓", Toast.LENGTH_SHORT).show()
            } else {
                startActivity(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
                )
            }
        }

        binding.btnAccessibilitySetup.setOnClickListener {
            showAccessibilitySetupDialog()
        }

        binding.btnAppInfo.setOnClickListener {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
            )
        }

        binding.etTargetVisits.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (isRestoringUi) return
                val t = s?.toString()?.toIntOrNull()?.coerceIn(1, 10_000) ?: return
                RealTikTokEngine.targetVisits = t
                db.saveSetting("target_visits", t.toString())
                updateScheduleRateText(t, RealTikTokEngine.durationMinutes)
            }
        })

        binding.etDurationMinutes.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (isRestoringUi) return
                val m = s?.toString()?.toDoubleOrNull()?.coerceIn(1.0, 1440.0) ?: return
                RealTikTokEngine.durationMinutes = m
                if (!RealTikTokEngine.isRunning) {
                    RealTikTokEngine.remainingMs = (m * 60_000.0).toLong()
                }
                db.saveSetting("duration_minutes", m.toInt().toString())
                updateScheduleRateText(RealTikTokEngine.targetVisits, m)
            }
        })

        binding.btnPresetFast.setOnClickListener { applyPreset(50, 10) }
        binding.btnPresetMedium.setOnClickListener { applyPreset(150, 30) }
        binding.btnPresetHour.setOnClickListener { applyPreset(250, 60) }

        binding.btnOpenFloatingRealTikTok.setOnClickListener {
            launchFloatingRealTikTokMode()
        }

        binding.btnStopAutoVisit.setOnClickListener {
            RealTikTokEngine.stopAll()
            refreshStatus()
        }

        binding.btnClearLogs.setOnClickListener {
            logLines.clear()
            binding.tvLogs.text = ""
        }
    }

    private fun applyPreset(target: Int, minutes: Int) {
        isRestoringUi = true
        binding.etTargetVisits.setText(target.toString())
        binding.etDurationMinutes.setText(minutes.toString())
        isRestoringUi = false

        db.saveSetting("target_visits", target.toString())
        db.saveSetting("duration_minutes", minutes.toString())
        RealTikTokEngine.targetVisits = target
        RealTikTokEngine.durationMinutes = minutes.toDouble()
        if (!RealTikTokEngine.isRunning) {
            RealTikTokEngine.remainingMs = minutes * 60_000L
        }
        updateScheduleRateText(target, minutes.toDouble())
        refreshStatus()
    }

    private fun updateScheduleRateText(target: Int, minutes: Double) {
        val secPerVisit = ((minutes * 60.0) / target.coerceAtLeast(1)).coerceAtLeast(1.0)
        binding.tvScheduleRate.text = String.format(
            Locale.US,
            "Schedule: %d visits in %d min (~%.1fs / profile)",
            target,
            minutes.toInt(),
            secPerVisit,
        )
    }

    private fun launchFloatingRealTikTokMode() {
        val target = binding.etTargetVisits.text.toString().toIntOrNull()?.coerceIn(1, 10_000) ?: 250
        val minutes = binding.etDurationMinutes.text.toString().toDoubleOrNull()?.coerceIn(1.0, 1440.0) ?: 60.0
        RealTikTokEngine.targetVisits = target
        RealTikTokEngine.durationMinutes = minutes
        db.saveSetting("target_visits", target.toString())
        db.saveSetting("duration_minutes", minutes.toInt().toString())

        if (!Settings.canDrawOverlays(this)) {
            AlertDialog.Builder(this)
                .setTitle("1. Allow Floating Icon")
                .setMessage("Turn ON 'Display over other apps' on the next screen, then come back.")
                .setPositiveButton("Allow Now") { _, _ ->
                    startActivity(
                        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
                    )
                }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }

        if (!RealTikTokEngine.isAccessibilityEnabled(this)) {
            showAccessibilitySetupDialog()
            return
        }

        startService(Intent(this, FloatingControlService::class.java))
        appendLog("SUCCESS", "[TikTok App] Floating bar ON ($target visits in ${minutes.toInt()}m) — opening TikTok...")
        openPhoneTikTokApp()
    }

    private fun showAccessibilitySetupDialog() {
        AlertDialog.Builder(this)
            .setTitle("2. Enable TikTok Auto-Visit Helper")
            .setMessage(
                "1. Tap 'Open Settings' below\n" +
                    "2. Open 'Installed / Downloaded apps'\n" +
                    "3. Select 'TikTok Auto-Visit Helper' and turn it ON\n\n" +
                    "If Android says 'Restricted setting': tap 'App Info' > top-right 3 dots (⋮) > 'Allow restricted settings'."
            )
            .setPositiveButton("Open Settings") { _, _ ->
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
            .setNeutralButton("App Info") { _, _ ->
                startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                )
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun openPhoneTikTokApp() {
        try {
            val pm = packageManager
            val launchIntent = pm.getLaunchIntentForPackage("com.zhiliaoapp.musically")
                ?: pm.getLaunchIntentForPackage("com.ss.android.ugc.trill")
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(launchIntent)
            } else {
                val fallback = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.tiktok.com/")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(fallback)
            }
        } catch (_: Exception) {
            Toast.makeText(this, "Official TikTok app not found on phone.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun refreshStatus() {
        val overlayOk = Settings.canDrawOverlays(this)
        val helperOk = RealTikTokEngine.isAccessibilityEnabled(this)

        binding.tvPermissionSummary.text =
            "Floating Icon: ${if (overlayOk) "ON ✓" else "OFF"}  ·  Helper: ${if (helperOk) "ON ✓" else "OFF"}"
        binding.tvLifetimeStats.text =
            "Visited: ${db.getUniqueVisitedCount()} · Comments: ${db.getTotalCommentsCount()}"

        binding.tvRealAppStatus.text = when {
            RealTikTokEngine.activeMode == RealTikTokEngine.Mode.SCANNING_COMMENTS ->
                "Loading (${RealTikTokEngine.scannedCommentsCount})"
            RealTikTokEngine.isRunning && RealTikTokEngine.visibleWindowCount >= 2 ->
                "Dual (${RealTikTokEngine.topVisitsCount}+${RealTikTokEngine.bottomVisitsCount})/${RealTikTokEngine.targetVisits}"
            RealTikTokEngine.isRunning ->
                "Running ${RealTikTokEngine.sessionVisitedCount}/${RealTikTokEngine.targetVisits}"
            overlayOk && helperOk -> "Ready (1 or 2 TikTok) ✓"
            else -> "Setup Needed"
        }
        binding.tvRealAppStatus.setTextColor(
            getColor(
                when {
                    RealTikTokEngine.isRunning || (overlayOk && helperOk) -> R.color.status_green
                    else -> R.color.status_amber
                }
            )
        )

        binding.btnStopAutoVisit.isEnabled = RealTikTokEngine.isRunning
        val target = RealTikTokEngine.targetVisits.coerceAtLeast(1)
        val visited = RealTikTokEngine.sessionVisitedCount
        binding.progressVisits.progress = ((visited.toFloat() / target) * 100f).toInt().coerceIn(0, 100)
        val breakdown = if (RealTikTokEngine.visibleWindowCount >= 2 || RealTikTokEngine.bottomVisitsCount > 0) {
            " (Top: ${RealTikTokEngine.topVisitsCount} · Clone: ${RealTikTokEngine.bottomVisitsCount})"
        } else {
            ""
        }
        binding.tvVisitMetrics.text =
            "Visited: $visited / $target$breakdown  |  Left: ${RealTikTokEngine.formatHms(RealTikTokEngine.remainingMs)}"
    }

    private fun appendLog(level: String, message: String) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        logLines.addLast("[$ts] [$level] $message")
        while (logLines.size > 120) logLines.removeFirst()
        binding.tvLogs.text = logLines.joinToString("\n")
    }

    override fun onDestroy() {
        statusHandler.removeCallbacks(statusPoller)
        RealTikTokEngine.removeListener(this)
        super.onDestroy()
    }
}
