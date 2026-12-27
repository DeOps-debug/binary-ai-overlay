package app.binary.overlay

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * Lightweight on-device online learner.
 * It learns from the direction the chart actually moved by the selected expiry,
 * not from the model's own confidence. This is a movement proxy, not broker settlement.
 */
internal object OnlineOutcomeLearner {
    private const val PREFS="binary_overlay"
    private const val MODEL_KEY="online_outcome_model"
    private const val PENDING_KEY="pending_auto_outcome"
    private const val FEATURE_COUNT=6
    private const val MIN_CALIBRATION_SAMPLES=30

    data class Outcome(val success:Boolean?,val patterns:String,val deltaY:Int,val total:Int,val wins:Int,val losses:Int)

    fun arm(
        context:Context,
        direction:String,
        baseConfidence:Int,
        local:SetupScanner.Result,
        timeframe:String,
        expiryText:String,
        candleData:String
    ):Boolean {
        val prefs=context.getSharedPreferences(PREFS,Context.MODE_PRIVATE)
        val old=try { JSONObject(prefs.getString(PENDING_KEY,"{}") ?: "{}") } catch (_:Exception) { JSONObject() }
        if(old.optLong("expiryAt",0L)>System.currentTimeMillis()) return false
        val closeY=lastCloseY(candleData) ?: return false
        val features=features(direction,baseConfidence,local)
        val expiryMs=parseDuration(expiryText).takeIf { it>0L } ?: parseDuration(timeframe).takeIf { it>0L } ?: 60_000L
        val pending=JSONObject()
            .put("direction",direction)
            .put("entryCloseY",closeY)
            .put("expiryAt",System.currentTimeMillis()+expiryMs)
            .put("features",JSONArray(features.toList()))
            .put("patterns",local.patterns.joinToString("|"))
            .put("armedAt",System.currentTimeMillis())
        prefs.edit().putString(PENDING_KEY,pending.toString()).apply()
        return true
    }

    /** Called automatically whenever a fresh screen frame has been parsed. */
    fun onFrame(context:Context,candleData:String,now:Long=System.currentTimeMillis()):Outcome? {
        val prefs=context.getSharedPreferences(PREFS,Context.MODE_PRIVATE)
        val pending=try { JSONObject(prefs.getString(PENDING_KEY,"{}") ?: "{}") } catch (_:Exception) { JSONObject() }
        val expiryAt=pending.optLong("expiryAt",0L)
        if(expiryAt<=0L || now<expiryAt) return null
        val currentY=lastCloseY(candleData) ?: return null
        val entryY=pending.optInt("entryCloseY",currentY)
        val delta=entryY-currentY // positive means price moved upward on the chart
        val direction=pending.optString("direction","WAIT")
        val success=when {
            kotlin.math.abs(delta)<=2 -> null
            direction=="BUY" -> delta>0
            direction=="SELL" -> delta<0
            else -> null
        }
        val patternGroup=pending.optString("patterns","")
        prefs.edit().remove(PENDING_KEY).apply()
        if(success!=null) {
            val array=pending.optJSONArray("features") ?: JSONArray()
            val x=DoubleArray(FEATURE_COUNT) { i -> array.optDouble(i,0.0) }
            train(context,x,success)
        }
        val state=readModel(prefs.getString(MODEL_KEY,null))
        prefs.edit().putString("last_auto_training_result",when(success){true->"WIN";false->"LOSS";null->"NEUTRAL"}).apply()
        return Outcome(success,patternGroup,delta,state.samples,state.wins,state.losses)
    }

    fun calibratedMovementPercent(context:Context,direction:String,baseConfidence:Int,local:SetupScanner.Result):Int? {
        val prefs=context.getSharedPreferences(PREFS,Context.MODE_PRIVATE)
        val model=readModel(prefs.getString(MODEL_KEY,null))
        if(model.samples<MIN_CALIBRATION_SAMPLES || model.wins<5 || model.losses<5) return null
        val p=sigmoid(dot(model.weights,features(direction,baseConfidence,local)))
        return (p*100.0).toInt().coerceIn(1,99)
    }

