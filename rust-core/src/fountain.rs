use base64::{engine::general_purpose::URL_SAFE_NO_PAD as B64, Engine};
use qrcode::{Color, EcLevel, QrCode};
use serde::Serialize;
use serde_json::{json, Value};
use std::{collections::HashSet, time::Instant};

pub const MAX_BYTES: usize = 262144;
type Result<T> = std::result::Result<T, &'static str>;

struct SplitMix(u64);
impl SplitMix {
    fn next(&mut self) -> u64 {
        self.0 = self.0.wrapping_add(0x9e3779b97f4a7c15);
        let mut z = self.0;
        z = (z ^ (z >> 30)).wrapping_mul(0xbf58476d1ce4e5b9);
        z = (z ^ (z >> 27)).wrapping_mul(0x94d049bb133111eb);
        z ^ (z >> 31)
    }
}

// Wire algorithm: integer-only soliton approximation. Reserve 10% for
// ripple replenishment, 10% for a spike, 80% for the ideal 1/(d*(d-1)) tail.
fn indices(k: usize, seed: u32) -> Vec<usize> {
    if (seed as usize) < k {
        return vec![seed as usize];
    }
    let mut rng = SplitMix(seed as u64);
    let roll = rng.next() % 10000;
    let degree = match roll {
        0..1000 => 1,
        1000..2000 => k.isqrt().clamp(3, 64),
        _ => 1 + 8000 / (10000 - roll as usize),
    }
    .min(k)
    .min(64);
    // Floyd sampling without replacement, exactly degree PRNG calls.
    let mut ids = Vec::with_capacity(degree);
    for i in k - degree..k {
        let j = (rng.next() % (i as u64 + 1)) as usize;
        ids.push(if ids.contains(&j) { i } else { j });
    }
    ids
}
fn xor(a: &mut [u8], b: &[u8]) {
    for (x, y) in a.iter_mut().zip(b) {
        *x ^= y;
    }
}

#[derive(Clone, Copy, PartialEq, Eq)]
struct Header {
    id: u16,
    total: usize,
    size: usize,
    k: usize,
    crc: u32,
}
pub struct Encoder {
    h: Header,
    padded: Vec<u8>,
}
impl Encoder {
    pub fn new(mut data: Vec<u8>, block_size: i32, id: u16) -> Result<Self> {
        let total = data.len();
        if !(1..=MAX_BYTES).contains(&total) {
            return Err("expected 1..262144 bytes");
        }
        let size = block_size.clamp(32, 256) as usize;
        let k = total.div_ceil(size);
        let h = Header {
            id,
            total,
            size,
            k,
            crc: crc32fast::hash(&data),
        };
        data.resize(k * size, 0);
        Ok(Self { h, padded: data })
    }
    pub fn info(&self) -> Value {
        let h = self.h;
        json!({"ok":true,"sessionId":format!("{:04X}",h.id),"totalBytes":h.total,"blockSize":h.size,"blockCount":h.k,"crc32Hex":format!("{:08X}",h.crc)})
    }
    pub fn droplet(&self, seed: u32) -> String {
        let h = self.h;
        let mut payload = vec![0; h.size];
        for i in indices(h.k, seed) {
            xor(&mut payload, &self.padded[i * h.size..(i + 1) * h.size]);
        }
        format!(
            "FQ1:{:04X}:{}:{}:{}:{seed:08X}:{:08X}:{}",
            h.id,
            h.total,
            h.size,
            h.k,
            h.crc,
            B64.encode(payload)
        )
    }
}

fn parse(text: &str) -> Option<(Header, u32, Vec<u8>)> {
    if text.len() > 400 || !text.is_ascii() {
        return None;
    }
    let mut fields = text.split(':');
    if fields.next()? != "FQ1" {
        return None;
    }
    fn hex(s: &str, n: usize) -> Option<u32> {
        if s.len() != n || !s.bytes().all(|b| b.is_ascii_hexdigit()) {
            return None;
        }
        u32::from_str_radix(s, 16).ok()
    }
    fn dec(s: &str) -> Option<usize> {
        if !s.bytes().all(|b| b.is_ascii_digit()) {
            return None;
        }
        s.parse().ok()
    }
    let id = hex(fields.next()?, 4)? as u16;
    let total = dec(fields.next()?)?;
    let size = dec(fields.next()?)?;
    let k = dec(fields.next()?)?;
    if !(1..=MAX_BYTES).contains(&total) || !(32..=256).contains(&size) || k != total.div_ceil(size)
    {
        return None;
    }
    let seed = hex(fields.next()?, 8)?;
    let crc = hex(fields.next()?, 8)?;
    let payload = B64.decode(fields.next()?).ok()?;
    if fields.next().is_some() || payload.len() != size {
        return None;
    }
    Some((
        Header {
            id,
            total,
            size,
            k,
            crc,
        },
        seed,
        payload,
    ))
}

