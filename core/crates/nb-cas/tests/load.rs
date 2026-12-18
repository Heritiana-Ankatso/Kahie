//! The library as the app loads it: through `nb_math::cas::plugin` (dlopen), not as a Rust crate.
use nb_math::cas::{plugin::PluginCas, CasBackend, CasError};

fn library() -> std::path::PathBuf {
    // Integration tests run from target/<profile>/deps; the cdylib is in target/<profile>.
    let dir = std::env::current_exe()
        .unwrap()
        .parent()
        .unwrap()
        .parent()
        .unwrap()
        .to_path_buf();
    dir.join(if cfg!(target_os = "macos") {
        "libkahie_cas.dylib"
    } else {
        "libkahie_cas.so"
    })
}

#[test]
fn the_app_can_load_it_and_errors_come_back() {
    let cas = PluginCas::load(library().to_str().unwrap()).expect("load libkahie_cas");
    assert!(cas.available());
    match cas.eval("factor(x^2") {
        Err(CasError::Eval(m)) => assert!(m.contains("unclosed"), "{m}"),
        other => panic!("{other:?}"),
    }
    #[cfg(feature = "giac")]
    assert_eq!(cas.eval("2^100").unwrap().text, "1267650600228229401496703205376");
    #[cfg(not(feature = "giac"))]
    assert!(matches!(cas.eval("1+1"), Err(CasError::Eval(m)) if m.contains("not available")));
}
