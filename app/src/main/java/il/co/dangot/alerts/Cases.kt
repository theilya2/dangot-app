package il.co.dangot.alerts

import android.content.Context
import android.content.Intent
import android.net.Uri
import org.json.JSONObject

/** Case details the work diary can attach to an alert, and the Waze button. */
object Cases {
    fun details(d: JSONObject): String {
        val lines = ArrayList<String>()
        val caseId = d.optString("caseId", ""); val product = d.optString("product", "")
        val top = listOf(if (caseId.isNotBlank()) "קריאה $caseId" else "", product).filter { it.isNotBlank() }
        if (top.isNotEmpty()) lines.add(top.joinToString(" · "))
        d.optString("customer", "").takeIf { it.isNotBlank() }?.let { lines.add("👤 $it") }
        d.optString("address", "").takeIf { it.isNotBlank() }?.let { lines.add("📍 $it") }
        return lines.joinToString("\n")
    }

    /** Opens Waze navigation to the address (Waze app if installed, else the browser). */
    fun waze(ctx: Context, address: String) {
        val uri = Uri.parse("https://waze.com/ul?q=" + Uri.encode(address) + "&navigate=yes")
        try {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {}
    }
}
