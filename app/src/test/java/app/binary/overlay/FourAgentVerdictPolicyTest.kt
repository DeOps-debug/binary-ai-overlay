package app.binary.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FourAgentVerdictPolicyTest {
    private fun check(
        a2: String = "CLEAR",
        risk: Boolean = false,
        judge: String = "UP",
        direction: String = "UP",
        quality: String = "GOOD",
        pair: String = "EUR/USD",
        trigger: String = "Закрытие свечи выше уровня"
    ) = FourAgentVerdictPolicy.blockReason(a2, risk, judge, direction, quality, pair, trigger)

    @Test fun allowsOnlyConsistentCompleteEvidence() {
        assertNull(check())
    }

    @Test fun acceptsPocketOptionOtcPairLabel() {
        assertNull(check(pair = "EUR/USD OTC"))
    }

    @Test fun agent2BlockAlwaysWins() {
        assertEquals("Агент 2: обнаружено плохое качество изображения или аномальный рынок", check(a2 = "BLOCK"))
        assertNull(check(a2 = "UNKNOWN"))
    }

    @Test fun skepticRiskAlwaysBlocks() {
        assertEquals("Агент 3: обнаружен существенный риск высокого уровня", check(risk = true))
    }

    @Test fun directionMustMatchTechnicalAgent() {
        assertEquals("Технический аналитик и судья не подтвердили единое направление", check(judge = "DOWN"))
    }

    @Test fun allowsLimitedDataButRejectsPoorDataUnknownPairAndMissingTrigger() {
        assertEquals("Агент 1: изображение непригодно для анализа", check(quality = "POOR"))
        assertEquals("Не задана корректная валютная пара", check(pair = "UNKNOWN"))
        assertEquals("Нет конкретного условия входа", check(trigger = ""))
    }
}
