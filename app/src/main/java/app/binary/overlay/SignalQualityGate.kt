package app.binary.overlay

internal object SignalQualityGate {
    data class Decision(val allowed: Boolean, val reasons: List<String>)

    private val validBlocks = setOf("trend_momentum", "structure_levels", "candle_price_action")

    fun evaluate(
        requestedAction: String,
        confidence: Int,
        dataQuality: String,
        pairVerified: Boolean,
        timeframeVerified: Boolean,
        newsStatus: String,
        confirmedBlocks: Set<String>,
        trigger: String
    ): Decision {
        val reasons = mutableListOf<String>()
        val blocks = confirmedBlocks.intersect(validBlocks)
        if (requestedAction != "BUY" && requestedAction != "SELL") reasons += "Нет направленного сигнала"
        if (confidence < 65) reasons += "Уверенность ниже рабочего порога 65%"
        if (dataQuality == "POOR") reasons += "Изображение графика непригодно для анализа"
        if (dataQuality != "GOOD" && dataQuality != "LIMITED" && dataQuality != "POOR") reasons += "Качество данных не определено"
        if (!pairVerified) reasons += "Валютная пара не подтверждена"
        if (!timeframeVerified) reasons += "Таймфрейм не подтверждён"
        if (newsStatus == "BLOCKED") reasons += "Обнаружено важное экономическое событие"
        if (newsStatus == "UNKNOWN") reasons += "Календарь Forex не подтверждён"
        if (blocks.isEmpty()) reasons += "Нет ни одного подтверждённого технического основания"
        if (trigger.isBlank() || trigger.equals("нет", true) || trigger.equals("не определено", true)) {
            reasons += "Нет конкретного триггера входа"
        }
        return Decision(reasons.isEmpty(), reasons)
    }
}
