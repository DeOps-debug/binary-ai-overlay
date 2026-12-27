package app.binary.overlay

/** Broker-independent catalogue: common FX majors, minors and liquid crosses. */
internal object PairCatalog {
    private val FX_PAIRS = listOf(
        "EUR/USD","GBP/USD","USD/JPY","USD/CHF","AUD/USD","USD/CAD","NZD/USD",
        "EUR/GBP","EUR/JPY","EUR/CHF","EUR/CAD","EUR/AUD","EUR/NZD","EUR/SEK","EUR/NOK","EUR/PLN","EUR/TRY","EUR/HUF",
        "GBP/JPY","GBP/CHF","GBP/CAD","GBP/AUD","GBP/NZD","GBP/SEK","GBP/NOK",
        "AUD/JPY","AUD/CAD","AUD/NZD","AUD/CHF","AUD/SGD",
        "NZD/JPY","NZD/CAD","NZD/CHF","NZD/SGD",
        "CAD/JPY","CAD/CHF","CAD/SGD","CHF/JPY","CHF/SGD",
        "SGD/JPY","USD/SGD","USD/HKD","USD/CNH","USD/MXN","USD/ZAR","USD/TRY","USD/PLN","USD/SEK","USD/NOK","USD/DKK","USD/HUF",
        "EUR/SGD","EUR/HKD","EUR/CNH","EUR/ZAR","EUR/MXN",
        "GBP/SGD","GBP/ZAR","GBP/MXN",
        "AUD/SGD","AUD/HKD","AUD/CNH",
        "CAD/SGD","NZD/SGD"
    ).distinct()
    private val OTC_BASE_PAIRS = listOf("EUR/USD","GBP/USD","USD/JPY","AUD/USD","USD/CHF","EUR/GBP","EUR/JPY","GBP/JPY","USD/CAD","NZD/USD")
    val PAIRS = (FX_PAIRS + OTC_BASE_PAIRS.map { it + " OTC" }).distinct()

    fun recognize(raw: String): String? {
        val text = raw.uppercase(java.util.Locale.US)
            .replace("USO","USD").replace("US0","USD")
            .replace("EIJR","EUR").replace("EUK","EUR")
            .replace("G8P","GBP").replace("GB0","GBP")
        for (pair in FX_PAIRS) {
            val (base, quote) = pair.split("/")
            val rx = Regex("(?<![A-Z])" + Regex.escape(base) + "\\s*[/\\- ]?\\s*" + Regex.escape(quote) + "(?![A-Z])")
            if (rx.containsMatchIn(text)) return pair
        }
        val compact = text.replace(Regex("[^A-Z]"), "")
        return FX_PAIRS.firstOrNull { compact.contains(it.replace("/", "")) }
    }
}
