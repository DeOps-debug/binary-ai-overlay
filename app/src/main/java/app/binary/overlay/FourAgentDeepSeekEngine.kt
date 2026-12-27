package app.binary.overlay

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** Four DeepSeek agents: technical + news in parallel, skeptic, then judge. */
internal object FourAgentDeepSeekEngine {
    private const val ENDPOINT = "https://api.deepseek.com/chat/completions"
    private const val MODEL = "deepseek-flash"

    data class Result(val json: JSONObject, val agent1: JSONObject, val agent2: JSONObject, val agent3: JSONObject)

    private val a1Prompt = """
Ты Агент 1 — технический аналитик и геометр. Изучи переданные свечи и изображения графика: HH/HL, LH/LL, импульс последних 5–10 свечей, тела/тени, поддержку/сопротивление, паттерны и точный триггер. Индикаторы используй только если реально переданы численно. Координаты highY/lowY/openY/closeY — пиксели, НЕ OHLC-цены; не конвертируй их в цены. Если точные котировки не видны, анализируй относительную геометрию графика и явно укажи ограничение; не выдумывай абсолютную цену. Выдай UP или DOWN, когда есть хотя бы два согласованных признака (структура, импульс, свечное подтверждение, уровень); NONE только при реальном отсутствии перевеса. Не догоняй уже завершившийся импульс. UP означает рост котировки пары, DOWN — падение.
Верни только JSON: {"direction":"UP|DOWN|NONE","pattern":"...","trend":"...","levels":"...","candle_signal":"...","trigger":"...","data_quality":"GOOD|LIMITED|POOR","confidence":0,"evidence":["..."],"limitations":["..."]}
""".trimIndent()

    private val a2Prompt = """
Ты Агент 2 — независимый специалист по ГРАФИЧЕСКИМ ФИГУРАМ. Самостоятельно изучи приложенное изображение графика и геометрию свечей. Не пересказывай вывод Агента 1 и не выдумывай фигуру, если она не сформирована.
Обязательно ищи: голова и плечи / перевёрнутая голова и плечи; двойная и тройная вершина / дно; восходящий, нисходящий и симметричный треугольники; флаг и вымпел; восходящий и нисходящий клин; прямоугольник / диапазон; бриллиант (ромб); каналы. Классифицируй: REVERSAL, CONTINUATION или BILATERAL.
Для каждой найденной фигуры укажи стадию FORMING/CONFIRMED/FAILED, границы, направление пробоя и точный триггер. Вход не предлагай по незавершённой фигуре: дождись закрытия свечи за границей или подтверждённого ретеста. Учитывай предшествующий тренд и близость уровней. Если форма неоднозначна — NONE.
Также проверь качество картинки и рваное/аномальное движение. Для OTC не используй календарь реального Forex и не требуй ATR. Для Forex учитывай только переданные данные календаря; не заявляй о самостоятельной веб-проверке. status=BLOCK только при плохом качестве изображения или явно аномальном рынке, а не просто из-за отсутствия фигуры.
Верни только JSON: {"status":"CLEAR|BLOCK","pattern":"...","category":"REVERSAL|CONTINUATION|BILATERAL|NONE","stage":"FORMING|CONFIRMED|FAILED|NONE","direction":"UP|DOWN|NONE","boundary":"...","trigger":"...","entry_zone":"...","confidence":0,"reason":"...","blocking_events":[],"volatility":"NORMAL|HIGH|UNKNOWN"}
""".trimIndent()

    private val a3Prompt = """
Ты Агент 3 — скептик-контрразведчик. Найди основания НЕ входить: ложный пробой, дивергенция (только при реальных индикаторах), близкий сильный уровень, затухание импульса, конфликт структуры/триггера, плохое качество данных. Не выдумывай. Не объявляй риск только из-за недостатка данных или отсутствия фигуры. material_risk=true ТОЛЬКО при конкретном HIGH-риске; при LOW/MEDIUM ставь false и перечисли предостережения.
Верни только JSON: {"material_risk":true,"risk_level":"LOW|MEDIUM|HIGH","risks":["..."],"counter_direction":"UP|DOWN|NONE","conclusion":"..."}
""".trimIndent()

