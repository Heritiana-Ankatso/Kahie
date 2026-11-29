package app.kahie

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * New-version check against the GitHub releases of the Kahie repository.
 *
 * Privacy (D8, risk R14): the automatic check is **off by default**; the user turns it on in
 * *Settings → Updates* or presses *Check now*. A check sends one anonymous HTTPS request to the
 * GitHub API (no account, no device or note data) and, when an Android release carries an
 * `update.json` asset (written by CI next to the release APK), downloads that small file.
 * Nothing is installed by the app: *Download* opens the release page in the browser, and
 * Android installs the APK as an update because every release is signed with the same key.
 */
object Updates {
    const val PREF_AUTO = "updateCheck"
    private const val PREF_LAST = "updateCheckedAt"
    private const val PREF_SKIPPED = "updateSkipped"
    private const val DAY_MS = 24L * 60 * 60 * 1000
    private const val RELEASES = "https://api.github.com/repos/Heritiana-Ankatso/Kahie/releases?per_page=100"

    /** What the newest Android release offers. */
    data class Release(val versionCode: Long, val versionName: String, val tag: String, val page: String)

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    fun auto(prefs: SharedPreferences) = prefs.getBoolean(PREF_AUTO, false)

    fun installedVersionCode(ctx: Context): Long =
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).longVersionCode

    /** At start-up: check at most once a day, only when the user turned the automatic check on. */
    fun maybeCheck(a: Activity, prefs: SharedPreferences) {
        if (!auto(prefs)) return
        val now = System.currentTimeMillis()
        if (now - prefs.getLong(PREF_LAST, 0L) < DAY_MS) return
        check(a, prefs, manual = false)
    }

    /** `manual`: the user pressed *Check now* (report every outcome, ignore a skipped version). */
    fun check(a: Activity, prefs: SharedPreferences, manual: Boolean) {
        if (manual) Toast.makeText(a, R.string.update_checking, Toast.LENGTH_SHORT).show()
        io.execute {
            val result = runCatching { newest() }
            main.post {
                if (a.isFinishing || a.isDestroyed) return@post
                result.onSuccess { r ->
                    prefs.edit().putLong(PREF_LAST, System.currentTimeMillis()).apply()
                    val installed = installedVersionCode(a)
                    when {
                        r == null || r.versionCode <= installed ->
                            if (manual) Toast.makeText(a, R.string.update_none, Toast.LENGTH_SHORT).show()
                        !manual && prefs.getLong(PREF_SKIPPED, -1L) == r.versionCode -> Unit
                        else -> offer(a, prefs, r)
                    }
                }.onFailure {
                    // Offline is normal for Kahie: stay silent unless the user asked.
                    if (manual) Toast.makeText(a, a.getString(R.string.update_failed), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun offer(a: Activity, prefs: SharedPreferences, r: Release) {
        AlertDialog.Builder(a)
            .setTitle(a.getString(R.string.update_available_title, r.versionName))
            .setMessage(a.getString(R.string.update_available_message, r.tag))
            .setPositiveButton(R.string.update_download) { _, _ ->
                runCatching { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(r.page))) }
            }
            .setNeutralButton(R.string.update_skip) { _, _ -> prefs.edit().putLong(PREF_SKIPPED, r.versionCode).apply() }
            .setNegativeButton(R.string.update_later, null)
            .show()
    }

    /** The newest non-draft `android-v*` release that has an `update.json` asset, or null. */
    private fun newest(): Release? {
        val releases = JSONArray(get(RELEASES, json = true))
        for (i in 0 until releases.length()) {
            val rel = releases.getJSONObject(i)
            if (rel.optBoolean("draft")) continue
            val tag = rel.optString("tag_name")
            if (!tag.startsWith("android-v")) continue
            val assets = rel.optJSONArray("assets") ?: continue
            val manifest = (0 until assets.length()).map { assets.getJSONObject(it) }
                .firstOrNull { it.optString("name") == "update.json" } ?: continue
            return parse(get(manifest.getString("browser_download_url"), json = false), tag, rel.optString("html_url"))
        }
        return null
    }

    /** `update.json`: `{"versionCode": 47, "versionName": "0.1.0", "sha256": "…"}`. */
    fun parse(text: String, tag: String, page: String): Release {
        val o = JSONObject(text)
        return Release(o.getLong("versionCode"), o.optString("versionName", tag), tag, page)
    }

    private fun get(url: String, json: Boolean): String {
        var target = URL(url)
        // GitHub answers asset downloads with a redirect to its CDN (another host).
        repeat(5) {
            val c = target.openConnection() as HttpURLConnection
            c.connectTimeout = 10_000
            c.readTimeout = 15_000
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", "Kahie-Android")
            if (json) c.setRequestProperty("Accept", "application/vnd.github+json")
            try {
                when (val code = c.responseCode) {
                    in 200..299 -> return c.inputStream.use { s -> s.readBytes().toString(Charsets.UTF_8) }
                    301, 302, 303, 307, 308 -> {
                        val next = URL(target, c.getHeaderField("Location") ?: error("redirect without Location"))
                        require(next.protocol == "https") { "insecure redirect" }
                        target = next
                    }
                    else -> error("HTTP $code")
                }
            } finally {
                c.disconnect()
            }
        }
        error("too many redirects")
    }
}
