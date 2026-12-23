//! The C interface the app loads (libkahie_typeset.so): one call, files in and out, so nothing
//! but paths and a message cross the boundary.

use std::ffi::{c_char, CStr};
use std::path::Path;

fn c(p: *const c_char) -> Option<String> {
    if p.is_null() {
        return None;
    }
    unsafe { CStr::from_ptr(p) }.to_str().ok().map(String::from)
}

/// Reads `dir/notebook.md` (pictures under `dir/assets/`) and writes the PDF to `out`.
/// Returns 0, or 1 with a message in `err` (a buffer of `err_len` bytes, NUL-terminated).
///
/// # Safety
/// `dir` and `out` are NUL-terminated strings; `err` points to `err_len` writable bytes.
#[no_mangle]
pub unsafe extern "C" fn kahie_typeset_pdf(dir: *const c_char, out: *const c_char, err: *mut c_char, err_len: usize) -> i32 {
    let run = || -> Result<(), String> {
        let dir = c(dir).ok_or("bad folder")?;
        let out = c(out).ok_or("bad output")?;
        let md = std::fs::read_to_string(Path::new(&dir).join("notebook.md")).map_err(|e| e.to_string())?;
        let pdf = crate::markdown_to_pdf(&md, Path::new(&dir))?;
        std::fs::write(out, pdf).map_err(|e| e.to_string())
    };
    match std::panic::catch_unwind(run) {
        Ok(Ok(())) => 0,
        Ok(Err(m)) => put(err, err_len, &m),
        Err(_) => put(err, err_len, "typesetting failed"),
    }
}

fn put(err: *mut c_char, len: usize, msg: &str) -> i32 {
    if !err.is_null() && len > 0 {
        let n = msg.len().min(len - 1);
        unsafe {
            std::ptr::copy_nonoverlapping(msg.as_ptr(), err as *mut u8, n);
            *err.add(n) = 0;
        }
    }
    1
}
