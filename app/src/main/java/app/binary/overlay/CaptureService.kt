package app.binary.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.Locale
import java.util.concurrent.TimeUnit
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.Base64
import android.util.DisplayMetrics
import android.view.WindowManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min

class CaptureService : Service() {
    companion object {
        const val EXTRA_RESULT_CODE="result_code"
        const val EXTRA_DATA="result_data"
        const val ACTION_CAPTURE_STATUS="app.binary.overlay.CAPTURE_STATUS"
        const val ACTION_AUTO_START="app.binary.overlay.AUTO_START"
        const val ACTION_AUTO_STOP="app.binary.overlay.AUTO_STOP"
        const val EXTRA_STATUS="status"
        private const val CHANNEL_ID="screen_capture"
        private const val NOTIFICATION_ID=7
    }
    private var projection:MediaProjection?=null
    private var virtualDisplay:VirtualDisplay?=null
    private var imageReader:ImageReader?=null
    private var worker:HandlerThread?=null
    private var workerHandler:Handler?=null
    private val stopped=AtomicBoolean(false)
    private var frameCount=0L
    @Volatile private var latestImageBase64:String?=null
    @Volatile private var latestFullScreenBase64:String?=null
    @Volatile private var latestCandleData="Нет распознанных свечей"
    @Volatile private var latestScreenText=""
    @Volatile private var latestDetectedPair:String?=null
    @Volatile private var lastPairDetectionAtMs=0L
    private val aiExecutor=Executors.newSingleThreadExecutor()
    private var forecastReceiverRegistered=false
    @Volatile private var autoSearchEnabled=false
    private val forecastInProgress=AtomicBoolean(false)
    private val autoHandler=Handler(android.os.Looper.getMainLooper())
    private val autoRunnable=Runnable { if(autoSearchEnabled) runForecast(false) }
    @Volatile private var lastAutoFingerprint:String?=null

    private val forecastReceiver=object:BroadcastReceiver(){
        override fun onReceive(context:Context?,intent:Intent?){
            when(intent?.action){
                ACTION_AUTO_START -> { autoSearchEnabled=true; lastAutoFingerprint=null; autoHandler.removeCallbacks(autoRunnable); publishStatus("АВТОПОИСК ВКЛЮЧЁН • локальный фильтр + DeepSeek"); runForecast(false) }
                ACTION_AUTO_STOP -> { autoSearchEnabled=false; autoHandler.removeCallbacks(autoRunnable); publishStatus("Автопоиск остановлен") }
                else -> runForecast(true)
            }
        }
    }
    private val projectionCallback=object:MediaProjection.Callback(){
        override fun onStop(){stopCapture();stopSelf()}
    }

