package app.kahie

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import java.io.File

/**
 * Sync on this Wi-Fi (docs/local-sync.md): the optional module "localsync" finds the paired
 * devices on the network and runs the core's local sync ([uniffi.nb_ffi.LocalSync]) while
 * Kahie is open. The basic app only shows its menu entry and refreshes what changed.
 */
interface LanSyncFeature {
    /** Sync while the app is in front (does nothing until the device is paired and sync is on). */
    fun start(a: Activity, prefs: SharedPreferences, root: File, events: LanSyncEvents)

    fun stop()

    /** This device's pen on a page (page units), shown to the devices writing there. */
    fun presence(dir: String, pageId: String, x: Double, y: Double, active: Boolean)

    /** Pair, show who is connected, turn sync on or off. */
    fun showSettings(a: Activity, prefs: SharedPreferences, root: File, events: LanSyncEvents)
}

/** What the app does when changes arrive (called on the main thread). */
interface LanSyncEvents {
    /** Changes were merged into notebook directory [dir]: its outline ([pageId] null) or a page. */
    fun changed(dir: String, pageId: String?)

    /** A notebook arrived into directory [dir]; [folder]: its folders on the other device. */
    fun newNotebook(dir: String, folder: List<String>)

    /** Another device's pen ([device], shown as [name]) is at ([x], [y]) on a page. */
    fun presence(dir: String, pageId: String, device: String, name: String, x: Double, y: Double, active: Boolean)

    /** Relay group of a notebook shared through the relay, so both syncs see it as one notebook. */
    fun relayGroup(dir: String): String?
}

object LanSync {
    /** Sync on this Wi-Fi is on (the module keeps the pairing itself, protected by the Keystore). */
    const val PREF_ON = "lanSync"

    private var feature: LanSyncFeature? = null
    private var looked = false

    /** The module's code, or null when "Sync on this Wi-Fi" is not installed (looked up once). */
    fun feature(ctx: Context): LanSyncFeature? {
        if (!looked) {
            feature = Modules.create(ctx, Modules.LOCAL_SYNC, "app.kahie.localsync.WifiSync") as? LanSyncFeature
            looked = true
        }
        return feature
    }
}
