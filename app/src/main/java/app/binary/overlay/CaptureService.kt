package app.binary.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.WindowManager
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Captures frames only after the user grants Android's MediaProjection consent.
 * Frames are analyzed transiently for experimental color-component diagnostics only.
 */
class CaptureService : Service() {
    companion object {
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA = "result_data"
        const val ACTION_CAPTURE_STATUS = "app.binary.overlay.CAPTURE_STATUS"
        const val EXTRA_STATUS = "status"
        private const val CHANNEL_ID = "screen_capture"
        private const val NOTIFICATION_ID = 7
    }

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var worker: HandlerThread? = null
    private var workerHandler: Handler? = null
    private val stopped = AtomicBoolean(false)
    private var frameCount = 0L
    private var previousComponents: Int? = null
    private var previousRedCandidates: Int? = null
    private var previousGreenCandidates: Int? = null
    private val recentEdgeColors = ArrayDeque<String>()

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            stopCapture()
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannel()
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("BINARY AI OVERLAY")
            .setContentText("Захват экрана активен по твоему разрешению")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .build()

        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        if (projection != null) return START_NOT_STICKY

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val data = if (Build.VERSION.SDK_INT >= 33) {
            intent?.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_DATA)
        }

        if (data == null || resultCode == 0) {
            publishStatus("Нет разрешения на захват экрана")
            stopSelf()
            return START_NOT_STICKY
        }

        try {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = manager.getMediaProjection(resultCode, data)
            startFrameCapture()
            publishStatus("Захват запущен • ожидаем кадры")
        } catch (error: Exception) {
            publishStatus("Ошибка захвата: ${error.javaClass.simpleName}")
            stopCapture()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun startFrameCapture() {
        val mediaProjection = projection ?: return
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)

        val width = metrics.widthPixels.coerceAtLeast(1)
        val height = metrics.heightPixels.coerceAtLeast(1)
        val density = metrics.densityDpi

        worker = HandlerThread("BinaryFrameCapture").also { it.start() }
        workerHandler = Handler(worker!!.looper)
        imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)

        mediaProjection.registerCallback(projectionCallback, workerHandler)
        imageReader?.setOnImageAvailableListener({ reader ->
            val image = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                frameCount++
                if (frameCount == 1L || frameCount % 30L == 0L) {
                    val visual = FrameAnalyzer.summarize(this@CaptureService, image)
                    val temporal = if (previousComponents == null) {
                        "первый замер"
                    } else {
                        val componentDelta = visual.componentCount - previousComponents!!
                        val redDelta = visual.redCandidates - (previousRedCandidates ?: 0)
                        val greenDelta = visual.greenCandidates - (previousGreenCandidates ?: 0)
                        "изменение объектов: ${signed(componentDelta)} • R/G: ${signed(redDelta)}/${signed(greenDelta)}"
                    }
                    previousComponents = visual.componentCount
                    previousRedCandidates = visual.redCandidates
                    previousGreenCandidates = visual.greenCandidates
                    val edgeCode = when (visual.rightmost) {
                        "красная" -> "К"
                        "зелёная" -> "З"
                        else -> "?"
                    }
                    recentEdgeColors.addLast(edgeCode)
                    while (recentEdgeColors.size > 6) recentEdgeColors.removeFirst()
                    val edgeSequence = recentEdgeColors.joinToString("→")
                    publishStatus("Кадр $frameCount • цвет R/G: ${visual.redPercent}%/${visual.greenPercent}% • кандидаты R/G: ${visual.redCandidates}/${visual.greenCandidates} • объектов: ${visual.componentCount} • крайний: ${visual.rightmost} ${visual.rightmostSize} • тело: ${visual.rightmostBody} • тени В/Н: ${visual.rightmostWicks} • заполнение: ${visual.rightmostFill} • форма: ${visual.rightmostQuality} (эвристика) • последовательность крайних цветов: ${edgeSequence} • ${temporal} • тени: ${visual.wickHint} • выборка: ${visual.sampledPixels} • эксперимент, не сигнал")
                }
                // Only transient color statistics are calculated; screenshots are not saved.
            } finally {
                image.close()
            }
        }, workerHandler)

        virtualDisplay = mediaProjection.createVirtualDisplay(
            "BinaryAiOverlayCapture",
            width,
            height,
            density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader!!.surface,
            null,
            workerHandler
        )
    }

    private fun signed(value: Int): String = if (value > 0) "+$value" else value.toString()

    private fun publishStatus(status: String) {
        sendBroadcast(Intent(ACTION_CAPTURE_STATUS).setPackage(packageName).putExtra(EXTRA_STATUS, status))
    }

    private fun stopCapture() {
        if (!stopped.compareAndSet(false, true)) return
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.setOnImageAvailableListener(null, null)
        imageReader?.close()
        imageReader = null
        projection?.unregisterCallback(projectionCallback)
        projection?.stop()
        projection = null
        worker?.quitSafely()
        worker = null
        workerHandler = null
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Screen analysis", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    override fun onDestroy() {
        stopCapture()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
