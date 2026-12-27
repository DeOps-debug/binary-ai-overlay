package app.binary.overlay

internal data class EconomicEvent(
    val title: String,
    val currency: String,
    val impact: String,
    val timeUtcMillis: Long,
    val country: String = ""
)

internal object EconomicCalendarPolicy {
    const val BLOCK_WINDOW_MILLIS = 15L * 60L * 1000L

    fun relevantCurrencies(pair: String): Set<String> {
        val normalized = pair.uppercase().substringBefore(" OTC").replace(" ", "")
        val parts = normalized.split("/")
        if (parts.size != 2 || parts.any { !it.matches(Regex("[A-Z]{3}")) }) return emptySet()
        return parts.toSet()
    }

    fun relevantEvents(events: List<EconomicEvent>, pair: String): List<EconomicEvent> {
        val currencies = relevantCurrencies(pair)
        if (currencies.isEmpty()) return emptyList()
        return events.filter { it.currency.uppercase() in currencies }
            .sortedBy { it.timeUtcMillis }
    }

    fun blockingEvent(events: List<EconomicEvent>, nowUtcMillis: Long): EconomicEvent? =
        events.firstOrNull {
            it.impact.equals("high", true) &&
                kotlin.math.abs(it.timeUtcMillis - nowUtcMillis) <= BLOCK_WINDOW_MILLIS
        }

    fun isFresh(fetchedAtMillis: Long, nowUtcMillis: Long, maxAgeMillis: Long): Boolean =
        fetchedAtMillis > 0L && nowUtcMillis >= fetchedAtMillis &&
            nowUtcMillis - fetchedAtMillis <= maxAgeMillis
}
