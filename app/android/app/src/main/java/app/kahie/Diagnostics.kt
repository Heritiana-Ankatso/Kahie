package app.kahie

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.view.InputDevice
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * *More → Report a problem*: writes one text file with technical data and no notebook content,
 * and offers it to the share sheet (mail, Drive, "Save to Files"…).
 *
 * The report holds: app, Android and device versions, memory and free storage, screen, whether
 * a stylus is known, a short list of non-content settings, the in-memory event notes and
 * timings below, and the crash log (types and frames only, see [CrashReports]).
 * It never holds notebook titles, text, ink, file names, or the relay address or codes.
 *
 * [note] and [time] keep only event names and numbers, in memory, for the life of the process
 * (nothing is written to disk by them). Call them with fixed names, never with user text.
 */
object Diagnostics {
    private const val MAX_NOTES = 200
    private val notes = ArrayDeque<String>()
    private class Stat { var n = 0; var total = 0.0; var max = 0.0; val recent = DoubleArray(64); }
    private val stats = LinkedHashMap<String, Stat>()

    private fun stamp(ms: Long) = SimpleDateFormat("HH:mm:ss", Locale.ROOT)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(ms))

    /** A fixed-name event ("sync failed", "pdf open"), with an optional number. Never user text. */
    @Synchronized
    fun note(event: String, value: Long? = null) {
        if (notes.size >= MAX_NOTES) notes.removeFirst()
        notes.addLast(stamp(System.currentTimeMillis()) + " " + event + (value?.let { " $it" } ?: ""))
    }

    /** A duration in milliseconds under a fixed name ("page draw", "tile build"). */
    @Synchronized
    fun time(name: String, ms: Double) {
        val s = stats.getOrPut(name) { Stat() }
        s.recent[s.n % s.recent.size] = ms
        s.n++
        s.total += ms
        if (ms > s.max) s.max = ms
    }

    @Synchronized
    private fun timingLines(): String {
        if (stats.isEmpty()) return "(none)\n"
        val out = StringBuilder()
        for ((name, s) in stats) {
            val k = minOf(s.n, s.recent.size)
            val sorted = s.recent.copyOf(k).also { it.sort() }
            val p95 = sorted[((k - 1) * 0.95).toInt().coerceAtLeast(0)]
            out.append(String.format(Locale.ROOT, "%s: n=%d mean=%.1f ms p95(last %d)=%.1f ms max=%.1f ms\n",
                name, s.n, s.total / s.n, k, p95, s.max))
        }
        return out.toString()
    }

    @Synchronized
    private fun noteLines(): String = if (notes.isEmpty()) "(none)\n" else notes.joinToString("\n", postfix = "\n")

    private val SAFE_PREFS = listOf("theme", "jetpackInk", "inkPrediction", "fastInk", "fastInk_pen", "fastInk_pencil", "fastInk_brush", "fastInk_highlighter", "holdLasso", "horizontalPages", "tileCacheMin", "uiMode", "toolbarPosition",
        "leftHanded", "crashReports", "hwrLang", "hwrNumbering")

    fun report(ctx: Context): String {
        val out = StringBuilder("Kahie problem report (technical data only: no notebook content)\n")
        out.append("time=").append(SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())).append('\n')
        val version = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0) }.getOrNull()
        out.append("app=${version?.versionName ?: "?"} build=${version?.longVersionCode ?: 0}\n")
        out.append("android=${Build.VERSION.RELEASE} sdk=${Build.VERSION.SDK_INT} device=${Build.MANUFACTURER} ${Build.MODEL} abi=${Build.SUPPORTED_ABIS.firstOrNull() ?: "?"}\n")

        val mi = ActivityManager.MemoryInfo()
        ctx.getSystemService(ActivityManager::class.java)?.getMemoryInfo(mi)
        val rt = Runtime.getRuntime()
        out.append("memory: device free ${mi.availMem shr 20} of ${mi.totalMem shr 20} MB, low=${mi.lowMemory}; " +
            "app heap ${(rt.totalMemory() - rt.freeMemory()) shr 20} of ${rt.maxMemory() shr 20} MB\n")
        runCatching {
            val st = StatFs(Environment.getDataDirectory().path)
            out.append("storage: free ${st.availableBytes shr 20} of ${st.totalBytes shr 20} MB\n")
        }
        val dm = ctx.resources.displayMetrics
        val hz = runCatching { ctx.getSystemService(android.hardware.display.DisplayManager::class.java)?.getDisplay(0)?.refreshRate }.getOrNull()
        out.append("screen: ${dm.widthPixels}x${dm.heightPixels} px, density ${dm.densityDpi} dpi, refresh ${hz?.toInt() ?: 0} Hz\n")
        val stylus = InputDevice.getDeviceIds().toList().mapNotNull { InputDevice.getDevice(it) }
            .any { it.supportsSource(InputDevice.SOURCE_STYLUS) }
        out.append("stylus input device: ").append(if (stylus) "yes" else "not seen").append('\n')

        val prefs = ctx.getSharedPreferences("kahie", Context.MODE_PRIVATE)
        out.append("settings: ").append(SAFE_PREFS.filter { prefs.contains(it) }
            .joinToString(" ") { "$it=${prefs.all[it]}" }.ifEmpty { "(defaults)" }).append('\n')

        out.append("\ntimings:\n").append(timingLines())
        out.append("\nrecent events (this run):\n").append(noteLines())
        val crash = CrashReports.log(ctx, force = true)
        out.append("\ncrash log:\n").append(crash.ifEmpty { "(empty)\n" })
        return out.toString()
    }

    /** Write the report to `cache/share/` and open the share sheet. Returns the file. */
    fun share(a: Activity): File {
        val dir = ShareProvider.dir(a)
        dir.listFiles()?.filter { it.name.startsWith("kahie-report-") }?.forEach { it.delete() }
        val name = "kahie-report-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.ROOT).format(Date()) + ".txt"
        val f = File(dir, name)
        f.writeText(report(a))
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_STREAM, ShareProvider.uriFor(f))
            .putExtra(Intent.EXTRA_SUBJECT, "Kahie problem report")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        a.startActivity(Intent.createChooser(send, a.getString(R.string.report_problem)))
        return f
    }
}
