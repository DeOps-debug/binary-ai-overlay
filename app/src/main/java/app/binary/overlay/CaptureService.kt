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
                ACTION_AUTO_START -> { autoSearchEnabled=true; lastAutoFingerprint=null; autoHandler.removeCallbacks(autoRunnable); publishStatus("АВТОПОИСК ВКЛЮЧЁН • четыре AI-агента OpenRouter"); runForecast(false) }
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
            projection=manager.getMediaProjection(code,data);startFrameCapture();autoSearchEnabled=true;publishStatus("Захват запущен • анализ графика четырьмя AI-агентами каждые 3 секунды")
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
                    // Only image capture/cropping happens on-device. No OCR, candle
                    // classifier, indicator calculation, figure detection or local signal.
                    latestCandleData = "Локальный анализ отключён. Все свечи, индикаторы, уровни и фигуры анализируются удалёнными AI-агентами."
                    latestScreenText = ""
                    latestImageBase64=makeChartImage(image)
                    latestFullScreenBase64=makeFullScreenImage(image)
                    val prefs=getSharedPreferences("binary_overlay",MODE_PRIVATE)
                    val pair=prefs.getString("selected_pair","EUR/USD") ?: "EUR/USD"
                    val tf=prefs.getString("selected_timeframe","1m") ?: "1m"
                    publishStatus("Изображение графика передано AI • $pair • $tf • локальные модели отключены")
                    if(frameCount==1L && autoSearchEnabled) runForecast()
                }
            }catch(e:Exception){publishStatus("Ошибка распознавания кадра: "+e.javaClass.simpleName)}
            finally{image.close()}
        },workerHandler)
        virtualDisplay=projection!!.createVirtualDisplay("BinaryAiOverlayCapture",width,height,metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,imageReader!!.surface,null,workerHandler)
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
        if(key.isNullOrBlank()){forecastInProgress.set(false); autoSearchEnabled=false; publishStatus("Не найден OpenRouter API-ключ. Добавь его в настройках.");return}
        val image=latestImageBase64
        val full=latestFullScreenBase64
        if(image.isNullOrBlank() || full.isNullOrBlank()){forecastInProgress.set(false); scheduleNextAutoScan(); publishStatus("Пока нет снимка графика. Подожди несколько секунд после запуска захвата.");return}
        val prefs=getSharedPreferences("binary_overlay",MODE_PRIVATE)
        val selectedPair=prefs.getString("selected_pair","EUR/USD")?:"EUR/USD"
        val model=prefs.getString("openrouter_model","anthropic/claude-sonnet-4.5")?.trim().orEmpty()
        val pair=selectedPair
        val timeframe=prefs.getString("selected_timeframe","1m")?:"1m"
        val candleData="Локальный анализ отключён. Используй только переданные изображения и контекст выбранной пары/таймфрейма."
        val fingerprint="$pair|$timeframe|" + image.hashCode()
        if(autoSearchEnabled && !force && fingerprint==lastAutoFingerprint) {
            publishStatus("АВТОПОИСК • изображение не изменилось, запрос пропущен • повтор через 3 секунды")
            forecastInProgress.set(false); scheduleNextAutoScan(); return
        }
        lastAutoFingerprint=fingerprint
        aiExecutor.execute{
            try{
                publishStatus("4 AI-АГЕНТА OPENROUTER АНАЛИЗИРУЮТ $pair • $timeframe…")
                val otcMode = pair.contains("OTC", ignoreCase = true)
                val newsFeedVerified = false
                val calendarBlocked = false
                val newsEvents = listOf("Экономический календарь не подключён. Не выдумывай события и не утверждай, что новостной фон чистый.")
                publishStatus("OpenRouter: четыре агента анализируют изображение напрямую; локальные фильтры отключены.")
                val volatilityAtrPercent = if (prefs.contains("volatility_atr_percent")) {
                    prefs.getFloat("volatility_atr_percent", Float.NaN).takeIf { it.isFinite() }?.toDouble()
                } else null
                val result = FourAgentDeepSeekEngine.analyze(
                    apiKey = key,
                    model = model,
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
                // Agent 4 is the sole source of the final decision.
                val action=if(requestedAction=="BUY" || requestedAction=="SELL") requestedAction else "WAIT"
                val calibrationText="Вердикт сформирован четырьмя AI-агентами OpenRouter"
                val label=when(action){"BUY"->"ПОКУПКА / ВВЕРХ";"SELL"->"ПРОДАЖА / ВНИЗ";else->"НЕТ СДЕЛКИ"}
                val warnings=buildList {
                    if(agent2Status=="BLOCK" || newsStatus=="BLOCKED") add("ОБНАРУЖЕН ЯВНЫЙ БЛОКИРУЮЩИЙ ФАКТОР")
                    if(agent3Risk) add("АГЕНТ 3: скептик обнаружил существенный риск")
                    if(newsStatus=="UNKNOWN") add("Новостной фон не подтверждён ИИ")
                    if(confirmedBlocks.isEmpty()) add("AI-агенты не указали подтверждённые технические основания")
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
