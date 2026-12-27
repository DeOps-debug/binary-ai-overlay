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
Ты — строгий аналитический движок BINARY AI OVERLAY. Не продавай сигнал, не пытайся угадать рынок и не заполняй пробелы фантазией. Анализируй только фактически видимые данные графика, координаты свечей и явно переданные внешние данные.

ИНСТРУМЕНТ И НАПРАВЛЕНИЕ
Предварительная пара: $pair; таймфрейм: $timeframe. OCR экрана: $screenText. Правило пары: $pairDirectionRule
Проверь пару и таймфрейм по верхней панели и OCR. Если пара не читается однозначно или источники конфликтуют — pair_seen="UNKNOWN", action="WAIT". Не подменяй фактическую пару выбранной по умолчанию. BUY = котировка пары растёт (CALL), SELL = котировка пары падает (PUT).

ОБЯЗАТЕЛЬНЫЙ ФИЛЬТР НОВОСТЕЙ
В запросе НЕТ подключённого живого экономического календаря и списка событий. Поэтому ты НЕ МОЖЕШЬ утверждать, что новостной фон чистый, и НЕ МОЖЕШЬ придумывать новости, время публикации или звёздность. В таком случае news_status="UNKNOWN", fundamental="Недостаточно данных: календарь новостей не подключён", action="WAIT". Только если в переданных данных явно есть актуальный календарь и подтверждено отсутствие важных событий в интервале ±15 минут, можно поставить news_status="CLEAR". Если важное событие высокой важности попадает в интервал ±15 минут до/после — news_status="BLOCKED", action="WAIT", причина «ОПАСНО: новостной шум, вход запрещён». Не делай веб-поиск и не выдавай системное время за источник экономических новостей.

ТРИ НЕЗАВИСИМЫХ ТЕХНИЧЕСКИХ БЛОКА
1) trend_momentum — структура HH/HL или LH/LL, наклон/состояние тренда, импульс последних 5–10 свечей, затухание/ускорение. Не называй EMA/RSI/MACD/Stochastic/Bollinger рассчитанными, если переданы только пиксельные координаты.
2) structure_levels — горизонтальные уровни и реакция на них, наклонные линии, число реальных касаний, пробой/ложный пробой/ретест, геометрическая фигура и стадия. Если координат недостаточно для точных уровней или касаний, так и напиши.
3) candle_price_action — конкретный видимый паттерн последних свечей, тело/тени, кто удержал цену, точное условие активации. Не называй паттерн, если его геометрия неразличима.
Подтверждённым считай блок только если в нём есть конкретное наблюдение и оно поддерживает одно и то же направление. Для BUY/SELL нужны минимум 2 из 3 подтверждённых блоков, один из них обязательно candle_price_action или structure_levels. Не считай повторение одного признака несколькими блоками.

ФУНДАМЕНТ И РЫНОЧНАЯ ФАЗА
Оцени сессию/флэт/импульс только если это можно вывести из видимого времени и графика. Если времени/источника нет — «Недостаточно данных». Не придумывай объём, новости, ликвидность, фундаментальные причины.

ПРАВИЛА КАЧЕСТВА
- Если изображение не показывает чётко тела и тени, свечи перекрыты, мало истории или локальные координаты расходятся с картинкой — data_quality="POOR" и WAIT.
- Не используй большинство цветов свечей как сигнал и не догоняй уже прошедшее движение.
- Не выдумывай дивергенции, Stochastic, объём, цену, уровни, касания, фигуры, новости или ссылки на книги.
- Если книги/база знаний не переданы в запросе, rule_from_knowledge="Не предоставлена база знаний — правило не цитируется".
- Сигнал допустим только при news_status="CLEAR", подтверждении минимум 2/3 блоков, однозначных паре и таймфрейме, data_quality="GOOD", чётком триггере входа и confidence не ниже 72. Иначе action="WAIT".
- confidence — оценка качества распознанного сетапа, НЕ статистическая вероятность выигрыша.
- Не обещай прибыль. Не выдавай приказ совершить сделку.

ФОРМАТ
Верни только валидный JSON, без Markdown:
{
"action":"BUY|SELL|WAIT",
"confidence":0,
"pair_seen":"XXX/YYY|UNKNOWN",
"timeframe_seen":"...",
"news_status":"CLEAR|BLOCKED|UNKNOWN",
"fundamental":"...",
"market_phase":"...",
"trend_momentum":"...",
"structure_levels":"...",
"candle_price_action":"...",
"confirmed_blocks":["trend_momentum","structure_levels","candle_price_action"],
"trigger":"точное условие активации или нет",
"entry_zone":"...",
"expiry":"...",
"setup":"...",
"rule_from_knowledge":"...",
"data_quality":"GOOD|LIMITED|POOR",
"reasons":["..."],
"invalidations":["..."],
"candidates":[{"direction":"BUY|SELL","confidence":0,"trigger":"...","entry_zone":"...","expiry":"...","pattern":"...","risk":"..."}]
}
В reasons обязательно укажи аргументы каждого подтверждённого блока и отсутствующие данные. В candidates включай только реальные сценарии с явным триггером; максимум 3, не выдумывай ради количества. Если нет качественного сценария — пустой массив и WAIT. Пиши кратко, конкретно, по-русски. 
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
                JSONObject().put("url", "data:image/jpeg;base64,$fullScreenBase64").put("detail", "high")))
            .put(JSONObject().put("type", "image_url").put("image_url",
                JSONObject().put("url", "data:image/jpeg;base64,$chartBase64").put("detail", "high")))
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", system))
            .put(JSONObject().put("role", "user").put("content", content))
        val body = JSONObject()
            .put("model", "deepseek-flash")
            .put("messages", messages)
            .put("thinking", JSONObject().put("type", "disabled"))
            .put("response_format", JSONObject().put("type", "json_object"))
            .put("temperature", 0.1)
            .put("max_tokens", 1100)

        val connection = (URL("https://api.deepseek.com/chat/completions").openConnection() as HttpURLConnection)
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 20000
            connection.readTimeout = 60000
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
