package app.binary.overlay

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

internal object DeepSeekClient {
    fun forecast(apiKey: String, pair: String, timeframe: String, candleData: String, fullScreenBase64: String, chartBase64: String): JSONObject {
        val baseCurrency = pair.substringBefore("/")\n        val quoteCurrency = pair.substringAfter("/", "неизвестно")\n        val pairDirectionRule = "Для $pair рост котировки означает укрепление $baseCurrency относительно $quoteCurrency, падение — ослабление $baseCurrency относительно $quoteCurrency. Направление BUY/SELL относится к движению котировки именно пары $pair, а не к покупке отдельной валюты."\n        val system = """
Ты — аналитический модуль BINARY AI OVERLAY. Анализируй только предоставленный снимок графика и рассчитанные приложением наблюдения.
Выбранный пользователем инструмент: $pair; таймфрейм: $timeframe. Для этой пары оценивай свечные уровни относительно только её собственного графика; не переноси уровни и волатильность с других валютных пар. На полном снимке экрана попробуй прочитать отображаемые брокером пару и таймфрейм. Если они явно отличаются от выбранных, не анализируй сделку: верни WAIT и укажи фактически видимые значения в pair_seen/timeframe_seen. Если подписи не видны, используй выбранные пользователем значения.
Правило конкретной пары: $pairDirectionRule\nЗадача: определить, есть ли сейчас качественная точка входа для бинарного опциона. BUY означает ожидание движения ВВЕРХ (CALL), SELL — движения ВНИЗ (PUT), WAIT — сделки нет.
Сначала визуально проверь, что на изображении действительно свечной график, различимы тела и тени, а цвет свечей не перепутан. Сопоставь визуальный анализ с данными распознавания. Если они расходятся, график обрезан, свечи перекрыты индикаторами или данных недостаточно — выбери WAIT.
Оцени контекст: направление и структуру тренда, импульс, размер тел и теней, последовательность максимумов/минимумов, поддержку/сопротивление, пробой или ложный пробой, откат, поглощение, пин-бары и другие читаемые модели. Не выдумывай уровни, цены, новости, объём, индикаторы или значения, которых нет на изображении/в данных.
Не используй просто большинство красных/зелёных свечей как сигнал. Ищи точку входа после подтверждения, а не догоняй уже прошедшее движение. Не обещай прибыль. Не выдавай вероятность как статистически доказанную: confidence — лишь субъективная оценка качества сетапа.
Если нет нескольких независимых подтверждений или соотношение условий неоднозначно — WAIT. Не заставляй себя выбрать BUY или SELL.
Ответ верни строго в JSON, без Markdown и дополнительного текста, со следующими ключами:
{"action":"BUY|SELL|WAIT","confidence":0,"entry_zone":"...","expiry":"...","setup":"...","reasons":["..."],"invalidations":["..."],"pair_seen":"...","timeframe_seen":"...","data_quality":"GOOD|LIMITED|POOR"}
Пиши значения по-русски, кроме перечисленных кодов. Для BUY/SELL укажи короткую причину, точку/условие входа и ориентир срока экспирации, соотнося его с $timeframe. Если точный вход или срок нельзя определить — укажи это и выбери WAIT. Не выдавай рекомендацию как гарантию результата.
""".trimIndent()
        val userText = """
Валютная пара: $pair
Таймфрейм: $timeframe
Данные распознавания свечей приложением (координаты относительные, не рыночные цены):
$candleData

Первое изображение — весь экран: попробуй определить пару и таймфрейм по подписям брокера, не угадывай. Второе изображение — выделенная область свечного графика. Проверь график самостоятельно, сопоставь с распознанными свечами, затем найди или отвергни точку входа. Если видимая пара/таймфрейм не совпадают с выбором пользователя, верни WAIT. Верни только требуемый JSON.
""".trimIndent()
        val content = JSONArray()
            .put(JSONObject().put("type", "text").put("text", userText))
            .put(JSONObject().put("type", "image_url").put("image_url",
                JSONObject().put("url", "data:image/jpeg;base64,$fullScreenBase64").put("detail", "original")))
            .put(JSONObject().put("type", "image_url").put("image_url",
                JSONObject().put("url", "data:image/jpeg;base64,$chartBase64").put("detail", "original")))
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", system))
            .put(JSONObject().put("role", "user").put("content", content))
        val body = JSONObject()
            .put("model", "deepseek-flash")
            .put("messages", messages)
            .put("thinking", JSONObject().put("type", "disabled"))
            .put("response_format", JSONObject().put("type", "json_object"))
            .put("temperature", 0.1)
            .put("max_tokens", 1600)

        val connection = (URL("https://api.deepseek.com/chat/completions").openConnection() as HttpURLConnection)
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 20000
            connection.readTimeout = 90000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Authorization", "Bearer $apiKey")
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val responseText = stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            if (code !in 200..299) {
                val message = try { JSONObject(responseText).optJSONObject("error")?.optString("message") } catch (_: Exception) { null }
                throw IllegalStateException("DeepSeek HTTP $code: ${message ?: responseText.take(180)}")
            }
            val response = JSONObject(responseText)
            val text = response.optJSONArray("choices")?.optJSONObject(0)
                ?.optJSONObject("message")?.optString("content").orEmpty().trim()
            if (text.isBlank()) throw IllegalStateException("DeepSeek вернул пустой ответ")
            return JSONObject(text)
        } finally {
            connection.disconnect()
        }
    }
}
