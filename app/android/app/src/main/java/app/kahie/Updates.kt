package app.kahie

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.format.Formatter
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Updates from the GitHub releases of the Kahie repository, the way other apps update:
 *
 * - **Check**: when the app opens or comes back, at most once a day, if the user said yes
 *   (Kahie asks once, in a banner from the second launch on, so the first run stays
 *   prompt-free, P1-37),
 *   or whenever they press *Check now*. A check is one anonymous HTTPS request to the GitHub
 *   API plus the release's small `update.json`: no account, no device or note data.
 * - **Offer**: the new version, its download size and what changed (the release notes).
 * - **Download inside the app**, with progress. When the release has a patch from the
 *   installed version (`update.json` → `patches`, made by `ci/delta.py`), only the patch is
 *   downloaded (about 1 % of the APK) and the new APK is rebuilt from the installed one
 *   ([Delta]); if anything goes wrong, the full APK is downloaded instead.
 * - **Check the file**: its SHA-256 must be the one in `update.json`, and it must be Kahie,
 *   the announced version, signed with the installed app's key.
 * - **Install** with Android's package installer: one confirmation, notes kept. The first
 *   time, Android needs the user to let Kahie install apps; Kahie explains, opens that
 *   setting and carries on when the user comes back.
 */
object Updates {
    const val PREF_AUTO = "updateCheck"
    private const val PREF_ASKED = "updateCheckAsked"
    private const val PREF_LAST = "updateCheckedAt"
    private const val PREF_SKIPPED = "updateSkipped"
    private const val PREF_RAN = "lastRunVersionCode"
    private const val DAY_MS = 24L * 60 * 60 * 1000
    private const val RELEASES = "https://api.github.com/repos/Heritiana-Ankatso/Kahie/releases?per_page=100"
    const val ACTION_INSTALL_STATUS = "app.kahie.action.UPDATE_INSTALL_STATUS"
    private const val EXTRA_PAGE = "app.kahie.extra.RELEASE_PAGE"

    /** A patch that rebuilds the release APK from the APK of [fromVersionCode]. */
    data class Patch(val fromVersionCode: Long, val url: String, val size: Long, val sha256: String)

    /** What the newest Android release offers. */
    data class Release(
        val versionCode: Long,
        val versionName: String,
        val tag: String,
        val page: String,
        val notes: String = "",
        val apkUrl: String? = null,
        val apkSize: Long = 0,
        val sha256: String? = null,
        val patches: List<Patch> = emptyList(),
    ) {
        /** The patch from [installed], if this release has one. */
        fun patchFrom(installed: Long) = patches.firstOrNull { it.fromVersionCode == installed && it.size > 0 }
    }

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    /** A check, question, offer, download or install is on screen or running. */
    private var busy = false
    private var downloading = false
    /** The first launch ever: no question then (P1-37). */
    private var firstRun = false
    /** A checked APK waiting for the "install unknown apps" permission. */
    private var waiting: Pair<File, Release>? = null

    fun auto(prefs: SharedPreferences) = prefs.getBoolean(PREF_AUTO, false)