// XOR of remaining indices identifies the final unknown in O(1).
struct Equation {
    remaining: usize,
    index_xor: usize,
    bytes: Vec<u8>,
}
struct Session {
    h: Header,
    blocks: Vec<Option<Vec<u8>>>,
    solved: usize,
    received: usize,
    seen: HashSet<u32>,
    equations: Vec<Equation>,
    links: Vec<Vec<usize>>,
    decoded: Vec<u8>,
}
impl Session {
    fn new(h: Header) -> Self {
        Self {
            h,
            blocks: vec![None; h.k],
            solved: 0,
            received: 0,
            seen: HashSet::new(),
            equations: vec![],
            links: vec![vec![]; h.k],
            decoded: vec![],
        }
    }
    fn push(&mut self, seed: u32, mut bytes: Vec<u8>) -> Result<()> {
        self.received = self.received.saturating_add(1);
        if self.solved == self.h.k {
            return self.check();
        }
        if self.seen.contains(&seed) {
            return Ok(());
        }
        let mut ids = indices(self.h.k, seed);
        ids.retain(|&i| {
            if let Some(block) = &self.blocks[i] {
                xor(&mut bytes, block);
                false
            } else {
                true
            }
        });
        // Bootstrap peeling without a singleton: (a+b+c) XOR (a+b) = c.
        // A link from an unknown i to a degree-two equation identifies its
        // other unknown via index_xor. Bound the search on hostile streams.
        if ids.len() == 3 {
            'pairs: for &i in &ids {
                for &link in self.links[i].iter().rev().take(32) {
                    let eq = &self.equations[link];
                    if eq.remaining == 2 && ids.contains(&(eq.index_xor ^ i)) {
                        let last = ids[0] ^ ids[1] ^ ids[2] ^ eq.index_xor;
                        xor(&mut bytes, &eq.bytes);
                        ids = vec![last];
                        break 'pairs;
                    }
                }
            }
        }
        match ids.len() {
            0 => {
                if bytes.iter().any(|&x| x != 0) {
                    return Err("inconsistent droplet");
                }
            }
            1 => self.peel(ids[0], bytes),
            n => {
                // Bound untrusted camera input. Singletons can still make progress at capacity.
                if self.equations.len() >= 4 * self.h.k + 128 {
                    return Err("equation limit");
                }
                self.seen.insert(seed);
                for &i in &ids {
                    self.links[i].push(self.equations.len());
                }
                self.equations.push(Equation {
                    remaining: n,
                    index_xor: ids.iter().fold(0, |x, i| x ^ i),
                    bytes,
                });
            }
        }
        if self.solved == self.h.k {
            let mut data = Vec::with_capacity(self.h.k * self.h.size);
            for block in self.blocks.iter().flatten() {
                data.extend_from_slice(block)
            }
            data.truncate(self.h.total);
            if crc32fast::hash(&data) == self.h.crc {
                self.decoded = data
            }
        }
        self.check()
    }
    fn check(&self) -> Result<()> {
        if self.solved == self.h.k && self.decoded.is_empty() {
            Err("CRC-32 mismatch; reset decoder")
        } else {
            Ok(())
        }
    }
    fn peel(&mut self, i: usize, bytes: Vec<u8>) {
        let mut ready = vec![(i, bytes)];
        while let Some((i, block)) = ready.pop() {
            if self.blocks[i].is_some() {
                continue;
            }
            for link in std::mem::take(&mut self.links[i]) {
                let eq = &mut self.equations[link];
                if eq.remaining <= 1 {
                    continue;
                }
                xor(&mut eq.bytes, &block);
                eq.index_xor ^= i;
                eq.remaining -= 1;
                if eq.remaining == 1 {
                    ready.push((eq.index_xor, std::mem::take(&mut eq.bytes)))
                }
            }
            self.blocks[i] = Some(block);
            self.solved += 1;
        }
    }
}

