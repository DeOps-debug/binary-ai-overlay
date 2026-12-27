package app.binary.overlay

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** FMP economic-calendar REST adapter. All event timestamps are interpreted as UTC. */
internal object EconomicCalendarClient {
    private const val PREFS = "binary_overlay"
    private const val CACHE_JSON = "economic_calendar_cache_json"
    private const val CACHE_TIME = "economic_calendar_cache_time"
    private const val FRESH_FOR_MS = 10L * 60L * 1000L
    private const val ENDPOINT = "https://financialmodelingprep.com/stable/economic-calendar"
    private val fmpDate = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US)

    data class Snapshot(
        val verified: Boolean,
        val fetchedAtMillis: Long,
        val events: List<EconomicEvent>,
        val blockedEvent: EconomicEvent?,
        val message: String
    ) {
        fun promptLines(): List<String> = events.take(30).map {
            val time = DateTimeFormatter.ofPattern("HH:mm 'UTC' dd.MM", Locale.US)
                .withZone(ZoneOffset.UTC).format(Instant.ofEpochMilli(it.timeUtcMillis))
            "${it.currency} • ${it.impact.uppercase()} • ${time} • ${it.title}"
        }
    }

    @Synchronized
    fun loadForPair(context: Context, pair: String, forceRefresh: Boolean = false): Snapshot {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val cachedAt = prefs.getLong(CACHE_TIME, 0L)
        val cachedEvents = decodeCache(prefs.getString(CACHE_JSON, null))
        if (!forceRefresh && EconomicCalendarPolicy.isFresh(cachedAt, now, FRESH_FOR_MS)) {
            return buildSnapshot(cachedAt, cachedEvents, pair, now, "Календарь: актуальный кэш")
        }

        val apiKey = SecureCalendarKeyStore.read(context).orEmpty().trim()
        if (apiKey.isBlank()) {
            return Snapshot(false, cachedAt, emptyList(), null, "Не добавлен FMP API-ключ")
        }

        return try {
            val from = LocalDate.now(ZoneOffset.UTC).minusDays(1).toString()
            val to = LocalDate.now(ZoneOffset.UTC).plusDays(1).toString()
            val url = URL("$ENDPOINT?from=$from&to=$to&apikey=${URLEncoder.encode(apiKey, "UTF-8")}")
            val connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "BinaryAIOverlay/5.1")
            }
            try {
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                if (code !in 200..299) {
                    val detail = try { JSONObject(raw).optString("Error Message") } catch (_: Exception) { "" }
                    throw IllegalStateException("FMP HTTP $code ${detail.ifBlank { raw.take(160) }}")
                }
                val array = JSONArray(raw)
                val parsed = parseEvents(array)
                val fetchedAt = System.currentTimeMillis()
                prefs.edit().putString(CACHE_JSON, encodeCache(parsed).toString())
                    .putLong(CACHE_TIME, fetchedAt).apply()
                buildSnapshot(fetchedAt, parsed, pair, fetchedAt, "Календарь FMP обновлён")
            } finally {
                connection.disconnect()
            }
        } catch (e: Exception) {
            Snapshot(false, cachedAt, emptyList(), null,
                "КАЛЕНДАРЬ НЕДОСТУПЕН: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun buildSnapshot(
        fetchedAt: Long, all: List<EconomicEvent>, pair: String, now: Long, message: String
    ): Snapshot {
        val relevant = EconomicCalendarPolicy.relevantEvents(all, pair)
        val blocked = EconomicCalendarPolicy.blockingEvent(relevant, now)
        return Snapshot(true, fetchedAt, relevant, blocked,
            if (blocked != null) "БЛОК: ${blocked.currency} • ${blocked.title}" else message)
    }

    private fun parseEvents(array: JSONArray): List<EconomicEvent> {
        val out = ArrayList<EconomicEvent>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val currency = item.optString("currency").uppercase().trim()
            val title = item.optString("event").trim()
            val impact = item.optString("impact").trim()
            val date = item.optString("date").trim()
            val time = parseUtc(date) ?: continue
            if (currency.length != 3 || title.isBlank()) continue
            out += EconomicEvent(title, currency, impact, time, item.optString("country"))
        }
        return out
    }

    private fun parseUtc(value: String): Long? = try {
        LocalDateTime.parse(value, fmpDate).toInstant(ZoneOffset.UTC).toEpochMilli()
    } catch (_: Exception) {
        try { Instant.parse(value).toEpochMilli() } catch (_: Exception) { null }
    }

    private fun decodeCache(raw: String?): List<EconomicEvent> {
        if (raw.isNullOrBlank()) return emptyList()
        return try { parseEvents(JSONArray(raw)) } catch (_: Exception) { emptyList() }
    }

    private fun encodeCache(events: List<EconomicEvent>): JSONArray = JSONArray().apply {
        events.forEach { event ->
            put(JSONObject().put("event", event.title).put("currency", event.currency)
                .put("impact", event.impact)
                .put("date", LocalDateTime.ofInstant(Instant.ofEpochMilli(event.timeUtcMillis), ZoneOffset.UTC).format(fmpDate))
                .put("country", event.country))
        }
    }
}
