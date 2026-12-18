//! The CAS as a separate shared library (`libkahie_cas.so`): the Android module "Maths tools".
//!
//! The app's core (`nb-ffi`) is built without Giac and loads this library at run time when the
//! module is installed ([`nb_math::cas::plugin`]), so the basic app does not carry Giac's
//! ≈ 11 MB. The C interface (version [`nb_math::cas::PLUGIN_ABI`]) is documented there.

use nb_math::cas::{CasBackend, CasError};
use std::ffi::{c_char, c_int, CStr, CString};

/// Interface version: see [`nb_math::cas::PLUGIN_ABI`].
#[no_mangle]
pub extern "C" fn kahie_cas_abi() -> u32 {
    nb_math::cas::PLUGIN_ABI
}

fn c_string(s: &str) -> *mut c_char {
    // Interior NULs cannot be returned in a C string: drop them.
    CString::new(s.replace('\0', "")).unwrap_or_default().into_raw()
}

fn eval(src: &str) -> Result<(String, String), String> {
    // Same check as the built-in CAS, before the engine (Giac would "repair" such input).
    nb_math::cas::check_brackets(src).map_err(|e| match e {
        CasError::Eval(m) => m,
        e => e.to_string(),
    })?;
    #[cfg(feature = "giac")]
    let cas: Box<dyn CasBackend> = Box::new(nb_math::cas::giac::GiacCas);
    #[cfg(not(feature = "giac"))]
    let cas: Box<dyn CasBackend> = Box::new(nb_math::cas::NoCas);
    match cas.eval(src) {
        Ok(r) => Ok((r.text, r.latex)),
        Err(CasError::Eval(m)) => Err(m),
        Err(e) => Err(e.to_string()),
    }
}

/// Evaluates `src`; returns 0 with the result's text and LaTeX, or 1 with the error message in
/// `text` (and an empty `latex`). Both strings are always set; free them with [`kahie_cas_free`].
///
/// # Safety
/// `src` must be a valid NUL-terminated string; `text` and `latex` must be valid pointers.
#[no_mangle]
pub unsafe extern "C" fn kahie_cas_eval2(src: *const c_char, text: *mut *mut c_char, latex: *mut *mut c_char) -> c_int {
    if text.is_null() || latex.is_null() {
        return 1;
    }
    let input = if src.is_null() {
        String::new()
    } else {
        CStr::from_ptr(src).to_string_lossy().into_owned()
    };
    // A panic must not cross the C boundary.
    let r = std::panic::catch_unwind(|| eval(&input)).unwrap_or_else(|_| Err("CAS internal error".into()));
    let (code, t, l) = match r {
        Ok((t, l)) => (0, t, l),
        Err(m) => (1, m, String::new()),
    };
    *text = c_string(&t);
    *latex = c_string(&l);
    code
}

/// Frees a string returned by [`kahie_cas_eval2`].
///
/// # Safety
/// `s` must come from [`kahie_cas_eval2`] and be freed once, or be null.
#[no_mangle]
pub unsafe extern "C" fn kahie_cas_free(s: *mut c_char) {
    if !s.is_null() {
        drop(CString::from_raw(s));
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn call(src: &str) -> (c_int, String, String) {
        let s = CString::new(src).unwrap();
        let (mut t, mut l) = (std::ptr::null_mut(), std::ptr::null_mut());
        // SAFETY: valid pointers; the strings are freed once below.
        unsafe {
            let code = kahie_cas_eval2(s.as_ptr(), &mut t, &mut l);
            let out = (
                code,
                CStr::from_ptr(t).to_string_lossy().into_owned(),
                CStr::from_ptr(l).to_string_lossy().into_owned(),
            );
            kahie_cas_free(t);
            kahie_cas_free(l);
            out
        }
    }

    #[test]
    fn unbalanced_input_is_an_error() {
        let (code, text, latex) = call("factor(x^2");
        assert_eq!(code, 1);
        assert!(text.contains("unclosed"), "{text}");
        assert!(latex.is_empty());
    }

    #[cfg(feature = "giac")]
    #[test]
    fn computes_exactly() {
        let (code, text, _) = call("2^100");
        assert_eq!((code, text.as_str()), (0, "1267650600228229401496703205376"));
    }

    #[cfg(not(feature = "giac"))]
    #[test]
    fn without_giac_it_says_so() {
        let (code, text, _) = call("1+1");
        assert_eq!(code, 1);
        assert!(text.contains("not available"), "{text}");
    }
}
