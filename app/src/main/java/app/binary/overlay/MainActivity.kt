package app.binary.overlay

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    private val captureRequest = 4102
    private lateinit var regionLabel: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 48, 32, 32)
            setBackgroundColor(0xFF101827.toInt())
        }
        fun label(value: String, size: Float = 16f) = TextView(this).apply {
            text = value
            textSize = size
            setTextColor(0xFFFFFFFF.toInt())
            setPadding(0, 12, 0, 12)
        }
        root.addView(label("BINARY AI OVERLAY", 25f))
        root.addView(label("Бета 0.2 • Pocket Option • демо-тестирование"))
        root.addView(label("Приложение не открывает сделки. Захват экрана начинается только после разрешения Android."))
        root.addView(label("ОБЛАСТЬ АНАЛИЗА ГРАФИКА", 16f))
        regionLabel = label("")
        root.addView(regionLabel)
        fun regionButton(title: String, key: String) {
            root.addView(Button(this).apply {
                text = title
                setOnClickListener {
                    getSharedPreferences("binary_overlay", MODE_PRIVATE).edit()
                        .putString("chart_region", key).apply()
                    updateRegionLabel()
                }
            })
        }
        regionButton("Стандартная область", "standard")
        regionButton("Верхняя часть экрана", "upper")
        regionButton("Нижняя часть экрана", "lower")
        root.addView(label("Это предварительная настройка прямоугольной зоны. Она не распознаёт свечи и не формирует торговые сигналы."))
        root.addView(Button(this).apply {
            text = "Разрешить плавающее окно"
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")))
                } else startOverlay()
            }
        })
        root.addView(Button(this).apply {
            text = "Запустить оверлей"
            setOnClickListener {
                if (Settings.canDrawOverlays(this@MainActivity)) startOverlay()
                else startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")))
            }
        })
        root.addView(Button(this).apply {
            text = "Разрешить захват экрана"
            setOnClickListener {
                val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                startActivityForResult(manager.createScreenCaptureIntent(), captureRequest)
            }
        })
        setContentView(root)
        updateRegionLabel()
    }

    private fun updateRegionLabel() {
        val region = getSharedPreferences("binary_overlay", MODE_PRIVATE)
            .getString("chart_region", "standard")
        regionLabel.text = "Выбрано: " + when (region) {
            "upper" -> "верхняя часть"
            "lower" -> "нижняя часть"
            else -> "стандартная центральная область"
        }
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
