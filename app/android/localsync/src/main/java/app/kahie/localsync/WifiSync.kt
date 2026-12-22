package app.kahie.localsync

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.Log
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import app.kahie.LanSync
import app.kahie.LanSyncEvents
import app.kahie.LanSyncFeature
import app.kahie.R
import java.io.File
import java.lang.ref.WeakReference
import java.net.Inet4Address
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import uniffi.nb_ffi.LocalSync
import uniffi.nb_ffi.LocalSyncListener
import uniffi.nb_ffi.localSyncGroupId
import uniffi.nb_ffi.localSyncNewSecret
import uniffi.nb_ffi.localSyncPair
import uniffi.nb_ffi.localSyncSetNotebookId

/**
 * Sync on this Wi-Fi (docs/local-sync.md). Every device that is on advertises itself on the
 * network as `_kahie._tcp` with its group id (`g`), device id (`d`) and name (`n`), and `p=1`
 * while it shows a pairing code. Of two devices of the same group, the one with the smaller id
 * connects ([LocalSync.connect]); the core does the rest. Runs only while Kahie is in front.
 */
class WifiSync(private val ctx: Context) : LanSyncFeature {
    private val main = Handler(Looper.getMainLooper())
    private val nsd = ctx.getSystemService(Context.NSD_SERVICE) as NsdManager
    private var node: LocalSync? = null
    private var events: LanSyncEvents? = null
    private var activity = WeakReference<Activity>(null)
    private var registration: NsdManager.RegistrationListener? = null
    private var discovery: NsdManager.DiscoveryListener? = null
    private var pairing = false
    private var codeDialog: AlertDialog? = null
    private var statusView: WeakReference<TextView> = WeakReference(null)
    private var peers: List<String> = emptyList()

    /** A device seen on the network. */
    private data class Seen(val device: String, val group: String, val name: String, val host: String, val port: Int, val pairing: Boolean)

    /** Resolved services, by service name. */
    private val seen = ConcurrentHashMap<String, Seen>()
    private val toResolve = ArrayDeque<NsdServiceInfo>()
    private var resolving = false

    private val retry = object : Runnable {
        override fun run() {
            connectAll()
            main.postDelayed(this, 30_000)
        }
    }

    private fun prefs(): SharedPreferences = ctx.getSharedPreferences("kahie", Context.MODE_PRIVATE)

    private fun deviceId(prefs: SharedPreferences): String {
        prefs.getString("lanDevice", null)?.let { return it }
        val b = ByteArray(8).also { SecureRandom().nextBytes(it) }
        val id = b.joinToString("") { "%02x".format(it) }
        prefs.edit().putString("lanDevice", id).apply()
        return id
    }

    private fun deviceName(): String =
        android.provider.Settings.Global.getString(ctx.contentResolver, android.provider.Settings.Global.DEVICE_NAME)
            ?.takeIf { it.isNotBlank() } ?: Build.MODEL

    override fun start(a: Activity, prefs: SharedPreferences, root: File, events: LanSyncEvents) {
        this.events = events
        activity = WeakReference(a)
        if (node != null || !prefs.getBoolean(LanSync.PREF_ON, false)) return
        val secret = Secrets.load(prefs)
        if (secret == null) {
            prefs.edit().putBoolean(LanSync.PREF_ON, false).apply()
            if (Secrets.has(prefs)) toast(R.string.lan_secret_lost)
            return
        }
        // A notebook already shared through the relay keeps its relay group as its id.
        root.listFiles { f -> f.isDirectory }?.forEach { d -> events.relayGroup(d.name)?.let { localSyncSetNotebookId(d.path, it) } }
        node = runCatching {
            LocalSync.start(root.path, secret, deviceId(prefs), deviceName(), 0u, listener)
        }.onFailure { Log.w("Kahie", "local sync: ${it.message}") }.getOrNull() ?: return
        advertise()
        discover()
        main.postDelayed(retry, 30_000)
    }

    override fun stop() {
        main.removeCallbacks(retry)
        codeDialog?.dismiss()
        codeDialog = null
        pairing = false
        unadvertise()
        stopDiscovery()
        node?.stop()
        node?.destroy()
        node = null
        peers = emptyList()
        seen.clear()
    }

    override fun presence(dir: String, pageId: String, x: Double, y: Double, active: Boolean) {
        val n = node ?: return
        if (peers.isEmpty()) return
        n.setPresence(dir, pageId, x, y, active)
    }

