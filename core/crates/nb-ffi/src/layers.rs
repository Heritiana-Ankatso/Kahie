//! Layers (E2.11) in the FFI: list, add, rename, show/hide, lock, reorder, delete, assign
//! items, and the layer new items are drawn on. The model is in `nb_model::crdt`.

use crate::{new_id, PageDoc};
use nb_model::BASE_LAYER;

/// One layer as the UI shows it.
#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct LayerInfo {
    pub id: String,
    /// Empty for an unnamed base layer: the UI shows its own default name.
    pub name: String,
    pub visible: bool,
    pub locked: bool,
    /// Number of objects on the layer.
    pub count: u32,
    /// New objects are drawn on this layer.
    pub active: bool,
    /// The base layer cannot be deleted.
    pub is_base: bool,
}

#[uniffi::export]
impl PageDoc {
    /// The layers, bottom to top (the last is drawn on top). The base layer is always there.
    pub fn layers(&self) -> Vec<LayerInfo> {
        let st = self.state.lock().unwrap();
        let page = st.doc.page();
        let active = st.doc.active_layer();
        page.layers
            .iter()
            .map(|l| LayerInfo {
                id: l.id.clone(),
                name: l.name.clone(),
                visible: l.visible,
                locked: l.locked,
                count: page.items.iter().filter(|it| page.layer_of(&it.id).id == l.id).count() as u32,
                active: l.id == active,
                is_base: l.id == BASE_LAYER,
            })
            .collect()
    }

    /// Add a layer above the others and return its id. One undo step.
    pub fn add_layer(&self, name: String) -> String {
        let mut st = self.state.lock().unwrap();
        st.seq += 1;
        let id = format!("l{}", new_id(st.seq));
        st.doc.add_layer(&id, name.trim());
        st.persist();
        id
    }

    pub fn rename_layer(&self, id: String, name: String) -> bool {
        let mut st = self.state.lock().unwrap();
        let changed = st.doc.rename_layer(&id, name.trim());
        st.persist();
        changed
    }

    pub fn set_layer_visible(&self, id: String, visible: bool) -> bool {
        let mut st = self.state.lock().unwrap();
        let changed = st.doc.set_layer_visible(&id, visible);
        st.persist();
        changed
    }

    pub fn set_layer_locked(&self, id: String, locked: bool) -> bool {
        let mut st = self.state.lock().unwrap();
        let changed = st.doc.set_layer_locked(&id, locked);
        st.persist();
        changed
    }

    /// Move a layer one place up (drawn later, above) or down.
    pub fn move_layer(&self, id: String, up: bool) -> bool {
        let mut st = self.state.lock().unwrap();
        let changed = st.doc.move_layer(&id, up);
        st.persist();
        changed
    }

    /// Delete a layer; its objects move to the base layer. The base layer stays.
    pub fn delete_layer(&self, id: String) -> bool {
        let mut st = self.state.lock().unwrap();
        let changed = st.doc.delete_layer(&id);
        st.persist();
        changed
    }

    /// Move objects to a layer, as one undo step.
    pub fn assign_layer(&self, ids: Vec<String>, layer: String) -> bool {
        let mut st = self.state.lock().unwrap();
        let refs: Vec<&str> = ids.iter().map(String::as_str).collect();
        let changed = st.doc.assign_layer(&refs, &layer);
        st.persist();
        changed
    }

    /// Id of the layer of an object (the base layer's id if it is not on another one).
    pub fn layer_of(&self, id: String) -> String {
        let st = self.state.lock().unwrap();
        st.doc.page().layer_of(&id).id.clone()
    }

    /// Choose the layer new objects are drawn on (this view only; not saved). A hidden or
    /// locked layer counts as the base layer. Returns the layer in effect.
    pub fn set_active_layer(&self, id: String) -> String {
        let mut st = self.state.lock().unwrap();
        st.doc.set_active_layer(Some(&id));
        st.doc.active_layer().to_string()
    }

