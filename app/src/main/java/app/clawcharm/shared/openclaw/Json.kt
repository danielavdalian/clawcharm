package app.clawcharm.shared.openclaw

import org.json.JSONArray
import org.json.JSONObject

/** Los objetos de una lista; lo que no lo sea se salta. */
fun JSONArray?.objects(): List<JSONObject> = this?.let { l -> (0 until l.length()).mapNotNull { l.optJSONObject(it) } }.orEmpty()
fun JSONArray?.strings(): List<String> = this?.let { l -> (0 until l.length()).map { l.optString(it) }.filter(String::isNotEmpty) }.orEmpty()
/** La configuración de tu OpenClaw, según la versión. */
fun JSONObject.config(): JSONObject? = optJSONObject("config") ?: optJSONObject("resolved")
/** Lo que esa configuración dice de un agente. */
fun JSONObject.agentEntry(id: String): JSONObject? {
    val a = optJSONObject("agents") ?: return null
    return a.optJSONObject("entries")?.optJSONObject(id) ?: a.optJSONArray("list").objects().firstOrNull { it.optString("id") == id }
}
