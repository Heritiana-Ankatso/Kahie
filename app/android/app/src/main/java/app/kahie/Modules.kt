package app.kahie

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import android.view.Gravity
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import dalvik.system.BaseDexClassLoader

/**
 * Optional modules (docs/adr/0008-optional-modules.md): parts of Kahie that are downloaded only
 * when wanted. Each is a split APK of Kahie, published with every release and installed by
 * Kahie itself through Android's package installer ([Updates.addModule]), so Android checks that
 * it is signed with Kahie's key and has the same version. The updater keeps installed modules
 * up to date with the app.
 *
 * The basic app never needs a module: what a module made (results, typed text) is ordinary
 * notebook content that shows without it.
 */
object Modules {
    /** Maths tools: the CAS (Giac), a native library the core loads ([start]). */
    const val CAS = "cas"

    /** Handwriting to text: ML Kit, behind [HandwritingReader]. */
    const val RECOGNITION = "recognition"

    /** Graphs: graph mode (graph theory), behind [GraphMode]. */
    const val GRAPHS = "graphs"

    /** Sync on this Wi-Fi: finds paired devices on the network, behind [LanSyncFeature]. */
    const val LOCAL_SYNC = "localsync"

    /** Typeset PDF: Typst lays out a notebook as a document ([TypesetPdf]). */
    const val TYPESET = "typeset"

    private const val PREF_SEEN = "modulesSeen"

    class Info(val name: String, val icon: Int, val title: Int, val summary: Int)

    val ALL = listOf(
        Info(CAS, R.drawable.ic_m_math, R.string.module_cas_title, R.string.module_cas_summary),
        Info(RECOGNITION, R.drawable.ic_m_handwriting, R.string.module_recognition_title, R.string.module_recognition_summary),
        Info(GRAPHS, R.drawable.ic_m_graph, R.string.module_graphs_title, R.string.module_graphs_summary),
        Info(LOCAL_SYNC, R.drawable.ic_m_wifi_sync, R.string.module_localsync_title, R.string.module_localsync_summary),
        Info(TYPESET, R.drawable.ic_m_export_pdf, R.string.module_typeset_title, R.string.module_typeset_summary),
    )

    private fun info(name: String) = ALL.first { it.name == name }

    /** The modules installed (Android's split names). */
    fun installed(ctx: Context): Set<String> = ctx.applicationInfo.splitNames?.toSet().orEmpty()

    fun isInstalled(ctx: Context, name: String) = name in installed(ctx)

    /**
     * An object of class [className] from module [name], made with the application context;
     * null when the module is not installed (or its code cannot be loaded).
     */
    fun create(ctx: Context, name: String, className: String): Any? {
        if (!isInstalled(ctx, name)) return null
        if (name == RECOGNITION) startWorkManager(ctx) // ML Kit needs it before its first use
        return runCatching {
            Class.forName(className, true, ctx.classLoader).getConstructor(Context::class.java).newInstance(ctx.applicationContext)
        }.onFailure { Log.w("Kahie", "module $name: ${it.message}") }.getOrNull()
    }

    /**
     * At start-up: starts WorkManager for "Handwriting to text" (its automatic start is taken
     * out of the manifest, see recognition/src/main/AndroidManifest.xml) and hands the core the
     * CAS library of "Maths tools", for the modules that are installed.
     */
    fun start(ctx: Context) {
        if (isInstalled(ctx, RECOGNITION)) startWorkManager(ctx)
        if (!isInstalled(ctx, CAS)) return
        // Inside the module's APK (…/split_cas.apk!/lib/arm64-v8a/libkahie_cas.so): found like
        // any library of the app, and loaded from there by the core.
        val path = (ctx.classLoader as? BaseDexClassLoader)?.findLibrary("kahie_cas") ?: return
        runCatching { uniffi.nb_ffi.casUseModule(path) }.onFailure { Log.w("Kahie", "CAS module: ${it.message}") }
    }

    /** WorkManager (in the recognition module, so reached by name) with its default settings. */
    fun startWorkManager(ctx: Context) {
        runCatching {
            val wm = Class.forName("androidx.work.WorkManager", true, ctx.classLoader)
            // Also covers a module added during this run (start() ran before it existed).
            if (runCatching { wm.getMethod("isInitialized").invoke(null) }.getOrNull() == true) return
            val conf = Class.forName("androidx.work.Configuration", true, ctx.classLoader)
            val builder = Class.forName("androidx.work.Configuration\$Builder", true, ctx.classLoader).getConstructor().newInstance()
            val built = builder.javaClass.getMethod("build").invoke(builder)
            wm.getMethod("initialize", Context::class.java, conf).invoke(null, ctx.applicationContext, built)
        }.onFailure { Log.w("Kahie", "WorkManager: ${it.message}") }
    }

