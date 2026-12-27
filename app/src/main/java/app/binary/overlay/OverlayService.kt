package app.binary.overlay

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

class OverlayService : Service() {
    private lateinit var windowManager: WindowManager
    private var panel: View? = null
    private lateinit var params: WindowManager.LayoutParams
    private var statusView: TextView? = null
    private var receiverRegistered = false

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != CaptureService.ACTION_CAPTURE_STATUS) return
            val status = intent.getStringExtra(CaptureService.EXTRA_STATUS) ?: return
            statusView?.text = "$status\nСигнал: не рассчитан"
        }
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18, 14, 18, 14)
            setBackgroundColor(0xEE142033.toInt())
        }
        content.addView(TextView(this).apply {
            text = "BINARY AI  •  DEMO"
            textSize = 14f
            setTextColor(0xFF72E0B2.toInt())
        })
        statusView = TextView(this).apply {
            text = "Ожидание анализа графика…\nEUR/USD • таймфрейм: авто\nСигнал: нет данных"
            textSize = 13f
            setTextColor(0xFFFFFFFF.toInt())
            setPadding(0, 10, 0, 8)
        }
        content.addView(statusView)
        content.addView(TextView(this).apply {
            text = "× Закрыть"
            textSize = 12f
            setTextColor(0xFFFFB4AB.toInt())
            setOnClickListener { stopSelf() }
        })
        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.END; x = 20; y = 180 }
        content.setOnTouchListener(DragTouchListener())
        panel = content
        windowManager.addView(content, params)

        val filter = IntentFilter(CaptureService.ACTION_CAPTURE_STATUS)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(statusReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(statusReceiver, filter)
        }
        receiverRegistered = true
    }

    private inner class DragTouchListener : View.OnTouchListener {
        private var startX = 0
        private var startY = 0
        private var touchX = 0f
        private var touchY = 0f
        override fun onTouch(v: View, event: MotionEvent): Boolean {
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x; startY = params.y
                    touchX = event.rawX; touchY = event.rawY
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = startX - (event.rawX - touchX).toInt()
                    params.y = startY + (event.rawY - touchY).toInt()
                    panel?.let { windowManager.updateViewLayout(it, params) }
                    return true
                }
            }
            return false
        }
    }

    override fun onDestroy() {
        if (receiverRegistered) {
            unregisterReceiver(statusReceiver)
            receiverRegistered = false
        }
        panel?.let { windowManager.removeView(it) }
        panel = null
        statusView = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
