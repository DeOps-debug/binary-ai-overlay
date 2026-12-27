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
        if (confidence < 72) reasons += "Уверенность ниже 72%"
        if (dataQuality != "GOOD") reasons += "Качество графика не GOOD"
        if (!pairVerified) reasons += "Валютная пара не подтверждена"
        if (!timeframeVerified) reasons += "Таймфрейм не подтверждён"
        if (newsStatus != "CLEAR") reasons += "Новостной фильтр не пройден"
        if (blocks.size < 2) reasons += "Подтверждено меньше двух независимых блоков"
        if ("candle_price_action" !in blocks && "structure_levels" !in blocks) {
            reasons += "Нет подтверждения свечами или структурой уровней"
        }
        if (trigger.isBlank() || trigger.equals("нет", true) || trigger.equals("не определено", true)) {
            reasons += "Нет конкретного триггера входа"
        }
        return Decision(reasons.isEmpty(), reasons)
    }
}
