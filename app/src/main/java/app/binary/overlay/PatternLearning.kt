package app.binary.overlay

import android.content.Context
import org.json.JSONObject

/** Learns only from outcomes the user explicitly marks after a signal expires. */
internal object PatternLearning {
    private const val KEY="pattern_learning"
    fun record(context:Context,pattern:String,success:Boolean) {
        val prefs=context.getSharedPreferences("binary_overlay",Context.MODE_PRIVATE)
        val root=try { JSONObject(prefs.getString(KEY,"{}") ?: "{}") } catch (_:Exception) { JSONObject() }
        val stats=root.optJSONObject(pattern) ?: JSONObject()
        val wins=stats.optInt("wins",0)+(if(success) 1 else 0)
        val losses=stats.optInt("losses",0)+(if(success) 0 else 1)
        root.put(pattern,JSONObject().put("wins",wins).put("losses",losses))
        prefs.edit().putString(KEY,root.toString()).putString("last_feedback_pattern",pattern).apply()
    }
    fun adjustment(context:Context,pattern:String):Int {
        val root=try { JSONObject(context.getSharedPreferences("binary_overlay",Context.MODE_PRIVATE).getString(KEY,"{}") ?: "{}") } catch (_:Exception) { JSONObject() }
        val stats=root.optJSONObject(pattern) ?: return 0
        val wins=stats.optInt("wins",0); val losses=stats.optInt("losses",0)
        if(wins+losses<8) return 0
        val rate=(wins+2.0)/(wins+losses+4.0)
        return when { rate>=0.65 -> 1; rate<=0.35 -> -1; else -> 0 }
    }
    fun stats(context:Context,pattern:String):String {
        val root=try { JSONObject(context.getSharedPreferences("binary_overlay",Context.MODE_PRIVATE).getString(KEY,"{}") ?: "{}") } catch (_:Exception) { JSONObject() }
        val item=root.optJSONObject(pattern) ?: return "пока нет обучающих примеров"
        return "успехов "+item.optInt("wins",0)+" / ошибок "+item.optInt("losses",0)
    }
}
