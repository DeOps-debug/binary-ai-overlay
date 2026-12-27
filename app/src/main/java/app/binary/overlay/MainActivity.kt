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
        root.addView(label("OPENROUTER • ЕДИНЫЙ AI-ПРОВАЙДЕР", 18f))
        root.addView(label("Все четыре агента анализируют график через OpenRouter. На телефоне остаются только захват и обрезка изображения; OCR, свечные модели, индикаторы, фигуры и принятие решения выполняются ИИ.", 13f))
        val apiKeyInput = EditText(this).apply {
            hint = "OpenRouter API key (sk-or-...)"
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFF9AA7B8.toInt())
        }
        root.addView(apiKeyInput)
        val apiStatus = label(if (SecureKeyStore.read(this).isNullOrBlank()) "OpenRouter API-ключ не добавлен" else "OpenRouter API-ключ сохранён в Android Keystore")
        root.addView(apiStatus)
        root.addView(Button(this).apply {
            text = "Сохранить OpenRouter API-ключ"
            setOnClickListener {
                val key = apiKeyInput.text?.toString()?.trim().orEmpty()
                if (key.length < 12 || !key.startsWith("sk-or-")) {
                    apiStatus.text = "Проверь ключ OpenRouter: ожидается ключ sk-or-…"
                } else {
                    SecureKeyStore.save(this@MainActivity, key)
                    apiKeyInput.setText("")
                    apiStatus.text = "OpenRouter API-ключ сохранён в зашифрованном виде"
                }
            }
        })
        root.addView(Button(this).apply {
            text = "Получить ключ OpenRouter"
            setOnClickListener {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://openrouter.ai/keys")))
            }
        })
        root.addView(label("МОДЕЛЬ ДЛЯ ВСЕХ 4 АГЕНТОВ", 16f))
        val modelInput = EditText(this).apply {
            hint = "anthropic/claude-sonnet-4.5"
            setSingleLine(true)
            setText(prefs.getString("openrouter_model", "anthropic/claude-sonnet-4.5"))
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFF9AA7B8.toInt())
        }
        root.addView(modelInput)
        root.addView(Button(this).apply {
            text = "Сохранить модель"
            setOnClickListener {
                val model = modelInput.text?.toString()?.trim().orEmpty()
                if (!model.contains("/") || model.length < 5) {
                    apiStatus.text = "Укажи ID модели OpenRouter в формате provider/model"
                } else {
                    prefs.edit().putString("openrouter_model", model).apply()
                    apiStatus.text = "Модель сохранена: $model"
                }
            }
        })
        val apiDiagnostic = label(
            prefs.getString("api_diagnostic", "Проверка OpenRouter ещё не выполнялась") ?: "Проверка OpenRouter ещё не выполнялась",
            13f
        )
        root.addView(apiDiagnostic)
        root.addView(Button(this).apply {
            text = "ПРОВЕРИТЬ ПОДКЛЮЧЕНИЕ OPENROUTER"
            setOnClickListener {
                val key = try { SecureKeyStore.read(this@MainActivity).orEmpty() } catch (_: Exception) { "" }
                val model = modelInput.text?.toString()?.trim().orEmpty()
                if (key.isBlank()) {
                    apiDiagnostic.text = "ОШИБКА: сначала добавь OpenRouter API-ключ."
                    return@setOnClickListener
                }
                if (!model.contains("/")) {
                    apiDiagnostic.text = "ОШИБКА: укажи модель в формате provider/model."
                    return@setOnClickListener
                }
                isEnabled = false
                text = "Проверяем OpenRouter…"
                apiDiagnostic.text = "Отправляем короткий тестовый запрос выбранной модели. Скриншот не отправляется."
                Thread {
                    val result = try {
                        OpenRouterClient.testConnection(key, model)
                    } catch (e: Exception) {
                        "ОШИБКА ПОДКЛЮЧЕНИЯ: " + (e.message ?: e.javaClass.simpleName)
                    }
                    prefs.edit().putString("api_diagnostic", result).apply()
                    runOnUiThread {
                        apiDiagnostic.text = result
                        apiStatus.text = if (result.startsWith("ПОДКЛЮЧЕНИЕ УСПЕШНО")) {
                            "OpenRouter подключён • $model"
                        } else {
                            "OpenRouter не подключён — смотри диагностику ниже"
                        }
                        isEnabled = true
                        text = "ПРОВЕРИТЬ ПОДКЛЮЧЕНИЕ OPENROUTER"
                    }
                }.start()
            }
        })
        root.addView(Button(this).apply {
            text = "Скопировать результат проверки"
            setOnClickListener {
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("OpenRouter diagnostic", apiDiagnostic.text))
                apiStatus.text = "Результат проверки скопирован"
            }
        })
        root.addView(label("Схема общения: агент 1 (техника) и агент 2 (графические фигуры) анализируют один и тот же кадр; агент 3 получает оба отчёта и ищет контраргументы; агент 4 получает исходный контекст и все три отчёта, спорит с ними и выносит итоговый вердикт. Все четыре запроса проходят через OpenRouter.", 12f))
        root.addView(label("Важно: снимок брокера и область графика отправляются в выбранную модель OpenRouter. Перед запуском закрой баланс и личные данные. Совместимость модели с изображениями обязательна.", 12f))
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
