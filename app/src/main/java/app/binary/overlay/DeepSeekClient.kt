package app.binary.overlay

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

internal object DeepSeekClient {
    /**
     * Проверяет ключ и доступность Chat Completions обычным текстовым запросом.
     * Снимки экрана не отправляются.
     */
    fun testConnection(apiKey: String): String {
        val body = JSONObject()
            .put("model", "deepseek-flash")
            .put("messages", JSONArray().put(
                JSONObject().put("role", "user").put("content", "Ответь одним словом: OK")
            ))
            .put("thinking", JSONObject().put("type", "disabled"))
            .put("max_tokens", 16)

        val connection = (URL("https://api.deepseek.com/chat/completions").openConnection() as HttpURLConnection)
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 15000
            connection.readTimeout = 30000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val responseText = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val error = try { JSONObject(responseText).optJSONObject("error") } catch (_: Exception) { null }
                val detail = error?.optString("message").orEmpty().ifBlank { responseText.take(300) }
                val providerCode = error?.optString("code").orEmpty()
                val hint = when (code) {
                    400, 422 -> "Проверь формат запроса и параметры модели."
                    401 -> "Ключ неверный, повреждён или отозван. Создай новый ключ в кабинете DeepSeek."
                    402 -> "Недостаточно средств на балансе API DeepSeek. Проверь Billing/Top up."
                    403 -> "Запрос отклонён сервисом. Проверь доступ аккаунта."
                    429 -> "Превышен лимит запросов. Подожди и повтори."
                    500, 503, 504 -> "Ошибка или перегрузка сервера DeepSeek. Повтори позже."
                    else -> "Проверь интернет и настройки API."
                }
                throw IllegalStateException("HTTP $code${if (providerCode.isNotBlank()) " ($providerCode)" else ""}: $detail. $hint")
            }
            val response = JSONObject(responseText)
            val answer = response.optJSONArray("choices")?.optJSONObject(0)
                ?.optJSONObject("message")?.optString("content").orEmpty().trim()
            if (answer.isBlank()) throw IllegalStateException("DeepSeek ответил HTTP 200, но текст ответа пустой. Ответ: ${responseText.take(250)}")
            val model = response.optString("model", "deepseek-flash")
            return "ПОДКЛЮЧЕНИЕ УСПЕШНО • HTTP 200 • модель: $model • ответ: ${answer.take(40)}"
        } catch (e: java.net.SocketTimeoutException) {
            throw IllegalStateException("Тайм-аут: DeepSeek не ответил за 30 секунд. Проверь интернет или повтори позже.")
        } catch (e: java.net.UnknownHostException) {
            throw IllegalStateException("Не удалось найти api.deepseek.com. Проверь интернет, DNS или VPN.")
        } catch (e: java.net.ConnectException) {
            throw IllegalStateException("Не удалось подключиться к DeepSeek. Проверь интернет или доступ к api.deepseek.com.")
        } finally {
            connection.disconnect()
        }
    }

    fun forecast(apiKey: String, pair: String, timeframe: String, candleData: String, screenText: String, fullScreenBase64: String, chartBase64: String): JSONObject {
        val baseCurrency = pair.substringBefore("/")
        val quoteCurrency = pair.substringAfter("/", "неизвестно")
        val pairDirectionRule = "Для $pair рост котировки означает укрепление $baseCurrency относительно $quoteCurrency, падение — ослабление $baseCurrency относительно $quoteCurrency. Направление BUY/SELL относится к движению котировки именно пары $pair, а не к покупке отдельной валюты."
        val system = """
Ты — аналитический модуль BINARY AI OVERLAY. Анализируй только предоставленный снимок графика и рассчитанные приложением наблюдения.
Предварительно выбранный инструмент: $pair; таймфрейм: $timeframe. Текст, распознанный OCR непосредственно с экрана: $screenText. Если OCR содержит однозначную валютную пару, используй её как основной источник; независимо сверь её с названием инструмента на снимке. Если OCR и изображение расходятся, верни фактически видимую пару и укажи конфликт в reasons. Для фактически видимой пары оценивай свечные уровни относительно только её собственного графика; не переноси уровни и волатильность с других валютных пар. На первом изображении показана верхняя панель брокера, а не весь экран: прочитай отображаемые пару и таймфрейм именно там. Обязательно самостоятельно сверь название валютной пары на верхней панели с OCR. Не подставляй выбранную пару вместо распознанной. Если пара не читается однозначно, верни pair_seen="UNKNOWN" и action="WAIT". Если видимая пара отличается от предварительно выбранной, используй фактически видимую пару для всего анализа и верни её в pair_seen; не блокируй сигнал только из-за отличия от предварительного выбора. Если фактическая пара не читается однозначно — WAIT. Таймфрейм также прочитай с экрана; если не читается, укажи UNKNOWN.
Правило конкретной пары: $pairDirectionRule\nЗадача: найти и сравнить все видимые качественные сценарии входа для бинарного опциона, а не только один. Верни до трёх лучших, отсортированных по качеству. BUY означает ожидание движения ВВЕРХ (CALL), SELL — движения ВНИЗ (PUT), WAIT — сделки нет.
Сначала визуально проверь, что на изображении действительно свечной график, различимы тела и тени, а цвет свечей не перепутан. Сопоставь визуальный анализ с данными распознавания. Если они расходятся, график обрезан, свечи перекрыты индикаторами или данных недостаточно — выбери WAIT.
Оцени контекст: направление и структуру тренда, импульс, размер тел и теней, последовательность максимумов/минимумов, поддержку/сопротивление, пробой или ложный пробой, откат, поглощение, пин-бары и другие читаемые модели. Отдельно проверь графические фигуры: двойная/тройная вершина и дно, голова и плечи/перевёрнутая, восходящий/нисходящий/симметричный треугольник, бычий/медвежий флаг, клин, канал и прямоугольный диапазон. Не называй фигуру подтверждённой, если её границы и пробой не видны. Локальный анализ приложения — предварительный фильтр, а не приказ: перепроверь каждый пункт по снимку. Не выдумывай уровни, цены, новости, объём, индикаторы или значения, которых нет на изображении/в данных.
Не используй просто большинство красных/зелёных свечей как сигнал. Ищи точку входа после подтверждения, а не догоняй уже прошедшее движение. Не обещай прибыль. Не выдавай вероятность как статистически доказанную: confidence — лишь субъективная оценка качества сетапа.
Если нет нескольких независимых подтверждений или соотношение условий неоднозначно — WAIT. Не заставляй себя выбрать BUY или SELL.
Найди до трёх РАЗНЫХ потенциальных сценариев входа, если они действительно видны: например, отбой от поддержки/сопротивления, пробой с ретестом, разворотная фигура, продолжение тренда после отката. Не выдумывай сценарии ради количества. Для каждого укажи направление, конкретное условие активации, зону входа, срок, видимую фигуру и риск/условие отмены. Если ни одного качественного сценария нет — пустой массив.
Ответ верни строго в JSON, без Markdown и дополнительного текста, со следующими ключами:
{"action":"BUY|SELL|WAIT","confidence":0,"entry_zone":"...","expiry":"...","setup":"...","candidates":[{"direction":"BUY|SELL","confidence":0,"trigger":"...","entry_zone":"...","expiry":"...","pattern":"...","risk":"..."}],"reasons":["..."],"invalidations":["..."],"pair_seen":"...","timeframe_seen":"...","data_quality":"GOOD|LIMITED|POOR"}
Пиши значения по-русски, кроме перечисленных кодов. Для BUY/SELL укажи короткую причину, точку/условие входа и ориентир срока экспирации, соотнося его с $timeframe. Если точный вход или срок нельзя определить — укажи это и выбери WAIT. Не выдавай рекомендацию как гарантию результата. В массив candidates включай только сценарии с чётким триггером активации; если сейчас рано входить, укажи ожидание триггера, а общий action оставь WAIT.
""".trimIndent()
        val userText = """
Валютная пара: $pair
Таймфрейм: $timeframe
Данные распознавания свечей приложением (координаты относительные, не рыночные цены):
$candleData

OCR-текст экрана: $screenText. Первое изображение — уменьшенная верхняя панель брокера для сверки валютной пары и таймфрейма; ОБЯЗАТЕЛЬНО прочитай активную валютную пару и сверь с OCR. Верни фактически видимую пару в формате XXX/YYY. Не используй предварительно выбранную пару как замену. Прочитай таймфрейм. Второе изображение — выделенная область свечного графика. Проверь график самостоятельно, сопоставь с распознанными свечами, затем найди или отвергни точку входа. Если видимая пара отличается от предварительного выбора, используй фактическую пару; при неразборчивой паре верни WAIT. Если таймфрейм не совпадает с выбранным, верни WAIT. Верни только требуемый JSON.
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
