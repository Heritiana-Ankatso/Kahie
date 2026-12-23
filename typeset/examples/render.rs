//! `cargo run --release --example render -- notebook.md out.pdf`: typesets a Markdown file (pictures under ./assets).
fn main() {
    let a: Vec<String> = std::env::args().collect();
    let md = std::fs::read_to_string(&a[1]).expect("markdown");
    let dir = std::path::Path::new(&a[1]).parent().unwrap_or(std::path::Path::new("."));
    std::fs::write(&a[2], kahie_typeset::markdown_to_pdf(&md, dir).expect("pdf")).unwrap();
}
