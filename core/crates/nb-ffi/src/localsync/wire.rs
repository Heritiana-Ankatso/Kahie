//! The encrypted channel between two paired devices.
//!
//! Both devices hold the group secret `K` (32 random bytes) since pairing. A connection starts
//! with an ephemeral X25519 exchange mixed with `K` (so only paired devices can complete it, and
//! a recorded session cannot be decrypted later even if `K` leaks):
//!
//! ```text
//! I → R: "KLS1" ‖ group id (16) ‖ X25519 public key of I (32)
//! R → I: X25519 public key of R (32) ‖ HMAC(confirm_R, transcript) (32)
//! I → R: HMAC(confirm_I, transcript) (32)
//! ```
//!
//! `transcript` is everything above before the tags. HKDF-SHA256 (salt `K`, input the X25519
//! shared secret, info bound to the transcript hash) gives one ChaCha20-Poly1305 key per
//! direction and the two confirmation keys. After that, every message is
//! `length (u32, big-endian) ‖ ChaCha20-Poly1305(message)` with a per-direction counter as nonce,
//! so a message cannot be altered, replayed, dropped or reordered unnoticed.

use ring::aead::{Aad, LessSafeKey, Nonce, UnboundKey, CHACHA20_POLY1305};
use ring::agreement::{agree_ephemeral, EphemeralPrivateKey, UnparsedPublicKey, X25519};
use ring::rand::{SecureRandom, SystemRandom};
use ring::{digest, hkdf, hmac};
use std::io::{Read, Write};

pub(crate) const MAGIC_SYNC: &[u8; 4] = b"KLS1";
pub(crate) const MAGIC_PAIR: &[u8; 4] = b"KLP1";
/// Largest message after decryption (updates are cut into parts below this).
pub(crate) const MAX_MESSAGE: usize = 4 << 20;

/// 16 bytes that name a group of paired devices without revealing its secret.
pub(crate) fn group_id(secret: &[u8; 32]) -> [u8; 16] {
    let tag = hmac::sign(&hmac::Key::new(hmac::HMAC_SHA256, secret), b"kahie lan sync group id");
    let mut out = [0u8; 16];
    out.copy_from_slice(&tag.as_ref()[..16]);
    out
}

pub(crate) fn hex(b: &[u8]) -> String {
    b.iter().map(|x| format!("{x:02x}")).collect()
}

pub(crate) fn unhex(s: &str) -> Option<Vec<u8>> {
    if !s.len().is_multiple_of(2) {
        return None;
    }
    (0..s.len())
        .step_by(2)
        .map(|i| u8::from_str_radix(s.get(i..i + 2)?, 16).ok())
        .collect()
}

pub(crate) fn random<const N: usize>() -> [u8; N] {
    let mut b = [0u8; N];
    SystemRandom::new().fill(&mut b).expect("random source");
    b
}

struct Len(usize);
impl hkdf::KeyType for Len {
    fn len(&self) -> usize {
        self.0
    }
}

/// 128 bytes of key material: k_i2r, k_r2i, confirm_r, confirm_i.
fn derive(secret: &[u8], shared: &[u8], transcript: &[u8]) -> [u8; 128] {
    let th = digest::digest(&digest::SHA256, transcript);
    let mut info = b"kahie lan sync v1 ".to_vec();
    info.extend_from_slice(th.as_ref());
    let prk = hkdf::Salt::new(hkdf::HKDF_SHA256, secret).extract(shared);
    let infos = [info.as_slice()];
    let okm = prk.expand(&infos, Len(128)).expect("hkdf length");
    let mut out = [0u8; 128];
    okm.fill(&mut out).expect("hkdf fill");
    out
}

fn tag(key: &[u8], transcript: &[u8]) -> hmac::Tag {
    hmac::sign(&hmac::Key::new(hmac::HMAC_SHA256, key), transcript)
}

fn verify(key: &[u8], transcript: &[u8], got: &[u8]) -> bool {
    hmac::verify(&hmac::Key::new(hmac::HMAC_SHA256, key), transcript, got).is_ok()
}

