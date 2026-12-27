package app.binary.overlay

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.text.InputType
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView

class MainActivity : Activity() {
    private val captureRequest = 4102
    private lateinit var regionLabel: TextView
    private lateinit var prefs: android.content.SharedPreferences
    private val values = mutableMapOf<String, Int>()
    private val labels = mutableMapOf<String, TextView>()
    private val bars = mutableMapOf<String, SeekBar>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("binary_overlay", MODE_PRIVATE)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 36, 32, 32)
            setBackgroundColor(0xFF101827.toInt())
        }
        fun label(value: String, size: Float = 16f) = TextView(this).apply {
            text = value
            textSize = size
            setTextColor(0xFFFFFFFF.toInt())
            setPadding(0, 10, 0, 8)
        }
        root.addView(label("BINARY AI OVERLAY", 25f))
        root.addView(label("Экспериментальный анализ свечей • только демо"))
        root.addView(label("Приложение не открывает сделки. Захват экрана — только после разрешения Android."))
        root.addView(label("Валютная пара и таймфрейм выбираются списками прямо в плавающем оверлее.", 13f))
        root.addView(label("ГРАНИЦЫ ОБЛАСТИ ГРАФИКА", 17f))
        root.addView(label("Настрой края зоны так, чтобы внутри оставался график, а кнопки и панели брокера были снаружи.", 13f))
        regionLabel = label("")
        root.addView(regionLabel)

        addSlider(root, "left", "Левая граница", 0, 35, 12)
        addSlider(root, "right", "Правая граница", 65, 100, 88)
        addSlider(root, "top", "Верхняя граница", 0, 40, 20)
        addSlider(root, "bottom", "Нижняя граница", 60, 100, 82)

        root.addView(Button(this).apply {
            text = "Сохранить область"
            setOnClickListener {
                prefs.edit().putString("chart_region", "custom")
                    .putFloat("region_left", values["left"]!! / 100f)
                    .putFloat("region_right", values["right"]!! / 100f)
                    .putFloat("region_top", values["top"]!! / 100f)
                    .putFloat("region_bottom", values["bottom"]!! / 100f)
                    .putInt("slider_left", values["left"]!!)
                    .putInt("slider_right", values["right"]!!)
                    .putInt("slider_top", values["top"]!!)
                    .putInt("slider_bottom", values["bottom"]!!).apply()
                updateRegionLabel()
            }
        })
        root.addView(Button(this).apply {
            text = "Сбросить к стандартной области"
            setOnClickListener { setPreset("standard") }
        })
        root.addView(label("Для анализа выбери только область свечного графика. Панели, шкалы и индикаторы брокера исключи из области.", 12f))
        root.addView(label("DEEPSEEK API", 18f))
        root.addView(label("Вставь API-ключ из кабинета DeepSeek. Ключ хранится на устройстве в зашифрованном виде и не попадает в GitHub.", 13f))
        val apiKeyInput = EditText(this).apply {
            hint = "DeepSeek API key"
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFF9AA7B8.toInt())
        }
        root.addView(apiKeyInput)
        val apiStatus = label(if (SecureKeyStore.read(this).isNullOrBlank()) "API-ключ не добавлен" else "API-ключ сохранён на устройстве")
        root.addView(apiStatus)
        root.addView(Button(this).apply {
            text = "Сохранить DeepSeek API-ключ"
            setOnClickListener {
                val key = apiKeyInput.text?.toString()?.trim().orEmpty()
                if (key.length < 12) {
                    apiStatus.text = "Проверь API-ключ: значение слишком короткое"
                } else {
                    SecureKeyStore.save(this@MainActivity, key)
                    apiKeyInput.setText("")
                    apiStatus.text = "API-ключ зашифрованно сохранён на устройстве"
                }
            }
        })

        root.addView(label("ЭКОНОМИЧЕСКИЙ КАЛЕНДАРЬ • FMP", 18f))
        root.addView(label("Календарь применяется только к обычному Forex. Для OTC новости реального рынка отключены: система анализирует свечи, структуру, импульс и аномалии графика без календарной блокировки.", 13f))
        root.addView(label("Создай API-ключ FMP и вставь его ниже. Доступ к календарю может зависеть от тарифа FMP; бесплатный план не гарантирует доступ к этому endpoint. Перед оплатой проверь доступность на своём аккаунте.", 12f))
        val calendarKeyInput = EditText(this).apply {
            hint = "FMP API key"
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFF9AA7B8.toInt())
        }
        root.addView(calendarKeyInput)
        val calendarKeyStatus = label(
            if (SecureCalendarKeyStore.read(this).isNullOrBlank()) "Ключ календаря не добавлен"
            else "Ключ календаря сохранён в зашифрованном виде"
        )
        root.addView(calendarKeyStatus)
        root.addView(Button(this).apply {
            text = "Сохранить ключ экономического календаря"
            setOnClickListener {
                val key = calendarKeyInput.text?.toString()?.trim().orEmpty()
                if (key.length < 8) {
                    calendarKeyStatus.text = "Проверь FMP API-ключ"
                } else {
                    SecureCalendarKeyStore.save(this@MainActivity, key)
                    calendarKeyInput.setText("")
                    calendarKeyStatus.text = "FMP API-ключ зашифрованно сохранён"
                }
            }
        })
        root.addView(Button(this).apply {
            text = "Получить API-ключ FMP"
            setOnClickListener {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://financialmodelingprep.com/developer/docs/stable/economics-calendar")))
            }
        })
        val calendarDiagnostic = label("Проверка календаря ещё не выполнялась", 13f)
        root.addView(calendarDiagnostic)
        root.addView(Button(this).apply {
            text = "Проверить экономический календарь"
            setOnClickListener {
                isEnabled = false
                text = "Загружаем календарь…"
                calendarDiagnostic.text = "Запрашиваем EUR/USD и проверяем расписание событий."
                Thread {
                    val snapshot = try {
                        EconomicCalendarClient.loadForPair(this@MainActivity, "EUR/USD", forceRefresh = true)
                    } catch (e: Exception) {
                        null
                    }
                    runOnUiThread {
                        calendarDiagnostic.text = if (snapshot == null) {
                            "ОШИБКА: не удалось проверить календарь"
                        } else if (!snapshot.verified) {
                            snapshot.message
                        } else {
                            val blocked = snapshot.blockedEvent?.let { " • БЛОК: ${it.title}" } ?: " • опасных событий ±15 минут нет"
                            "ПОДКЛЮЧЕНО • EUR/USD: ${snapshot.events.size} событий • ${snapshot.message}$blocked"
                        }
                        calendarKeyStatus.text = if (snapshot?.verified == true) {
                            "FMP календарь доступен"
                        } else {
                            "Календарь не подтверждён — сигналы блокируются"
                        }
                        isEnabled = true
                        text = "Проверить экономический календарь"
                    }
                }.start()
            }
        })
        val apiDiagnostic = label(
            prefs.getString("api_diagnostic", "Проверка API ещё не выполнялась") ?: "Проверка API ещё не выполнялась",
            13f
        )
        root.addView(apiDiagnostic)
        val testApiButton = Button(this).apply {
            text = "Проверить подключение к DeepSeek"
            setOnClickListener {
                val key = try { SecureKeyStore.read(this@MainActivity).orEmpty() } catch (_: Exception) { "" }
                if (key.isBlank()) {
                    val message = "ОШИБКА: API-ключ не найден. Сначала сохрани ключ выше."
                    apiDiagnostic.text = message
                    apiStatus.text = "API-ключ не найден"
                    prefs.edit().putString("api_diagnostic", message).apply()
                    return@setOnClickListener
                }
                isEnabled = false
                text = "Проверяем подключение…"
                apiDiagnostic.text = "Отправлен тестовый текстовый запрос. Снимки экрана не отправляются."
                Thread {
                    val result = try {
                        DeepSeekClient.testConnection(key)
                    } catch (e: Exception) {
                        "ОШИБКА ПОДКЛЮЧЕНИЯ: " + (e.message ?: e.javaClass.simpleName)
                    }
                    prefs.edit().putString("api_diagnostic", result).apply()
                    runOnUiThread {
                        apiDiagnostic.text = result
                        apiStatus.text = if (result.startsWith("ПОДКЛЮЧЕНИЕ УСПЕШНО")) {
                            "DeepSeek API подключён"
                        } else {
                            "DeepSeek API: ошибка — подробности ниже"
                        }
                        isEnabled = true
                        text = "Проверить подключение к DeepSeek"
                    }
                }.start()
            }
        }
        root.addView(testApiButton)
        root.addView(Button(this).apply {
            text = "Скопировать результат проверки"
            setOnClickListener {
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("DeepSeek API diagnostic", apiDiagnostic.text))
                apiStatus.text = "Результат проверки скопирован"
            }
        })
        root.addView(label("Модель: deepseek-flash. Локальный фильтр, распознавание фигур и ручная обратная связь сокращают лишние API-запросы. Автопоиск сначала анализирует график локально и обращается к DeepSeek только при обнаружении перспективного сетапа.", 12f))
        root.addView(label("Важно: при запросе DeepSeek отправляется снимок экрана и отдельная область графика. На снимке могут быть видны баланс и данные аккаунта — закрой их или проверь экран перед нажатием.", 12f))
        root.addView(Button(this).apply {
            text = "Разрешить плавающее окно"
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                } else startOverlay()
            }
        })
        root.addView(Button(this).apply {
            text = "Запустить оверлей"
            setOnClickListener {
                if (Settings.canDrawOverlays(this@MainActivity)) startOverlay()
                else startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            }
        })
        root.addView(Button(this).apply {
            text = "Разрешить захват экрана"
            setOnClickListener {
                val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                startActivityForResult(manager.createScreenCaptureIntent(), captureRequest)
            }
        })
        val scroll = ScrollView(this).apply { addView(root) }
        setContentView(scroll)
        loadValues()
        updateRegionLabel()
    }

    private fun addSlider(root: LinearLayout, key: String, title: String, min: Int, max: Int, default: Int) {
        val titleView = TextView(this).apply {
            textSize = 14f
            setTextColor(0xFFFFFFFF.toInt())
            setPadding(0, 8, 0, 0)
        }
        labels[key] = titleView
        root.addView(titleView)
        val bar = SeekBar(this).apply {
            this.max = max - min
            progress = (prefs.getInt("slider_$key", default).coerceIn(min, max) - min)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    values[key] = min + progress
                    titleView.text = "$title: ${values[key]}%"
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        values[key] = min + bar.progress
        titleView.text = "$title: ${values[key]}%"
        bars[key] = bar
        root.addView(bar)
    }

    private fun loadValues() {
        val defaults = mapOf("left" to 12, "right" to 88, "top" to 20, "bottom" to 82)
        defaults.forEach { (key, value) ->
            val saved = prefs.getInt("slider_$key", value)
            values[key] = saved
            bars[key]?.progress = saved - when (key) {
                "left" -> 0
                "right" -> 65
                "top" -> 0
                else -> 60
            }
        }
    }

    private fun setPreset(name: String) {
        val preset = when (name) {
            "upper" -> listOf(10, 90, 12, 65)
            "lower" -> listOf(10, 90, 35, 90)
            else -> listOf(12, 88, 20, 82)
        }
        val keys = listOf("left", "right", "top", "bottom")
        val mins = listOf(0, 65, 0, 60)
        keys.forEachIndexed { index, key ->
            values[key] = preset[index]
            bars[key]?.progress = preset[index] - mins[index]
        }
        prefs.edit().putString("chart_region", name).apply()
        updateRegionLabel()
    }

    private fun updateRegionLabel() {
        regionLabel.text = if (prefs.getString("chart_region", "standard") == "custom") {
            "Сохранена пользовательская область"
        } else "Выбрана стандартная область"
    }

    private fun startOverlay() {
        startService(Intent(this, OverlayService::class.java))
    }

    @Deprecated("Deprecated in Android API; retained for broad device compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == captureRequest && resultCode == RESULT_OK && data != null) {
            val service = Intent(this, CaptureService::class.java).apply {
                putExtra(CaptureService.EXTRA_RESULT_CODE, resultCode)
                putExtra(CaptureService.EXTRA_DATA, data)
            }
            startForegroundService(service)
        }
    }
}