    /**
     * In `onCreate`: says which modules were added or removed since the last launch. The first
     * time a Kahie with modules runs after an update from one without (where all of them were
     * built in), offers to add them all back.
     */
    fun onLaunch(a: Activity, prefs: SharedPreferences) {
        val now = installed(a).filter { n -> ALL.any { it.name == n } }.toSet()
        val before = prefs.getStringSet(PREF_SEEN, null)
        if (before == null && now.isEmpty() && updatedFromAllInOne(a)) offerAll(a)
        if (before != null && before != now) {
            for (n in now - before) Toast.makeText(a, a.getString(R.string.module_added, a.getString(info(n).title)), Toast.LENGTH_LONG).show()
            for (n in before - now) Toast.makeText(a, a.getString(R.string.module_removed, a.getString(info(n).title)), Toast.LENGTH_LONG).show()
        }
        if (before != now) prefs.edit().putStringSet(PREF_SEEN, now).apply()
    }

    /** Installed before (so updated rather than newly installed) and never run with modules. */
    private fun updatedFromAllInOne(ctx: Context): Boolean {
        val info = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0) }.getOrNull() ?: return false
        return info.firstInstallTime < info.lastUpdateTime
    }

    private fun offerAll(a: Activity) {
        val titles = ALL.map { a.getString(it.title) }
        val all = titles.joinToString(" + ")
        AlertDialog.Builder(a)
            .setTitle(R.string.modules_now_optional_title)
            .setMessage(a.getString(R.string.modules_now_optional_message, titles.joinToString("\n• ", prefix = "• ")))
            .setNegativeButton(R.string.update_later, null)
            .setPositiveButton(R.string.modules_add_all) { _, _ -> Updates.addModules(a, ALL.map { it.name }, all) }
            .show()
    }

    /** A feature of module [name] was asked for while it is not installed: offer to add it. */
    fun offer(a: Activity, name: String) {
        val m = info(name)
        val title = a.getString(m.title)
        AlertDialog.Builder(a)
            .setTitle(a.getString(R.string.module_offer_title, title))
            .setMessage(a.getString(R.string.module_offer_message, title, a.getString(m.summary)))
            .setNegativeButton(R.string.update_later, null)
            .setPositiveButton(R.string.module_add) { _, _ -> Updates.addModule(a, name, title) }
            .show()
    }

    /** The Modules screen: each module with what it does, and Add or Remove. */
    fun show(a: Activity) {
        val dp = a.resources.displayMetrics.density
        val pad = (16 * dp).toInt()
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0) }
        box.addView(TextView(a).apply { text = a.getString(R.string.modules_explain) })
        val have = installed(a)
        var dialog: AlertDialog? = null
        for (m in ALL) {
            val title = a.getString(m.title)
            val on = m.name in have
            val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, pad, 0, 0) }
            row.addView(ImageView(a).apply { setImageResource(m.icon); contentDescription = null }, LinearLayout.LayoutParams((28 * dp).toInt(), (28 * dp).toInt()).apply { marginEnd = pad })
            row.addView(LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(a).apply { text = title; textSize = 16f })
                addView(TextView(a).apply { text = a.getString(if (on) R.string.module_installed else R.string.module_not_installed); textSize = 12f })
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(Button(a, null, android.R.attr.buttonStyleSmall).apply {
                text = a.getString(if (on) R.string.module_remove else R.string.module_add)
                isAllCaps = false
                contentDescription = "$text: $title"
                setOnClickListener {
                    dialog?.dismiss()
                    if (on) confirmRemove(a, m.name, title) else Updates.addModule(a, m.name, title)
                }
            })
            box.addView(row)
            box.addView(TextView(a).apply { text = a.getString(m.summary); setPadding(0, pad / 4, 0, 0) })
        }
        box.addView(TextView(a).apply { text = a.getString(R.string.modules_restart); textSize = 12f; setPadding(0, pad, 0, pad / 2) })
        dialog = AlertDialog.Builder(a)
            .setTitle(R.string.modules)
            .setView(ScrollView(a).apply { addView(box) })
            .setPositiveButton(R.string.update_close, null)
            .show()
    }

    private fun confirmRemove(a: Activity, name: String, title: String) {
        AlertDialog.Builder(a)
            .setTitle(a.getString(R.string.module_remove_title, title))
            .setMessage(a.getString(R.string.module_remove_message, title))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.module_remove) { _, _ -> Updates.removeModule(a, name) }
            .show()
    }
}