fn ephemeral() -> Result<(EphemeralPrivateKey, [u8; 32]), String> {
    let rng = SystemRandom::new();
    let k = EphemeralPrivateKey::generate(&X25519, &rng).map_err(|_| "no random source")?;
    let p = k.compute_public_key().map_err(|_| "key error")?;
    let mut pk = [0u8; 32];
    pk.copy_from_slice(p.as_ref());
    Ok((k, pk))
}

fn shared(k: EphemeralPrivateKey, peer: &[u8]) -> Result<Vec<u8>, String> {
    agree_ephemeral(k, &UnparsedPublicKey::new(&X25519, peer), |s| s.to_vec()).map_err(|_| "bad peer key".to_string())
}

fn io(e: std::io::Error) -> String {
    e.to_string()
}

/// One direction of an established channel.
pub(crate) struct Sealer {
    key: LessSafeKey,
    counter: u64,
}

impl Sealer {
    /// One-off key of a pairing exchange (a fresh key, so counter 0 is safe).
    pub(crate) fn new_for_pairing(k: &[u8; 32]) -> Self {
        Self::new(k)
    }

    fn new(k: &[u8]) -> Self {
        Self {
            key: LessSafeKey::new(UnboundKey::new(&CHACHA20_POLY1305, k).expect("32-byte key")),
            counter: 0,
        }
    }

    fn nonce(&mut self) -> Result<Nonce, String> {
        let mut n = [0u8; 12];
        n[4..].copy_from_slice(&self.counter.to_be_bytes());
        self.counter = self.counter.checked_add(1).ok_or("too many messages")?;
        Ok(Nonce::assume_unique_for_key(n))
    }

    pub(crate) fn seal(&mut self, plain: &[u8]) -> Result<Vec<u8>, String> {
        let nonce = self.nonce()?;
        let mut body = plain.to_vec();
        self.key
            .seal_in_place_append_tag(nonce, Aad::empty(), &mut body)
            .map_err(|_| "encryption failed")?;
        Ok(body)
    }

    pub(crate) fn open(&mut self, sealed: &[u8]) -> Result<Vec<u8>, String> {
        let nonce = self.nonce()?;
        let mut body = sealed.to_vec();
        let plain = self
            .key
            .open_in_place(nonce, Aad::empty(), &mut body)
            .map_err(|_| "a message failed authentication")?;
        Ok(plain.to_vec())
    }
}

/// Write one sealed message.
pub(crate) fn send(w: &mut impl Write, sealer: &mut Sealer, plain: &[u8]) -> Result<(), String> {
    if plain.len() > MAX_MESSAGE + 1024 {
        return Err("message too large".into());
    }
    let sealed = sealer.seal(plain)?;
    let mut frame = Vec::with_capacity(4 + sealed.len());
    frame.extend_from_slice(&(sealed.len() as u32).to_be_bytes());
    frame.extend_from_slice(&sealed);
    w.write_all(&frame).map_err(io)?;
    w.flush().map_err(io)
}

/// Read one sealed message (blocking).
pub(crate) fn recv(r: &mut impl Read, opener: &mut Sealer) -> Result<Vec<u8>, String> {
    let mut len = [0u8; 4];
    r.read_exact(&mut len).map_err(io)?;
    let n = u32::from_be_bytes(len) as usize;
    if !(16..=MAX_MESSAGE + 1024 + 16).contains(&n) {
        return Err("bad message length".into());
    }
    let mut buf = vec![0u8; n];
    r.read_exact(&mut buf).map_err(io)?;
    opener.open(&buf)
}

pub(crate) struct Channel {
    pub(crate) tx: Sealer,
    pub(crate) rx: Sealer,
}

/// Initiator side of the handshake (the magic is sent here).
pub(crate) fn connect(stream: &mut (impl Read + Write), secret: &[u8; 32]) -> Result<Channel, String> {
    let (k, pk_i) = ephemeral()?;
    let mut hello = MAGIC_SYNC.to_vec();
    hello.extend_from_slice(&group_id(secret));
    hello.extend_from_slice(&pk_i);
    stream.write_all(&hello).map_err(io)?;
    let mut reply = [0u8; 64];
    stream
        .read_exact(&mut reply)
        .map_err(|_| "the other device did not accept this pairing".to_string())?;
    let mut transcript = hello.clone();
    transcript.extend_from_slice(&reply[..32]);
    let keys = derive(secret, &shared(k, &reply[..32])?, &transcript);
    if !verify(&keys[64..96], &transcript, &reply[32..]) {
        return Err("the other device is not paired with this one".into());
    }
    stream
        .write_all(tag(&keys[96..128], &transcript).as_ref())
        .map_err(io)?;
    Ok(Channel {
        tx: Sealer::new(&keys[..32]),
        rx: Sealer::new(&keys[32..64]),
    })
}

