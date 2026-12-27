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

    @Test fun acceptsPocketOptionOtcPairLabel() {\n        assertNull(check(pair = "EUR/USD OTC"))\n    }\n\n    @Test fun agent2BlockAlwaysWins() {
        assertEquals("Агент 2: новостной/волатильностный фильтр заблокировал рынок", check(a2 = "BLOCK"))
        assertEquals("Агент 2: новостной/волатильностный фильтр заблокировал рынок", check(a2 = "UNKNOWN"))
    }

    @Test fun skepticRiskAlwaysBlocks() {
        assertEquals("Агент 3: найден существенный риск", check(risk = true))
    }

    @Test fun directionMustMatchTechnicalAgent() {
        assertEquals("Агенты не подтвердили единое направление", check(judge = "DOWN"))
    }

    @Test fun rejectsPoorDataUnknownPairAndMissingTrigger() {
        assertEquals("Агент 1: качество данных не GOOD", check(quality = "LIMITED"))
        assertEquals("Валютная пара не подтверждена", check(pair = "UNKNOWN"))
        assertEquals("Нет конкретного условия входа", check(trigger = ""))
    }
}
