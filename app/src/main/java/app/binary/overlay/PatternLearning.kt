package app.binary.overlay

import android.content.Context
import org.json.JSONObject

/** Learns only from outcomes the user explicitly marks after a signal expires. */
internal object PatternLearning {
    private const val KEY="pattern_learning"

    fun record(context:Context,patternGroup:String,success:Boolean) {
        val prefs=context.getSharedPreferences("binary_overlay",Context.MODE_PRIVATE)
        val root=read(prefs.getString(KEY,"{}"))
        val keys=patternGroup.split("|").map { it.trim() }.filter { it.isNotBlank() && it!="Без названия" }
        if(keys.isEmpty()) return
        keys.forEach { pattern ->
            val stats=root.optJSONObject(pattern) ?: JSONObject()
            val wins=stats.optInt("wins",0)+(if(success) 1 else 0)
            val losses=stats.optInt("losses",0)+(if(success) 0 else 1)
            root.put(pattern,JSONObject().put("wins",wins).put("losses",losses))
        }
        prefs.edit().putString(KEY,root.toString()).putString("last_feedback_pattern",patternGroup).apply()
    }

    fun adjustment(context:Context,pattern:String):Int {
        val root=read(context.getSharedPreferences("binary_overlay",Context.MODE_PRIVATE).getString(KEY,"{}"))
        val stats=root.optJSONObject(pattern) ?: return 0
        val wins=stats.optInt("wins",0); val losses=stats.optInt("losses",0)
        if(wins+losses<8) return 0
        val rate=(wins+2.0)/(wins+losses+4.0)
        return when { rate>=0.65 -> 1; rate<=0.35 -> -1; else -> 0 }
    }

    fun stats(context:Context,patternGroup:String):String {
        val root=read(context.getSharedPreferences("binary_overlay",Context.MODE_PRIVATE).getString(KEY,"{}"))
        val keys=patternGroup.split("|").map { it.trim() }.filter { it.isNotBlank() && it!="Без названия" }
        var wins=0; var losses=0
        keys.forEach { key -> val item=root.optJSONObject(key); wins+=item?.optInt("wins",0) ?: 0; losses+=item?.optInt("losses",0) ?: 0 }
        return if(wins+losses==0) "пока нет обучающих примеров" else "успехов "+wins+" / ошибок "+losses
    }

    private fun read(raw:String?):JSONObject = try { JSONObject(raw ?: "{}") } catch (_:Exception) { JSONObject() }
}
