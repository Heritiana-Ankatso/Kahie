//! Optional module "Typeset PDF" (docs/spikes/p0-09-typesetting.md): the Markdown export of a
//! notebook becomes a document laid out by Typst — headings, justified paragraphs flowing over
//! pages, lists, pictures — with maths typed as LaTeX converted by MiTeX.

use pulldown_cmark::{CodeBlockKind, Event, HeadingLevel, Options, Parser, Tag, TagEnd};
use std::path::Path;

mod ffi;

const PRELUDE: &str = include_str!("../prelude.typ");

/// Symbol modifiers renamed in Typst 0.14+ that MiTeX 0.2 still emits.
fn fixup(typ: &str) -> String {
    typ.replace("angle.l", "chevron.l").replace("angle.r", "chevron.r")
}

/// Maths for Typst: the LaTeX through MiTeX; text when MiTeX cannot read it, so a bad formula never stops the document.
fn math(latex: &str, display: bool) -> String {
    match mitex::convert_math(latex, None) {
        Ok(t) if !t.trim().is_empty() => {
            let t = fixup(&t);
            if display {
                format!("$ {t} $")
            } else {
                format!("${t}$")
            }
        }
        _ => format!("#raw({:?})", latex),
    }
}

/// Typst markup characters in running text, escaped.
fn escape(t: &str) -> String {
    let mut o = String::with_capacity(t.len());
    for c in t.chars() {
        if "\\#$*_`<>@~[]/=-+".contains(c) {
            o.push('\\');
        }
        o.push(c);
    }
    o
}

/// Typst source for a Markdown document; pictures are referred to by their path under the assets folder.
pub fn markdown_to_typst(md: &str) -> String {
    let opts = Options::ENABLE_MATH | Options::ENABLE_STRIKETHROUGH | Options::ENABLE_TABLES;
    let mut o = format!(
        "#set page(paper: \"a4\", margin: (x: 2.2cm, y: 2.4cm), numbering: \"1\")\n\
         #set text(font: \"New Computer Modern\", size: 11pt, lang: \"fr\")\n\
         #set par(justify: true, leading: 0.65em)\n\
         #show heading: set block(above: 1.2em, below: 0.7em)\n{PRELUDE}\n"
    );
    let mut list_depth: Vec<Option<u64>> = vec![];
    for ev in Parser::new_ext(md, opts) {
        match ev {
            Event::Start(Tag::Heading { level, .. }) => {
                let n = match level {
                    HeadingLevel::H1 => 1,
                    HeadingLevel::H2 => 2,
                    HeadingLevel::H3 => 3,
                    _ => 4,
                };
                o.push_str(&format!("\n{} ", "=".repeat(n)));
            }
            Event::End(TagEnd::Heading(_)) => o.push('\n'),
            Event::Start(Tag::Paragraph) => o.push('\n'),
            Event::End(TagEnd::Paragraph) => o.push('\n'),
            Event::Start(Tag::Strong) => o.push_str("#strong["),
            Event::End(TagEnd::Strong) => o.push(']'),
            Event::Start(Tag::Emphasis) => o.push_str("#emph["),
            Event::End(TagEnd::Emphasis) => o.push(']'),
            Event::Start(Tag::Strikethrough) => o.push_str("#strike["),
            Event::End(TagEnd::Strikethrough) => o.push(']'),
            Event::Start(Tag::List(first)) => {
                list_depth.push(first);
                o.push('\n');
            }
            Event::End(TagEnd::List(_)) => {
                list_depth.pop();
                o.push('\n');
            }
            Event::Start(Tag::Item) => {
                let pad = "  ".repeat(list_depth.len().saturating_sub(1));
                o.push_str(&format!("{pad}{} ", if matches!(list_depth.last(), Some(Some(_))) { "+" } else { "-" }));
            }
            Event::End(TagEnd::Item) => o.push('\n'),
            Event::Start(Tag::Image { dest_url, .. }) => {
                o.push_str(&format!("\n#align(center, image({:?}, width: 80%))\n", dest_url.to_string()));
            }
            Event::End(TagEnd::Image) => {}
            Event::Start(Tag::CodeBlock(kind)) => {
                let _ = matches!(kind, CodeBlockKind::Indented);
                o.push_str("\n```\n");
            }
            Event::End(TagEnd::CodeBlock) => o.push_str("```\n"),
            Event::Text(t) => o.push_str(&escape(&t)),
            Event::Code(c) => o.push_str(&format!("#raw({:?})", c.to_string())),
            Event::InlineMath(m) => o.push_str(&math(&m, false)),
            Event::DisplayMath(m) => o.push_str(&format!("\n{}\n", math(&m, true))),
            Event::SoftBreak => o.push(' '),
            Event::HardBreak => o.push_str(" \\\n"),
            Event::Rule => o.push_str("\n#line(length: 100%, stroke: 0.4pt)\n"),
            _ => {}
        }
    }
    o
}

/// The PDF of a Markdown document; pictures are read from `assets_dir` (the folder that holds `assets/`).
pub fn markdown_to_pdf(md: &str, assets_dir: &Path) -> Result<Vec<u8>, String> {
    use typst_as_lib::TypstEngine;
    let src = markdown_to_typst(md);
    let mut files: Vec<(String, Vec<u8>)> = vec![];
    let assets = assets_dir.join("assets");
    if let Ok(rd) = std::fs::read_dir(&assets) {
        for e in rd.flatten() {
            if let (Some(n), Ok(bytes)) = (e.file_name().to_str().map(String::from), std::fs::read(e.path())) {
                files.push((format!("assets/{n}"), bytes));
            }
        }
    }
    let engine = TypstEngine::builder()
        .main_file(src)
        .fonts(typst_assets::fonts())
        .with_static_file_resolver(files.iter().map(|(n, b)| (n.as_str(), b.as_slice())))
        .build();
    let doc: typst_layout::PagedDocument = engine.compile().output.map_err(|e| format!("{e:?}"))?;
    typst_pdf::pdf(&doc, &typst_pdf::PdfOptions::default()).map_err(|e| format!("{e:?}"))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn headings_lists_and_maths() {
        let t = markdown_to_typst("# Cours\n\nSoit $x^2$ :\n\n$$\n\\frac{a}{b}\n$$\n\n- un\n- deux\n\n1. a\n2. b\n");
        assert!(t.contains("\n= Cours\n"));
        assert!(t.contains("\n- un\n") && t.contains("\n+ a\n"));
        assert!(t.contains("$ ") && t.contains("frac"), "{t}");
    }

    #[test]
    fn markup_characters_are_escaped() {
        let t = markdown_to_typst("50 % de #1 et a_b\n");
        assert!(t.contains("\\#1") && t.contains("a\\_b"), "{t}");
    }

    #[test]
    fn a_bad_formula_does_not_stop_the_document() {
        let t = markdown_to_typst("$\\unknowncommand{{$\n");
        assert!(!t.is_empty());
    }

    #[test]
    fn makes_a_pdf() {
        let dir = std::env::temp_dir().join(format!("kahie-typeset-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let md = "# Titre\n\nUn paragraphe avec $x^2 + 1$ et **gras**.\n\n$$\n\\int_0^1 f(x)\\,dx = \\frac{1}{2}\n$$\n\n## Liste\n\n- a\n- b\n";
        let pdf = markdown_to_pdf(md, &dir).expect("pdf");
        assert!(pdf.starts_with(b"%PDF"));
        std::fs::remove_dir_all(dir).ok();
    }
}
