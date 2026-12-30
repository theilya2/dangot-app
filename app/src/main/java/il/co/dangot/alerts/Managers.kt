package il.co.dangot.alerts

import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Manager accounts. The main manager ("מנהל ראשי") logs in with the password from the GitHub secret
 * MANAGER_PASSWORD (only its SHA-256 is in the app). The main manager creates the other manager users here;
 * each one is stored in Firebase /mgrUsers/<name> as a salted PBKDF2 hash, never the password itself.
 * Blocking calls: run off the main thread.
 */
object Managers {
    const val ADMIN = "מנהל ראשי"
    private const val ITER = 20000

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    fun sha256(s: String): String = hex(MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8)))

    fun pbkdf2(pass: String, salt: String): String {
        val spec = PBEKeySpec(pass.toCharArray(), salt.toByteArray(Charsets.UTF_8), ITER, 256)
        return hex(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).encoded)
    }

    private fun newSalt(): String { val b = ByteArray(16); SecureRandom().nextBytes(b); return hex(b) }

    fun adminConfigured() = BuildConfig.MANAGER_PASS_SHA256.isNotBlank()

    fun checkAdmin(pass: String) = adminConfigured() && sha256(pass).equals(BuildConfig.MANAGER_PASS_SHA256, ignoreCase = true)

    /** null = no network / Firebase not reachable. */
    fun check(user: String, pass: String): Boolean? {
        val raw = Api.get(Api.url("mgrUsers", user))
        if (raw == null) return if (exists(user) == null) null else false
        val o = try { JSONObject(raw) } catch (_: Exception) { return false }
        val salt = o.optString("salt", ""); val hash = o.optString("hash", "")
        if (salt.isBlank() || hash.isBlank()) return false
        return pbkdf2(pass, salt).equals(hash, ignoreCase = true)
    }

    /** true / false, or null when Firebase can't be reached. */
    fun exists(user: String): Boolean? {
        val r = try {
            Api.client.newCall(okhttp3.Request.Builder().url(Api.url("mgrUsers", user)).build()).execute().use {
                if (!it.isSuccessful) return null
                it.body?.string()?.trim()
            }
        } catch (_: Exception) { return null }
        return !(r.isNullOrBlank() || r == "null")
    }

    fun add(user: String, pass: String): Boolean {
        val salt = newSalt()
        return Api.put(Api.url("mgrUsers", user),
            JSONObject().put("salt", salt).put("hash", pbkdf2(pass, salt)).put("at", System.currentTimeMillis()))
    }

    fun remove(user: String) = Api.delete(Api.url("mgrUsers", user))

    fun list(): List<Pair<String, Long>> {
        val o = Api.getObj(Api.url("mgrUsers")) ?: return emptyList()
        val out = ArrayList<Pair<String, Long>>()
        val keys = o.keys()
        while (keys.hasNext()) { val k = keys.next(); out.add(k to (o.optJSONObject(k)?.optLong("at", 0L) ?: 0L)) }
        return out.sortedBy { it.first }
    }

    /** Firebase keys can't hold . # $ [ ] / */
    fun validName(n: String) = n.isNotBlank() && n.length <= 30 && n != ADMIN && n != Const.MANAGER &&
        !n.any { it in ".#$[]/" }
}