    /// The layer new objects go to now.
    pub fn active_layer(&self) -> String {
        self.state.lock().unwrap().doc.active_layer().to_string()
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::InkTool;

    fn draw(doc: &PageDoc, y: f64) {
        doc.begin_stroke(InkTool::Pen, 0, 3.0, 10.0, y, 0.5);
        doc.add_point(80.0, y + 2.0, 0.5);
        doc.end_stroke(1.0, false);
    }

    #[test]
    fn hidden_layers_are_not_drawn_hit_or_exported_and_locked_ones_are_not_editable() {
        let doc = PageDoc::new_in_memory();
        draw(&doc, 10.0);
        let l = doc.add_layer("Grid".into());
        assert_eq!(doc.set_active_layer(l.clone()), l);
        draw(&doc, 50.0);
        let id = doc.add_text(10.0, 100.0, 100.0, 20.0, "On layer".into(), 16.0, 0);
        assert_eq!(doc.layer_of(id.clone()), l);
        let info = doc.layers();
        assert_eq!(info.len(), 2);
        assert_eq!((info[0].count, info[1].count, info[1].active), (1, 2, true));
        assert_eq!(doc.layout().len(), 3);

        // locked: drawn, not hit, not erased, not selected
        assert!(doc.set_layer_locked(l.clone(), true));
        assert_eq!(doc.active_layer(), BASE_LAYER, "a locked layer is not drawn on");
        assert_eq!(doc.layout().len(), 3);
        assert_eq!(doc.text_at(20.0, 110.0), None);
        assert_eq!(doc.select_rect(0.0, 0.0, 200.0, 200.0).len(), 1, "only the base stroke");
        doc.begin_erase();
        assert!(
            !doc.erase_segment(10.0, 50.0, 80.0, 52.0, 6.0),
            "the eraser skips locked ink"
        );
        doc.cancel_erase();

        // hidden: not drawn, no text block listed, no hit
        assert!(doc.set_layer_locked(l.clone(), false));
        assert!(doc.set_layer_visible(l.clone(), false));
        assert_eq!(doc.layout().len(), 1);
        assert!(doc.text_blocks().is_empty());
        assert_eq!(doc.text_at(20.0, 110.0), None);
        assert_eq!(doc.item_count(), 3, "hidden items are kept");
        assert!(doc.undo());
        assert_eq!(doc.layout().len(), 3, "showing again is one undo step");
        assert!(doc.redo());

        // delete: items go to the base layer, none are lost
        assert!(doc.delete_layer(l.clone()));
        assert_eq!(doc.layout().len(), 3);
        assert_eq!(doc.layers().len(), 1);
        assert!(!doc.delete_layer(BASE_LAYER.into()));
    }

    #[test]
    fn layer_order_sets_the_drawing_order() {
        let doc = PageDoc::new_in_memory();
        let top = doc.add_layer("Top".into());
        draw(&doc, 10.0); // base
        doc.set_active_layer(top.clone());
        draw(&doc, 50.0); // top
        doc.set_active_layer(BASE_LAYER.into());
        draw(&doc, 90.0); // base again, created last
        let keys = doc.layout();
        let ys: Vec<f32> = keys
            .iter()
            .map(|k| doc.geometry(k.clone()).unwrap().coords[1])
            .collect();
        assert!(
            ys[2] > 40.0 && ys[2] < 60.0,
            "the stroke of the upper layer is drawn last: {ys:?}"
        );
        assert!(doc.move_layer(top, false));
        let ys: Vec<f32> = doc
            .layout()
            .iter()
            .map(|k| doc.geometry(k.clone()).unwrap().coords[1])
            .collect();
        assert!(ys[0] > 40.0 && ys[0] < 60.0, "moved below the base: {ys:?}");
    }

    #[test]
    fn layers_persist_and_sync_with_the_page() {
        let dir = std::env::temp_dir().join(format!("kahie-layers-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let path = dir.join("p.kpage").to_string_lossy().to_string();
        let l;
        {
            let doc = PageDoc::open(path.clone()).unwrap();
            l = doc.add_layer("Corrections".into());
            doc.set_active_layer(l.clone());
            draw(&doc, 10.0);
            doc.set_layer_visible(l.clone(), false);
            doc.save().unwrap();
        }
        let doc = PageDoc::open(path).unwrap();
        let info = doc.layers();
        assert_eq!(info.len(), 2);
        assert_eq!(
            (info[1].name.as_str(), info[1].visible, info[1].count),
            ("Corrections", false, 1)
        );
        assert!(doc.layout().is_empty());
        let _ = std::fs::remove_dir_all(dir);
    }
}
