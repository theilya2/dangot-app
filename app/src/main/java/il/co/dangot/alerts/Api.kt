package il.co.dangot.alerts

import android.net.Uri
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Small blocking helpers for the Firebase REST API. Call from a background thread. */
object Api {
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    private val JSON = "application/json".toMediaType()

    fun url(vararg parts: String) = Const.DB + "/" + parts.joinToString("/") { Uri.encode(it) } + ".json"

    fun get(url: String): String? = try {
        client.newCall(Request.Builder().url(url).build()).execute().use { r ->
            val b = r.body?.string()
            if (r.isSuccessful && !b.isNullOrBlank() && b.trim() != "null") b else null
        }
    } catch (_: Exception) { null }

    fun getObj(url: String): JSONObject? = try { get(url)?.let { JSONObject(it) } } catch (_: Exception) { null }

    private fun send(b: Request.Builder): Boolean = try {
        client.newCall(b.build()).execute().use { it.isSuccessful }
    } catch (_: Exception) { false }

    fun put(url: String, o: JSONObject) = send(Request.Builder().url(url).put(o.toString().toRequestBody(JSON)))
    /** PUT a raw JSON value (e.g. a quoted string). */
    fun putRaw(url: String, json: String) = send(Request.Builder().url(url).put(json.toRequestBody(JSON)))
    fun patch(url: String, o: JSONObject) = send(Request.Builder().url(url).patch(o.toString().toRequestBody(JSON)))
    fun delete(url: String) = send(Request.Builder().url(url).delete())
}
