//! Pairing a new device with a 6-digit code (SPAKE2, a password-authenticated key exchange).
//!
//! The device already in the group shows a code; the new device types it. They run SPAKE2 with
//! the code as password, so someone listening on the Wi-Fi learns nothing they could use to
//! guess the code later, and each wrong try costs one of [`TRIES`]. Once both prove they got
//! the same key, the host sends the group secret, encrypted under that key.
//!
//! ```text
//! J → H: "KLP1" ‖ SPAKE2 message of J (33)
//! H → J: SPAKE2 message of H (33)
//! J → H: name length (u16) ‖ name ‖ HMAC(k, "join" ‖ name)
//! H → J: HMAC(k, "host") ‖ length (u32) ‖ ChaCha20-Poly1305(k', {secret, name})
//! ```

use super::wire::{self, hex, unhex, MAGIC_PAIR};
use ring::hmac;
use serde::{Deserialize, Serialize};
use spake2::{Ed25519Group, Identity, Password, Spake2};
use std::io::{Read, Write};
use std::time::{Duration, Instant};

pub(crate) const TRIES: u32 = 3;
pub(crate) const VALID_FOR: Duration = Duration::from_secs(300);
const MSG_LEN: usize = 33;

pub(crate) struct Pairing {
    pub(crate) code: String,
    pub(crate) tries_left: u32,
    pub(crate) until: Instant,
}

impl Pairing {
    pub(crate) fn new() -> Self {
        let r = wire::random::<4>();
        let n = u32::from_be_bytes(r) % 1_000_000;
        Self {
            code: format!("{n:06}"),
            tries_left: TRIES,
            until: Instant::now() + VALID_FOR,
        }
    }

    pub(crate) fn valid(&self) -> bool {
        self.tries_left > 0 && Instant::now() < self.until
    }
}

#[derive(Serialize, Deserialize)]
struct Welcome {
    secret: String,
    name: String,
}

fn ids() -> (Identity, Identity) {
    (Identity::new(b"kahie lan host"), Identity::new(b"kahie lan join"))
}

fn mac(key: &[u8], label: &[u8], data: &[u8]) -> hmac::Tag {
    let k = hmac::Key::new(hmac::HMAC_SHA256, key);
    let mut ctx = hmac::Context::with_key(&k);
    ctx.update(label);
    ctx.update(data);
    ctx.sign()
}

fn seal_key(key: &[u8]) -> [u8; 32] {
    let mut out = [0u8; 32];
    out.copy_from_slice(mac(key, b"seal", &[]).as_ref());
    out
}

fn io(e: std::io::Error) -> String {
    e.to_string()
}

/// Normalise what was typed: digits only.
pub(crate) fn clean_code(code: &str) -> String {
    code.chars().filter(char::is_ascii_digit).collect()
}

/// Outcome of a pairing attempt on the host side.
pub(crate) enum HostResult {
    Paired(String),
    WrongCode,
    Refused,
}

/// Host side, after the magic was read. `code`: the code shown on this device.
pub(crate) fn host(
    stream: &mut (impl Read + Write),
    code: &str,
    secret: &[u8; 32],
    name: &str,
) -> Result<HostResult, String> {
    let mut msg_j = [0u8; MSG_LEN];
    stream.read_exact(&mut msg_j).map_err(io)?;
    let (a, b) = ids();
    let (s, msg_h) = Spake2::<Ed25519Group>::start_a(&Password::new(code.as_bytes()), &a, &b);
    stream.write_all(&msg_h).map_err(io)?;
    let Ok(key) = s.finish(&msg_j) else {
        return Ok(HostResult::Refused);
    };
    let mut len = [0u8; 2];
    stream.read_exact(&mut len).map_err(io)?;
    let n = u16::from_be_bytes(len) as usize;
    if n > 200 {
        return Ok(HostResult::Refused);
    }
    let mut joiner = vec![0u8; n];
    stream.read_exact(&mut joiner).map_err(io)?;
    let mut tag = [0u8; 32];
    stream.read_exact(&mut tag).map_err(io)?;
    let k = hmac::Key::new(hmac::HMAC_SHA256, &key);
    let mut expect = b"join".to_vec();
    expect.extend_from_slice(&joiner);
    if hmac::verify(&k, &expect, &tag).is_err() {
        return Ok(HostResult::WrongCode);
    }
    let welcome = serde_json::to_vec(&Welcome {
        secret: hex(secret),
        name: name.to_string(),
    })
    .map_err(|e| e.to_string())?;
    let mut sealer = wire::Sealer::new_for_pairing(&seal_key(&key));
    let sealed = sealer.seal(&welcome)?;
    let mut out = mac(&key, b"host", &[]).as_ref().to_vec();
    out.extend_from_slice(&(sealed.len() as u32).to_be_bytes());
    out.extend_from_slice(&sealed);
    stream.write_all(&out).map_err(io)?;
    stream.flush().map_err(io)?;
    Ok(HostResult::Paired(String::from_utf8_lossy(&joiner).into_owned()))
}

/// Joining side: returns the group secret and the host's name.
pub(crate) fn join(stream: &mut (impl Read + Write), code: &str, name: &str) -> Result<([u8; 32], String), String> {
    let (a, b) = ids();
    let (s, msg_j) = Spake2::<Ed25519Group>::start_b(&Password::new(code.as_bytes()), &a, &b);
    let mut hello = MAGIC_PAIR.to_vec();
    hello.extend_from_slice(&msg_j);
    stream.write_all(&hello).map_err(io)?;
    let mut msg_h = [0u8; MSG_LEN];
    stream
        .read_exact(&mut msg_h)
        .map_err(|_| "the other device is not waiting for a pairing (show the code again)".to_string())?;
    let key = s.finish(&msg_h).map_err(|_| "pairing failed".to_string())?;
    let mut name_b = name.as_bytes().to_vec();
    name_b.truncate(200);
    let mut out = (name_b.len() as u16).to_be_bytes().to_vec();
    out.extend_from_slice(&name_b);
    out.extend_from_slice(mac(&key, b"join", &name_b).as_ref());
    stream.write_all(&out).map_err(io)?;
    let mut tag = [0u8; 32];
    stream.read_exact(&mut tag).map_err(|_| "wrong code".to_string())?;
    if hmac::verify(&hmac::Key::new(hmac::HMAC_SHA256, &key), b"host", &tag).is_err() {
        return Err("wrong code".into());
    }
    let mut len = [0u8; 4];
    stream.read_exact(&mut len).map_err(io)?;
    let n = u32::from_be_bytes(len) as usize;
    if n > 4096 {
        return Err("pairing failed".into());
    }
    let mut sealed = vec![0u8; n];
    stream.read_exact(&mut sealed).map_err(io)?;
    let plain = wire::Sealer::new_for_pairing(&seal_key(&key)).open(&sealed)?;
    let w: Welcome = serde_json::from_slice(&plain).map_err(|e| e.to_string())?;
    let secret: [u8; 32] = unhex(&w.secret)
        .and_then(|v| v.try_into().ok())
        .ok_or("pairing failed")?;
    Ok((secret, w.name))
}
