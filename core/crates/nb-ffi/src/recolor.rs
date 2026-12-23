//! Recolour a selection: tap a colour while objects are selected and they take it, as in
//! other note apps. Kept apart so the page API in `lib.rs` stays readable.

use crate::PageDoc;
use nb_model::{Content, Item, Op};

/// `item` in colour `rgb` (`0xRRGGBB`), or `None` when it has no colour to change (images,
/// attachments) or already has that colour.
///
/// - Ink of any tool: the stroke's colour. Transparency comes from the tool (highlighter,
///   pencil), not from the colour, so a highlighter stays see-through.
/// - Text: the block's colour, and colours set on parts of it are dropped, so all of it takes
///   the new colour; bold, italic, headings and lists stay.
/// - Maths: the formula's colour.
/// - Plots: every line that draws something gets the colour in its style (`#rrggbb`), keeping
///   `thick`, `dashed` and `hidden` ([`nb_math::plot::recolor_lines`]).
fn recolored(item: &Item, rgb: u32) -> Option<Item> {
    let mut it = item.clone();
    match &mut it.content {
        Content::Stroke(s) => s.color = rgb,
        Content::Text { color, spans, .. } => {
            *color = rgb;
            for s in spans.iter_mut() {
                s.color = None;
            }
            spans.retain(|s| !s.is_plain());
        }
        Content::Math { color, .. } => *color = rgb,
        Content::Plot { exprs, .. } => *exprs = nb_math::plot::recolor_lines(exprs, rgb),
        Content::Image { .. } | Content::Attachment { .. } => return None,
    }
    (it != *item).then_some(it)
}

#[uniffi::export]
impl PageDoc {
    /// Give the items `ids` colour `rgb` (`0xRRGGBB`; the alpha byte is ignored) as one undo
    /// step, saved and synced like any edit. Items on hidden or locked layers, images and
    /// attachments, and items already in that colour are left alone. Returns how many changed.
    pub fn recolor_items(&self, ids: Vec<String>, rgb: u32) -> u32 {
        let rgb = rgb & 0xFF_FFFF;
        let mut st = self.state.lock().unwrap();
        let page = st.doc.page();
        let changed: Vec<Item> = page
            .items
            .iter()
            .filter(|it| ids.contains(&it.id) && page.is_editable(&it.id))
            .filter_map(|it| recolored(it, rgb))
            .collect();
        let n = changed.len() as u32;
        if n > 0 {
            let op = Op::update(st.doc.page(), changed);
            st.commit(op);
        }
        n
    }
}

#[cfg(test)]
mod tests {
    use crate::{InkTool, PageDoc, RichSpan};

    fn stroke(doc: &PageDoc, tool: InkTool, y: f64) {
        doc.begin_stroke(tool, 0x1d1d1f, 3.0, 0.0, y, 0.5);
        for i in 1..20 {
            doc.add_point(i as f64 * 5.0, y, 0.5);
        }
        doc.end_stroke(1.0, false);
    }

    fn ids(doc: &PageDoc) -> Vec<String> {
        doc.layout()
            .iter()
            .map(|k| k.split(':').next().unwrap().to_string())
            .collect()
    }

    #[test]
    fn every_kind_takes_the_colour_in_one_undo_step() {
        let doc = PageDoc::new_in_memory();
        stroke(&doc, InkTool::Pen, 10.0);
        stroke(&doc, InkTool::Highlighter, 40.0);
        let spans = vec![
            RichSpan {
                start: 0,
                end: 2,
                bold: true,
                italic: false,
                underline: false,
                color: Some(0xff0000),
                heading: 0,
                list: 0,
                line: 0,
            },
            RichSpan {
                start: 3,
                end: 5,
                bold: false,
                italic: false,
                underline: false,
                color: Some(0x00ff00),
                heading: 0,
                list: 0,
                line: 0,
            },
        ];
        doc.add_rich_text(0.0, 80.0, 200.0, 30.0, "ab cd".into(), spans, 20.0, 0x1d1d1f);
        doc.add_math(0.0, 120.0, 100.0, 40.0, "x^2".into(), 20.0, 0x1d1d1f);
        doc.add_plot(
            0.0,
            200.0,
            200.0,
            150.0,
            vec!["y = x [red, thick]".into(), "axes off".into()],
            -2.0,
            2.0,
            -2.0,
            2.0,
        )
        .unwrap();
        let all = ids(&doc);
        assert_eq!(all.len(), 5);
        let before_hl_alpha = doc.geometry(doc.layout()[1].clone()).unwrap().alpha;

        assert_eq!(doc.recolor_items(all.clone(), 0xFF2B59C3), 5);
        let keys = doc.layout();
        assert_eq!(doc.geometry(keys[0].clone()).unwrap().color, 0x2B59C3);
        let hl = doc.geometry(keys[1].clone()).unwrap();
        assert_eq!(
            (hl.color, hl.alpha),
            (0x2B59C3, before_hl_alpha),
            "the highlighter stays see-through"
        );
        assert!(before_hl_alpha < 1.0);
        let text = &doc.text_blocks()[0];
        assert_eq!(text.color, 0x2B59C3);
        assert!(text.spans.iter().all(|s| s.color.is_none()));
        assert!(text.spans.iter().any(|s| s.bold), "other formatting stays");
        assert_eq!(doc.math_blocks()[0].color, 0x2B59C3);
        let plot = &doc.plot_blocks()[0];
        assert_eq!(
            plot.exprs,
            vec!["y = x [#2b59c3, thick]".to_string(), "axes off".to_string()]
        );
        assert_eq!(plot.colors[0], 0xFF2B59C3);

        // Same colour again: nothing to do, no extra undo step.
        assert_eq!(doc.recolor_items(all.clone(), 0x2B59C3), 0);
        // One undo brings every colour back.
        assert!(doc.undo());
        let keys = doc.layout();
        assert_eq!(doc.geometry(keys[0].clone()).unwrap().color, 0x1d1d1f);
        assert_eq!(
            doc.text_blocks()[0].spans.iter().filter(|s| s.color.is_some()).count(),
            2
        );
        assert_eq!(doc.plot_blocks()[0].exprs[0], "y = x [red, thick]");
        assert!(doc.redo());
        assert_eq!(doc.math_blocks()[0].color, 0x2B59C3);
    }

    #[test]
    fn locked_layers_and_unknown_ids_are_left_alone() {
        let doc = PageDoc::new_in_memory();
        stroke(&doc, InkTool::Pen, 10.0);
        let id = ids(&doc)[0].clone();
        let layer = doc.add_layer("top".into());
        doc.assign_layer(vec![id.clone()], layer.clone());
        doc.set_layer_locked(layer, true);
        assert_eq!(doc.recolor_items(vec![id, "nope".into()], 0xff0000), 0);
        assert_eq!(doc.geometry(doc.layout()[0].clone()).unwrap().color, 0x1d1d1f);
    }
}
