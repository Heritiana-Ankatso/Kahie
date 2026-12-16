package app.kahie

import android.app.Activity
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.ScrollView
import android.widget.TextView
import app.kahie.IconMenu.setIconItems
import uniffi.nb_ffi.LayerInfo
import uniffi.nb_ffi.PageDoc

/**
 * Layers of the open page (E2.11): choose the layer you draw on, show or hide a layer, lock
 * it, rename, reorder, delete (its content moves to the main layer), and move the selection to
 * another layer. All state lives in the core (`PageDoc.layers()` and friends); this is only
 * the dialog. The layer you draw on is per view and is not saved.
 */
class LayersUi(
    private val activity: Activity,
    private val ink: InkView,
    private val doc: () -> PageDoc?,
    private val changed: () -> Unit,
) {
    private val dp = activity.resources.displayMetrics.density

    private fun name(l: LayerInfo, all: List<LayerInfo>): String = when {
        l.name.isNotBlank() -> l.name
        l.isBase -> activity.getString(R.string.layer_base_name)
        else -> activity.getString(R.string.layer_new_name, all.indexOfFirst { it.id == l.id } + 1)
    }

    /** The layers dialog (More → Layers). */
    fun show() {
        val d = doc() ?: return
        val list = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val hint = TextView(activity).apply {
            text = activity.getString(R.string.layer_hint)
            setTextColor(activity.getColor(R.color.kahie_on_surface_muted))
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, activity.resources.getDimension(R.dimen.kahie_text_small))
            setPadding(0, 0, 0, (8 * dp).toInt())
        }
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * dp).toInt(), (8 * dp).toInt(), (12 * dp).toInt(), 0)
            addView(hint)
            addView(ScrollView(activity).apply { addView(list) })
        }
        lateinit var rebuild: () -> Unit
        rebuild = {
            list.removeAllViews()
            val layers = d.layers()
            // The top layer first, as in drawing programs.
            for (l in layers.reversed()) list.addView(row(d, l, layers, rebuild))
        }
        rebuild()
        val dialog = AlertDialog.Builder(activity)
            .setTitle(R.string.layers)
            .setView(box)
            .setPositiveButton(android.R.string.ok, null)
            .setNeutralButton(R.string.layer_add, null)
            .create()
        dialog.setOnDismissListener { changed() }
        dialog.show()
        // Adding a layer keeps the dialog open.
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            val n = d.layers().size + 1
            val id = d.addLayer(activity.getString(R.string.layer_new_name, n))
            d.setActiveLayer(id)
            rebuild()
        }
    }

    private fun iconButton(icon: Int, labelRes: Int, name: String, on: Boolean = true, click: () -> Unit) = ImageButton(activity).apply {
        setImageResource(icon)
        contentDescription = activity.getString(labelRes, name)
        background = null
        imageTintList = ColorStateList.valueOf(activity.getColor(if (on) R.color.kahie_on_surface else R.color.kahie_on_surface_muted))
        minimumWidth = (44 * dp).toInt()
        minimumHeight = (44 * dp).toInt()
        setOnClickListener { click() }
    }

    private fun row(d: PageDoc, l: LayerInfo, all: List<LayerInfo>, rebuild: () -> Unit): View {
        val label = name(l, all)
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = (48 * dp).toInt()
        }
        // The layer new writing goes on.
        row.addView(RadioButton(activity).apply {
            isChecked = l.active
            text = "$label · " + activity.resources.getQuantityString(R.plurals.layer_objects, l.count.toInt(), l.count.toInt())
            contentDescription = activity.getString(R.string.layer_draw_on, label) + ", " + text
            minHeight = (44 * dp).toInt()
            isEnabled = l.visible && !l.locked
            setOnClickListener { d.setActiveLayer(l.id); rebuild() }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(iconButton(if (l.visible) R.drawable.ic_eye else R.drawable.ic_eye_off, R.string.layer_toggle_visible, label, l.visible) {
            d.setLayerVisible(l.id, !l.visible)
            ink.clearSelection()
            rebuild(); changed()
        })
        row.addView(iconButton(if (l.locked) R.drawable.ic_lock else R.drawable.ic_unlock, R.string.layer_toggle_locked, label, l.locked) {
            d.setLayerLocked(l.id, !l.locked)
            ink.clearSelection()
            rebuild(); changed()
        })
        row.addView(iconButton(R.drawable.ic_more, R.string.layer_options, label) {
            options(d, l, all, label, rebuild)
        })
        return row
    }

    private fun options(d: PageDoc, l: LayerInfo, all: List<LayerInfo>, label: String, rebuild: () -> Unit) {
        val i = all.indexOfFirst { it.id == l.id }
        val items = ArrayList<MenuEntry>()
        items += MenuEntry(R.drawable.ic_m_rename, activity.getString(R.string.layer_rename)) { rename(d, l, label, rebuild) }
        if (i < all.size - 1) items += MenuEntry(R.drawable.ic_m_move_up, activity.getString(R.string.layer_move_up)) { d.moveLayer(l.id, true); rebuild(); changed() }
        if (i > 0) items += MenuEntry(R.drawable.ic_m_move_down, activity.getString(R.string.layer_move_down)) { d.moveLayer(l.id, false); rebuild(); changed() }
        if (!l.isBase) items += MenuEntry(R.drawable.ic_trash, activity.getString(R.string.layer_delete), danger = true) { confirmDelete(d, l, label, rebuild) }
        AlertDialog.Builder(activity)
            .setTitle(label)
            .setIconItems(items)
            .show()
    }

    private fun rename(d: PageDoc, l: LayerInfo, label: String, rebuild: () -> Unit) {
        val field = EditText(activity).apply {
            setText(label)
            setSelection(text.length)
            setSingleLine()
            contentDescription = activity.getString(R.string.layer_name)
        }
        AlertDialog.Builder(activity)
            .setTitle(R.string.layer_name)
            .setView(field)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                d.renameLayer(l.id, field.text.toString())
                rebuild(); changed()
            }
            .show()
    }

    private fun confirmDelete(d: PageDoc, l: LayerInfo, label: String, rebuild: () -> Unit) {
        AlertDialog.Builder(activity)
            .setTitle(R.string.layer_delete)
            .setMessage(activity.getString(R.string.layer_delete_confirm, label))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.layer_delete) { _, _ ->
                d.deleteLayer(l.id)
                rebuild(); changed()
            }
            .show()
    }

    /** Selection menu entry: move the selected objects to another layer. */
    fun selectionExtras(ids: List<String>): List<MenuEntry> {
        val d = doc() ?: return emptyList()
        if (d.layers().size < 2) return emptyList()
        return listOf(MenuEntry(R.drawable.ic_m_layers, activity.getString(R.string.layer_move_selection)) { chooseLayer(d, ids) })
    }

    private fun chooseLayer(d: PageDoc, ids: List<String>) {
        val all = d.layers()
        val shown = all.reversed()
        AlertDialog.Builder(activity)
            .setTitle(R.string.layer_move_selection)
            .setAdapter(IconMenu.adapter(activity, shown.map { MenuEntry(R.drawable.ic_m_layers, name(it, all)) })) { _, which ->
                val target = shown[which]
                if (d.assignLayer(ids, target.id)) {
                    android.widget.Toast.makeText(activity, activity.getString(R.string.layer_moved, name(target, all)), android.widget.Toast.LENGTH_SHORT).show()
                    // A hidden or locked layer takes the objects out of reach.
                    if (!target.visible || target.locked) ink.clearSelection()
                    changed()
                }
            }
            .show()
    }
}