    private val a4Prompt = """
Ты Агент 4 — главный судья. Изучи исходные данные и независимые выводы: Агент 1 — техническая структура/свечи/уровни; Агент 2 — графические фигуры и их стадия; Агент 3 — контрразведка рисков. Финал UP, DOWN или SKIP.
Сопоставляй технический анализ и фигуру: если оба указывают в одну сторону и есть подтверждённый триггер (закрытие за границей фигуры либо ретест), сформируй точку входа. Учитывай фигуры разворота (голова и плечи, двойная/тройная вершина/дно, бриллиант), продолжения (флаг, вымпел, восходящий/нисходящий треугольник, клин) и двусторонние (симметричный треугольник, прямоугольник): для двусторонних направление только после пробоя. Не считай FORMING сигналом.
SKIP при явном BLOCK от Агента 2, HIGH material_risk от Агента 3, POOR изображении, конфликте направлений или отсутствии триггера. LIMITED не запрещает сигнал: снизь уверенность. Отсутствие распознанной фигуры само по себе не запрещает технический сетап по тренду, уровням и свечному подтверждению. Не завышай уверенность. Это оценка качества сетапа, не вероятность выигрыша.
Верни только JSON:
{"signal":"UP|DOWN|SKIP","confidence":0,"entry_point":"условие или цена, не выдумывай","reason":"короткая строка","agents_log":"суть спора четырёх агентов","action":"BUY|SELL|WAIT","pair_seen":"XXX/YYY|UNKNOWN","timeframe_seen":"...","news_status":"CLEAR|BLOCKED|UNKNOWN","fundamental":"...","market_phase":"...","trend_momentum":"...","structure_levels":"...","candle_price_action":"...","confirmed_blocks":["trend_momentum","structure_levels","candle_price_action"],"trigger":"...","entry_zone":"...","expiry":"...","setup":"...","rule_from_knowledge":"База знаний не подключена","data_quality":"GOOD|LIMITED|POOR","reasons":["..."],"invalidations":["..."],"candidates":[]}
Для SKIP action=WAIT, UP action=BUY, DOWN action=SELL. Только JSON.
""".trimIndent()

    fun analyze(
        apiKey: String, pair: String, timeframe: String, candleData: String,
        screenText: String, headerBase64: String, chartBase64: String,
        newsFeedVerified: Boolean, newsEvents: List<String>, calendarBlocked: Boolean, volatilityAtrPercent: Double?, otcMode: Boolean = pair.contains("OTC", ignoreCase = true)
    ): Result {
        val market = JSONObject()
            .put("pair", pair).put("otc_mode", otcMode).put("timeframe", timeframe)
            .put("timestamp", Instant.now().toString()).put("screen_ocr", screenText)
            .put("candle_geometry_pixels_not_ohlc", candleData)
            .put("news_feed_verified", newsFeedVerified)
            .put("calendar_blocked_by_local_rule", calendarBlocked)
            .put("news_events", JSONArray(newsEvents))
            .put("volatility_atr_percent", volatilityAtrPercent ?: JSONObject.NULL)
            .put("max_volatility_atr_percent", 0.8)
        val a1Future = CompletableFuture.supplyAsync {
            request(apiKey, a1Prompt, "Рынок: $market\nПроведи технический анализ.", headerBase64, chartBase64, 500)
        }
        val a2Future = CompletableFuture.supplyAsync {
            request(apiKey, a2Prompt, "Независимо найди графические фигуры и точки входа: $market", headerBase64, chartBase64, 520)
        }
        val a1 = a1Future.get(24, TimeUnit.SECONDS)
        val a2 = a2Future.get(24, TimeUnit.SECONDS)
        val stage3 = JSONObject().put("market", market).put("agent1", a1).put("agent2", a2)
        val a3 = request(apiKey, a3Prompt, stage3.toString(), null, null, 320)
        val stage4 = JSONObject().put("market", market).put("agent1", a1).put("agent2", a2).put("agent3", a3)
        val a4 = request(apiKey, a4Prompt, stage4.toString(), null, null, 650)
        val out = JSONObject(a4.toString())

        // Recover omitted judge fields from the two independent analyses instead of
        // silently turning an otherwise supported setup into WAIT.
        val judgeSignal = out.optString("signal", "SKIP").uppercase()
        out.put("action", when (judgeSignal) { "UP" -> "BUY"; "DOWN" -> "SELL"; else -> "WAIT" })
        val trigger = out.optString("trigger", "").trim().ifBlank {
            a1.optString("trigger", "").trim().ifBlank { a2.optString("trigger", "").trim() }
        }
        out.put("trigger", trigger)
        if (out.optString("entry_zone", "").isBlank() || out.optString("entry_zone", "").equals("не определено", true)) {
            val figureEntry = a2.optString("entry_zone", "").trim()
            val technicalLevel = a1.optString("levels", "").trim()
            out.put("entry_zone", figureEntry.ifBlank { technicalLevel.ifBlank { "После подтверждения триггера; точная цена на скриншоте не определена" } })
        }
        if (out.optString("pair_seen", "UNKNOWN").equals("UNKNOWN", true)) out.put("pair_seen", pair)
        if (out.optString("timeframe_seen", "").isBlank()) out.put("timeframe_seen", timeframe)

        val evidenceBlocks = out.optJSONArray("confirmed_blocks") ?: JSONArray()
        if (evidenceBlocks.length() == 0) {
            val a1Direction = a1.optString("direction", "NONE").uppercase()
            val a1Evidence = a1.optJSONArray("evidence")
            if ((a1Direction == "UP" || a1Direction == "DOWN") && a1Evidence != null && a1Evidence.length() > 0) {
                evidenceBlocks.put("trend_momentum")
            }
            val candleSignal = a1.optString("candle_signal", "").trim()
            if (candleSignal.isNotBlank() && !candleSignal.equals("нет", true) && !candleSignal.equals("NONE", true)) {
                evidenceBlocks.put("candle_price_action")
            }
            val levels = a1.optString("levels", "").trim()
            if (levels.isNotBlank() && !levels.equals("нет", true) && !levels.equals("не определено", true)) {
                evidenceBlocks.put("structure_levels")
            }
            if (a2.optString("stage", "NONE").equals("CONFIRMED", true) &&
                !a2.optString("category", "NONE").equals("NONE", true)) {
                evidenceBlocks.put("structure_levels")
            }
            out.put("confirmed_blocks", evidenceBlocks)
        }

        val figureStatus = a2.optString("status", "CLEAR").uppercase().let { if (it == "BLOCK") "BLOCK" else "CLEAR" }
        val effectiveAgent2Status = if (calendarBlocked) "BLOCK" else if (!otcMode && !newsFeedVerified) "BLOCK" else figureStatus
        val skepticRisk = a3.optBoolean("material_risk", false) && a3.optString("risk_level", "MEDIUM").uppercase() == "HIGH"
        val signal = out.optString("signal", "SKIP").uppercase()
        val blockReason = FourAgentVerdictPolicy.blockReason(
            agent2Status = effectiveAgent2Status,
            skepticRisk = skepticRisk,
            judgeSignal = signal,
            technicalDirection = a1.optString("direction", "NONE").uppercase(),
            dataQuality = a1.optString("data_quality", "POOR").uppercase(),
            pair = pair,
            trigger = out.optString("trigger", "")
        )
        if (blockReason != null) {
            out.put("signal", "SKIP").put("action", "WAIT")
                .put("entry_point", "Нет входа").put("entry_zone", "Нет входа")
                .put("reason", blockReason)
                .put("news_status", if (effectiveAgent2Status != "CLEAR") "BLOCKED" else "UNKNOWN")
            val reasons = out.optJSONArray("reasons") ?: JSONArray()
            reasons.put(blockReason)
            out.put("reasons", reasons)
        }
        val a1Log = "А1: " + a1.optString("direction", "NONE") + " — " + a1.optString("trend", "нет вывода")
        val a2Log = "А2: " + effectiveAgent2Status + " — " + a2.optString("reason", "нет данных")
        val a3Log = "А3: risk=" + skepticRisk + " — " + a3.optString("conclusion", "нет вывода")
        val a4Log = "А4: " + out.optString("signal", "SKIP") + " — " + out.optString("reason", "нет вывода")
        out.put("agent2_status", effectiveAgent2Status)
            .put("agent2_news_check", if (otcMode) "NOT_APPLICABLE" else if (!newsFeedVerified) "UNKNOWN" else a2.optString("news_check", "UNKNOWN"))
            .put("news_status", when { otcMode -> "CLEAR"; calendarBlocked -> "BLOCKED"; newsFeedVerified -> "CLEAR"; else -> "UNKNOWN" })
            .put("agent2_reason", a2.optString("reason", "Нет данных"))
            .put("agent3_material_risk", skepticRisk)
            .put("agent3_risks", a3.optJSONArray("risks") ?: JSONArray())
            .put("agents_log", listOf(a1Log, a2Log, a3Log, a4Log).joinToString(" | "))
            .put("agent1", a1).put("agent2", a2).put("agent3", a3)
        return Result(out, a1, a2, a3)
    }

