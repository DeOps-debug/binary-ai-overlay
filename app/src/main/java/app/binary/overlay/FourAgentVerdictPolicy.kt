package app.binary.overlay

/** Deterministic local rules: block concrete contradictions, not ordinary uncertainty. */
internal object FourAgentVerdictPolicy {
    fun blockReason(
        agent2Status: String,
        skepticRisk: Boolean,
        judgeSignal: String,
        technicalDirection: String,
        dataQuality: String,
        pair: String,
        trigger: String
    ): String? {
        if (agent2Status == "BLOCK") return "Агент 2: обнаружено плохое качество изображения или аномальный рынок"
        if (skepticRisk) return "Агент 3: обнаружен существенный риск высокого уровня"
        val directionMatches = (judgeSignal == "UP" && technicalDirection == "UP") ||
            (judgeSignal == "DOWN" && technicalDirection == "DOWN")
        if (!directionMatches) return "Технический аналитик и судья не подтвердили единое направление"
        if (dataQuality == "POOR") return "Агент 1: изображение непригодно для анализа"
        if (dataQuality != "GOOD" && dataQuality != "LIMITED") return "Качество данных не определено"
        if (!pair.matches(Regex("[A-Z]{3}/[A-Z]{3}(?: OTC)?"))) return "Не задана корректная валютная пара"
        if (trigger.isBlank() || trigger.equals("нет", true) || trigger.equals("не определено", true)) {
            return "Нет конкретного условия входа"
        }
        return null
    }
}
