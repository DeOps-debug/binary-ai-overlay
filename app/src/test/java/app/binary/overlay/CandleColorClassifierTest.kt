package app.binary.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CandleColorClassifierTest {
    @Test fun recognizesTradingViewTealBullishCandle() {
        assertEquals(2, CandleColorClassifier.classify(38, 166, 154)) // #26A69A
    }

    @Test fun recognizesTradingViewGreenBullishCandle() {
        assertEquals(2, CandleColorClassifier.classify(8, 153, 129)) // #089981
    }

    @Test fun recognizesRedBearishCandle() {
        assertEquals(1, CandleColorClassifier.classify(239, 83, 80)) // #EF5350
    }

    @Test fun ignoresNeutralChartBackground() {
        assertEquals(0, CandleColorClassifier.classify(45, 50, 58))
        assertEquals(0, CandleColorClassifier.classify(150, 150, 150))
    }

    @Test fun clampsOutOfRangeRgbValues() {
        assertTrue(CandleColorClassifier.classify(300, 20, 10) in 0..2)
    }
}