    private val listener = object : LocalSyncListener {
        override fun onChanged(dir: String, pageId: String?) = post { events?.changed(dir, pageId) }
        override fun onNewNotebook(dir: String, folder: List<String>) = post { events?.newNotebook(dir, folder) }
        override fun onPeers(names: List<String>) = post {
            peers = names
            statusView.get()?.text = status()
        }
        override fun onPaired(name: String) = post {
            codeDialog?.dismiss()
            codeDialog = null
            setPairing(false)
            toast(ctx.getString(R.string.lan_device_paired, name))
        }
        override fun onPairingEnded(wrongTries: UInt) = post {
            codeDialog?.dismiss()
            codeDialog = null
            setPairing(false)
            toast(if (wrongTries >= 3u) R.string.lan_code_wrong else R.string.lan_code_ended)
        }
        override fun onPresence(dir: String, pageId: String, device: String, name: String, x: Double, y: Double, active: Boolean) =
            post { events?.presence(dir, pageId, device, name, x, y, active) }
        override fun onError(detail: String) {
            Log.i("Kahie", "local sync: $detail")
        }
    }

    private fun post(f: () -> Unit) {
        main.post(f)
    }

    private fun toast(id: Int) = toast(ctx.getString(id))

    private fun toast(text: String) {
        Toast.makeText(ctx, text, Toast.LENGTH_LONG).show()
    }

    // ---------- network service discovery ----------

    private fun serviceName(prefs: SharedPreferences) = "Kahie-" + deviceId(prefs).take(8)

