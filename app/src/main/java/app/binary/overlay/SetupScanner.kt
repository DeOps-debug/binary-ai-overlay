package app.binary.overlay

import android.content.Context
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Cheap on-device pre-filter: decides whether a frame is worth sending to DeepSeek. */
internal object SetupScanner {
    data class Result(val candidate:Boolean,val direction:String,val score:Int,val confidence:Int,val patterns:List<String>,val regime:String,val summary:String)
    private data class Candle(val high:Double,val low:Double,val open:Double,val close:Double,val bullish:Boolean) {
        val body get()=abs(close-open)
        val range get()=max(0.01,high-low)
        val upperWick get()=max(0.0,high-max(open,close))
        val lowerWick get()=max(0.0,min(open,close)-low)
    }
    fun scan(context:Context,data:String):Result =
        scan(data) { pattern -> PatternLearning.adjustment(context, pattern) }

    /** Pure scanner entry point used by deterministic JVM tests. */
    internal fun scan(data:String, adjustment:(String)->Int = { 0 }):Result {
        val rx=Regex("""color=(GREEN|RED), highY=(-?\d+), lowY=(-?\d+), openY=(-?\d+), closeY=(-?\d+), bodyPx=(\d+)""")
        val candles=rx.findAll(data).mapNotNull { m ->
            val hy=m.groupValues[2].toDoubleOrNull() ?: return@mapNotNull null
            val ly=m.groupValues[3].toDoubleOrNull() ?: return@mapNotNull null
            val oy=m.groupValues[4].toDoubleOrNull() ?: return@mapNotNull null
            val cy=m.groupValues[5].toDoubleOrNull() ?: return@mapNotNull null
            Candle(-hy,-ly,-oy,-cy,m.groupValues[1]=="GREEN")
        }.toList().takeLast(30)
        if(candles.size<8) return Result(false,"WAIT",0,0,emptyList(),"нет данных","Локальный фильтр: недостаточно свечей ("+candles.size+"/8)")
        val last=candles.last(); val prev=candles[candles.lastIndex-1]
        val patterns=mutableListOf<String>(); var score=0
        if(last.body>0.5 && last.lowerWick>=last.body*2.0 && last.upperWick<=last.body) { patterns+="Молот"; score+=if(last.bullish) 2 else 1 }
        if(last.body>0.5 && last.upperWick>=last.body*2.0 && last.lowerWick<=last.body) { patterns+="Падающая звезда"; score+=if(last.bullish) -1 else -2 }
        if(last.body/last.range<=0.10) patterns+="Доджи"
        if(!prev.bullish && last.bullish && last.open<=prev.close && last.close>=prev.open && last.body>=prev.body*0.85) { patterns+="Бычье поглощение"; score+=3 }
        if(prev.bullish && !last.bullish && last.open>=prev.close && last.close<=prev.open && last.body>=prev.body*0.85) { patterns+="Медвежье поглощение"; score-=3 }
        if(candles.size>=3) {
            val a=candles[candles.lastIndex-2]; val b=prev; val mid=(a.open+a.close)/2.0
            if(!a.bullish && b.body/b.range<0.30 && last.bullish && last.body/last.range>0.40 && last.close>mid) { patterns+="Утренняя звезда"; score+=3 }
            if(a.bullish && b.body/b.range<0.30 && !last.bullish && last.body/last.range>0.40 && last.close<mid) { patterns+="Вечерняя звезда"; score-=3 }
        }
        val recent=candles.dropLast(1).takeLast(12)
        if(recent.size>=8) {
            val resistance=recent.maxOf { it.high }; val support=recent.minOf { it.low }
            val tolerance=max(2.0,(resistance-support)*0.045)
            if(recent.count { abs(it.high-resistance)<=tolerance }>=2 && last.close<resistance-tolerance) { patterns+="Двойная вершина / сопротивление"; score-=2 }
            if(recent.count { abs(it.low-support)<=tolerance }>=2 && last.close>support+tolerance) { patterns+="Двойное дно / поддержка"; score+=2 }
            val highs=recent.map { it.high }
            val lows=recent.map { it.low }
            val highSlope=slope(highs)
            val lowSlope=slope(lows)
            val widthNow=(highs.last()-lows.last()).coerceAtLeast(0.1)
            val widthStart=(highs.first()-lows.first()).coerceAtLeast(0.1)
            if(highSlope < -0.04 && lowSlope > 0.04) {
                patterns += "Симметричный треугольник"
                if(last.close > resistance-tolerance) score += 1 else if(last.close < support+tolerance) score -= 1
            } else if(abs(highSlope) < 0.04 && lowSlope > 0.04) {
                patterns += "Восходящий треугольник"; score += 1
            } else if(highSlope < -0.04 && abs(lowSlope) < 0.04) {
                patterns += "Нисходящий треугольник"; score -= 1
            }
            if(widthNow < widthStart*0.72 && highSlope > 0.03 && lowSlope > highSlope+0.02) {
                patterns += "Восходящий клин"; score -= 2
            } else if(widthNow < widthStart*0.72 && highSlope < -0.03 && lowSlope > highSlope+0.02) {
                patterns += "Нисходящий клин"; score += 2
            } else if(abs(highSlope-lowSlope) < 0.12 && highSlope > 0.04 && lowSlope > 0.04) {
                patterns += "Восходящий канал"; score += 1
            } else if(abs(highSlope-lowSlope) < 0.12 && highSlope < -0.04 && lowSlope < -0.04) {
                patterns += "Нисходящий канал"; score -= 1
            }
            val peaks=recent.indices.filter { i -> i>0 && i<recent.lastIndex && recent[i].high>=recent[i-1].high && recent[i].high>=recent[i+1].high }
            if(peaks.size>=3) {
                val p=peaks.takeLast(3).map { recent[it].high }
                if(p[1]>p[0]+tolerance && p[1]>p[2]+tolerance && abs(p[0]-p[2])<=tolerance*1.5) {
                    patterns += "Голова и плечи"; score -= 3
                }
            }
            val troughs=recent.indices.filter { i -> i>0 && i<recent.lastIndex && recent[i].low<=recent[i-1].low && recent[i].low<=recent[i+1].low }
            if(troughs.size>=3) {
                val p=troughs.takeLast(3).map { recent[it].low }
                if(p[1]<p[0]-tolerance && p[1]<p[2]-tolerance && abs(p[0]-p[2])<=tolerance*1.5) {
                    patterns += "Перевёрнутая голова и плечи"; score += 3
                }
            }
            if(last.close>resistance) { patterns+="Пробой сопротивления"; score+=2 }
            else if(last.close<support) { patterns+="Пробой поддержки"; score-=2 }
        }
        val closes=candles.map { it.close }
        val fast=ema(closes.takeLast(12),12); val slow=ema(closes.takeLast(26),26)
        val rsiValue=rsi(closes,14)
        val macdValue=ema(closes,12)-ema(closes,26)
        val macdSignal=ema(closes.takeLast(9).mapIndexed { i, _ -> macdValue * (i+1) / 9.0 },9)
        val bollinger=closes.takeLast(20)
        val bbMean=bollinger.average()
        val bbDeviation=if(bollinger.isEmpty()) 0.0 else kotlin.math.sqrt(bollinger.map { (it-bbMean)*(it-bbMean) }.average())
        val bbPosition=if(bbDeviation==0.0) 0.0 else (last.close-bbMean)/(2.0*bbDeviation)
        val up=fast>slow; val down=fast<slow
        if(rsiValue>=55.0 && macdValue>macdSignal) score++
        if(rsiValue<=45.0 && macdValue<macdSignal) score--
        if(rsiValue>=75.0) score--
        if(rsiValue<=25.0) score++
        if(up) score++; if(down) score--
        if(last.bullish && up) score++; if(!last.bullish && down) score--
        val span=(candles.maxOf { it.high }-candles.minOf { it.low }).coerceAtLeast(1.0)
        val strength=abs(fast-slow)/span
        val regime=when { strength>0.12 -> if(up) "восходящий тренд" else "нисходящий тренд"; else -> "боковое движение / диапазон" }
        val distinct=patterns.distinct()
        val learned=distinct.sumOf { adjustment(it) }.coerceIn(-2,2)
        score=(score+learned).coerceIn(-10,10)
        val direction=when { score>=3 -> "BUY"; score<=-3 -> "SELL"; else -> "WAIT" }
        val candidate=direction!="WAIT" && (distinct.isNotEmpty() || strength>0.18)
        val confidence=if(candidate) (48+abs(score)*6).coerceIn(55,88) else (35+abs(score)*4).coerceAtMost(65)
        val summary="Локальный фильтр: "+(if(candidate) "КАНДИДАТ "+direction else "ПРОПУСК API")+" • балл "+score+" • "+regime+
            " • RSI(14) "+String.format(java.util.Locale.US,"%.1f",rsiValue)+
            " • MACD "+String.format(java.util.Locale.US,"%.2f",macdValue)+
            " • Bollinger "+String.format(java.util.Locale.US,"%.2f",bbPosition)+
            (if(distinct.isNotEmpty()) " • фигуры: "+distinct.joinToString() else "")+
            (if(learned!=0) " • поправка обучения: "+learned else "")
        return Result(candidate,direction,score,confidence,distinct,regime,summary)
    }
    private fun rsi(values:List<Double>,period:Int):Double {
        if(values.size<=period) return 50.0
        var gains=0.0; var losses=0.0
        for(i in values.size-period until values.size) {
            val change=values[i]-values[i-1]
            if(change>0) gains+=change else losses-=change
        }
        if(losses==0.0) return 100.0
        val rs=(gains/period)/(losses/period)
        return 100.0-(100.0/(1.0+rs))
    }
    private fun slope(values:List<Double>):Double {
        if(values.size<2) return 0.0
        val n=values.size.toDouble(); val meanX=(n-1.0)/2.0; val meanY=values.average()
        var numerator=0.0; var denominator=0.0
        values.forEachIndexed { i,y -> val dx=i-meanX; numerator+=dx*(y-meanY); denominator+=dx*dx }
        return if(denominator==0.0) 0.0 else numerator/denominator
    }
    private fun ema(v:List<Double>,period:Int):Double {
        if(v.isEmpty()) return 0.0
        val alpha=2.0/(period+1.0); var value=v.first()
        for(i in 1 until v.size) value=v[i]*alpha+value*(1.0-alpha)
        return value
    }
}
