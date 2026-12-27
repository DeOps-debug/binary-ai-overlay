package app.binary.overlay

/** Deterministic local safety rules applied after the four model responses. */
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
        if (agent2Status != "CLEAR") return "Агент 2: новостной/волатильностный фильтр заблокировал рынок"
        if (skepticRisk) return "Агент 3: найден существенный риск"
        val directionMatches = (judgeSignal == "UP" && technicalDirection == "UP") ||
            (judgeSignal == "DOWN" && technicalDirection == "DOWN")
        if (!directionMatches) return "Агенты не подтвердили единое направление"
        if (dataQuality != "GOOD") return "Агент 1: качество данных не GOOD"
        if (!pair.matches(Regex("[A-Z]{3}/[A-Z]{3}(?: OTC)?"))) return "Валютная пара не подтверждена"
        if (trigger.isBlank() || trigger.equals("нет", true)) return "Нет конкретного условия входа"
        return null
    }
}