    override fun onCreate(){
        super.onCreate()
        val filter=IntentFilter().apply { addAction(OverlayService.ACTION_FORECAST); addAction(ACTION_AUTO_START); addAction(ACTION_AUTO_STOP) }
        if(Build.VERSION.SDK_INT>=33)registerReceiver(forecastReceiver,filter,Context.RECEIVER_NOT_EXPORTED)
        else { @Suppress("DEPRECATION") registerReceiver(forecastReceiver,filter) }
        forecastReceiverRegistered=true
    }

    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
        createChannel()
        val notification=Notification.Builder(this,CHANNEL_ID).setContentTitle("BINARY AI OVERLAY")
            .setContentText("Анализ графика после разрешения пользователя").setSmallIcon(android.R.drawable.ic_menu_view).build()
        if(Build.VERSION.SDK_INT>=29)startForeground(NOTIFICATION_ID,notification,ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION) else startForeground(NOTIFICATION_ID,notification)
        if(projection!=null)return START_NOT_STICKY
        val code=intent?.getIntExtra(EXTRA_RESULT_CODE,0)?:0
        val data=if(Build.VERSION.SDK_INT>=33)intent?.getParcelableExtra(EXTRA_DATA,Intent::class.java) else {
            @Suppress("DEPRECATION") intent?.getParcelableExtra(EXTRA_DATA)
        }
        if(data==null||code==0){publishStatus("Нет разрешения на захват экрана");stopSelf();return START_NOT_STICKY}
        try{
            val manager=getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection=manager.getMediaProjection(code,data);startFrameCapture();autoSearchEnabled=true;publishStatus("Захват запущен • АВТОПОИСК ТОЧКИ ВХОДА ВКЛЮЧЁН • анализ каждые 3 секунды")
        }catch(e:Exception){publishStatus("Ошибка захвата: "+e.javaClass.simpleName);stopCapture();stopSelf()}
        return START_NOT_STICKY
    }

    private fun startFrameCapture(){
        val metrics=DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
        val width=metrics.widthPixels.coerceAtLeast(1);val height=metrics.heightPixels.coerceAtLeast(1)
        worker=HandlerThread("BinaryFrameCapture").also{it.start()};workerHandler=Handler(worker!!.looper)
        imageReader=ImageReader.newInstance(width,height,PixelFormat.RGBA_8888,2)
        projection!!.registerCallback(projectionCallback,workerHandler)
        imageReader!!.setOnImageAvailableListener({reader->
            val image=reader.acquireLatestImage()?:return@setOnImageAvailableListener
            try{
                frameCount++
                if(frameCount==1L||frameCount%3L==0L){
                    val summary=FrameAnalyzer.summarize(this@CaptureService,image)
                    latestCandleData=summary.candleData
                    // Мгновенный локальный разбор: не ждём сетевой ответ DeepSeek.
                    val instantScan=SetupScanner.scan(this@CaptureService,summary.candleData)
                    val instantDirection=when(instantScan.direction) {
                        "BUY" -> "ВВЕРХ"
                        "SELL" -> "ВНИЗ"
                        else -> "НЕТ ПОДТВЕРЖДЁННОЙ ТОЧКИ"
                    }
                    val instantStatus=if(instantScan.candidate) {
                        "ЛОКАЛЬНЫЙ КАНДИДАТ $instantDirection • ${instantScan.confidence}% (эвристика, не вероятность выигрыша)\n${instantScan.summary}\nDeepSeek проверяет сценарий…"
                    } else {
                        "ЛОКАЛЬНЫЙ СКАН • $instantDirection\n${instantScan.summary}\nОжидание подтверждения…"
                    }
                    publishStatus(instantStatus)
                    getSharedPreferences("binary_overlay",MODE_PRIVATE).edit()
                        .putString("last_instant_scan",instantStatus)
                        .putLong("last_instant_scan_at",System.currentTimeMillis()).apply()
                    val learnedOutcome=OnlineOutcomeLearner.onFrame(this@CaptureService,summary.candleData)
                    val learningNotice=if(learnedOutcome!=null) {
                        if(learnedOutcome.success!=null) {
                            PatternLearning.record(this@CaptureService,learnedOutcome.patterns,learnedOutcome.success)
                            " • АВТООБУЧЕНИЕ: ${if(learnedOutcome.success) "успех" else "ошибка"} (выборка ${learnedOutcome.total})"
                        } else " • исход неоднозначен, пример не обучал модель"
                    } else ""
                    latestImageBase64=makeChartImage(image)
                    latestFullScreenBase64=makeFullScreenImage(image)
                    if(frameCount%60L==0L) {
                        val scan=SetupScanner.scan(this@CaptureService,summary.candleData)
                        ChartAnnotationRenderer.render(this@CaptureService,latestImageBase64 ?: "",summary.candleData,scan)?.let { path ->
                            getSharedPreferences("binary_overlay",MODE_PRIVATE).edit().putString("last_chart_annotation",path).apply()
                        }
                    }
                    // Re-read the broker header regularly; the old 60-frame interval
                    // left pair recognition stale for too long on slower devices.
                    val pairNow = System.currentTimeMillis()
                    if(lastPairDetectionAtMs==0L || pairNow-lastPairDetectionAtMs>=3000L) {
                        val recognizedText = recognizeScreenText(image)
                        if (recognizedText.isNotBlank()) {
                            latestScreenText = recognizedText
                            latestDetectedPair = PairCatalog.recognize(recognizedText)
                        } else {
                            latestDetectedPair = null
                        }
                        lastPairDetectionAtMs = pairNow
                    }
                    val prefs=getSharedPreferences("binary_overlay",MODE_PRIVATE)
                    val pairAuto=prefs.getBoolean("pair_auto_detect",true)
                    val pair=if(pairAuto) (latestDetectedPair ?: prefs.getString("selected_pair","EUR/USD")) else prefs.getString("selected_pair","EUR/USD")
                    val tf=getSharedPreferences("binary_overlay",MODE_PRIVATE).getString("selected_timeframe","1m")
                    publishStatus("График готов • $pair • $tf • обнаружено свечей: ${summary.candles} • автопоиск активен$learningNotice")
                    if(frameCount==1L && autoSearchEnabled) runForecast()
                }
            }catch(e:Exception){publishStatus("Ошибка распознавания кадра: "+e.javaClass.simpleName)}
            finally{image.close()}
        },workerHandler)
        virtualDisplay=projection!!.createVirtualDisplay("BinaryAiOverlayCapture",width,height,metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,imageReader!!.surface,null,workerHandler)
    }

    private fun recognizeScreenText(image:Image):String {
        val plane=image.planes[0]; val buffer=plane.buffer
        val width=image.width; val height=image.height; val pixels=IntArray(width*height)
        for(y in 0 until height) for(x in 0 until width) {
            val index=y*plane.rowStride+x*plane.pixelStride
            if(index+2<buffer.limit()) {
                val red=buffer.get(index).toInt() and 255
                val green=buffer.get(index+1).toInt() and 255
                val blue=buffer.get(index+2).toInt() and 255
                val alpha=if(plane.pixelStride>=4) buffer.get(index+3).toInt() and 255 else 255
                pixels[y*width+x]=(alpha shl 24) or (red shl 16) or (green shl 8) or blue
            }
        }
        val fullBitmap=Bitmap.createBitmap(pixels,width,height,Bitmap.Config.ARGB_8888)
        val headerHeight=(height*0.38f).toInt().coerceAtLeast(1)
        var bitmap=Bitmap.createBitmap(fullBitmap,0,0,width,headerHeight)
        fullBitmap.recycle()
        if(max(bitmap.width,bitmap.height)>1800) {
            val scale=1800f/max(bitmap.width,bitmap.height)
            val scaled=Bitmap.createScaledBitmap(bitmap,(bitmap.width*scale).toInt().coerceAtLeast(1),(bitmap.height*scale).toInt().coerceAtLeast(1),true)
            bitmap.recycle(); bitmap=scaled
        }
        return try {
            val recognizer=TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            try { Tasks.await(recognizer.process(InputImage.fromBitmap(bitmap,0)),5,TimeUnit.SECONDS).text }
            finally { recognizer.close() }
        } catch (_:Exception) { "" }
        finally { bitmap.recycle() }
    }

    private fun extractCurrencyPair(raw:String):String? {
        val text=raw.uppercase(Locale.US)
            .replace("USO","USD").replace("US0","USD")
            .replace("EIJR","EUR").replace("EUK","EUR")
            .replace("G8P","GBP").replace("GB0","GBP")
        for(pair in OverlayService.PAIRS) {
            val parts=pair.split("/")
            val expression=Regex("(?<![A-Z])"+parts[0]+"\\s*[/\\- ]?\\s*"+parts[1]+"(?![A-Z])")
            if(expression.containsMatchIn(text)) return pair
        }
        val compact=text.replace(Regex("[^A-Z]"),"")
        for(pair in OverlayService.PAIRS) {
            val code=pair.replace("/","")
            if(compact.contains(code)) return pair
        }
        return null
    }

    // Send only the broker header for pair/TF verification instead of the entire private screen.
    private fun makeFullScreenImage(image:Image):String{
        val plane=image.planes[0];val buffer=plane.buffer
        val width=image.width;val height=(image.height*0.38f).toInt().coerceAtLeast(1)
        val pixels=IntArray(width*height)
        for(y in 0 until height)for(x in 0 until width){
            val index=y*plane.rowStride+x*plane.pixelStride
            if(index+2<buffer.limit()){
                val red=buffer.get(index).toInt() and 255
                val green=buffer.get(index+1).toInt() and 255
                val blue=buffer.get(index+2).toInt() and 255
                val alpha=if(plane.pixelStride>=4)buffer.get(index+3).toInt() and 255 else 255
                pixels[y*width+x]=(alpha shl 24) or (red shl 16) or (green shl 8) or blue
            }
        }
        var bitmap=Bitmap.createBitmap(pixels,width,height,Bitmap.Config.ARGB_8888)
        val maxSide=900
        if(max(bitmap.width,bitmap.height)>maxSide){
            val scale=maxSide.toFloat()/max(bitmap.width,bitmap.height)
            val scaled=Bitmap.createScaledBitmap(bitmap,(bitmap.width*scale).toInt().coerceAtLeast(1),(bitmap.height*scale).toInt().coerceAtLeast(1),true)
            bitmap.recycle();bitmap=scaled
        }
        val output=ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG,72,output)
        bitmap.recycle()
        return Base64.encodeToString(output.toByteArray(),Base64.NO_WRAP)
    }

    private fun makeChartImage(image:Image):String{
        val prefs=getSharedPreferences("binary_overlay",MODE_PRIVATE)
        val region=prefs.getString("chart_region","standard")?:"standard"
        val defaults=when(region){"upper"->listOf(.10f,.90f,.12f,.65f);"lower"->listOf(.10f,.90f,.35f,.90f);else->listOf(.12f,.88f,.20f,.82f)}
        val left=(image.width*(if(region=="custom")prefs.getFloat("region_left",defaults[0]) else defaults[0])).toInt().coerceIn(0,image.width-1)
        val right=(image.width*(if(region=="custom")prefs.getFloat("region_right",defaults[1]) else defaults[1])).toInt().coerceIn(left+1,image.width)
        val top=(image.height*(if(region=="custom")prefs.getFloat("region_top",defaults[2]) else defaults[2])).toInt().coerceIn(0,image.height-1)
        val bottom=(image.height*(if(region=="custom")prefs.getFloat("region_bottom",defaults[3]) else defaults[3])).toInt().coerceIn(top+1,image.height)
        val plane=image.planes[0];val buffer=plane.buffer
        val width=right-left;val height=bottom-top
        val pixels=IntArray(width*height)
        for(y in 0 until height)for(x in 0 until width){
            val index=(top+y)*plane.rowStride+(left+x)*plane.pixelStride
            if(index+2<buffer.limit()){
                val red=buffer.get(index).toInt() and 255
                val green=buffer.get(index+1).toInt() and 255
                val blue=buffer.get(index+2).toInt() and 255
                val alpha=if(plane.pixelStride>=4)buffer.get(index+3).toInt() and 255 else 255
                pixels[y*width+x]=(alpha shl 24) or (red shl 16) or (green shl 8) or blue
            }
        }
        var bitmap=Bitmap.createBitmap(pixels,width,height,Bitmap.Config.ARGB_8888)
        val maxSide=1100
        if(max(bitmap.width,bitmap.height)>maxSide){
            val scale=maxSide.toFloat()/max(bitmap.width,bitmap.height)
            val scaled=Bitmap.createScaledBitmap(bitmap,(bitmap.width*scale).toInt().coerceAtLeast(1),(bitmap.height*scale).toInt().coerceAtLeast(1),true)
            bitmap.recycle();bitmap=scaled
        }
        val output=ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG,78,output)
        bitmap.recycle()
        return Base64.encodeToString(output.toByteArray(),Base64.NO_WRAP)
    }

    private fun scheduleNextAutoScan(){ if(autoSearchEnabled) autoHandler.postDelayed(autoRunnable,3000L) }

    private fun runForecast(force:Boolean=false){
        if(!forecastInProgress.compareAndSet(false,true)){ publishStatus("Анализ уже выполняется…"); return }
        val key=SecureKeyStore.read(this)
        if(key.isNullOrBlank()){forecastInProgress.set(false); autoSearchEnabled=false; publishStatus("Не найден DeepSeek API-ключ. Добавь его в настройках.");return}
        val image=latestImageBase64
        val full=latestFullScreenBase64
        if(image.isNullOrBlank() || full.isNullOrBlank()){forecastInProgress.set(false); scheduleNextAutoScan(); publishStatus("Пока нет снимка графика. Подожди несколько секунд после запуска захвата.");return}
        val prefs=getSharedPreferences("binary_overlay",MODE_PRIVATE)
        val selectedPair=prefs.getString("selected_pair","EUR/USD")?:"EUR/USD"
        val pairAuto=prefs.getBoolean("pair_auto_detect",true)
        val ocrPair=latestDetectedPair
        // Automatic detection is the default; manual choice is an explicit override.
        val pair=if(pairAuto) (ocrPair ?: selectedPair) else selectedPair
        val timeframe=prefs.getString("selected_timeframe","1m")?:"1m"
        val candleData=latestCandleData
        val local=SetupScanner.scan(this,candleData)
        val fingerprint="$pair|$timeframe|${image.hashCode()}|${local.score}|${local.patterns.joinToString(",")}"
        if(autoSearchEnabled && !force) {
            // Локальный сканер — подсказка для модели, а не запрет на анализ.
            // Раньше слабый локальный score полностью блокировал DeepSeek и скрывал
            // визуально заметные сетапы, которые локальный алгоритм не распознаёт.
            if(fingerprint==lastAutoFingerprint) {
                publishStatus("АВТОПОИСК • кадр не изменился, повторный запрос пропущен\n"+local.summary+"\nСледующая проверка через 3 секунды")
                forecastInProgress.set(false); scheduleNextAutoScan(); return
            }
            lastAutoFingerprint=fingerprint
        }
        val enrichedCandleData=candleData+"\n"+local.summary+"\nЛокальные фигуры: "+local.patterns.joinToString()
        getSharedPreferences("binary_overlay",MODE_PRIVATE).edit()
            .putString("last_setup_patterns",local.patterns.joinToString("|").ifBlank { "Без названия" })
            .putString("last_local_analysis",local.summary).apply()
        aiExecutor.execute{
            try{
                publishStatus("4 АГЕНТА DEEPSEEK АНАЛИЗИРУЮТ $pair • $timeframe…")
                val otcMode = pair.contains("OTC", ignoreCase = true)
                val calendarSnapshot = if (otcMode) null else EconomicCalendarClient.loadForPair(this@CaptureService, pair)
                val newsFeedVerified = otcMode || calendarSnapshot?.verified == true
                val calendarBlocked = !otcMode && calendarSnapshot?.blockedEvent != null
                val newsEvents = if (otcMode) listOf("OTC-РЕЖИМ: новости реального Forex и экономический календарь не применяются") else buildList {
                    calendarSnapshot?.let { addAll(it.promptLines()) }
                    calendarSnapshot?.blockedEvent?.let { add("ЛОКАЛЬНАЯ БЛОКИРОВКА: HIGH событие ${it.currency} • ${it.title}") }
                    if (calendarSnapshot?.verified != true) add("КАЛЕНДАРЬ НЕ ПОДТВЕРЖДЁН: ${calendarSnapshot?.message ?: "нет данных"}")
                }
                publishStatus(if (otcMode) "OTC-РЕЖИМ: без новостной блокировки • анализ структуры и свечей" else "ЭКОНОМ.КАЛЕНДАРЬ: ${calendarSnapshot?.message}")
                val volatilityAtrPercent = if (prefs.contains("volatility_atr_percent")) {
                    prefs.getFloat("volatility_atr_percent", Float.NaN).takeIf { it.isFinite() }?.toDouble()
                } else null
                val result = FourAgentDeepSeekEngine.analyze(
                    apiKey = key,
                    pair = pair,
                    timeframe = timeframe,
                    candleData = enrichedCandleData,
                    screenText = latestScreenText,
                    headerBase64 = full,
                    chartBase64 = image,
                    newsFeedVerified = newsFeedVerified,
                    newsEvents = newsEvents,
                    calendarBlocked = calendarBlocked,
                    volatilityAtrPercent = volatilityAtrPercent
                ).json
                val rawAction=result.optString("action","WAIT").trim().uppercase()
                val requestedAction=when {
                    rawAction == "BUY" || rawAction.contains("CALL") || rawAction.contains("ВВЕРХ") || rawAction.contains("ПОКУП") -> "BUY"
                    rawAction == "SELL" || rawAction.contains("PUT") || rawAction.contains("ВНИЗ") || rawAction.contains("ПРОДАЖ") -> "SELL"
                    else -> "WAIT"
                }
                val confidence=result.optInt("confidence",0).coerceIn(0,100)
                val setup=result.optString("setup","Сетап не описан")
                val fundamental=result.optString("fundamental","Недостаточно данных")
                val marketPhase=result.optString("market_phase","Недостаточно данных")
                val trendMomentum=result.optString("trend_momentum","Недостаточно данных")
                val structureLevels=result.optString("structure_levels","Недостаточно данных")
                val candleAction=result.optString("candle_price_action","Недостаточно данных")
                val ruleFromKnowledge=result.optString("rule_from_knowledge","База знаний не подключена")
                val entry=result.optString("entry_zone","не определена")
                val expiry=result.optString("expiry","не определено")
                val pairSeen=result.optString("pair_seen","UNKNOWN").trim().uppercase()
                val tfSeen=result.optString("timeframe_seen",timeframe)
                val quality=result.optString("data_quality","LIMITED").uppercase()
                val newsStatus=result.optString("news_status","UNKNOWN").uppercase()
                val agent2Status=result.optString("agent2_status","CLEAR").uppercase()
                val agent3Risk=result.optBoolean("agent3_material_risk",false)
                val agentsLog=result.optString("agents_log","Лог агентов отсутствует")
                val confirmedBlocks=result.optJSONArray("confirmed_blocks")?.let { arr ->
                    (0 until arr.length()).map { arr.optString(it).trim() }.filter { it.isNotBlank() }.toSet()
                } ?: emptySet()
                val trigger=result.optString("trigger","").trim()
                val detectedPair=Regex("[A-Z]{3}/[A-Z]{3}").find(pairSeen.uppercase())?.value
                val requestedPair=pair.uppercase().substringBefore(" OTC").trim()
                val normalizedOcrPair=ocrPair?.uppercase()?.substringBefore(" OTC")
                // Trust the locally selected pair; an AI UNKNOWN response is not a reason
                // to suppress every signal. Block only a concrete pair contradiction.
                val pairMismatch=!requestedPair.matches(Regex("[A-Z]{3}/[A-Z]{3}")) ||
                    (detectedPair!=null && detectedPair!=requestedPair) ||
                    (normalizedOcrPair!=null && normalizedOcrPair!=requestedPair)
                val normalizedTf=tfSeen.lowercase().replace(" ","")
                val knownFrames=listOf("5s","15s","30s","1m","5m","15m","30m","1h","4h")
                val timeframeMismatch=knownFrames.contains(normalizedTf) && normalizedTf!=timeframe.lowercase()
                // Показываем направление и процент модели; пользователь сам решает, входить ли в сделку.
                // Несовпадение пары/таймфрейма остаётся отдельным критическим предупреждением.
                val qualityGate=SignalQualityGate.evaluate(
                    requestedAction=requestedAction,
                    confidence=confidence,
                    dataQuality=quality,
                    pairVerified=!pairMismatch,
                    timeframeVerified=!timeframeMismatch,
                    newsStatus=newsStatus,
                    confirmedBlocks=confirmedBlocks,
                    trigger=trigger
                )
                val blocked=pairMismatch || timeframeMismatch || !qualityGate.allowed || agent2Status!="CLEAR" || agent3Risk
                val action=if(blocked || requestedAction=="WAIT") "WAIT" else requestedAction
                val calibrationText="Экспериментальная статистика: ${OnlineOutcomeLearner.status(this)}"
                if(action=="BUY" || action=="SELL") OnlineOutcomeLearner.arm(this,action,confidence,local,timeframe,expiry,candleData)
                if(detectedPair!=null && pairAuto) prefs.edit().putString("selected_pair",detectedPair).apply()
                getSharedPreferences("binary_overlay",MODE_PRIVATE).edit().putString("last_signal_direction",action).putLong("last_signal_at",System.currentTimeMillis()).apply()
                val label=when(action){"BUY"->"ПОКУПКА / ВВЕРХ";"SELL"->"ПРОДАЖА / ВНИЗ";else->"НЕТ СДЕЛКИ"}
                val warnings=buildList {
                    if(pairMismatch) add("ПАРА НЕ СОВПАЛА: выбрана $requestedPair, на экране/в ответе ${detectedPair ?: normalizedOcrPair}")
                    if(timeframeMismatch) add("ВНИМАНИЕ: на экране другой таймфрейм ($tfSeen)")
                    if(agent2Status=="BLOCK" || newsStatus=="BLOCKED") add("ОБНАРУЖЕН ЯВНЫЙ БЛОКИРУЮЩИЙ ФАКТОР")
                    if(agent3Risk) add("АГЕНТ 3: скептик обнаружил существенный риск")
                    if(newsStatus!="CLEAR" && agent2Status=="CLEAR") add("НОВОСТНОЙ КАЛЕНДАРЬ НЕ ПОДТВЕРЖДЁН")
                    if(confirmedBlocks.isEmpty()) add("Нет подтверждённого технического основания")
                    if(trigger.isBlank() || trigger.equals("нет",true)) add("НЕТ ЧЁТКОГО ТРИГГЕРА ВХОДА")
                    if(quality=="POOR") add("НИЗКОЕ КАЧЕСТВО ГРАФИКА — оценка может быть ненадёжной")
                    else if(quality=="LIMITED") add("ОГРАНИЧЕННОЕ КАЧЕСТВО ДАННЫХ")
                    if(confidence<65) add("НИЗКАЯ УВЕРЕННОСТЬ МОДЕЛИ — оцени риск самостоятельно")
                }.joinToString("\n")
                val blockReason=warnings
                val reasons=result.optJSONArray("reasons")?.let{arr->(0 until arr.length()).joinToString("; "){arr.optString(it)}}?:""
                val invalid=result.optJSONArray("invalidations")?.let{arr->(0 until arr.length()).joinToString("; "){arr.optString(it)}}?:""
                val candidateText=result.optJSONArray("candidates")?.let { arr ->
                    (0 until min(arr.length(),3)).joinToString("\n") { index ->
                        val item=arr.optJSONObject(index) ?: JSONObject()
                        val direction=item.optString("direction","WAIT")
                        val chance=item.optInt("confidence",0).coerceIn(0,100)
                        val trigger=item.optString("trigger","условие не указано")
                        val zone=item.optString("entry_zone","не определена")
                        val horizon=item.optString("expiry","не определено")
                        val pattern=item.optString("pattern","фигура не указана")
                        val risk=item.optString("risk","риск не указан")
                        "${index+1}. $direction • $chance% • триггер: $trigger • вход: $zone • срок: $horizon • $pattern • риск: $risk"
                    }
                }.orEmpty().ifBlank { "Другие сценарии не подтверждены" }
                val nextScanNote = if(autoSearchEnabled && (action=="WAIT" || confidence<70 || quality=="POOR"))
                    "\nАВТОПОИСК ПРОДОЛЖАЕТСЯ • следующая проверка через 3 секунды" else ""
                publishStatus("$label • $pairSeen • $tfSeen\nФУНДАМЕНТ / ФОН: $fundamental • $marketPhase\nТЕХНИКА: $trendMomentum\nГЕОМЕТРИЯ И СВЕЧИ: $structureLevels • $candleAction\nПРАВИЛО ИЗ БАЗЫ: $ruleFromKnowledge\nСПОР 4 АГЕНТОВ: $agentsLog\nУВЕРЕННОСТЬ МОДЕЛИ: $confidence% (не статистическая вероятность)\n$calibrationText\nТриггер: $trigger • Вход: $entry • Экспирация: $expiry\n$setup\nСЦЕНАРИИ (до 3):\n$candidateText\n$blockReason\nПричины: $reasons\nОтмена: $invalid\nКачество данных: $quality$nextScanNote")
                if(autoSearchEnabled && (action=="WAIT" || confidence<70 || quality=="POOR")) {
                    scheduleNextAutoScan()
                } else if(autoSearchEnabled && (action=="BUY" || action=="SELL")) {
                    // Keep scanning after a candidate: one signal must not end the search
                    // for other independent setups on later candles.
                    publishStatus("$label • КАНДИДАТ НАЙДЕН • поиск продолжается\\n$pairSeen • $tfSeen\\nУВЕРЕННОСТЬ МОДЕЛИ: $confidence%\\n$calibrationText\\n$entry • $expiry\\n$setup\\nСЦЕНАРИИ (до 3):\\n$candidateText\\n$blockReason\\nСледующая проверка через 3 секунды")
                    scheduleNextAutoScan()
                }
            }catch(e:Exception){
                lastAutoFingerprint=null
                val diagnostic = "ОШИБКА ПРОГНОЗА: " + (e.message ?: e.javaClass.simpleName)
                getSharedPreferences("binary_overlay", MODE_PRIVATE).edit()
                    .putString("api_diagnostic", diagnostic)
                    .apply()
                publishStatus(diagnostic)
                scheduleNextAutoScan()
            } finally { forecastInProgress.set(false) }
        }
    }

    private fun publishStatus(status:String){sendBroadcast(Intent(ACTION_CAPTURE_STATUS).setPackage(packageName).putExtra(EXTRA_STATUS,status))}
    private fun stopCapture(){
        if(!stopped.compareAndSet(false,true))return
        virtualDisplay?.release();virtualDisplay=null
        imageReader?.setOnImageAvailableListener(null,null);imageReader?.close();imageReader=null
        projection?.unregisterCallback(projectionCallback);projection?.stop();projection=null
        worker?.quitSafely();worker=null;workerHandler=null
    }
    private fun createChannel(){
        if(Build.VERSION.SDK_INT>=26){
            val manager=getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(NotificationChannel(CHANNEL_ID,"Screen analysis",NotificationManager.IMPORTANCE_LOW))
        }
    }
    override fun onDestroy(){
        if(forecastReceiverRegistered){unregisterReceiver(forecastReceiver);forecastReceiverRegistered=false}
        autoSearchEnabled=false; autoHandler.removeCallbacks(autoRunnable)
        stopCapture();aiExecutor.shutdownNow();super.onDestroy()
    }
    override fun onBind(intent:Intent?):IBinder?=null
}