    fun installedVersionCode(ctx: Context): Long =
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).longVersionCode

    private fun dir(ctx: Context) = File(ctx.cacheDir, "updates")

    /** In `onCreate`: "updated" notice after an update, and removal of old downloads. */
    fun onLaunch(a: Activity, prefs: SharedPreferences, firstRun: Boolean) {
        this.firstRun = firstRun
        if (waiting == null && !downloading) busy = false // dialogs of an earlier activity are gone
        val installed = installedVersionCode(a)
        val ran = prefs.getLong(PREF_RAN, 0L)
        if (ran != installed) {
            if (ran in 1 until installed) {
                val name = runCatching { a.packageManager.getPackageInfo(a.packageName, 0).versionName }.getOrNull()
                Toast.makeText(a, a.getString(R.string.update_done, name ?: installed.toString()), Toast.LENGTH_LONG).show()
            }
            prefs.edit().putLong(PREF_RAN, installed).apply()
        }
        if (waiting == null && !busy) { val d = dir(a); io.execute { d.deleteRecursively() } }
    }

    /**
     * In `onResume`: finish an install that waited for the permission, ask once, or check.
     * [ask] shows the question (a banner that never blocks writing) with a yes and a no
     * action, and returns false when it cannot show it now.
     */
    fun onResume(a: Activity, prefs: SharedPreferences, ask: (yes: () -> Unit, no: () -> Unit) -> Boolean) {
        waiting?.let { (file, r) ->
            waiting = null
            if (a.packageManager.canRequestPackageInstalls()) install(a, file, r)
            else { busy = false; Toast.makeText(a, R.string.update_permission_missing, Toast.LENGTH_LONG).show() }
            return
        }
        if (busy) return
        if (!prefs.getBoolean(PREF_ASKED, false)) {
            if (auto(prefs)) {
                prefs.edit().putBoolean(PREF_ASKED, true).apply()
            } else {
                // Not at the first launch (P1-37), and once per process: unanswered, it comes back next time.
                if (!firstRun && !askedNow) {
                    askedNow = ask({ answer(a, prefs, true) }, { answer(a, prefs, false) })
                }
                return
            }
        }
        maybeCheck(a, prefs)
    }

    private var askedNow = false

    private fun answer(a: Activity, prefs: SharedPreferences, yes: Boolean) {
        prefs.edit().putBoolean(PREF_ASKED, true).putBoolean(PREF_AUTO, yes).apply()
        if (yes && !a.isFinishing) check(a, prefs, manual = false)
    }

    /** At most once a day, only when the user turned the automatic check on. */
    fun maybeCheck(a: Activity, prefs: SharedPreferences) {
        if (!auto(prefs) || busy) return
        val now = System.currentTimeMillis()
        if (now - prefs.getLong(PREF_LAST, 0L) < DAY_MS) return
        check(a, prefs, manual = false)
    }

    /** `manual`: the user pressed *Check now* (report every outcome, ignore a skipped version). */
    fun check(a: Activity, prefs: SharedPreferences, manual: Boolean) {
        if (busy) return
        busy = true
        if (manual) Toast.makeText(a, R.string.update_checking, Toast.LENGTH_SHORT).show()
        io.execute {
            val result = runCatching { newest() }
            main.post {
                busy = false
                if (a.isFinishing || a.isDestroyed) return@post
                result.onSuccess { r ->
                    prefs.edit().putLong(PREF_LAST, System.currentTimeMillis()).apply()
                    val installed = installedVersionCode(a)
                    when {
                        r == null || r.versionCode <= installed ->
                            if (manual) Toast.makeText(a, R.string.update_none, Toast.LENGTH_SHORT).show()
                        !manual && prefs.getLong(PREF_SKIPPED, -1L) == r.versionCode -> Unit
                        else -> offer(a, prefs, r, installed)
                    }
                }.onFailure {
                    // Offline is normal for Kahie: stay silent unless the user asked.
                    if (manual) Toast.makeText(a, a.getString(R.string.update_failed), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun offer(a: Activity, prefs: SharedPreferences, r: Release, installed: Long) {
        val patch = r.patchFrom(installed)
        val size = patch?.size ?: r.apkSize
        val sizeText = if (size > 0) a.getString(R.string.update_size, Formatter.formatShortFileSize(a, size)) else ""
        val notes = r.notes.ifBlank { a.getString(R.string.update_no_notes) }
        busy = true
        val b = AlertDialog.Builder(a)
            .setTitle(a.getString(R.string.update_available_title, r.versionName))
            .setView(notesView(a, a.getString(R.string.update_available_message, sizeText, notes).trim()))
            .setNegativeButton(R.string.update_later, null)
            .setNeutralButton(R.string.update_skip) { _, _ -> prefs.edit().putLong(PREF_SKIPPED, r.versionCode).apply() }
            .setOnDismissListener { if (!downloading) busy = false }
        if (r.apkUrl != null && r.sha256 != null) {
            b.setPositiveButton(R.string.update_install) { _, _ -> download(a, r, installed) }
        } else {
            // A release without its APK digest: only its page can be offered.
            b.setPositiveButton(R.string.update_open_page) { _, _ -> openPage(a, r.page) }
        }
        b.show()
    }

    /**
     * The offer's text in a scroll area capped at 55% of the window height, so long release
     * notes scroll inside the dialog and Update / Later always stay on screen.
     */
    private fun notesView(a: Activity, text: String): android.view.View {
        val d = a.resources.displayMetrics
        val maxH = (d.heightPixels * 0.55f).toInt()
        val tv = android.widget.TextView(a).apply {
            this.text = text
            setTextAppearance(android.R.style.TextAppearance_Material_Subhead)
            setTextColor(a.getColor(R.color.kahie_on_surface_muted))
            setTextIsSelectable(true)
        }
        val pad = (24 * d.density).toInt()
        return object : android.widget.ScrollView(a) {
            override fun onMeasure(w: Int, h: Int) {
                super.onMeasure(w, android.view.View.MeasureSpec.makeMeasureSpec(maxH, android.view.View.MeasureSpec.AT_MOST))
            }
        }.apply {
            setPadding(pad, (8 * d.density).toInt(), pad, 0)
            clipToPadding = false
            addView(tv)
        }
    }

    private fun openPage(a: Activity, page: String) {
        runCatching { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(page))) }
    }

    /** Download (patch first, else the full APK) with a progress dialog, check, then install. */
    private fun download(a: Activity, r: Release, installed: Long) {
        busy = true
        downloading = true
        val cancelled = AtomicBoolean(false)
        val pad = (16 * a.resources.displayMetrics.density).toInt()
        val label = TextView(a).apply { text = a.getString(R.string.update_downloading, r.versionName) }
        val bar = ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000; isIndeterminate = true }
        val amount = TextView(a)
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad * 3 / 2, pad, pad * 3 / 2, 0)
            addView(label)
            addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(amount)
        }
        val dialog = AlertDialog.Builder(a)
            .setTitle(a.getString(R.string.update_available_title, r.versionName))
            .setView(box)
            .setCancelable(false)
            .setNegativeButton(android.R.string.cancel) { _, _ -> cancelled.set(true) }
            .show()

        fun progress(text: Int, done: Long, total: Long) = main.post {
            label.text = a.getString(text, r.versionName)
            if (total > 0) {
                bar.isIndeterminate = false
                bar.progress = (1000 * done / total).toInt().coerceIn(0, 1000)
                amount.text = a.getString(
                    R.string.update_progress,
                    Formatter.formatShortFileSize(a, done), Formatter.formatShortFileSize(a, total),
                )
            } else {
                bar.isIndeterminate = true
                amount.text = ""
            }
        }

        val source = File(a.applicationInfo.sourceDir)
        val d = dir(a)
        io.execute {
            val result = runCatching {
                d.deleteRecursively()
                d.mkdirs()
                val out = File(d, "kahie-${r.versionCode}.apk")
                val patch = r.patchFrom(installed)
                val rebuilt = patch != null && runCatching {
                    val p = File(d, "update.patch")
                    fetch(patch.url, p, patch.size, cancelled) { done -> progress(R.string.update_downloading, done, patch.size) }
                    if (sha256(p) != patch.sha256) throw IOException("patch digest")
                    progress(R.string.update_preparing, 0, 0)
                    Delta.apply(source, p, out)
                    p.delete()
                    sha256(out) == r.sha256
                }.getOrElse { if (cancelled.get()) throw it else false }
                if (!rebuilt) {
                    // No patch for this version, or it did not give the published file.
                    val text = if (patch != null) R.string.update_downloading_full else R.string.update_downloading
                    fetch(r.apkUrl!!, out, r.apkSize, cancelled) { done -> progress(text, done, r.apkSize) }
                    progress(R.string.update_verifying, 0, 0)
                    if (sha256(out) != r.sha256) throw IOException("the downloaded file is not the published one")
                }
                verifyApk(a, out, r)
                out
            }
            main.post {
                downloading = false
                runCatching { dialog.dismiss() }
                if (a.isFinishing || a.isDestroyed) { busy = false; return@post }
                result.onSuccess { install(a, it, r) }.onFailure {
                    busy = false
                    io.execute { d.deleteRecursively() }
                    if (!cancelled.get()) failed(a, r.versionName, r.page, a.getString(R.string.update_download_failed))
                }
            }
        }
    }

    private fun failed(a: Activity, versionName: String?, page: String?, message: String) {
        val b = AlertDialog.Builder(a)
            .setMessage(message)
            .setNegativeButton(R.string.update_close, null)
        if (versionName != null) b.setTitle(a.getString(R.string.update_available_title, versionName))
        if (page != null) b.setPositiveButton(R.string.update_open_page) { _, _ -> openPage(a, page) }
        b.show()
    }

    /** The file must be Kahie, the announced version, signed with the installed app's key. */
    private fun verifyApk(ctx: Context, apk: File, r: Release) {
        val pm = ctx.packageManager
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        val got = pm.getPackageArchiveInfo(apk.path, flags) ?: throw IOException("not an APK")
        if (got.packageName != ctx.packageName) throw IOException("another app")
        if (got.longVersionCode != r.versionCode) throw IOException("another version")
        val mine = signers(pm.getPackageInfo(ctx.packageName, flags))
        if (mine.isEmpty() || signers(got) != mine) throw IOException("signed with another key")
    }

    private fun signers(p: PackageInfo): Set<String> =
        p.signingInfo?.apkContentsSigners.orEmpty()
            .map { s -> hex(MessageDigest.getInstance("SHA-256").digest(s.toByteArray())) }.toSet()

    private fun install(a: Activity, apk: File, r: Release) {
        if (!a.packageManager.canRequestPackageInstalls()) {
            busy = true
            AlertDialog.Builder(a)
                .setTitle(R.string.update_permission_title)
                .setMessage(R.string.update_permission_message)
                .setPositiveButton(R.string.update_permission_open) { _, _ ->
                    waiting = apk to r
                    val ok = runCatching {
                        a.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${a.packageName}")))
                    }.isSuccess
                    if (!ok) {
                        waiting = null
                        busy = false
                        failed(a, r.versionName, r.page, a.getString(R.string.update_install_failed, ""))
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .setOnDismissListener { if (waiting == null) busy = false }
                .show()
            return
        }
        busy = true
        io.execute {
            val result = runCatching {
                val installer = a.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                    setAppPackageName(a.packageName)
                    setSize(apk.length())
                }
                val id = installer.createSession(params)
                installer.openSession(id).use { s ->
                    s.openWrite("kahie.apk", 0, apk.length()).use { w ->
                        apk.inputStream().use { it.copyTo(w, 64 * 1024) }
                        s.fsync(w)
                    }
                    val status = Intent(a, a.javaClass).setAction(ACTION_INSTALL_STATUS).putExtra(EXTRA_PAGE, r.page)
                    val pending = PendingIntent.getActivity(a, id, status, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
                    s.commit(pending.intentSender)
                }
            }
            main.post {
                busy = false
                result.onFailure {
                    if (!a.isFinishing) failed(a, r.versionName, r.page, a.getString(R.string.update_install_failed, it.message.orEmpty()))
                }
            }
        }
    }

    /** The package installer's answer, delivered to the activity (`onCreate` / `onNewIntent`). */
    fun onInstallStatus(a: Activity, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                runCatching { a.startActivity(confirm) }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit // Android restarts Kahie in the new version.
            PackageInstaller.STATUS_FAILURE_ABORTED -> Toast.makeText(a, R.string.update_cancelled, Toast.LENGTH_SHORT).show()
            else -> {
                val why = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: status.toString()
                failed(a, null, intent.getStringExtra(EXTRA_PAGE), a.getString(R.string.update_install_failed, why))
            }
        }
    }

    /** The newest non-draft `android-v*` release that has an `update.json` asset, or null. */
    private fun newest(): Release? {
        val releases = JSONArray(String(get(RELEASES, json = true), Charsets.UTF_8))
        for (i in 0 until releases.length()) {
            val rel = releases.getJSONObject(i)
            if (rel.optBoolean("draft")) continue
            val tag = rel.optString("tag_name")
            if (!tag.startsWith("android-v")) continue
            val list = rel.optJSONArray("assets")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } } ?: continue
            val manifest = list.firstOrNull { it.optString("name") == "update.json" } ?: continue
            val text = String(get(manifest.getString("browser_download_url"), json = false), Charsets.UTF_8)
            val assets = list.associate { it.optString("name") to (it.optString("browser_download_url") to it.optLong("size")) }
            return parse(text, tag, rel.optString("html_url"), rel.optString("body"), assets)
        }
        return null
    }

    /**
     * `update.json`: `{"versionCode": 47, "versionName": "0.1.0", "sha256": "…", "patches":
     * [{"from": 46, "name": "kahie-android-0.1.0-from-46.patch", "sha256": "…"}]}`
     * (`patches` added by the android-release workflow); [assets] maps each release asset
     * name to its download URL and size.
     */
    fun parse(
        text: String, tag: String, page: String, body: String = "",
        assets: Map<String, Pair<String, Long>> = emptyMap(),
    ): Release {
        val o = JSONObject(text)
        val apk = assets.entries.firstOrNull { it.key.endsWith(".apk") }?.value
        val patches = o.optJSONArray("patches")?.let { list ->
            (0 until list.length()).mapNotNull { i ->
                val p = list.optJSONObject(i) ?: return@mapNotNull null
                val asset = assets[p.optString("name")] ?: return@mapNotNull null
                val digest = p.optString("sha256").takeIf { it.length == 64 } ?: return@mapNotNull null
                Patch(p.optLong("from", -1L), asset.first, asset.second, digest.lowercase())
            }
        }.orEmpty()
        return Release(
            versionCode = o.getLong("versionCode"),
            versionName = o.optString("versionName", tag),
            tag = tag,
            page = page,
            notes = notes(body),
            apkUrl = apk?.first,
            apkSize = apk?.second ?: 0L,
            sha256 = o.optString("sha256").takeIf { it.length == 64 }?.lowercase(),
            patches = patches,
        )
    }

    /** The release notes as plain text for a dialog: no Markdown marks, no signer line. */
    fun notes(body: String): String =
        body.lineSequence()
            .map { it.trimEnd() }
            .filterNot { it.startsWith("Signer certificate") }
            .map { line ->
                line.replace(Regex("^#{1,6}\\s*"), "")
                    .replace(Regex("^\\s*[-*]\\s+"), "• ")
                    .replace("**", "").replace("`", "")
                    .replace(Regex("\\[([^\\]]+)]\\([^)]*\\)"), "$1")
            }
            .joinToString("\n")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
            .let { if (it.length > 1500) it.take(1500).substringBeforeLast('\n') + "\n…" else it }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { s ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = s.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return hex(md.digest())
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    /** Downloads [url] to [out]; [onProgress] gets the bytes received so far. */
    private fun fetch(url: String, out: File, size: Long, cancelled: AtomicBoolean, onProgress: (Long) -> Unit) {
        val c = connect(url, json = false)
        try {
            val total = c.contentLengthLong.takeIf { it > 0 } ?: size
            var done = 0L
            var shown = 0L
            c.inputStream.use { input ->
                FileOutputStream(out).use { w ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        if (cancelled.get()) throw IOException("cancelled")
                        val n = input.read(buf)
                        if (n < 0) break
                        w.write(buf, 0, n)
                        done += n
                        if (done - shown >= 128 * 1024) {
                            shown = done
                            onProgress(done)
                        }
                    }
                }
            }
            onProgress(done)
            if (total > 0 && done != total) throw IOException("incomplete download")
        } finally {
            c.disconnect()
        }
    }

    private fun get(url: String, json: Boolean): ByteArray {
        val c = connect(url, json)
        try {
            return c.inputStream.use { it.readBytes() }
        } finally {
            c.disconnect()
        }
    }

    /** An open connection with a 2xx answer; GitHub sends asset downloads to its CDN (another host). */
    private fun connect(url: String, json: Boolean): HttpURLConnection {
        var target = URL(url)
        require(target.protocol == "https") { "insecure URL" }
        repeat(5) {
            val c = target.openConnection() as HttpURLConnection
            c.connectTimeout = 10_000
            c.readTimeout = 30_000
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", "Kahie-Android")
            if (json) c.setRequestProperty("Accept", "application/vnd.github+json")
            when (val code = c.responseCode) {
                in 200..299 -> return c
                301, 302, 303, 307, 308 -> {
                    val next = URL(target, c.getHeaderField("Location") ?: error("redirect without Location"))
                    c.disconnect()
                    require(next.protocol == "https") { "insecure redirect" }
                    target = next
                }
                else -> {
                    c.disconnect()
                    error("HTTP $code")
                }
            }
        }
        error("too many redirects")
    }
}
