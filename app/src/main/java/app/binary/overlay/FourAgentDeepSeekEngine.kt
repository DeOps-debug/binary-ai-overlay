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
Ты Агент 1 — технический аналитик и геометр. Изучи переданные свечи и изображения графика: HH/HL, LH/LL, импульс последних 5–10 свечей, тела/тени, поддержку/сопротивление, паттерны и точный триггер. Индикаторы используй только если реально переданы численно. Координаты highY/lowY/openY/closeY — пиксели, НЕ OHLC-цены; не конвертируй их в цены. Если точные котировки не видны, явно укажи ограничение. Не догоняй движение. UP означает рост котировки пары, DOWN — падение.
Верни только JSON: {"direction":"UP|DOWN|NONE","pattern":"...","trend":"...","levels":"...","candle_signal":"...","trigger":"...","data_quality":"GOOD|LIMITED|POOR","confidence":0,"evidence":["..."],"limitations":["..."]}
""".trimIndent()

    private val a2Prompt = """
Ты Агент 2 — фильтр новостей и аномалий. Проверь пару, время, переданные экономические события и численную волатильность. Важное событие высокой важности в ±15 минут — BLOCK. Рваный рынок/аномальная волатильность — BLOCK. Неподтверждённый календарь — BLOCK и news_check=UNKNOWN. Не выдумывай веб-проверку, новости или ATR. Если численной волатильности нет — UNKNOWN и BLOCK.
Верни только JSON: {"status":"CLEAR|BLOCK","news_check":"VERIFIED|UNKNOWN","volatility":"NORMAL|HIGH|UNKNOWN","reason":"...","blocking_events":["..."]}
""".trimIndent()

    private val a3Prompt = """
Ты Агент 3 — скептик-контрразведчик. Найди основания НЕ входить: ложный пробой, дивергенция (только при реальных индикаторах), близкий сильный уровень, затухание импульса, конфликт структуры/триггера, плохое качество данных. Не выдумывай. Недостаток данных для проверки ключевого риска считай риском. Если Агент 2 заблокировал рынок, material_risk=true.
Верни только JSON: {"material_risk":true,"risk_level":"LOW|MEDIUM|HIGH","risks":["..."],"counter_direction":"UP|DOWN|NONE","conclusion":"..."}
""".trimIndent()

    private val a4Prompt = """
Ты Агент 4 — главный судья. Изучи исходные данные и выводы трёх агентов. Финал UP, DOWN или SKIP.
ОБЯЗАТЕЛЬНО SKIP, если Агент 2 status=BLOCK или Агент 3 material_risk=true. Также SKIP при data_quality не GOOD, неясной паре/таймфрейме, отсутствии триггера, конфликте направлений или менее двух независимых подтверждений. Не завышай уверенность. Это оценка качества сетапа, не вероятность выигрыша.
Верни только JSON:
{"signal":"UP|DOWN|SKIP","confidence":0,"entry_point":"условие или цена, не выдумывай","reason":"короткая строка","agents_log":"суть спора четырёх агентов","action":"BUY|SELL|WAIT","pair_seen":"XXX/YYY|UNKNOWN","timeframe_seen":"...","news_status":"CLEAR|BLOCKED|UNKNOWN","fundamental":"...","market_phase":"...","trend_momentum":"...","structure_levels":"...","candle_price_action":"...","confirmed_blocks":["trend_momentum","structure_levels","candle_price_action"],"trigger":"...","entry_zone":"...","expiry":"...","setup":"...","rule_from_knowledge":"База знаний не подключена","data_quality":"GOOD|LIMITED|POOR","reasons":["..."],"invalidations":["..."],"candidates":[]}
Для SKIP action=WAIT, UP action=BUY, DOWN action=SELL. Только JSON.
""".trimIndent()

    fun analyze(
        apiKey: String, pair: String, timeframe: String, candleData: String,
        screenText: String, headerBase64: String, chartBase64: String,
        newsFeedVerified: Boolean, newsEvents: List<String>, volatilityAtrPercent: Double?
    ): Result {
        val market = JSONObject()
            .put("pair", pair).put("timeframe", timeframe)
            .put("timestamp", Instant.now().toString()).put("screen_ocr", screenText)
            .put("candle_geometry_pixels_not_ohlc", candleData)
            .put("news_feed_verified", newsFeedVerified)
            .put("news_events", JSONArray(newsEvents))
            .put("volatility_atr_percent", volatilityAtrPercent ?: JSONObject.NULL)
        val a1Future = CompletableFuture.supplyAsync {
            request(apiKey, a1Prompt, "Рынок: $market\nПроведи технический анализ.", headerBase64, chartBase64, 500)
        }
        val a2Future = CompletableFuture.supplyAsync {
            request(apiKey, a2Prompt, "Проверь новостной фильтр и аномалии: $market", null, null, 260)
        }
        val a1 = a1Future.get(24, TimeUnit.SECONDS)
        val a2 = a2Future.get(24, TimeUnit.SECONDS)
        val stage3 = JSONObject().put("market", market).put("agent1", a1).put("agent2", a2)
        val a3 = request(apiKey, a3Prompt, stage3.toString(), null, null, 320)
        val stage4 = JSONObject().put("market", market).put("agent1", a1).put("agent2", a2).put("agent3", a3)
        val a4 = request(apiKey, a4Prompt, stage4.toString(), null, null, 650)
        val out = JSONObject(a4.toString())

        val agent2Blocked = a2.optString("status", "BLOCK") != "CLEAR"
        val skepticRisk = a3.optBoolean("material_risk", true)
        val signal = out.optString("signal", "SKIP").uppercase()
        val directionMatches = (signal == "UP" && a1.optString("direction") == "UP") ||
            (signal == "DOWN" && a1.optString("direction") == "DOWN")
        val qualityGood = a1.optString("data_quality") == "GOOD"
        val pairKnown = pair.matches(Regex("[A-Z]{3}/[A-Z]{3}"))
        val trigger = out.optString("trigger")
        val mustSkip = agent2Blocked || skepticRisk || !directionMatches || !qualityGood ||
            !pairKnown || trigger.isBlank() || trigger.equals("нет", true)
        if (mustSkip) {
            val why = when {
                agent2Blocked -> "Агент 2: новостной/волатильностный фильтр заблокировал рынок"
                skepticRisk -> "Агент 3: найден существенный риск"
                !qualityGood -> "Агент 1: качество данных не GOOD"
                !pairKnown -> "Валютная пара не подтверждена"
                trigger.isBlank() || trigger.equals("нет", true) -> "Нет конкретного условия входа"
                else -> "Агенты не подтвердили единое направление"
            }
            out.put("signal", "SKIP").put("action", "WAIT")
                .put("entry_point", "Нет входа").put("entry_zone", "Нет входа")
                .put("reason", why).put("news_status", if (agent2Blocked) "BLOCKED" else "UNKNOWN")
            val reasons = out.optJSONArray("reasons") ?: JSONArray()
            reasons.put(why)
            out.put("reasons", reasons)
        }
        val a1Log = "А1: " + a1.optString("direction", "NONE") + " — " + a1.optString("trend", "нет вывода")
        val a2Log = "А2: " + a2.optString("status", "BLOCK") + " — " + a2.optString("reason", "нет данных")
        val a3Log = "А3: risk=" + skepticRisk + " — " + a3.optString("conclusion", "нет вывода")
        val a4Log = "А4: " + out.optString("signal", "SKIP") + " — " + out.optString("reason", "нет вывода")
        out.put("agent2_status", a2.optString("status", "BLOCK"))
            .put("agent2_news_check", a2.optString("news_check", "UNKNOWN"))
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
