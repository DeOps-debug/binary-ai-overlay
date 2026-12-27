package app.binary.overlay

import android.content.Context
import android.media.Image
import kotlin.math.max
import kotlin.math.min
import kotlin.math.abs

internal object FrameAnalyzer {
    data class Candle(val x:Int,val color:Int,val high:Int,val low:Int,val open:Int,val close:Int,val body:Int)
    data class Summary(val candles:Int,val direction:String,val confidence:Int,val rsi:Int,val trend:String,val reason:String,val candleData:String)

    fun summarize(context:Context,image:Image):Summary {
        val p=context.getSharedPreferences("binary_overlay",Context.MODE_PRIVATE)
        val region=p.getString("chart_region","standard") ?: "standard"
        val d=when(region){"upper"->listOf(.10f,.90f,.12f,.65f);"lower"->listOf(.10f,.90f,.35f,.90f);else->listOf(.12f,.88f,.20f,.82f)}
        val l=(image.width*(if(region=="custom")p.getFloat("region_left",d[0]) else d[0])).toInt().coerceIn(0,image.width-1)
        val r=(image.width*(if(region=="custom")p.getFloat("region_right",d[1]) else d[1])).toInt().coerceIn(l+1,image.width)
        val t=(image.height*(if(region=="custom")p.getFloat("region_top",d[2]) else d[2])).toInt().coerceIn(0,image.height-1)
        val b=(image.height*(if(region=="custom")p.getFloat("region_bottom",d[3]) else d[3])).toInt().coerceIn(t+1,image.height)
        val plane=image.planes.firstOrNull() ?: return empty()
        val buf=plane.buffer
        // Previous 2-4 px horizontal sampling skipped thin candle bodies/wicks on phone screens.
        // Keep horizontal sampling dense and use HSV so teal bullish candles are not discarded.
        val sx=max(1,(r-l)/480); val sy=max(1,(b-t)/360)
        val w=((r-l+sx-1)/sx).coerceAtLeast(1); val h=((b-t+sy-1)/sy).coerceAtLeast(1)
        val px=Array(w){IntArray(h)}
        for(x in 0 until w) for(y in 0 until h) {
            val i=(t+y*sy)*plane.rowStride+(l+x*sx)*plane.pixelStride
            if(i<0 || i+2>=buf.limit()) continue
            val rr=buf.get(i).toInt() and 255
            val gg=buf.get(i+1).toInt() and 255
            val bb=buf.get(i+2).toInt() and 255
            px[x][y]=CandleColorClassifier.classify(rr,gg,bb)
        }
        val cs=ArrayList<Candle>(); var x=0
        while(x<w) {
            while(x<w && (0 until h).none{px[x][it]!=0}) x++
            if(x>=w) break
            val start=x; var end=x
            while(end+1<w && (0 until h).any{px[end+1][it]!=0}) end++
            val width=end-start+1
            if(width in 1..22) {
                val rows=IntArray(h);var red=0;var green=0;var top=h;var bottom=-1
                for(xx in start..end) for(yy in 0 until h) when(px[xx][yy]) {
                    1->{rows[yy]++;red++;top=min(top,yy);bottom=max(bottom,yy)}
                    2->{rows[yy]++;green++;top=min(top,yy);bottom=max(bottom,yy)}
                }
                val total=red+green
                if(total>=3 && bottom-top>=3 && (red==0 || green==0 || min(red,green)*3<total)) {
                    val threshold=max(1,(width*.30).toInt());var bt=-1;var be=-1
                    for(yy in top..bottom) if(rows[yy]>=threshold){if(bt<0)bt=yy;be=yy}
                    if(bt>=0) {
                        val color=if(green>red)2 else 1
                        cs.add(Candle((start+end)/2* sx,color,top*sy,bottom*sy,
                            (if(color==2)be else bt)*sy,(if(color==2)bt else be)*sy,(be-bt+1)*sy))
                    }
                }
            }
            x=end+1
        }
        if(cs.size<8)return Summary(cs.size,"НЕТ ПРОГНОЗА",0,0,"—","Недостаточно распознанных свечей: ${cs.size}/8. Проверь область графика и цвета свечей.", "Недостаточно данных")
        val seq=cs.takeLast(30);val closes=seq.map{-it.close.toDouble()}
        val fast=ema(closes,5);val slow=ema(closes,13);val rv=rsi(closes)
        val up=seq.takeLast(5).count{it.color==2};val down=5-up;val last=seq.last();val prev=seq[seq.lastIndex-1]
        var score=if(fast>slow)2 else -2
        score+=if(closes.last()>closes[closes.size-3])1 else -1
        score+=if(up>down)1 else if(down>up)-1 else 0
        score+=if(last.color==2)1 else -1
        if(rv>=72)score--;if(rv<=28)score++
        if(last.color==2 && prev.color==1 && last.body>prev.body)score+=2
        if(last.color==1 && prev.color==2 && last.body>prev.body)score-=2
        val dir=when{score>=3->"ВВЕРХ";score<=-3->"ВНИЗ";else->"НЕТ ПРОГНОЗА"}
        val conf=if(dir=="НЕТ ПРОГНОЗА")0 else (50+abs(score)*6).coerceAtMost(85)
        val candleData = seq.mapIndexed { index, candle ->
            "${index + 1}: x=${candle.x}, color=${if (candle.color == 2) "GREEN" else "RED"}, highY=${candle.high}, lowY=${candle.low}, openY=${candle.open}, closeY=${candle.close}, bodyPx=${candle.body}"
        }.joinToString("\n")
        return Summary(seq.size,dir,conf,rv,if(fast>slow)"вверх" else "вниз","балл $score • RSI $rv • EMA5/13 • последние свечи: зелёных $up, красных $down", candleData)
    }
    private fun ema(v:List<Double>,n:Int):Double {val a=2.0/(n+1);var e=v.first();for(i in 1 until v.size)e=v[i]*a+e*(1-a);return e}
    private fun rsi(v:List<Double>):Int {var g=0.0;var loss=0.0;for(i in max(1,v.size-14) until v.size){val z=v[i]-v[i-1];if(z>0)g+=z else loss-=z};if(loss==0.0)return 100;return (100-100/(1+g/loss)).toInt().coerceIn(0,100)}
    private fun empty()=Summary(0,"НЕТ ПРОГНОЗА",0,0,"—","Нет данных изображения","Нет данных изображения")
}
