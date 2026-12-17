package com.skydive.hindi

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.*

class FloatingIslandService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var wm: WindowManager
    private lateinit var pillView: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var stopBtn: Button

    private var soniox: SonioxRealtimeClient? = null
    private var controller: AgentController? = null

    override fun onCreate() {
        super.onCreate()
        startForegroundNotification()
        setupOverlayPill()
        startAgent()
    }

    private fun startForegroundNotification() {
        val chId = "skydive_live"
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(chId, "Skydive Voice Agent", NotificationManager.IMPORTANCE_LOW)
        )
        val notif = NotificationCompat.Builder(this, chId)
            .setContentTitle("Skydive Hindi चालू है")
            .setContentText("हिंदी और अंग्रेजी में सुन रहा है...")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .build()
        ServiceCompat.startForeground(
            this,
            101,
            notif,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                0
            }
        )
    }

    private fun setupOverlayPill() {
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        pillView = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.parseColor("#E6111111"))
            setPadding(28, 16, 20, 16)
            gravity = Gravity.CENTER_VERTICAL
        }
        statusText = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 13f
            text = "Skydive: सुन रहा हूँ..."
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        stopBtn = Button(this).apply {
            text = "रुको"
            setOnClickListener { controller?.abortCurrent("रद्द किया गया") }
        }
        pillView.addView(statusText)
        pillView.addView(stopBtn)

        val params = WindowManager.LayoutParams(
            (resources.displayMetrics.widthPixels * 0.9).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = 48
        }
        wm.addView(pillView, params)
    }

    private fun startAgent() {
        val prefs = SecureKeys.getPrefs(this)
        val sonioxKey = prefs.getString("soniox_key", "").orEmpty()
        val openRouterKey = prefs.getString("openrouter_key", "").orEmpty()

        val orClient = OpenRouterActionClient(openRouterKey)
        controller = AgentController(scope, orClient) { heard, doing, countdown ->
            scope.launch(Dispatchers.Main) {
                val prefix = if (heard.isNotBlank()) "\"$heard\" → " else ""
                statusText.text = "$prefix$doing"
                stopBtn.text = if (countdown != null) "रद्द (${countdown}s)" else "रुको"
            }
        }

        soniox = SonioxRealtimeClient(
            apiKey = sonioxKey,
            onTranscriptUpdate = { text, isEnd -> controller?.onTranscript(text, isEnd) },
            onError = { err -> scope.launch(Dispatchers.Main) { statusText.text = "STT Error: $err" } }
        ).also { it.start(scope) }
    }

    override fun onDestroy() {
        soniox?.stop()
        scope.cancel()
        if (::pillView.isInitialized) wm.removeView(pillView)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
