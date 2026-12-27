package app.binary.overlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.Base64
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max

/** Draws local chart structure over a copy of the captured chart for visual inspection. */
internal object ChartAnnotationRenderer {
    private data class Point(val x:Int,val high:Int,val low:Int,val close:Int)
    fun render(context:Context,chartBase64:String,candleData:String,scan:SetupScanner.Result):String? {
        return try {
            val bytes=Base64.decode(chartBase64,Base64.DEFAULT)
            val source=BitmapFactory.decodeByteArray(bytes,0,bytes.size) ?: return null
            val bitmap=source.copy(Bitmap.Config.ARGB_8888,true)
            source.recycle()
            val points=Regex("""x=(-?\d+), color=(?:GREEN|RED), highY=(-?\d+), lowY=(-?\d+), openY=(-?\d+), closeY=(-?\d+)""")
                .findAll(candleData).mapNotNull { m ->
                    val x=m.groupValues[1].toIntOrNull() ?: return@mapNotNull null
                    val hi=m.groupValues[2].toIntOrNull() ?: return@mapNotNull null
                    val lo=m.groupValues[3].toIntOrNull() ?: return@mapNotNull null
                    val close=m.groupValues[6].toIntOrNull() ?: return@mapNotNull null
                    Point(x,hi,lo,close)
                }.toList()
            if(points.size<4) { bitmap.recycle(); return null }
            val canvas=Canvas(bitmap)
            val maxX=max(1,points.maxOf { it.x }).toFloat()
            val maxY=max(1,points.maxOf { max(it.high,it.low) }).toFloat()
            fun sx(x:Int)=x/maxX*bitmap.width
            fun sy(y:Int)=y/maxY*bitmap.height
            val line=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=Color.CYAN;strokeWidth=max(2f,bitmap.width/500f);style=Paint.Style.STROKE }
            val path=Path()
            points.forEachIndexed { i,p -> if(i==0) path.moveTo(sx(p.x),sy(p.close)) else path.lineTo(sx(p.x),sy(p.close)) }
            canvas.drawPath(path,line)
            val recent=points.takeLast(12)
            val resistance=recent.maxOf { it.high }
            val support=recent.minOf { it.low }
            val level=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=Color.YELLOW;strokeWidth=max(2f,bitmap.width/700f);style=Paint.Style.STROKE;pathEffect=android.graphics.DashPathEffect(floatArrayOf(12f,8f),0f) }
            canvas.drawLine(0f,sy(resistance),bitmap.width.toFloat(),sy(resistance),level)
            canvas.drawLine(0f,sy(support),bitmap.width.toFloat(),sy(support),level)
            val pivotPaint=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=Color.MAGENTA;strokeWidth=max(3f,bitmap.width/450f);style=Paint.Style.STROKE }
            val peaks=points.indices.filter { i -> i>0 && i<points.lastIndex && points[i].high<=points[i-1].high && points[i].high<=points[i+1].high }
            val troughs=points.indices.filter { i -> i>0 && i<points.lastIndex && points[i].low>=points[i-1].low && points[i].low>=points[i+1].low }
            fun connect(indices:List<Int>,useHigh:Boolean) {
                if(indices.size<2) return
                val first=points[indices.first()]; val lastPivot=points[indices.last()]
                canvas.drawLine(sx(first.x),sy(if(useHigh) first.high else first.low),sx(lastPivot.x),sy(if(useHigh) lastPivot.high else lastPivot.low),pivotPaint)
            }
            val patternText=scan.patterns.joinToString(" ").lowercase()
            if(patternText.contains("треугольник") || patternText.contains("клин") || patternText.contains("канал")) {
                connect(peaks.takeLast(4),true)
                connect(troughs.takeLast(4),false)
            }
            if(patternText.contains("двойная вершина") || patternText.contains("голова и плечи")) {
                val selected=peaks.takeLast(if(patternText.contains("голова и плечи")) 3 else 2)
                if(selected.size>=2) {
                    val p=selected.map { points[it] }
                    for(i in 0 until p.lastIndex) canvas.drawLine(sx(p[i].x),sy(p[i].high),sx(p[i+1].x),sy(p[i+1].high),pivotPaint)
                }
            }
            if(patternText.contains("двойное дно") || patternText.contains("перевёрнутая голова")) {
                val selected=troughs.takeLast(if(patternText.contains("перевёрнутая голова")) 3 else 2)
                if(selected.size>=2) {
                    val p=selected.map { points[it] }
                    for(i in 0 until p.lastIndex) canvas.drawLine(sx(p[i].x),sy(p[i].low),sx(p[i+1].x),sy(p[i+1].low),pivotPaint)
                }
            }
            val last=points.last()
            val isBuy=scan.direction=="BUY"; val isSell=scan.direction=="SELL"
            val marker=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=if(isBuy) Color.GREEN else if(isSell) Color.RED else Color.WHITE;strokeWidth=max(4f,bitmap.width/250f);style=Paint.Style.STROKE }
            canvas.drawCircle(sx(last.x),sy(last.close),max(14f,bitmap.width/35f),marker)
            if(points.size>=3) {
                val first=points.first(); val trend=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=Color.MAGENTA;strokeWidth=max(2f,bitmap.width/600f);style=Paint.Style.STROKE }
                canvas.drawLine(sx(first.x),sy(first.close),sx(last.x),sy(last.close),trend)
            }
            val label=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=Color.WHITE;textSize=max(18f,bitmap.width/28f);typeface=android.graphics.Typeface.create("sans-serif",android.graphics.Typeface.BOLD) }
            val title=scan.patterns.joinToString(" • ").ifBlank { "Фигура не подтверждена" }
            val text="ЛОКАЛЬНЫЙ АНАЛИЗ: $title"
            val bg=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=0xCC101820.toInt();style=Paint.Style.FILL }
            val bounds=RectF(8f,8f,bitmap.width-8f,max(52f,label.textSize*2.2f))
            canvas.drawRoundRect(bounds,10f,10f,bg)
            canvas.drawText(text.take(80),18f,label.textSize+10f,label)
            val file=File(context.cacheDir,"binary-chart-annotated.jpg")
            FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.JPEG,90,it) }
            bitmap.recycle()
            file.absolutePath
        } catch (_:Exception) { null }
    }
}