#[derive(Default)]
pub struct Decoder(Option<Session>);
impl Decoder {
    fn ingest(&mut self, text: &str) -> Result<()> {
        let (h, seed, bytes) = parse(text).ok_or("invalid FQ1 droplet")?;
        if let Some(s) = &self.0 {
            if s.h.id == h.id && s.h != h {
                return Err("conflicting session header");
            }
        }
        if self.0.as_ref().is_none_or(|s| s.h.id != h.id) {
            self.0 = Some(Session::new(h))
        }
        self.0.as_mut().ok_or("no session")?.push(seed, bytes)
    }
    pub fn feed(&mut self, text: &str) -> Value {
        let result = self.ingest(text);
        let s = self.0.as_ref();
        let solved: Vec<_> = s
            .into_iter()
            .flat_map(|s| {
                s.blocks
                    .iter()
                    .enumerate()
                    .filter_map(|(i, b)| b.as_ref().map(|_| i))
            })
            .collect();
        let complete = !self.bytes().is_empty();
        json!({"ok":result.is_ok(),"accepted":result.is_ok(),"sessionId":s.map(|s|format!("{:04X}",s.h.id)).unwrap_or_default(),"blockCount":s.map_or(0,|s|s.h.k),"solvedCount":solved.len(),"dropletsReceived":s.map_or(0,|s|s.received),"complete":complete,"crcValid":complete,"solvedBlocks":solved,"error":result.err().unwrap_or_default()})
    }
    pub fn bytes(&self) -> &[u8] {
        self.0.as_ref().map_or(&[], |s| &s.decoded)
    }
}