    fun status(context:Context):String {
        val prefs=context.getSharedPreferences(PREFS,Context.MODE_PRIVATE)
        val model=readModel(prefs.getString(MODEL_KEY,null))
        val pending=try { JSONObject(prefs.getString(PENDING_KEY,"{}") ?: "{}").optLong("expiryAt",0L) } catch (_:Exception) { 0L }
        val pendingText=if(pending>System.currentTimeMillis()) " • ожидается автоматическая проверка" else ""
        val calibration=if(model.samples>=MIN_CALIBRATION_SAMPLES && model.wins>=5 && model.losses>=5) " • калибровка доступна" else " • калибровка набирает выборку"
        return "Автообучение на устройстве: ${model.samples} исходов (успех ${model.wins}, неуспех ${model.losses})$calibration$pendingText"
    }

    private data class Model(val weights:DoubleArray,val samples:Int,val wins:Int,val losses:Int)

    private fun train(context:Context,x:DoubleArray,success:Boolean) {
        val prefs=context.getSharedPreferences(PREFS,Context.MODE_PRIVATE)
        val old=readModel(prefs.getString(MODEL_KEY,null))
        val w=old.weights.copyOf()
        val target=if(success) 1.0 else 0.0
        // A few conservative online SGD passes over the new labelled observation.
        repeat(24) {
            val error=sigmoid(dot(w,x))-target
            for(i in w.indices) {
                val regularization=if(i==0) 0.0 else 0.002*w[i]
                w[i]=(w[i]-0.045*(error*x[i]+regularization)).coerceIn(-4.0,4.0)
            }
        }
        val wins=old.wins+(if(success)1 else 0)
        val losses=old.losses+(if(success)0 else 1)
        val json=JSONObject().put("weights",JSONArray().apply { w.forEach { put(it) } })
            .put("samples",old.samples+1).put("wins",wins).put("losses",losses)
        prefs.edit().putString(MODEL_KEY,json.toString()).apply()
    }

    private fun readModel(raw:String?):Model {
        val j=try { JSONObject(raw ?: "{}") } catch (_:Exception) { JSONObject() }
        val arr=j.optJSONArray("weights")
        val w=DoubleArray(FEATURE_COUNT) { i -> arr?.optDouble(i,0.0) ?: 0.0 }
        return Model(w,j.optInt("samples",0),j.optInt("wins",0),j.optInt("losses",0))
    }

    private fun features(direction:String,confidence:Int,local:SetupScanner.Result):DoubleArray {
        val sign=if(direction=="SELL") -1.0 else 1.0
        val alignedScore=(local.score/10.0*sign).coerceIn(-1.0,1.0)
        val trendAlignment=when {
            local.regime.contains("восход") -> sign
            local.regime.contains("нисход") -> -sign
            else -> 0.0
        }
        return doubleArrayOf(
            1.0,
            ((confidence.coerceIn(0,100)-50)/50.0).coerceIn(-1.0,1.0),
            alignedScore,
            (local.patterns.size/4.0).coerceIn(0.0,1.0),
            trendAlignment,
            ((local.confidence-50)/40.0).coerceIn(-1.0,1.0)
        )
    }

    private fun lastCloseY(candleData:String):Int? =
        Regex("""closeY=(-?\d+)""").findAll(candleData).lastOrNull()?.groupValues?.getOrNull(1)?.toIntOrNull()

    private fun parseDuration(raw:String):Long {
        val s=raw.lowercase().replace(",",".")
        val match=Regex("""(\d+)\s*(s|sec|секунд[аыу]?|сек|m|min|минут[аыу]?|мин|h|час[аыу]?|ч)""").find(s)
        if(match!=null) {
            val n=match.groupValues[1].toLongOrNull() ?: return 0L
            val unit=match.groupValues[2]
            val factor=when {
                unit=="s" || unit=="sec" || unit.startsWith("сек") -> 1_000L
                unit=="m" || unit=="min" || unit.startsWith("мин") -> 60_000L
                else -> 3_600_000L
            }
            return (n*factor).coerceIn(5_000L,86_400_000L)
        }
        return 0L
    }

    private fun dot(a:DoubleArray,b:DoubleArray):Double = a.indices.sumOf { a[it]*b[it] }
    private fun sigmoid(x:Double):Double = 1.0/(1.0+exp(-x.coerceIn(-20.0,20.0)))
}