    private fun request(
        apiKey: String, system: String, userText: String,
        headerBase64: String?, chartBase64: String?, maxTokens: Int
    ): JSONObject {
        val userContent: Any = if (!headerBase64.isNullOrBlank() && !chartBase64.isNullOrBlank()) {
            JSONArray()
                .put(JSONObject().put("type", "text").put("text", userText))
                .put(JSONObject().put("type", "image_url").put("image_url",
                    JSONObject().put("url", "data:image/jpeg;base64,$headerBase64").put("detail", "high")))
                .put(JSONObject().put("type", "image_url").put("image_url",
                    JSONObject().put("url", "data:image/jpeg;base64,$chartBase64").put("detail", "high")))
        } else userText
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", system))
            .put(JSONObject().put("role", "user").put("content", userContent))
        val body = JSONObject().put("model", MODEL).put("messages", messages)
            .put("thinking", JSONObject().put("type", "disabled"))
            .put("response_format", JSONObject().put("type", "json_object"))
            .put("temperature", 0.1).put("max_tokens", maxTokens)
        val connection = URL(ENDPOINT).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 9000
            connection.readTimeout = 22000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val responseText = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val detail = try { JSONObject(responseText).optJSONObject("error")?.optString("message") }
                    catch (_: Exception) { null }
                throw IllegalStateException("DeepSeek HTTP $code: ${detail ?: responseText.take(220)}")
            }
            val answer = JSONObject(responseText).optJSONArray("choices")?.optJSONObject(0)
                ?.optJSONObject("message")?.optString("content").orEmpty().trim()
            if (answer.isBlank()) throw IllegalStateException("DeepSeek вернул пустой ответ")
            return JSONObject(answer)
        } finally {
            connection.disconnect()
        }
    }
}
