package app.binary.overlay

import android.app.AlertDialog
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.graphics.BitmapFactory
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.ListView
import android.widget.ArrayAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class OverlayService : Service() {
    companion object {
        val PAIRS = PairCatalog.PAIRS
        val FRAMES = listOf("5s","15s","30s","1m","5m","15m","30m","1h","4h")
        const val ACTION_FORECAST = "app.binary.overlay.FORECAST"
    }
    private lateinit var wm: WindowManager
    private var panel: View? = null
    private var reopenHandle: TextView? = null
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
    private lateinit var params: WindowManager.LayoutParams
    private var signalView: TextView? = null
    private var otcView: TextView? = null
    private var candidateView: TextView? = null
    private var pairButton: Button? = null
    private var frameButton: Button? = null
    private var autoButton: Button? = null
    private var pairIndex = 0
    private var pairAuto = true
    private var frameIndex = 3
    private var autoRunning = false
    private var lastStatusMessage = "Ожидание графика. Запусти захват экрана."
    private var registered = false

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != CaptureService.ACTION_CAPTURE_STATUS) return
            val message = intent.getStringExtra(CaptureService.EXTRA_STATUS) ?: return
            lastStatusMessage = message
            val recognizedPair = Regex("[A-Z]{3}/[A-Z]{3}").find(message)?.value
            if (recognizedPair != null) {
                val knownIndex = PAIRS.indexOf(recognizedPair)
                if (knownIndex >= 0 && pairAuto) pairIndex = knownIndex
                updateSelectors()
            }
            if (message.contains("Автопоиск остановлен", true) ||
                message.contains("ТОЧКА ВХОДА НАЙДЕНА", true)) autoRunning = false
            if (message.contains("АВТОПОИСК ВКЛЮЧЁН", true) ||
                message.contains("Захват запущен", true)) autoRunning = true
            updateAutoButton()
            val signalLine = message.lineSequence().firstOrNull {
                it.contains("ВВЕРХ") || it.contains("ВНИЗ") || it.contains("НЕТ СДЕЛКИ") ||
                    it.contains("ПОКУПКА") || it.contains("ПРОДАЖА")
            }
            val scenarioHeader = "СЦЕНАРИИ (до 3):"
            val scenarioIndex = message.indexOf(scenarioHeader)
            val scenarioPreview = if (scenarioIndex >= 0) {
                message.substring(scenarioIndex + scenarioHeader.length)
                    .lineSequence().map { it.trim() }.filter { it.isNotBlank() }
                    .take(2).joinToString("\n")
            } else ""
            if (scenarioIndex >= 0) {
                candidateView?.text = scenarioPreview.ifBlank { "Другие сценарии не подтверждены" }
            } else if (message.startsWith("ЛОКАЛЬНЫЙ КАНДИДАТ") || message.startsWith("ЛОКАЛЬНЫЙ СКАН")) {
                candidateView?.text = message.lineSequence().drop(1).firstOrNull().orEmpty().ifBlank { "Локальный анализ графика" }
            }
            if (signalLine != null) {
                signalView?.text = signalLine
                signalView?.setTextColor(when {
                    signalLine.contains("ВВЕРХ") || signalLine.contains("ПОКУПКА") -> 0xFF55E6A5.toInt()
                    signalLine.contains("ВНИЗ") || signalLine.contains("ПРОДАЖА") -> 0xFFFF7777.toInt()
                    else -> 0xFFFFD166.toInt()
                })
            } else if (message.contains("ОШИБКА") || message.contains("не найден", true)) {
                signalView?.text = "ПРОВЕРЬ АНАЛИЗ"
                signalView?.setTextColor(0xFFFFD166.toInt())
            } else if (!message.startsWith("График готов")) {
                signalView?.text = if (autoRunning) "ПОИСК ТОЧКИ ВХОДА…" else "ОЖИДАНИЕ СИГНАЛА"
                signalView?.setTextColor(0xFFFFFFFF.toInt())
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val prefs = getSharedPreferences("binary_overlay", MODE_PRIVATE)
        pairIndex = PAIRS.indexOf(prefs.getString("selected_pair", "EUR/USD")).coerceAtLeast(0)
        pairAuto = prefs.getBoolean("pair_auto_detect", true)
        frameIndex = FRAMES.indexOf(prefs.getString("selected_timeframe", "1m")).coerceAtLeast(0)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(7), dp(10), dp(8))
            setBackgroundColor(0xF018263A.toInt())
        }
        val headerRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val header = TextView(this).apply {
            text = "BINARY AI  •  DEMO  ⠿"
            textSize = 12f
            setTextColor(0xFF72E0B2.toInt())
            setPadding(2, 2, 8, 5)
            setOnTouchListener(DragTouchListener())
        }
        headerRow.addView(header, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        headerRow.addView(TextView(this).apply {
            text = "−"
            contentDescription = "Скрыть оверлей"
            textSize = 24f
            setTextColor(0xFFFFB4AB.toInt())
            setPadding(10, 0, 4, 3)
            setOnClickListener { hidePanel() }
        })
        root.addView(headerRow)

        signalView = TextView(this).apply {
            text = "ОЖИДАНИЕ СИГНАЛА"
            textSize = 21f
            maxLines = 1
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(0xFFFFD166.toInt())
            setPadding(2, 3, 2, 5)
        }
        root.addView(signalView)
        otcView = TextView(this).apply {
            text = "OTC M1/M5: не проверено"
            textSize = 11f
            maxLines = 2
            setTextColor(0xFFB8C7D9.toInt())
            setPadding(2, 0, 2, 4)
        }
        root.addView(otcView)

        candidateView = TextView(this).apply {
            text = "Ожидание сценариев входа…"
            textSize = 12f
            maxLines = 4
            setTextColor(0xFFB8C7D9.toInt())
            setPadding(2, 0, 2, 3)
        }
        root.addView(candidateView)

        val selectors = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        pairButton = Button(this).apply {
            textSize = 12f
            setTextColor(0xFFFFFFFF.toInt())
            backgroundTintList = ColorStateList.valueOf(0xFF34465E.toInt())
            minHeight = dp(44)
            setPadding(3, 0, 3, 0)
            setOnClickListener {
                showPairSelectionDialog()
            }
        }
        selectors.addView(pairButton!!, LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginEnd = 4 })
        frameButton = Button(this).apply {
            textSize = 10f
            setTextColor(0xFFFFFFFF.toInt())
            backgroundTintList = ColorStateList.valueOf(0xFF34465E.toInt())
            minHeight = dp(40)
            setPadding(3, 0, 3, 0)
            setOnClickListener {
                showSelectionDialog("Таймфрейм", FRAMES, frameIndex) { selected ->
                    frameIndex = selected; saveSelection(); updateSelectors()
                }
            }
        }
        selectors.addView(frameButton!!, LinearLayout.LayoutParams(0, dp(44), 1f))
        root.addView(selectors)

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        autoButton = Button(this).apply {
            textSize = 10f
            setTextColor(0xFFFFFFFF.toInt())
            backgroundTintList = ColorStateList.valueOf(0xFF245A49.toInt())
            minHeight = dp(42)
            setOnClickListener {
                if (autoRunning) {
                    autoRunning = false
                    sendBroadcast(Intent(CaptureService.ACTION_AUTO_STOP).setPackage(packageName))
                    lastStatusMessage = "Автопоиск остановлен"
                } else {
                    val key = SecureKeyStore.read(this@OverlayService)
                    if (key.isNullOrBlank()) {
                        lastStatusMessage = "Сначала добавь DeepSeek API-ключ в настройках приложения."
                        showDetails()
                    } else {
                        autoRunning = true
                        sendBroadcast(Intent(CaptureService.ACTION_AUTO_START).setPackage(packageName))
                    }
                }
                updateAutoButton()
            }
        }
        actions.addView(autoButton!!, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = 3 })
        actions.addView(Button(this).apply {
            text = "СКАН"
            textSize = 10f
            setTextColor(0xFFFFFFFF.toInt())
            backgroundTintList = ColorStateList.valueOf(0xFF34465E.toInt())
            minHeight = dp(42)
            setOnClickListener {
                sendBroadcast(Intent(ACTION_FORECAST).setPackage(packageName))
            }
        }, LinearLayout.LayoutParams(0, dp(44), 0.72f).apply { marginEnd = 3 })
        actions.addView(Button(this).apply {
            text = "ДЕТАЛИ"
            textSize = 10f
            setTextColor(0xFFFFFFFF.toInt())
            backgroundTintList = ColorStateList.valueOf(0xFF34465E.toInt())
            minHeight = dp(42)
            setOnClickListener { showDetails() }
        }, LinearLayout.LayoutParams(0, dp(44), 0.72f))
        root.addView(actions)
        root.addView(Button(this).apply {
            text = "ПОЛУЧИТЬ OTC СИГНАЛ • M1/M5"
            textSize = 10f
            setTextColor(0xFFFFFFFF.toInt())
            backgroundTintList = ColorStateList.valueOf(0xFF315B78.toInt())
            minHeight = dp(38)
            setOnClickListener { requestOtcSignal() }
        })
        params = WindowManager.LayoutParams(
            dp(244),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.END; x = 12; y = 110 }
        panel = root
        wm.addView(root, params)
        createReopenHandle()
        updateSelectors()
        updateAutoButton()

        val filter = IntentFilter(CaptureService.ACTION_CAPTURE_STATUS)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(statusReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else { @Suppress("DEPRECATION") registerReceiver(statusReceiver, filter) }
        registered = true
    }

    private fun requestOtcSignal() {
        val prefs = getSharedPreferences("binary_overlay", MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val last = prefs.getLong("otc_last_request_ms", 0L)
        if (now - last < 60_000L) {
            otcView?.text = "OTC: пауза ${((60_000L - (now-last))/1000L).coerceAtLeast(1)} сек."
            return
        }
        val utcDay = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }.format(java.util.Date(now))
        val savedDay = prefs.getString("otc_request_day_utc", "")
        val used = if (savedDay == utcDay) prefs.getInt("otc_requests_today", 0) else 0
        if (used >= 20) {
            otcView?.text = "OTC: дневной лимит приложения — 20 проверок. Попробуй завтра (UTC)."
            return
        }
        val pair = PAIRS[pairIndex]
        prefs.edit().putLong("otc_last_request_ms", now).putString("otc_request_day_utc", utcDay).putInt("otc_requests_today", used + 1).apply()
        otcView?.text = "OTC: получаю закрытые свечи $pair M1/M5…"
        Thread {
            val outcome = try { OTCSignalClient.analyze(pair) } catch (e: Exception) { null to (e.message ?: e.javaClass.simpleName) }
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                val data = outcome.first
                if (data == null) {
                    otcView?.text = "OTC: НЕТ ДАННЫХ • ${outcome.second}"
                    lastStatusMessage = "OTCFeed: ${outcome.second}\nСигнал не сформирован. Устаревшие или неполные данные блокируются."
                    return@post
                }
                val direction = when (data.signal) { "CALL" -> "CALL • ВВЕРХ"; "PUT" -> "PUT • ВНИЗ"; else -> "WAIT • ПРОПУСТИТЬ" }
                otcView?.text = "OTC M1/M5 • $direction • ${data.confidence}% оценка"
                otcView?.setTextColor(when (data.signal) { "CALL" -> 0xFF55E6A5.toInt(); "PUT" -> 0xFFFF7777.toInt(); else -> 0xFFFFD166.toInt() })
                lastStatusMessage = buildString {
                    append("POCKET OPTION OTC • ${data.pair}\n")
                    append("Сигнал: $direction\n")
                    append("Оценка модели: ${data.confidence}% (не вероятность выигрыша)\n")
                    append("Экспирация-ориентир: ${data.expiry}\n")
                    append("Тренд M1/M5: ${data.trend} • RSI: ${data.rsi}\n")
                    append("Закрытых свечей: M1 ${data.barsM1} / M5 ${data.barsM5}\n")
                    append("Последняя свеча: ${data.asOf}\n${data.label}\n")
                    if (data.reasons.isNotEmpty()) append("Причины:\n" + data.reasons.joinToString("\n") { "• " + it } + "\n")
                    append("Источник: OTCFeed. Только закрытые свечи. Сверяй котировки с графиком Pocket Option.\n")
                    append("Аналитическая оценка, не гарантия результата. Сделки приложение не открывает.")
                }
            }
        }.start()
    }

    private fun createReopenHandle() {
        val handle = TextView(this).apply {
            text = "AI"
            textSize = 13f
            setTypeface(null, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(0xFF245A49.toInt())
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setOnClickListener { showPanel() }
        }
        reopenHandle = handle
        val handleParams = WindowManager.LayoutParams(
            dp(46), dp(42), WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.END; x = dp(8); y = dp(110) }
        wm.addView(handle, handleParams)
        handle.visibility = View.GONE
    }

    private fun hidePanel() {
        panel?.visibility = View.GONE
        reopenHandle?.visibility = View.VISIBLE
    }

    private fun showPanel() {
        panel?.visibility = View.VISIBLE
        reopenHandle?.visibility = View.GONE
    }

    private fun updateSelectors() {
        pairButton?.text = (if (pairAuto) "AUTO • " else "") + PAIRS[pairIndex] + " ▾"
        frameButton?.text = FRAMES[frameIndex] + " ▾"
    }

    private fun updateAutoButton() {
        autoButton?.text = if (autoRunning) "■ СТОП ПОИСКА" else "▶ АВТОПОИСК"
    }

    private fun showDetails() {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12, 4, 12, 4)
        }
        val status = TextView(this).apply {
            text = lastStatusMessage + "\n\n" + OnlineOutcomeLearner.status(this@OverlayService)
            textSize = 13f
            setTextColor(0xFF202830.toInt())
            setPadding(4, 4, 4, 4)
        }
        val scroll = ScrollView(this).apply {
            addView(status)
            isFillViewport = true
        }
        body.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            (resources.displayMetrics.heightPixels * 0.58f).toInt().coerceAtLeast(220)
        ))
        val dialog = AlertDialog.Builder(this)
            .setTitle("Результат анализа • ${PAIRS[pairIndex]} • ${FRAMES[frameIndex]}")
            .setView(body)
            .setNegativeButton("НОВЫЙ ПРОГНОЗ") { _, _ ->
                if (SecureKeyStore.read(this@OverlayService).isNullOrBlank()) {
                    lastStatusMessage = "Сначала добавь DeepSeek API-ключ в настройках приложения."
                } else {
                    lastStatusMessage = "DeepSeek анализирует график…"
                    sendBroadcast(Intent(ACTION_FORECAST).setPackage(packageName))
                }
            }
            .setNeutralButton("РАЗМЕТКА") { _, _ -> showAnnotation() }
            .setPositiveButton("ЗАКРЫТЬ", null)
            .create()
        showOverlayDialog(dialog)
    }

    // Dialogs created from a Service have no Activity window token.
    // They must use the overlay window type, otherwise Android/MIUI can crash
    // the process with BadTokenException when the user taps DETAILS.
    private fun showOverlayDialog(dialog: AlertDialog) {
        dialog.window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        dialog.show()
    }

    private fun showSelectionDialog(title: String, items: List<String>, selected: Int, onSelected: (Int) -> Unit) {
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
                window.setDimAmount(0.25f)
            }
        }
        dialog.show()
    }

    private fun showAnnotation() {
        val path = getSharedPreferences("binary_overlay", MODE_PRIVATE).getString("last_chart_annotation", null)
        if (path.isNullOrBlank()) {
            lastStatusMessage = "Разметка ещё готовится. Подожди немного после запуска захвата экрана."
            showDetails()
            return
        }
        val bitmap = BitmapFactory.decodeFile(path)
        if (bitmap == null) {
            lastStatusMessage = "Не удалось открыть последний снимок с разметкой."
            showDetails()
            return
        }
        val image = ImageView(this).apply {
            setImageBitmap(bitmap)
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(0xFF101820.toInt())
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Разметка графика")
            .setView(image)
            .setPositiveButton("Закрыть") { _, _ -> bitmap.recycle() }
            .setOnCancelListener { bitmap.recycle() }
            .create()
        showOverlayDialog(dialog)
    }

    private fun saveSelection() {
        getSharedPreferences("binary_overlay", MODE_PRIVATE).edit()
            .putString("selected_pair", PAIRS[pairIndex])
            .putString("selected_timeframe", FRAMES[frameIndex])
            .putBoolean("pair_selection_manual", !pairAuto)
            .putBoolean("pair_auto_detect", pairAuto).apply()
    }

    private fun showPairSelectionDialog() {
        val choices = listOf("АВТОРАСПОЗНАВАНИЕ") + PAIRS
        val input = EditText(this).apply {
            hint = "Поиск пары, например EUR/USD"
            setSingleLine(true)
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        val list = ListView(this)
        val adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, choices)
        list.adapter = adapter
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(input, LinearLayout.LayoutParams(-1, dp(48)))
            addView(list, LinearLayout.LayoutParams(-1, dp(330)))
        }
        val dialog = AlertDialog.Builder(this).setTitle("Валютная пара")
            .setView(container).setNegativeButton("ЗАКРЫТЬ", null).create()
        input.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { adapter.filter.filter(s) }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        list.setOnItemClickListener { _, _, position, _ ->
            val selected = adapter.getItem(position).orEmpty()
            if (selected == "АВТОРАСПОЗНАВАНИЕ") {
                pairAuto = true
            } else {
                pairIndex = PAIRS.indexOf(selected).coerceAtLeast(0)
                pairAuto = false
            }
            saveSelection()
            updateSelectors()
            dialog.dismiss()
        }
        dialog.window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        dialog.show()
    }

    private inner class DragTouchListener : View.OnTouchListener {
        private var sx = 0
        private var sy = 0
        private var tx = 0f
        private var ty = 0f
        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = params.x; sy = params.y; tx = e.rawX; ty = e.rawY; return true }
                MotionEvent.ACTION_MOVE -> {
                    params.x = sx - (e.rawX - tx).toInt()
                    params.y = sy + (e.rawY - ty).toInt()
                    panel?.let { wm.updateViewLayout(it, params) }
                    return true
                }
                MotionEvent.ACTION_UP -> return true
            }
            return false
        }
    }

    override fun onDestroy() {
        if (registered) { unregisterReceiver(statusReceiver); registered = false }
        panel?.let { wm.removeView(it) }
        reopenHandle?.let { wm.removeView(it) }
        reopenHandle = null
        panel = null
        signalView = null
        candidateView = null
        autoButton = null
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null
}