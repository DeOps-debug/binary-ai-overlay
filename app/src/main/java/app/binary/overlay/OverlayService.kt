package app.binary.overlay

import android.app.AlertDialog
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
import android.widget.Button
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
    private var registered = false

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != CaptureService.ACTION_CAPTURE_STATUS) return
            val message = intent.getStringExtra(CaptureService.EXTRA_STATUS) ?: return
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
        root.addView(Button(this).apply {
            text = "АНАЛИЗ OTC • M1/M5"
            setOnClickListener { runOtcAnalysis() }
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
        root.addView(TextView(this).apply {
            text = "ОБУЧЕНИЕ: после окончания экспирации отметь результат последнего сигнала"
            textSize = 11f; setTextColor(0xFFB8C7D9.toInt()); setPadding(0,6,0,2)
        })
        val feedbackRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        feedbackRow.addView(Button(this).apply {
            text = "✓ УСПЕХ"
            setOnClickListener {
                val pattern = getSharedPreferences("binary_overlay", MODE_PRIVATE).getString("last_setup_patterns", "Без названия") ?: "Без названия"
                PatternLearning.record(this@OverlayService, pattern, true)
                statusView?.text = "Результат записан для обучения: "+pattern+"\n"+PatternLearning.stats(this@OverlayService, pattern)
            }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        feedbackRow.addView(Button(this).apply {
            text = "✕ ОШИБКА"
            setOnClickListener {
                val pattern = getSharedPreferences("binary_overlay", MODE_PRIVATE).getString("last_setup_patterns", "Без названия") ?: "Без названия"
                PatternLearning.record(this@OverlayService, pattern, false)
                statusView?.text = "Результат записан для обучения: "+pattern+"\n"+PatternLearning.stats(this@OverlayService, pattern)
            }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(feedbackRow)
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

    private fun runOtcAnalysis() {
        val prefs = getSharedPreferences("binary_overlay", MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val last = prefs.getLong("otc_last_request_ms", 0L)
        if (now - last < 60_000L) {
            statusView?.text = "Пауза между OTC-запросами: подожди ${((60_000L - (now-last))/1000L).coerceAtLeast(1)} сек."
            return
        }
        val utc = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }.format(java.util.Date(now))
        val savedDay = prefs.getString("otc_request_day_utc", "")
        val usedToday = if (savedDay == utc) prefs.getInt("otc_requests_today", 0) else 0
        if (usedToday >= 20) {
            statusView?.text = "Дневной лимит приложения достигнут (20 анализов). Оставляем запас бесплатному лимиту OTCFeed."
            return
        }
        val pair = PAIRS[pairIndex]
        prefs.edit().putLong("otc_last_request_ms", now).putString("otc_request_day_utc", utc).putInt("otc_requests_today", usedToday + 1).apply()
        signalView?.text = "ЗАГРУЗКА OTC…"
        signalView?.setTextColor(0xFFFFD166.toInt())
        statusView?.text = "Получаю закрытые свечи Pocket Option OTC для $pair • M1/M5…"
        Thread {
            val outcome = try { OTCSignalClient.analyze(pair) } catch (e: Exception) { null to (e.message ?: e.javaClass.simpleName) }
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                val data = outcome.first
                if (data == null) {
                    signalView?.text = "НЕТ ДАННЫХ"
                    signalView?.setTextColor(0xFFFFD166.toInt())
                    statusView?.text = "OTCFeed: ${outcome.second}\nСигнал не сформирован. Проверь интернет или повтори позже."
                    return@post
                }
                signalView?.text = when (data.signal) { "CALL" -> "CALL • ВВЕРХ"; "PUT" -> "PUT • ВНИЗ"; else -> "WAIT • ПРОПУСТИТЬ" }
                signalView?.setTextColor(when (data.signal) { "CALL" -> 0xFF55E6A5.toInt(); "PUT" -> 0xFFFF7777.toInt(); else -> 0xFFFFD166.toInt() })
                statusView?.text = buildString {
                    append("POCKET OPTION OTC • ${data.pair}\n")
                    append("Оценка модели: ${data.confidence}% (не вероятность выигрыша)\n")
                    append("Экспирация-ориентир: ${data.expiry}\n")
                    append("Тренд M1/M5: ${data.trend} • RSI: ${data.rsi}\n")
                    append("Свечей: M1 ${data.barsM1} / M5 ${data.barsM5}\n")
                    append("Последняя свеча: ${data.asOf}\n")
                    append(data.label)
                    if (data.reasons.isNotEmpty()) { append("\nПричины:\n"); append(data.reasons.joinToString("\n") { "• " + it }) }
                    append("\nИсточник: OTCFeed. Только закрытые свечи. Сверяй котировки с графиком Pocket Option.")
                    append("\nЭто аналитическая оценка, не гарантия результата. Сделки приложение не открывает.")
                }
            }
        }.start()
    }

    private fun updatePairLabel() {
        pairView?.text = "АКТИВ: ${PAIRS[pairIndex]}   •   ТФ: ${FRAMES[frameIndex]}"
        pairButton?.text = "ПАРА: ${PAIRS[pairIndex]}"
        frameButton?.text = "ТФ: ${FRAMES[frameIndex]}"
    }

    private fun showSelectionDialog(title: String, items: List<String>, selected: Int, onSelected: (Int) -> Unit) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setSingleChoiceItems(items.toTypedArray(), selected) { dialog, which ->
                onSelected(which)
                dialog.dismiss()
            }
            .setNegativeButton("Отмена", null)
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
        panel?.let { wm.removeView(it) }; panel=null; statusView=null; signalView=null
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null
}
