package app.binary.overlay

import android.app.AlertDialog
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.BitmapFactory
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

class OverlayService : Service() {
    companion object {
        val PAIRS = listOf("EUR/USD","GBP/USD","USD/JPY","USD/CHF","AUD/USD","USD/CAD","NZD/USD","EUR/GBP","EUR/JPY","GBP/JPY","EUR/CHF","EUR/CAD","EUR/AUD","EUR/NZD","GBP/CHF","GBP/CAD","GBP/AUD","GBP/NZD","AUD/JPY","AUD/CAD","AUD/NZD","CAD/JPY","CHF/JPY","NZD/JPY","NZD/CAD","CAD/CHF","AUD/CHF","NZD/CHF")
        val FRAMES = listOf("5s","15s","30s","1m","5m","15m","30m","1h","4h")
        const val ACTION_FORECAST = "app.binary.overlay.FORECAST"
    }
    private lateinit var wm: WindowManager
    private var panel: View? = null
    private lateinit var params: WindowManager.LayoutParams
    private var statusView: TextView? = null
    private var signalView: TextView? = null
    private var pairView: TextView? = null
    private var pairIndex = 0
    private var frameIndex = 3
    private var pairButton: Button? = null
    private var frameButton: Button? = null
    private var learningView: TextView? = null
    private var registered = false

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != CaptureService.ACTION_CAPTURE_STATUS) return
            val message = intent.getStringExtra(CaptureService.EXTRA_STATUS) ?: return
            learningView?.text = OnlineOutcomeLearner.status(this@OverlayService)
            val recognizedPair=Regex("[A-Z]{3}/[A-Z]{3}").find(message)?.value
            if(recognizedPair!=null) {
                val knownIndex=PAIRS.indexOf(recognizedPair)
                if(knownIndex>=0) pairIndex=knownIndex
                pairView?.text="РАСПОЗНАНО: $recognizedPair • ТФ: ${FRAMES[frameIndex]}"
            }
            val firstLine = message.substringBefore("\n")
            val signalLine = message.lineSequence().firstOrNull { it.contains("ВВЕРХ") || it.contains("ВНИЗ") || it.contains("НЕТ СДЕЛКИ") }
            if (signalLine != null) {
                signalView?.text = signalLine
                signalView?.setTextColor(when {
                    signalLine.contains("ВВЕРХ") -> 0xFF55E6A5.toInt()
                    signalLine.contains("ВНИЗ") -> 0xFFFF7777.toInt()
                    else -> 0xFFFFD166.toInt()
                })
                statusView?.text = message.substringAfter("\n", "")
            } else {
                signalView?.text = "АНАЛИЗ: ОЖИДАНИЕ"
                signalView?.setTextColor(0xFFFFFFFF.toInt())
                statusView?.text = message
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val prefs = getSharedPreferences("binary_overlay", MODE_PRIVATE)
        pairIndex = PAIRS.indexOf(prefs.getString("selected_pair","EUR/USD")).coerceAtLeast(0)
        frameIndex = FRAMES.indexOf(prefs.getString("selected_timeframe","1m")).coerceAtLeast(0)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 12, 16, 12)
            setBackgroundColor(0xF018263A.toInt())
        }
        val header = TextView(this).apply {
            text = "BINARY AI • DEMO  ⠿"
            textSize = 14f
            setTextColor(0xFF72E0B2.toInt())
            setPadding(0,0,0,8)
            setOnTouchListener(DragTouchListener())
        }
        root.addView(header)
        pairView = TextView(this).apply {
            textSize = 16f
            setTextColor(0xFFFFFFFF.toInt())
            setPadding(0,4,0,8)
        }
        root.addView(pairView)
        val selectors = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        pairButton = Button(this).apply {
            text = "ПАРА: ${PAIRS[pairIndex]}"
            setOnClickListener {
                showSelectionDialog("Выбери валютную пару", PAIRS, pairIndex) { selected ->
                    pairIndex=selected; saveSelection(); updatePairLabel()
                }
            }
        }
        selectors.addView(pairButton!!, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        frameButton = Button(this).apply {
            text = "ТФ: ${FRAMES[frameIndex]}"
            setOnClickListener {
                showSelectionDialog("Выбери таймфрейм", FRAMES, frameIndex) { selected ->
                    frameIndex=selected; saveSelection(); updatePairLabel()
                }
            }
        }
        selectors.addView(frameButton!!, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(selectors)
        root.addView(Button(this).apply {
            text = "АВТОПОИСК ТОЧКИ ВХОДА"
            setOnClickListener {
                val key = SecureKeyStore.read(this@OverlayService)
                if (key.isNullOrBlank()) statusView?.text = "Сначала добавь DeepSeek API-ключ в настройках приложения"
                else { statusView?.text = "Умный автопоиск • локальная проверка каждые 3 секунды; DeepSeek только при кандидате"; sendBroadcast(Intent(CaptureService.ACTION_AUTO_START).setPackage(packageName)) }
            }
        })
        root.addView(Button(this).apply {
            text = "ОСТАНОВИТЬ АВТОПОИСК"
            setOnClickListener { sendBroadcast(Intent(CaptureService.ACTION_AUTO_STOP).setPackage(packageName)) }
        })
        root.addView(Button(this).apply {
            text = "ПОКАЗАТЬ РАЗМЕТКУ ГРАФИКА"
            setOnClickListener { showAnnotation() }
        })
        root.addView(Button(this).apply {
            text = "ПРОГНОЗИРОВАТЬ • DeepSeek"
            setOnClickListener {
                val key = SecureKeyStore.read(this@OverlayService)
                if (key.isNullOrBlank()) {
                    statusView?.text = "Сначала добавь DeepSeek API-ключ в настройках приложения"
                } else {
                    statusView?.text = "DeepSeek анализирует график…"
                    sendBroadcast(Intent(ACTION_FORECAST).setPackage(packageName))
                }
            }
        })
        signalView = TextView(this).apply {
            text = "НЕТ СИГНАЛА"
            textSize = 23f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(0xFFFFD166.toInt())
            setPadding(0,12,0,8)
        }
        root.addView(signalView)
        statusView = TextView(this).apply {
            text = "Ожидание графика. Выбери пару и таймфрейм."
            textSize = 13f
            maxLines = 10
            setTextColor(0xFFFFFFFF.toInt())
            setPadding(0,8,0,8)
        }
        root.addView(statusView)
        learningView = TextView(this).apply {
            text = OnlineOutcomeLearner.status(this@OverlayService)
            textSize = 11f
            setTextColor(0xFFB8C7D9.toInt())
            setPadding(0,6,0,6)
        }
        root.addView(learningView)
        root.addView(TextView(this).apply {
            text = "× Закрыть"
            textSize = 12f
            setTextColor(0xFFFFB4AB.toInt())
            setOnClickListener { stopSelf() }
        })
        params = WindowManager.LayoutParams(
            (resources.displayMetrics.density * 300).toInt(), WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.END; x = 20; y = 180 }
        panel = root
        wm.addView(root, params)
        updatePairLabel()

        val filter = IntentFilter(CaptureService.ACTION_CAPTURE_STATUS)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(statusReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else { @Suppress("DEPRECATION") registerReceiver(statusReceiver, filter) }
        registered = true
    }

    private fun updatePairLabel() {
        pairView?.text = "АКТИВ: ${PAIRS[pairIndex]}   •   ТФ: ${FRAMES[frameIndex]}"
        pairButton?.text = "ПАРА: ${PAIRS[pairIndex]}"
        frameButton?.text = "ТФ: ${FRAMES[frameIndex]}"
    }

    private fun showSelectionDialog(title: String, items: List<String>, selected: Int, onSelected: (Int) -> Unit) {
        // The main panel is NOT_FOCUSABLE. Give the selector its own focusable
        // application-overlay window so Android routes taps to the list reliably.
        val dialog = AlertDialog.Builder(this)
            .setTitle(title)
            .setSingleChoiceItems(items.toTypedArray(), selected) { dlg, which ->
                onSelected(which)
                dlg.dismiss()
            }
            .setNegativeButton("Отмена", null)
            .create()

        dialog.window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        dialog.setOnShowListener {
            dialog.window?.let { window ->
                window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
                window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                window.setDimAmount(0.35f)
            }
        }
        dialog.show()
    }

    private fun showAnnotation() {
        val path=getSharedPreferences("binary_overlay",MODE_PRIVATE).getString("last_chart_annotation",null)
        if(path.isNullOrBlank()) {
            statusView?.text = "Разметка ещё готовится. Подожди несколько секунд после запуска захвата экрана."
            return
        }
        val bitmap=BitmapFactory.decodeFile(path)
        if(bitmap==null) {
            statusView?.text = "Не удалось открыть последний снимок с разметкой."
            return
        }
        val image=ImageView(this).apply {
            setImageBitmap(bitmap)
            adjustViewBounds=true
            scaleType=ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(0xFF101820.toInt())
        }
        AlertDialog.Builder(this)
            .setTitle("Разметка графика • локальный анализ")
            .setView(image)
            .setPositiveButton("Закрыть") { _, _ -> bitmap.recycle() }
            .setOnCancelListener { bitmap.recycle() }
            .show()
    }

    private fun saveSelection() {
        getSharedPreferences("binary_overlay", MODE_PRIVATE).edit()
            .putString("selected_pair", PAIRS[pairIndex])
            .putString("selected_timeframe", FRAMES[frameIndex]).apply()
    }

    private inner class DragTouchListener : View.OnTouchListener {
        private var sx=0; private var sy=0; private var tx=0f; private var ty=0f
        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when(e.action) {
                MotionEvent.ACTION_DOWN -> { sx=params.x; sy=params.y; tx=e.rawX; ty=e.rawY; return true }
                MotionEvent.ACTION_MOVE -> { params.x=sx-(e.rawX-tx).toInt(); params.y=sy+(e.rawY-ty).toInt(); panel?.let{wm.updateViewLayout(it,params)}; return true }
                MotionEvent.ACTION_UP -> return true
            }
            return false
        }
    }

    override fun onDestroy() {
        if (registered) { unregisterReceiver(statusReceiver); registered=false }
        panel?.let { wm.removeView(it) }; panel=null; statusView=null; signalView=null; learningView=null
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null
}