    private fun advertise() {
        val n = node ?: return
        val prefs = prefs()
        val info = NsdServiceInfo().apply {
            serviceName = serviceName(prefs)
            serviceType = SERVICE_TYPE
            port = n.port().toInt()
            setAttribute("g", n.groupId())
            setAttribute("d", deviceId(prefs))
            setAttribute("n", deviceName().take(60))
            if (pairing) setAttribute("p", "1")
        }
        val l = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {}
            override fun onRegistrationFailed(info: NsdServiceInfo, code: Int) { Log.w("Kahie", "local sync: advertise failed ($code)") }
            override fun onServiceUnregistered(info: NsdServiceInfo) {}
            override fun onUnregistrationFailed(info: NsdServiceInfo, code: Int) {}
        }
        registration = l
        runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, l) }
    }

    private fun unadvertise() {
        registration?.let { runCatching { nsd.unregisterService(it) } }
        registration = null
    }

    private fun setPairing(on: Boolean) {
        pairing = on
        if (!on) node?.stopPairing()
        // Advertise again with the new record (p=1 while a code is shown).
        unadvertise()
        main.postDelayed({ if (node != null) advertise() }, 300)
    }

    private fun discover() {
        if (discovery != null) return
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) {}
            override fun onDiscoveryStopped(type: String) {}
            override fun onStartDiscoveryFailed(type: String, code: Int) { Log.w("Kahie", "local sync: discovery failed ($code)") }
            override fun onStopDiscoveryFailed(type: String, code: Int) {}
            override fun onServiceFound(info: NsdServiceInfo) = post { if (info.serviceName != serviceName(prefs())) resolve(info) }
            override fun onServiceLost(info: NsdServiceInfo) = post { seen.remove(info.serviceName) }
        }
        discovery = l
        runCatching { nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, l) }.onFailure { discovery = null }
    }

    private fun stopDiscovery() {
        discovery?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        discovery = null
        toResolve.clear()
        resolving = false
    }

    /** One resolve at a time (older Android refuses a second one while one runs). */
    private fun resolve(info: NsdServiceInfo) {
        toResolve.addLast(info)
        if (!resolving) resolveNext()
    }

    @Suppress("DEPRECATION")
    private fun resolveNext() {
        val info = toResolve.removeFirstOrNull() ?: run { resolving = false; return }
        resolving = true
        runCatching {
            nsd.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, code: Int) = post { resolveNext() }
                override fun onServiceResolved(info: NsdServiceInfo) = post {
                    val attr = { k: String -> info.attributes[k]?.let { String(it, Charsets.UTF_8) } }
                    val host = info.host?.hostAddress
                    val device = attr("d")
                    if (host != null && device != null) {
                        seen[info.serviceName] = Seen(device, attr("g").orEmpty(), attr("n").orEmpty(), host, info.port, attr("p") == "1")
                        connectAll()
                    }
                    resolveNext()
                }
            })
        }.onFailure { resolving = false }
    }

    /** Connect to the devices of our group that wait for us (the smaller id connects). */
    private fun connectAll() {
        val n = node ?: return
        val me = deviceId(prefs())
        val group = n.groupId()
        for (s in seen.values) {
            if (s.group == group && s.device != me && me < s.device && !n.isConnected(s.device)) {
                n.connect(s.host, s.port.toUShort())
            }
        }
    }

    // ---------- settings ----------

    private fun status(): String =
        if (peers.isEmpty()) ctx.getString(R.string.lan_none_connected) else ctx.getString(R.string.lan_connected, peers.joinToString(", "))

    override fun showSettings(a: Activity, prefs: SharedPreferences, root: File, events: LanSyncEvents) {
        this.events = events
        activity = WeakReference(a)
        val pad = (16 * a.resources.displayMetrics.density).toInt()
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0) }
        box.addView(TextView(a).apply { text = a.getString(R.string.lan_explain) })
        val b = AlertDialog.Builder(a).setTitle(R.string.lan_title).setView(box)
        if (!Secrets.has(prefs) || Secrets.load(prefs) == null) {
            box.addView(TextView(a).apply { text = a.getString(R.string.lan_not_set_up); setPadding(0, pad / 2, 0, 0) })
            b.setNegativeButton(android.R.string.cancel, null)
                .setNeutralButton(R.string.lan_join) { _, _ -> join(a, prefs, root, events) }
                .setPositiveButton(R.string.lan_start_group) { _, _ ->
                    Secrets.save(prefs, localSyncNewSecret())
                    prefs.edit().putBoolean(LanSync.PREF_ON, true).apply()
                    start(a, prefs, root, events)
                    showSettings(a, prefs, root, events)
                }
                .show()
            return
        }
        val on = CheckBox(a).apply { text = a.getString(R.string.lan_on); isChecked = prefs.getBoolean(LanSync.PREF_ON, false) }
        box.addView(on)
        val st = TextView(a).apply { text = status(); setPadding(0, pad / 4, 0, pad / 2) }
        statusView = WeakReference(st)
        box.addView(st)
        var dialog: AlertDialog? = null
        box.addView(Button(a).apply {
            text = a.getString(R.string.lan_add_device)
            isAllCaps = false
            setOnClickListener {
                dialog?.dismiss()
                prefs.edit().putBoolean(LanSync.PREF_ON, true).apply()
                start(a, prefs, root, events)
                showCode(a)
            }
        })
        box.addView(Button(a).apply {
            text = a.getString(R.string.lan_browser)
            isAllCaps = false
            setOnClickListener {
                dialog?.dismiss()
                prefs.edit().putBoolean(LanSync.PREF_ON, true).apply()
                start(a, prefs, root, events)
                showBrowserLinks(a)
            }
        })
        box.addView(Button(a).apply {
            text = a.getString(R.string.lan_join)
            isAllCaps = false
            setOnClickListener { dialog?.dismiss(); join(a, prefs, root, events) }
        })
        box.addView(Button(a).apply {
            text = a.getString(R.string.lan_leave)
            isAllCaps = false
            setOnClickListener {
                dialog?.dismiss()
                AlertDialog.Builder(a)
                    .setTitle(R.string.lan_leave)
                    .setMessage(R.string.lan_leave_message)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.lan_leave) { _, _ ->
                        stop()
                        Secrets.forget(prefs)
                        prefs.edit().putBoolean(LanSync.PREF_ON, false).apply()
                    }
                    .show()
            }
        })
        dialog = b.setPositiveButton(android.R.string.ok) { _, _ ->
            prefs.edit().putBoolean(LanSync.PREF_ON, on.isChecked).apply()
            if (on.isChecked) start(a, prefs, root, events) else stop()
        }.show()
    }

    private fun showCode(a: Activity) {
        val n = node ?: return
        val code = n.startPairing()
        setPairing(true)
        val shown = code.substring(0, 3) + " " + code.substring(3)
        val address = localAddress()?.let { "$it:${n.port()}" }
        val message = if (address != null) a.getString(R.string.lan_code_message, shown, address)
        else a.getString(R.string.lan_code_message_no_address, shown)
        codeDialog = AlertDialog.Builder(a)
            .setTitle(R.string.lan_code_title)
            .setMessage(message)
            .setPositiveButton(android.R.string.cancel) { _, _ -> setPairing(false) }
            .setOnCancelListener { setPairing(false) }
            .show()
    }

    /** Links for browsers on this Wi-Fi (step 3): one that may write, one that only looks. */
    private fun showBrowserLinks(a: Activity) {
        val n = node ?: return toast(R.string.lan_browser_needs_setup)
        val ip = localAddress() ?: return toast(R.string.lan_browser_no_address)
        val write = "http://$ip:${n.port()}/k/${n.startHosting(false)}/"
        val view = "http://$ip:${n.port()}/k/${n.startHosting(true)}/"
        val pad = (16 * a.resources.displayMetrics.density).toInt()
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0) }
        box.addView(TextView(a).apply { text = a.getString(R.string.lan_browser_message) })
        fun link(label: Int, url: String, copy: Int) {
            box.addView(TextView(a).apply { text = a.getString(label, url); setTextIsSelectable(true); textSize = 16f; setPadding(0, pad / 2, 0, 0) })
            box.addView(Button(a).apply {
                text = a.getString(copy)
                isAllCaps = false
                setOnClickListener {
                    val cm = a.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("Kahie", url))
                    toast(R.string.lan_browser_copied)
                }
            })
        }
        link(R.string.lan_browser_write, write, R.string.lan_browser_copy_write)
        link(R.string.lan_browser_view, view, R.string.lan_browser_copy_view)
        AlertDialog.Builder(a)
            .setTitle(R.string.lan_browser_title)
            .setView(android.widget.ScrollView(a).apply { addView(box) })
            .setNegativeButton(R.string.lan_browser_stop) { _, _ -> node?.stopHosting() }
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    /** This device's IPv4 address on the current network, if any. */
    private fun localAddress(): String? {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return null
        val lp = runCatching { cm.getLinkProperties(cm.activeNetwork) }.getOrNull() ?: return null
        return lp.linkAddresses.map { it.address }.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }?.hostAddress
    }

    private fun join(a: Activity, prefs: SharedPreferences, root: File, events: LanSyncEvents) {
        // Look for devices showing a code while the user types it.
        discover()
        val pad = (16 * a.resources.displayMetrics.density).toInt()
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0) }
        val code = EditText(a).apply { hint = a.getString(R.string.lan_join_code_hint); inputType = InputType.TYPE_CLASS_NUMBER; setSingleLine() }
        val address = EditText(a).apply { hint = a.getString(R.string.lan_join_address_hint); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI; setSingleLine() }
        box.addView(code)
        box.addView(address)
        AlertDialog.Builder(a)
            .setTitle(R.string.lan_join)
            .setView(box)
            .setNegativeButton(android.R.string.cancel) { _, _ -> if (node == null) stopDiscovery() }
            .setPositiveButton(R.string.lan_join) { _, _ ->
                val typed = address.text.toString().trim()
                val manual = typed.substringBeforeLast(':', "").takeIf { it.isNotEmpty() }?.let { h ->
                    typed.substringAfterLast(':').toIntOrNull()?.let { Seen("", "", h, h, it, true) }
                }
                pairWith(a, prefs, root, events, code.text.toString(), manual)
            }
            .show()
    }

    private fun pairWith(a: Activity, prefs: SharedPreferences, root: File, events: LanSyncEvents, code: String, manual: Seen?) {
        val wait = Toast.makeText(ctx, R.string.lan_joining, Toast.LENGTH_LONG).also { it.show() }
        Thread {
            // Give discovery a few seconds to find a device that shows a code.
            var hosts = listOfNotNull(manual)
            var tries = 0
            while (hosts.isEmpty() && tries++ < 8) {
                hosts = seen.values.filter { it.pairing }
                if (hosts.isEmpty()) Thread.sleep(500)
            }
            var result: Result<uniffi.nb_ffi.PairResult>? = null
            for (h in hosts) {
                result = runCatching { localSyncPair(h.host, h.port.toUShort(), code, deviceName()) }
                if (result.isSuccess) break
            }
            main.post {
                wait.cancel()
                val r = result
                when {
                    r == null -> toast(R.string.lan_join_not_found)
                    r.isFailure -> toast(ctx.getString(R.string.lan_join_failed, r.exceptionOrNull()?.message ?: ""))
                    else -> {
                        val p = r.getOrThrow()
                        stop()
                        Secrets.save(prefs, p.secret)
                        prefs.edit().putBoolean(LanSync.PREF_ON, true).apply()
                        start(a, prefs, root, events)
                        toast(ctx.getString(R.string.lan_paired_with, p.hostName))
                    }
                }
                if (node == null) stopDiscovery()
            }
        }.apply { name = "kahie-lan-pair"; isDaemon = true }.start()
    }

    companion object {
        private const val SERVICE_TYPE = "_kahie._tcp."

        /** Whether [secret] is a well-formed group secret (for tests and diagnostics). */
        fun validSecret(secret: String) = localSyncGroupId(secret) != null
    }
}