/// Responder side, after the 4-byte magic was read. `None`: not our group (close quietly).
pub(crate) fn accept(stream: &mut (impl Read + Write), secret: &[u8; 32]) -> Result<Option<Channel>, String> {
    let mut rest = [0u8; 48];
    stream.read_exact(&mut rest).map_err(io)?;
    if rest[..16] != group_id(secret) {
        return Ok(None);
    }
    let (k, pk_r) = ephemeral()?;
    let mut transcript = MAGIC_SYNC.to_vec();
    transcript.extend_from_slice(&rest);
    transcript.extend_from_slice(&pk_r);
    let keys = derive(secret, &shared(k, &rest[16..48])?, &transcript);
    let mut reply = pk_r.to_vec();
    reply.extend_from_slice(tag(&keys[64..96], &transcript).as_ref());
    stream.write_all(&reply).map_err(io)?;
    let mut t = [0u8; 32];
    stream.read_exact(&mut t).map_err(io)?;
    if !verify(&keys[96..128], &transcript, &t) {
        return Err("a device that is not paired tried to connect".into());
    }
    Ok(Some(Channel {
        tx: Sealer::new(&keys[32..64]),
        rx: Sealer::new(&keys[..32]),
    }))
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::net::{TcpListener, TcpStream};

    fn pair_up(a: [u8; 32], b: [u8; 32]) -> (Result<Channel, String>, Result<Option<Channel>, String>) {
        let l = TcpListener::bind("127.0.0.1:0").unwrap();
        let addr = l.local_addr().unwrap();
        let server = std::thread::spawn(move || {
            let (mut s, _) = l.accept().unwrap();
            let mut m = [0u8; 4];
            s.read_exact(&mut m).unwrap();
            assert_eq!(&m, MAGIC_SYNC);
            let r = accept(&mut s, &b);
            if let Ok(Some(mut ch)) = r {
                let got = recv(&mut s, &mut ch.rx).unwrap();
                send(&mut s, &mut ch.tx, &got).unwrap();
                return Ok(Some(ch));
            }
            r
        });
        let mut c = TcpStream::connect(addr).unwrap();
        c.set_read_timeout(Some(std::time::Duration::from_secs(2))).unwrap();
        let r = connect(&mut c, &a).map(|mut ch| {
            send(&mut c, &mut ch.tx, b"hello").unwrap();
            assert_eq!(recv(&mut c, &mut ch.rx).unwrap(), b"hello");
            ch
        });
        (r, server.join().unwrap())
    }

    #[test]
    fn same_group_connects_and_talks() {
        let k = random::<32>();
        let (a, b) = pair_up(k, k);
        assert!(a.is_ok());
        assert!(matches!(b, Ok(Some(_))));
    }

    #[test]
    fn other_group_is_refused() {
        let (a, b) = pair_up(random::<32>(), random::<32>());
        assert!(a.is_err());
        assert!(matches!(b, Ok(None)));
    }

    #[test]
    fn tampered_message_is_rejected() {
        let mut a = Sealer::new(&[7u8; 32]);
        let mut b = Sealer::new(&[7u8; 32]);
        let mut s = a.seal(b"page").unwrap();
        s[0] ^= 1;
        assert!(b.open(&s).is_err());
        // Replaying an earlier message fails too (the counter moved on).
        let mut a = Sealer::new(&[7u8; 32]);
        let mut b = Sealer::new(&[7u8; 32]);
        let first = a.seal(b"one").unwrap();
        assert_eq!(b.open(&first).unwrap(), b"one");
        assert!(b.open(&first).is_err());
    }

    #[test]
    fn hex_round_trip() {
        assert_eq!(unhex(&hex(&[0, 1, 254, 255])).unwrap(), vec![0, 1, 254, 255]);
        assert!(unhex("abc").is_none());
        assert!(unhex("zz").is_none());
    }
}
