package il.co.dangot.alerts

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.util.Base64
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Expense forms the technicians send from the app, and the monthly Excel report.
 * Firebase:
 *   /expenses/<tech>/<id>      = {name, vehicle, amount, reason, ts, month "yyyy-MM", photo: true/false}
 *   /expensePhotos/<tech>/<id> = base64 JPEG (kept apart so lists stay light)
 */
object Expenses {
    private const val MAX_SIDE = 1600
    private const val QUALITY = 70

    data class Item(val tech: String, val id: String, val o: JSONObject)

    fun monthKey(ts: Long): String = SimpleDateFormat("yyyy-MM", Locale.US).format(Date(ts))

    fun monthLabel(key: String): String {
        val p = key.split("-")
        return if (p.size == 2) "${p[1]}/${p[0]}" else key
    }

    /** This month and the 11 before it, newest first. */
    fun lastMonths(n: Int = 12): List<String> {
        val c = Calendar.getInstance()
        return (0 until n).map {
            val k = monthKey(c.timeInMillis); c.add(Calendar.MONTH, -1); k
        }
    }

    /** Reads a photo (camera or gallery), turns it upright, shrinks it and returns JPEG bytes. */
    fun preparePhoto(ctx: Context, uri: Uri): ByteArray? = try {
        val cr = ctx.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        val bmp0 = cr.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: throw IllegalStateException("no image")
        val rotation = try {
            cr.openInputStream(uri)?.use {
                when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
        } catch (_: Exception) { 0f }
        val scale = MAX_SIDE.toFloat() / max(bmp0.width, bmp0.height)
        val m = Matrix()
        if (scale < 1f) m.postScale(scale, scale)
        if (rotation != 0f) m.postRotate(rotation)
        val bmp = if (m.isIdentity) bmp0 else Bitmap.createBitmap(bmp0, 0, 0, bmp0.width, bmp0.height, m, true)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)
        out.toByteArray()
    } catch (_: Exception) { null }

    /** Saves one form. Blocking: call from a background thread. */
    fun submit(tech: String, vehicle: String, amount: Double, reason: String, photo: ByteArray?): Boolean {
        val now = System.currentTimeMillis()
        val id = "e$now"
        if (photo != null) {
            val ok = Api.putRaw(Api.url("expensePhotos", tech, id),
                JSONObject.quote(Base64.encodeToString(photo, Base64.NO_WRAP)))
            if (!ok) return false
        }
        val o = JSONObject()
            .put("name", tech).put("vehicle", vehicle).put("amount", amount).put("reason", reason)
            .put("ts", now).put("month", monthKey(now)).put("photo", photo != null)
        val ok = Api.put(Api.url("expenses", tech, id), o)
        if (!ok && photo != null) Api.delete(Api.url("expensePhotos", tech, id))
        return ok
    }

    fun delete(tech: String, id: String): Boolean {
        val ok = Api.delete(Api.url("expenses", tech, id))
        if (ok) Api.delete(Api.url("expensePhotos", tech, id))
        return ok
    }

    /** One technician's forms for a month, oldest first. Blocking. */
    fun list(tech: String, month: String): List<Item> {
        val o = Api.getObj(Api.url("expenses", tech)) ?: return emptyList()
        val out = ArrayList<Item>()
        val keys = o.keys()
        while (keys.hasNext()) {
            val k = keys.next(); val e = o.optJSONObject(k) ?: continue
            val m = e.optString("month", "").ifBlank { monthKey(e.optLong("ts", 0L)) }
            if (m == month) out.add(Item(tech, k, e))
        }
        out.sortBy { it.o.optLong("ts", 0L) }
        return out
    }

    fun photo(tech: String, id: String): ByteArray? = try {
        Api.get(Api.url("expensePhotos", tech, id))?.let {
            Base64.decode(it.trim().removeSurrounding("\""), Base64.DEFAULT)
        }
    } catch (_: Exception) { null }

    /**
     * Builds the month's report: one sheet per technician who sent something, one row per form,
     * the photo in its row. Blocking. Returns the file and the number of forms, or null on failure.
     */
    fun buildReport(ctx: Context, month: String, progress: (String) -> Unit): Pair<File, Int>? {
        val df = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.US)
        val sheets = ArrayList<XlsxWriter.Sheet>()
        var count = 0
        for (tech in Const.TECHS) {
            if (tech == Const.MANAGER) continue
            val items = list(tech, month)
            if (items.isEmpty()) continue
            val sheet = XlsxWriter.Sheet(tech)
            for (it in items) {
                count++
                progress("מוריד $count…")
                val e = it.o
                var bytes: ByteArray? = null; var w = 0; var h = 0
                if (e.optBoolean("photo", false)) {
                    bytes = photo(tech, it.id)
                    if (bytes != null) {
                        val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, b)
                        w = b.outWidth; h = b.outHeight
                        if (w <= 0 || h <= 0) bytes = null
                    }
                }
                sheet.rows.add(XlsxWriter.Row(
                    df.format(Date(e.optLong("ts", 0L))),
                    e.optString("name", tech), e.optString("vehicle", ""),
                    e.optDouble("amount", 0.0), e.optString("reason", ""), bytes, w, h))
            }
            sheets.add(sheet)
        }
        if (sheets.isEmpty()) sheets.add(XlsxWriter.Sheet("אין הוצאות"))
        return try {
            val dir = File(ctx.cacheDir, "reports"); dir.mkdirs()
            dir.listFiles()?.forEach { it.delete() }
            val f = File(dir, "הוצאות טכנאים ${month}.xlsx")
            f.outputStream().use { XlsxWriter.write(sheets, it) }
            f to count
        } catch (_: Exception) { null }
    }

    fun formatAmount(a: Double): String =
        if (a == a.roundToInt().toDouble()) "${a.roundToInt()} ₪" else String.format(Locale.US, "%.2f ₪", a)
}
