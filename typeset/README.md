# Typeset PDF (optional module)

Markdown export of a notebook (`notebook.md` + `assets/`) → Typst → PDF. Maths typed as LaTeX goes through MiTeX.
Built as `libkahie_typeset.so` for the Android module `app/android/typeset` (see `app/android/build-core.sh`), and
as a normal Rust library for tests: `cargo test --release` here (its own workspace, so the core's build and
licence checks are unaffected). `cargo run --release --example render -- in.md out.pdf` typesets a file.

The spike (docs/spikes/p0-09-typesetting.md) measured about 50 MB on x86-64 with every font; the module is
optional for that reason. Licences: Typst, MiTeX, typst-as-lib, pulldown-cmark are Apache-2.0 or MIT.