pub fn render_qr_matrix(content: &str) -> Vec<i32> {
    if content.is_empty() || content.len() > 7089 {
        return vec![];
    }
    let Ok(code) = QrCode::with_error_correction_level(content, EcLevel::L) else {
        return vec![];
    };
    std::iter::once(code.width() as i32)
        .chain(
            code.into_colors()
                .into_iter()
                .map(|c| i32::from(c == Color::Dark)),
        )
        .collect()
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Stats {
    ok: bool,
    block_count: usize,
    sent_droplets: usize,
    dropped_droplets: usize,
    received_droplets: usize,
    overhead_pct: f64,
    crc_matched: bool,
    elapsed_ms: f64,
}
pub fn simulate_drop_test(data: &[u8], block_size: i32, drop_rate: f32) -> Result<Stats> {
    let start = Instant::now();
    if !drop_rate.is_finite() || data.len() > MAX_BYTES {
        return Err("invalid parameters");
    }
    let enc = Encoder::new(data.to_vec(), block_size, 1)?;
    let k = enc.h.k;
    let mut dec = Decoder::default();
    let mut rng = SplitMix(0xd3a5_57a1);
    let threshold = (drop_rate.clamp(0., 0.75) as f64 * 4294967296.) as u64;
    let (mut sent, mut dropped) = (0, 0);
    while sent < k * 64 + 512 && dec.bytes().is_empty() {
        let seed = sent as u32;
        sent += 1;
        if rng.next() >> 32 < threshold {
            dropped += 1;
            continue;
        }
        dec.ingest(&enc.droplet(seed))?;
    }
    let received = sent - dropped;
    let matched = dec.bytes() == data;
    Ok(Stats {
        ok: matched,
        block_count: k,
        sent_droplets: sent,
        dropped_droplets: dropped,
        received_droplets: received,
        overhead_pct: 100. * (received as f64 / k as f64 - 1.),
        crc_matched: matched,
        elapsed_ms: start.elapsed().as_secs_f64() * 1000.,
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    fn sample(n: usize) -> Vec<u8> {
        let mut r = SplitMix(549);
        (0..n).map(|_| r.next() as u8).collect()
    }
    #[test]
    fn drop_lab() {
        for n in [1, 97, 10237, MAX_BYTES] {
            for rate in [0., 0.3, 0.5, 0.75] {
                let stats = simulate_drop_test(&sample(n), 32, rate).unwrap();
                assert!(stats.ok && stats.crc_matched);
                assert_eq!(
                    stats.sent_droplets,
                    stats.received_droplets + stats.dropped_droplets
                );
                if rate == 0. {
                    assert_eq!(stats.sent_droplets, stats.block_count);
                    assert_eq!(stats.overhead_pct, 0.)
                } else if n > 1000 {
                    assert!(stats.dropped_droplets > 0)
                }
            }
        }
    }
    #[test]
    fn systematic_and_wire() {
        let e = Encoder::new(b"123456789".to_vec(), 0, 0xab).unwrap();
        assert_eq!(
            e.droplet(0),
            format!(
                "FQ1:00AB:9:32:1:00000000:CBF43926:{}",
                B64.encode(&e.padded)
            )
        );
        let data = sample(6523);
        let enc = Encoder::new(data.clone(), 500, 1).unwrap();
        assert_eq!(enc.h.size, 256);
        let mut d = Decoder::default();
        for seed in (0..enc.h.k as u32).rev() {
            let p = d.feed(&enc.droplet(seed));
            assert_eq!(p["complete"], seed == 0);
            assert_eq!(p["solvedCount"], enc.h.k - seed as usize);
        }
        assert_eq!(data, d.bytes());
    }
    #[test]
    fn shuffled_repairs_without_any_degree_one() {
        let data = sample(32 * 24 - 1);
        let enc = Encoder::new(data.clone(), 32, 2).unwrap();
        let mut d = Decoder::default();
        for seed in (24..2400).rev() {
            if indices(24, seed).len() < 2 {
                continue;
            }
            d.ingest(&enc.droplet(seed)).unwrap();
            if !d.bytes().is_empty() {
                break;
            }
        }
        assert_eq!(data, d.bytes());
    }
    #[test]
    fn chain_from_cached_pairs() {
        let enc = Encoder::new(sample(128), 32, 7).unwrap();
        let mut d = Decoder::default();
        for i in (0..3).rev() {
            let seed = (4..10000)
                .find(|&s| {
                    let mut ids = indices(4, s);
                    ids.sort();
                    ids == [i, i + 1]
                })
                .unwrap();
            for _ in 0..2 {
                assert_eq!(d.feed(&enc.droplet(seed))["solvedCount"], 0)
            }
        }
        assert_eq!(d.feed(&enc.droplet(0))["solvedBlocks"], json!([0, 1, 2, 3]));
        assert_eq!(d.bytes(), enc.padded);
    }
    #[test]
    fn malformed_and_switch() {
        assert!(Encoder::new(vec![], 0, 0).is_err());
        assert!(Encoder::new(vec![0; MAX_BYTES + 1], 0, 0).is_err());
        let mut d = Decoder::default();
        let e = Encoder::new(sample(65), 32, 1).unwrap();
        let t = e.droplet(0);
        d.ingest(&t).unwrap();
        for bad in [
            String::new(),
            "🚀".repeat(1000),
            t.replace("FQ1", "FQ2"),
            t.replace("0001:", "0002:extra:"),
            t.replace(":65:", ":0:"),
            t.replace(":32:", ":0:"),
            t.replace(":3:", ":4:"),
            t.replace(":65:", ":66:"),
            t.replace(":00000000:", ":+0000000:"),
            format!("{t}="),
            t[..t.len() - 1].to_string(),
        ] {
            let p = d.feed(&bad);
            assert_eq!(p["accepted"], false);
            assert_eq!(p["solvedCount"], 1);
        }
        let f = Encoder::new(vec![5; 40], 32, 2).unwrap();
        let p = d.feed(&f.droplet(1));
        assert_eq!(p["sessionId"], "0002");
        assert_eq!(p["solvedBlocks"], json!([1]));
        assert_eq!(p["dropletsReceived"], 1);
    }
    #[test]
    fn bad_crc_withholds_bytes() {
        let mut d = Decoder::default();
        let e = Encoder::new(sample(20), 32, 4).unwrap();
        let p = d.feed(
            &e.droplet(0)
                .replace(&format!("{:08X}", e.h.crc), "FFFFFFFF"),
        );
        assert_eq!(p["complete"], false);
        assert_eq!(p["crcValid"], false);
        assert!(d.bytes().is_empty());
    }
    #[test]
    fn qr_matrix() {
        let t = Encoder::new(sample(MAX_BYTES), 256, 65535)
            .unwrap()
            .droplet(u32::MAX);
        let qr = render_qr_matrix(&t);
        let w = qr[0] as usize;
        assert!((21..=177).contains(&w) && w % 4 == 1);
        assert_eq!(qr.len(), w * w + 1);
        assert!(qr[1..].iter().all(|&x| x == 0 || x == 1));
        assert_eq!(&qr[1..8], &[1; 7]);
        assert!(render_qr_matrix("").is_empty());
        assert!(render_qr_matrix(&"x".repeat(8000)).is_empty());
    }
}
