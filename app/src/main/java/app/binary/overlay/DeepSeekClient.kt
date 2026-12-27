package app.binary.overlay

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** OpenAI-compatible client for OpenRouter. All chart interpretation is remote. */
internal object OpenRouterClient {
    private const val ENDPOINT = "https://openrouter.ai/api/v1/chat/completions"

    fun testConnection(apiKey: String, model: String): String {
        val response = chat(
            apiKey = apiKey,
            model = model,
            system = "Ты проверка связи. Ответь ровно OK.",
            userText = "Проверка соединения OpenRouter. Ответь одним словом: OK",
            headerBase64 = null,
            chartBase64 = null,
            maxTokens = 12
        )
        val answer = response.optString("content").trim()
        val usedModel = response.optString("model", model)
        if (answer.isBlank()) throw IllegalStateException("OpenRouter ответил без текста.")
        return "ПОДКЛЮЧЕНИЕ УСПЕШНО • OpenRouter • HTTP 200 • модель: $usedModel • ответ: ${answer.take(40)}"
    }

    fun chat(
        apiKey: String,
        model: String,
        system: String,
        userText: String,
        headerBase64: String?,
        chartBase64: String?,
        maxTokens: Int
    ): JSONObject {
        if (apiKey.isBlank()) throw IllegalStateException("Не задан OpenRouter API-ключ.")
        if (model.isBlank()) throw IllegalStateException("Не указана модель OpenRouter.")
        val userContent: Any = if (!headerBase64.isNullOrBlank() && !chartBase64.isNullOrBlank()) {
            JSONArray()
                .put(JSONObject().put("type", "text").put("text", userText))
                .put(JSONObject().put("type", "image_url").put("image_url",
                    JSONObject().put("url", "data:image/jpeg;base64,$headerBase64").put("detail", "high")))
                .put(JSONObject().put("type", "image_url").put("image_url",
                    JSONObject().put("url", "data:image/jpeg;base64,$chartBase64").put("detail", "high")))
        } else userText
        val body = JSONObject()
            .put("model", model)
            .put("messages", JSONArray()
                .put(JSONObject().put("role", "system").put("content", system))
                .put(JSONObject().put("role", "user").put("content", userContent)))
            .put("temperature", 0.1)
            .put("max_tokens", maxTokens)
        val connection = URL(ENDPOINT).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 15000
            connection.readTimeout = 60000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
            connection.setRequestProperty("X-OpenRouter-Title", "BINARY AI OVERLAY")
            connection.setRequestProperty("X-OpenRouter-App-Visibility", "hidden")
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val responseText = (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val detail = try {
                    val error = JSONObject(responseText).optJSONObject("error")
                    error?.optString("message").orEmpty().ifBlank { responseText.take(250) }
                } catch (_: Exception) { responseText.take(250) }
                val hint = when (code) {
                    401 -> "Ключ OpenRouter неверный или отозван."
                    402 -> "Недостаточно кредитов OpenRouter."
                    403 -> "Доступ запрещён: проверь ограничения ключа или модели."
                    404 -> "Модель не найдена или недоступна этому ключу. Проверь ID модели."
                    408, 504 -> "Истекло время ожидания ответа модели."
                    429 -> "Лимит запросов или провайдера исчерпан."
                    else -> "Проверь интернет, модель и настройки OpenRouter."
                }
                throw IllegalStateException("OpenRouter HTTP $code: $detail. $hint")
            }
            val root = JSONObject(responseText)
            val message = root.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
            val content = message?.optString("content").orEmpty().trim()
            if (content.isBlank()) throw IllegalStateException("OpenRouter вернул HTTP 200, но пустой ответ.")
            return JSONObject().put("content", content).put("model", root.optString("model", model))
        } catch (e: java.net.SocketTimeoutException) {
            throw IllegalStateException("Тайм-аут OpenRouter: модель не ответила за 60 секунд.")
        } catch (e: java.net.UnknownHostException) {
            throw IllegalStateException("Не найден openrouter.ai. Проверь интернет, DNS или VPN.")
        } catch (e: java.net.ConnectException) {
            throw IllegalStateException("Не удалось подключиться к OpenRouter. Проверь интернет или VPN.")
        } finally {
            connection.disconnect()
        }
    }
}
