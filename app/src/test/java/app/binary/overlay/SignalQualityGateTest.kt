package app.binary.overlay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SignalQualityGateTest {
    private fun evaluate(
        news: String = "CLEAR",
        blocks: Set<String> = setOf("trend_momentum", "candle_price_action"),
        trigger: String = "Закрытие свечи выше уровня",
        quality: String = "GOOD",
        confidence: Int = 78
    ) = SignalQualityGate.evaluate(
        requestedAction = "BUY",
        confidence = confidence,
        dataQuality = quality,
        pairVerified = true,
        timeframeVerified = true,
        newsStatus = news,
        confirmedBlocks = blocks,
        trigger = trigger
    )

    @Test fun allowsOnlyFullyConfirmedSetup() {
        assertTrue(evaluate().allowed)
    }

    @Test fun blocksUnknownNewsCalendar() {
        assertFalse(evaluate(news = "UNKNOWN").allowed)
    }

    @Test fun blocksImportantNews() {
        assertFalse(evaluate(news = "BLOCKED").allowed)
    }

    @Test fun acceptsOneValidTechnicalEvidenceBlock() {
        assertTrue(evaluate(blocks = setOf("trend_momentum")).allowed)
    }

    @Test fun requiresCandleOrStructureConfirmation() {
        assertFalse(evaluate(blocks = setOf("trend_momentum", "fake_indicator")).allowed)
    }

    @Test fun acceptsLimitedChartQualityButRequiresTrigger() {
        assertTrue(evaluate(quality = "LIMITED").allowed)
        assertFalse(evaluate(trigger = "").allowed)
    }

    @Test fun requiresMinimumConfidenceThreshold() {
        assertTrue(evaluate(confidence = 71).allowed)
        assertFalse(evaluate(confidence = 64).allowed)
    }
}
