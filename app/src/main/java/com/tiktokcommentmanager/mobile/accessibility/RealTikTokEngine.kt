package com.tiktokcommentmanager.mobile.accessibility

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet

object RealTikTokEngine {
    enum class Mode {
        IDLE,
        SCANNING_COMMENTS,
        AUTO_VISITING,
    }

    interface Listener {
        fun onEngineStateChanged()
        fun onEngineLog(level: String, message: String)
    }

    @Volatile
    var serviceInstance: RealTikTokAccessibilityService? = null

    @Volatile
    var isOverlayVisible: Boolean = false

    @Volatile
    var activeMode: Mode = Mode.IDLE

    val isRunning: Boolean
        get() = activeMode != Mode.IDLE

    @Volatile
    var sessionVisitedCount: Int = 0

    @Volatile
    var topVisitsCount: Int = 0

    @Volatile
    var bottomVisitsCount: Int = 0

    @Volatile
    var visibleWindowCount: Int = 0

    @Volatile
    var scannedCommentsCount: Int = 0

    @Volatile
    var targetVisits: Int = 250

    @Volatile
    var durationMinutes: Double = 60.0

    @Volatile
    var elapsedMs: Long = 0L

    @Volatile
    var remainingMs: Long = 3_600_000L

    @Volatile
    var statusText: String = "Open Real or Dual TikTok comments, tap Load or Start"

    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<Listener>()

    fun addListener(listener: Listener) {
        listeners.add(listener)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    fun isAccessibilityEnabled(context: Context): Boolean {
        if (serviceInstance != null) return true
        return try {
            val enabled = Settings.Secure.getInt(
                context.contentResolver,
                Settings.Secure.ACCESSIBILITY_ENABLED,
                0,
            )
            if (enabled != 1) return false
            val services = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ) ?: return false
            val expected = "${context.packageName}/${RealTikTokAccessibilityService::class.java.name}"
            val splitter = TextUtils.SimpleStringSplitter(':')
            splitter.setString(services)
            while (splitter.hasNext()) {
                val item = splitter.next()
                if (item.equals(expected, ignoreCase = true) ||
                    item.contains(RealTikTokAccessibilityService::class.java.simpleName)
                ) {
                    return true
                }
            }
            false
        } catch (_: Exception) {
            false
        }
    }

    fun formatHms(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
    }

    fun updateStatus(newStatus: String) {
        statusText = newStatus
        notifyStateChanged()
    }

    fun notifyStateChanged() {
        mainHandler.post {
            listeners.forEach { it.onEngineStateChanged() }
        }
    }

    fun emitLog(level: String, msg: String) {
        mainHandler.post {
            listeners.forEach { it.onEngineLog(level, msg) }
        }
    }

    fun startRealTikTokCommentScan(): Boolean {
        val svc = serviceInstance
        if (svc == null) {
            updateStatus("Enable 'TikTok Auto-Visit Helper' first")
            emitLog("WARNING", "[TikTok App] Accessibility Helper is OFF. Enable it in Settings first.")
            return false
        }
        svc.startScanAllComments()
        return true
    }

    fun startRealTikTokAutoVisit(target: Int, minutes: Double): Boolean {
        targetVisits = target.coerceIn(1, 10_000)
        durationMinutes = minutes.coerceIn(1.0, 1440.0)
        remainingMs = (durationMinutes * 60_000.0).toLong()
        val svc = serviceInstance
        if (svc == null) {
            updateStatus("Enable 'TikTok Auto-Visit Helper' first")
            emitLog("WARNING", "[TikTok App] Accessibility Helper is OFF. Enable it in Settings first.")
            return false
        }
        svc.startAutoVisit(targetVisits, durationMinutes)
        return true
    }

    fun stopAll() {
        serviceInstance?.stopAllWork()
        activeMode = Mode.IDLE
        updateStatus("Stopped")
    }
}
