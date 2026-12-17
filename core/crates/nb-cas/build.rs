fn main() {
    // A soname, so Android's linker knows the library by its name once loaded.
    let target = std::env::var("TARGET").unwrap_or_default();
    if target.contains("android") || target.contains("linux") {
        println!("cargo:rustc-cdylib-link-arg=-Wl,-soname,libkahie_cas.so");
    }
}
