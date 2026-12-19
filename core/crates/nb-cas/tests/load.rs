//! The library as the app loads it: through `nb_math::cas::plugin` (dlopen), not as a Rust crate.
use nb_math::cas::{plugin::PluginCas, CasBackend, CasError};

fn library() -> std::path::PathBuf {
    // `cargo test` builds this crate as an rlib only, so build the cdylib the app ships, with
    // the same features and profile, in a target directory of its own (the outer cargo may still
    // hold the lock on the workspace's).
    let manifest = std::path::Path::new(env!("CARGO_MANIFEST_DIR"));
    let target = manifest.join("../../target/nb-cas-load-test");
    let mut cmd = std::process::Command::new(std::env::var("CARGO").unwrap_or_else(|_| "cargo".into()));
    cmd.current_dir(manifest)
        .args(["build", "-q", "--locked", "-p", "nb-cas", "--lib", "--target-dir"])
        .arg(&target);
    if cfg!(feature = "giac") {
        cmd.args(["--features", "giac"]);
    }
    let profile = if cfg!(debug_assertions) { "debug" } else { "release" };
    if profile == "release" {
        cmd.arg("--release");
    }
    assert!(
        cmd.status().expect("run cargo").success(),
        "cargo build -p nb-cas failed"
    );
    let name = if cfg!(target_os = "macos") {
        "libkahie_cas.dylib"
    } else {
        "libkahie_cas.so"
    };
    target.join(profile).join(name)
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
