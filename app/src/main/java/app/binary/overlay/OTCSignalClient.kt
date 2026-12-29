package app.binary.overlay

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

internal object OTCSignalClient {
    private const val ENDPOINT = "https://pocket-signal.hatchable.site/api/analyze"

    data class Result(
        val pair: String, val signal: String, val label: String, val confidence: Int,
        val expiry: String, val trend: String, val rsi: String, val reasons: List<String>,
        val asOf: String, val barsM1: Int, val barsM5: Int
    )

    fun analyze(pair: String): Pair<Result?, String?> {
        val connection = URL(ENDPOINT).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 15000
            connection.readTimeout = 30000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("Accept", "application/json")
            connection.outputStream.use { it.write(JSONObject().put("pair", pair).toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val json = try { JSONObject(raw) } catch (_: Exception) { throw IllegalStateException("Сервер вернул некорректный ответ (HTTP $code).") }
            if (code !in 200..299) throw IllegalStateException(json.optString("error").ifBlank { "OTC-сервер вернул HTTP $code." })
            val m1 = json.optInt("barsM1", 0)
            val m5 = json.optInt("barsM5", 0)
            if (m1 < 45 || m5 < 45) throw IllegalStateException("Недостаточно закрытых свечей M1/M5. Сигнал заблокирован.")
            val asOf = json.optString("asOf", "")
            val parser = SimpleDateFormat("yyyy-MM-dd HH:mm 'UTC'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC"); isLenient = false }
            val candleDate = try { parser.parse(asOf) } catch (_: Exception) { null }
                ?: throw IllegalStateException("Не удалось проверить время последней свечи. Сигнал заблокирован.")
            val age = System.currentTimeMillis() - candleDate.time
            if (age > 180000L || age < -60000L) throw IllegalStateException("Котировки устарели или имеют неверное время (возраст свечи: ${age / 1000L} сек.). Сигнал заблокирован.")
            val rawSignal = json.optString("signal", "WAIT").uppercase(Locale.US)
            val signal = if (rawSignal == "CALL" || rawSignal == "PUT") rawSignal else "WAIT"
            val arr = json.optJSONArray("reasons")
            val reasons = if (arr == null) emptyList() else (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
            return Result(
                pair = json.optString("pair", pair), signal = signal,
                label = json.optString("label", "Нет подтверждённого входа"),
                confidence = json.optInt("confidence", 0).coerceIn(0, 100),
                expiry = json.optString("expiry", "не определено"),
                trend = json.optString("trend", "не определён"),
                rsi = json.optString("rsi", "—"), reasons = reasons, asOf = asOf, barsM1 = m1, barsM5 = m5
            ) to null
        } catch (e: java.net.SocketTimeoutException) {
            throw IllegalStateException("OTC-сервер не ответил за 30 секунд. Повтори позже.")
        } catch (e: java.net.UnknownHostException) {
            throw IllegalStateException("Не удалось подключиться к серверу Pocket Signal. Проверь интернет.")
        } finally { connection.disconnect() }
    }
}