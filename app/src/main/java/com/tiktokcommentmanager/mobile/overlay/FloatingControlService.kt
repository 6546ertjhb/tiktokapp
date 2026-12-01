package com.tiktokcommentmanager.mobile.overlay

import android.annotation.SuppressLint
import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.IBinder
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import com.tiktokcommentmanager.mobile.MainActivity
import com.tiktokcommentmanager.mobile.R
import com.tiktokcommentmanager.mobile.accessibility.RealTikTokEngine

class FloatingControlService : Service(), RealTikTokEngine.Listener {

    private lateinit var windowManager: WindowManager
    private var floatingView: View? = null
    private lateinit var params: WindowManager.LayoutParams

    private var tvCounter: TextView? = null
    private var tvStatus: TextView? = null
    private var btnScan: Button? = null
    private var btnToggle: Button? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        refreshUi()
        return START_STICKY
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        RealTikTokEngine.addListener(this)
        showFloatingWindow()
        RealTikTokEngine.isOverlayVisible = true
        RealTikTokEngine.notifyStateChanged()
    }

    @SuppressLint("InflateParams", "ClickableViewAccessibility")
    private fun showFloatingWindow() {
        if (floatingView != null) return

        val view = LayoutInflater.from(this).inflate(R.layout.overlay_floating_controls, null)
        floatingView = view

        val dm = resources.displayMetrics
        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (dm.widthPixels - (242 * dm.density).toInt()).coerceAtLeast(16)
            y = (96 * dm.density).toInt()
        }

        tvCounter = view.findViewById(R.id.tvFloatCounter)
        tvStatus = view.findViewById(R.id.tvFloatStatus)
        btnScan = view.findViewById(R.id.btnFloatScanComments)
        btnToggle = view.findViewById(R.id.btnFloatToggle)
        val btnOpenManager: Button = view.findViewById(R.id.btnFloatOpenManager)
        val btnClose: TextView = view.findViewById(R.id.btnFloatClose)
        val dragHandle: View = view.findViewById(R.id.floatingDragHandle)

        btnScan?.setOnClickListener {
            if (RealTikTokEngine.isRunning) {
                RealTikTokEngine.stopAll()
            } else {
                val started = RealTikTokEngine.startRealTikTokCommentScan()
                if (!started) {
                    Toast.makeText(
                        this,
                        "Enable 'TikTok Auto-Visit Helper' in Android Accessibility settings first.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
            refreshUi()
        }

        btnToggle?.setOnClickListener {
            if (RealTikTokEngine.isRunning) {
                RealTikTokEngine.stopAll()
            } else {
                val started = RealTikTokEngine.startRealTikTokAutoVisit(
                    target = RealTikTokEngine.targetVisits,
                    minutes = RealTikTokEngine.durationMinutes,
                )
                if (!started) {
                    Toast.makeText(
                        this,
                        "Enable 'TikTok Auto-Visit Helper' in Android Accessibility settings first.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
            refreshUi()
        }

        btnOpenManager.setOnClickListener {
            val intent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            startActivity(intent)
        }

        btnClose.setOnClickListener {
            RealTikTokEngine.stopAll()
            stopSelf()
        }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f

        dragHandle.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initialX + (event.rawX - initialTouchX).toInt()
                    params.y = initialY + (event.rawY - initialTouchY).toInt()
                    try {
                        windowManager.updateViewLayout(view, params)
                    } catch (_: Exception) {
                    }
                    true
                }
                else -> false
            }
        }

        windowManager.addView(view, params)
        refreshUi()
    }

    private fun refreshUi() {
        val remStr = RealTikTokEngine.formatHms(RealTikTokEngine.remainingMs)
        val dualTag = if (RealTikTokEngine.visibleWindowCount >= 2) {
            "Dual (${RealTikTokEngine.topVisitsCount}+${RealTikTokEngine.bottomVisitsCount})"
        } else {
            "${RealTikTokEngine.sessionVisitedCount}"
        }
        tvCounter?.text = "$dualTag/${RealTikTokEngine.targetVisits} · $remStr"
        tvStatus?.text = RealTikTokEngine.statusText
        when (RealTikTokEngine.activeMode) {
            RealTikTokEngine.Mode.SCANNING_COMMENTS -> {
                btnScan?.text = "■ Stop"
                btnScan?.setBackgroundColor(Color.parseColor("#EF4444"))
                btnScan?.setTextColor(Color.WHITE)
                btnToggle?.isEnabled = false
                btnToggle?.text = "▶ Start"
                btnToggle?.setBackgroundColor(Color.parseColor("#334155"))
            }
            RealTikTokEngine.Mode.AUTO_VISITING -> {
                btnScan?.isEnabled = false
                btnScan?.text = "Load"
                btnScan?.setBackgroundColor(Color.parseColor("#334155"))
                btnScan?.setTextColor(Color.parseColor("#94A3B8"))
                btnToggle?.isEnabled = true
                btnToggle?.text = "■ Stop"
                btnToggle?.setBackgroundColor(Color.parseColor("#EF4444"))
            }
            RealTikTokEngine.Mode.IDLE -> {
                btnScan?.isEnabled = true
                btnScan?.text = "Load"
                btnScan?.setBackgroundColor(Color.parseColor("#38BDF8"))
                btnScan?.setTextColor(Color.parseColor("#090D14"))
                btnToggle?.isEnabled = true
                btnToggle?.text = "▶ Start"
                btnToggle?.setBackgroundColor(Color.parseColor("#FE2C55"))
            }
        }
    }

    override fun onEngineStateChanged() {
        refreshUi()
    }

    override fun onEngineLog(level: String, message: String) {
    }

    override fun onDestroy() {
        RealTikTokEngine.removeListener(this)
        RealTikTokEngine.isOverlayVisible = false
        RealTikTokEngine.notifyStateChanged()
        floatingView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        floatingView = null
        super.onDestroy()
    }
}
