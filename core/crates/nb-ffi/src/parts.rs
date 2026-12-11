//! Updates too large for one relay message (the relay accepts 16 MiB), e.g. a PDF of more than
//! about 15 MB in the notebook's asset page, travel as **parts**: `KHP1 ‖ id (8) ‖ index u32 ‖
//! total u32 ‖ bytes` (see `nb_store::access::PART_MAGIC`). The sender uploads them in order,
//! each acknowledged like an update; the receiver puts them back together here. With end-to-end
//! encryption the whole sealed update is split, so the relay sees only slices of ciphertext.

use nb_store::access::PART_MAGIC;
use std::collections::HashMap;

/// Largest part. The relay's limit is 16 MiB; this leaves ample room for the header and framing.
pub(crate) const PART_SIZE: usize = 8 << 20;
/// An update bigger than this is refused when received (memory), and at most this many
/// updates are put together at once.
const MAX_TOTAL: usize = 512 << 20;
const MAX_OPEN: usize = 4;
const HEADER: usize = 4 + 8 + 4 + 4;

/// `update` as the messages to send: itself when it fits, else its parts.
pub(crate) fn split(update: Vec<u8>, size: usize) -> Vec<Vec<u8>> {
    if update.len() <= size {
        return vec![update];
    }
    let mut id = [0u8; 8];
    // A failure of the system generator is not worth refusing an upload for: a clock-derived
    // id still differs between uploads (ids only need to differ between updates in flight).
    if ring::rand::SecureRandom::fill(&ring::rand::SystemRandom::new(), &mut id).is_err() {
        let t = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map_or(0, |d| d.as_nanos() as u64);
        id = t.to_be_bytes();
    }
    let total = update.len().div_ceil(size) as u32;
    update
        .chunks(size)
        .enumerate()
        .map(|(i, c)| {
            let mut m = Vec::with_capacity(HEADER + c.len());
            m.extend_from_slice(PART_MAGIC);
            m.extend_from_slice(&id);
            m.extend_from_slice(&(i as u32).to_be_bytes());
            m.extend_from_slice(&total.to_be_bytes());
            m.extend_from_slice(c);
            m
        })
        .collect()
}

struct Assembly {
    total: u32,
    parts: HashMap<u32, Vec<u8>>,
    bytes: usize,
}

/// What a received message is.
#[derive(Debug, PartialEq, Eq)]
pub(crate) enum Incoming {
    /// An ordinary update.
    Whole,
    /// A part of an update that is not complete yet.
    Partial,
    /// The last missing part: the whole update.
    Done(Vec<u8>),
    /// A malformed or unreasonable part, ignored.
    Bad,
}

#[derive(Default)]
pub(crate) struct Assembler {
    open: HashMap<[u8; 8], Assembly>,
}

impl Assembler {
    /// Whether some update is only partly received.
    pub(crate) fn pending(&self) -> bool {
        !self.open.is_empty()
    }

    pub(crate) fn feed(&mut self, msg: &[u8]) -> Incoming {
        if !nb_store::access::is_part(msg) {
            return Incoming::Whole;
        }
        if msg.len() < HEADER {
            return Incoming::Bad;
        }
        let id: [u8; 8] = msg[4..12].try_into().expect("8 bytes");
        let index = u32::from_be_bytes(msg[12..16].try_into().expect("4 bytes"));
        let total = u32::from_be_bytes(msg[16..20].try_into().expect("4 bytes"));
        let data = &msg[HEADER..];
        if total < 2 || index >= total || total > 1 << 20 {
            return Incoming::Bad;
        }
        if !self.open.contains_key(&id) && self.open.len() >= MAX_OPEN {
            return Incoming::Bad;
        }
        let a = self.open.entry(id).or_insert_with(|| Assembly {
            total,
            parts: HashMap::new(),
            bytes: 0,
        });
        if a.total != total || a.bytes.saturating_add(data.len()) > MAX_TOTAL {
            self.open.remove(&id);
            return Incoming::Bad;
        }
        if a.parts.insert(index, data.to_vec()).is_none() {
            a.bytes += data.len();
        }
        if a.parts.len() < a.total as usize {
            return Incoming::Partial;
        }
        let mut a = self.open.remove(&id).expect("present");
        let mut whole = Vec::with_capacity(a.bytes);
        for i in 0..a.total {
            whole.extend_from_slice(&a.parts.remove(&i).expect("all parts present"));
        }
        Incoming::Done(whole)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn data(n: usize) -> Vec<u8> {
        (0..n).map(|i| (i * 31 % 251) as u8).collect()
    }

    #[test]
    fn small_updates_are_not_split() {
        let u = data(100);
        assert_eq!(split(u.clone(), 100), vec![u]);
        assert_eq!(Assembler::default().feed(b"loro...."), Incoming::Whole);
    }

    #[test]
    fn parts_come_back_in_any_order_and_interleaved() {
        let (a, b) = (data(1000), data(777));
        let (pa, pb) = (split(a.clone(), 128), split(b.clone(), 100));
        assert_eq!((pa.len(), pb.len()), (8, 8));
        assert!(pa.iter().all(|m| m.len() <= 128 + HEADER));
        let mut asm = Assembler::default();
        assert!(!asm.pending());
        let mut done = vec![];
        let mut order: Vec<&Vec<u8>> = vec![];
        for (x, y) in pa.iter().rev().zip(pb.iter()) {
            order.push(x);
            order.push(y);
        }
        for m in order {
            match asm.feed(m) {
                Incoming::Partial => assert!(asm.pending()),
                Incoming::Done(w) => done.push(w),
                other => panic!("{other:?}"),
            }
        }
        assert!(!asm.pending());
        done.sort();
        let mut want = vec![a, b];
        want.sort();
        assert_eq!(done, want);
        // A repeated part changes nothing.
        let mut asm = Assembler::default();
        assert_eq!(asm.feed(&pa[0]), Incoming::Partial);
        assert_eq!(asm.feed(&pa[0]), Incoming::Partial);
    }

    #[test]
    fn bad_parts_are_refused() {
        let mut asm = Assembler::default();
        assert_eq!(asm.feed(b"KHP1short"), Incoming::Bad);
        let mut m = split(data(300), 100)[0].clone();
        m[16..20].copy_from_slice(&1u32.to_be_bytes()); // total 1
        assert_eq!(asm.feed(&m), Incoming::Bad);
        let mut m = split(data(300), 100)[0].clone();
        m[12..16].copy_from_slice(&9u32.to_be_bytes()); // index ≥ total
        assert_eq!(asm.feed(&m), Incoming::Bad);
        // Too many updates at once.
        for k in 0..MAX_OPEN {
            let mut m = split(data(300), 100)[0].clone();
            m[4] = k as u8 + 1;
            assert_eq!(asm.feed(&m), Incoming::Partial);
        }
        let mut m = split(data(300), 100)[0].clone();
        m[4] = 99;
        assert_eq!(asm.feed(&m), Incoming::Bad);
    }
}
