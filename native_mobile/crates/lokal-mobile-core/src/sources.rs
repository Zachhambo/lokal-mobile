use chrono::Utc;
use parking_lot::Mutex;
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};
use std::collections::{HashMap, HashSet, VecDeque};
use std::sync::OnceLock;
use std::time::Duration;
use uuid::Uuid;

use crate::accounts::{base64_encode, hmac_sha256_hex, md5_hex, percent_encode};
use crate::db::{HttpAddonRecord, LibraryDb, NetworkServerRecord, TrackInput};
use crate::morneye;
use crate::morneye_crypto;

const KOUZU_HOST: &str = "data.kouzu.in";
const MONOCHROME_HOST: &str = "apiv2.monochrome.st";
const MONOCHROME_BASE: &str = "/default";
const SOUNDCLOUD_API_HOST: &str = "api-v2.soundcloud.com";
const YTM_SONGS_FILTER: &str = "EgWKAQIIAWoKEAkQChAFEAMQBA==";
const YTM_DEFAULT_CLIENT_VERSION: &str = "1.20250901.03.00";
const RADIO_MIN_LOSSY_KBPS: u32 = 256;
const RADIO_BROWSER_MIRRORS: &[&str] = &[
    "https://de1.api.radio-browser.info/json/stations/search",
    "https://nl1.api.radio-browser.info/json/stations/search",
    "https://at1.api.radio-browser.info/json/stations/search",
];
const BROWSER_UA: &str = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36";

static SC_CLIENT_ID_CACHE: OnceLock<Mutex<Option<String>>> = OnceLock::new();

fn sc_cache() -> &'static Mutex<Option<String>> {
    SC_CLIENT_ID_CACHE.get_or_init(|| Mutex::new(None))
}

fn agent() -> ureq::Agent {
    ureq::AgentBuilder::new()
        .timeout_connect(Duration::from_secs(10))
        .timeout_read(Duration::from_secs(20))
        .timeout_write(Duration::from_secs(10))
        .user_agent(BROWSER_UA)
        .build()
}

pub(crate) fn sha1_hex(data: &[u8]) -> String {
    let mut h0: u32 = 0x6745_2301;
    let mut h1: u32 = 0xEFCD_AB89;
    let mut h2: u32 = 0x98BA_DCFE;
    let mut h3: u32 = 0x1032_5476;
    let mut h4: u32 = 0xC3D2_E1F0;
    let bit_len = (data.len() as u64) * 8;
    let mut padded = data.to_vec();
    padded.push(0x80);
    while (padded.len() % 64) != 56 {
        padded.push(0);
    }
    padded.extend_from_slice(&bit_len.to_be_bytes());
    for chunk in padded.chunks_exact(64) {
        let mut w = [0u32; 80];
        for i in 0..16 {
            w[i] = u32::from_be_bytes([
                chunk[i * 4],
                chunk[i * 4 + 1],
                chunk[i * 4 + 2],
                chunk[i * 4 + 3],
            ]);
        }
        for i in 16..80 {
            w[i] = (w[i - 3] ^ w[i - 8] ^ w[i - 14] ^ w[i - 16]).rotate_left(1);
        }
        let (mut a, mut b, mut c, mut d, mut e) = (h0, h1, h2, h3, h4);
        for (i, &wi) in w.iter().enumerate() {
            let (f, k) = match i {
                0..=19 => ((b & c) | ((!b) & d), 0x5A82_7999),
                20..=39 => (b ^ c ^ d, 0x6ED9_EBA1),
                40..=59 => ((b & c) | (b & d) | (c & d), 0x8F1B_BCDC),
                _ => (b ^ c ^ d, 0xCA62_C1D6),
            };
            let temp = a
                .rotate_left(5)
                .wrapping_add(f)
                .wrapping_add(e)
                .wrapping_add(k)
                .wrapping_add(wi);
            e = d;
            d = c;
            c = b.rotate_left(30);
            b = a;
            a = temp;
        }
        h0 = h0.wrapping_add(a);
        h1 = h1.wrapping_add(b);
        h2 = h2.wrapping_add(c);
        h3 = h3.wrapping_add(d);
        h4 = h4.wrapping_add(e);
    }
    format!("{h0:08x}{h1:08x}{h2:08x}{h3:08x}{h4:08x}")
}

fn hex_decode(input: &str) -> Option<Vec<u8>> {
    let s = input.trim();
    if s.len() % 2 != 0 {
        return None;
    }
    (0..s.len())
        .step_by(2)
        .map(|i| u8::from_str_radix(&s[i..i + 2], 16).ok())
        .collect()
}

fn url_host_lower(url: &str) -> Option<String> {
    let after = url.split_once("://")?.1;
    let authority = after.split('/').next().unwrap_or(after);
    let host_port = authority.rsplit('@').next().unwrap_or(authority);
    let host = host_port.split(':').next().unwrap_or(host_port).trim().to_ascii_lowercase();
    if host.is_empty() { None } else { Some(host) }
}

/// Parse sample_rate_hz and bit_depth from the first 42+ bytes of a FLAC stream (`fLaC` + STREAMINFO).
pub fn parse_flac_streaminfo(bytes: &[u8]) -> Option<(u32, u8)> {
    if bytes.len() < 26 || &bytes[0..4] != b"fLaC" {
        return None;
    }
    let block_type = bytes[4] & 0x7F;
    if block_type != 0 {
        return None;
    }
    // STREAMINFO starts at offset 8: min_block(2), max_block(2), min_frame(3), max_frame(3),
    // then 8 packed bytes (offset 18..26): sample_rate(20b), channels-1(3b), bps-1(5b), total_samples(36b).
    let sr = ((bytes[18] as u32) << 12) | ((bytes[19] as u32) << 4) | ((bytes[20] as u32) >> 4);
    let bps = ((((bytes[20] & 0x01) as u8) << 4) | ((bytes[21] >> 4) & 0x0F)) + 1;
    if sr == 0 || sr > 768_000 || bps < 8 || bps > 32 {
        return None;
    }
    Some((sr, bps))
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct OnlineTrack {
    pub id: String,
    pub title: String,
    pub artist: String,
    pub album: String,
    pub duration_ms: i64,
    pub artwork_url: Option<String>,
    pub stream_url: String,
    pub headers: HashMap<String, String>,
    pub source_id: String,
    pub source_name: String,
    pub codec: String,
    pub quality: String,
    #[serde(default)]
    pub needs_stream_resolve: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct OnlineSourceConfig {
    pub kouzu_enabled: bool,
    pub kouzu_has_key: bool,
    pub monochrome_enabled: bool,
    pub soundcloud_enabled: bool,
    pub ytm_catalogue_enabled: bool,
    pub global_catalogue: String,
    pub source_priority: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct RadioStation {
    pub id: String,
    pub name: String,
    pub url: String,
    pub codec: String,
    pub bitrate_kbps: u32,
    pub country: String,
    #[serde(default)]
    pub country_code: String,
    pub tags: String,
    pub favicon: Option<String>,
    #[serde(default)]
    pub is_lossless: bool,
}

const DEFAULT_PRIORITY: &[&str] = &["kouzu", "monochrome", "soundcloud", "ytm"];

pub fn sources_get_config(db: &LibraryDb) -> Result<OnlineSourceConfig, String> {
    let get = |k: &str| db.get_setting(k).ok().flatten().unwrap_or_default();
    let kouzu_key = get("kouzu_api_key");
    let raw_prio = get("source_priority");
    let mut priority: Vec<String> = if raw_prio.trim().is_empty() {
        DEFAULT_PRIORITY.iter().map(|s| (*s).to_string()).collect()
    } else {
        raw_prio
            .split(',')
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty())
            .collect()
    };
    for d in DEFAULT_PRIORITY {
        if !priority.iter().any(|p| p == d) {
            priority.push((*d).to_string());
        }
    }
    let global_cat = get("global_catalogue");
    Ok(OnlineSourceConfig {
        kouzu_enabled: get("kouzu_enabled") == "true",
        kouzu_has_key: !kouzu_key.is_empty(),
        monochrome_enabled: get("monochrome_enabled") == "true",
        soundcloud_enabled: get("soundcloud_enabled") != "false",
        ytm_catalogue_enabled: get("ytm_catalogue_enabled") != "false",
        global_catalogue: if global_cat.is_empty() {
            "ytm".to_string()
        } else {
            global_cat
        },
        source_priority: priority,
    })
}

pub fn sources_update_config(db: &LibraryDb, payload: &Value) -> Result<OnlineSourceConfig, String> {
    for (field, key) in [
        ("kouzu_enabled", "kouzu_enabled"),
        ("monochrome_enabled", "monochrome_enabled"),
        ("soundcloud_enabled", "soundcloud_enabled"),
        ("ytm_catalogue_enabled", "ytm_catalogue_enabled"),
    ] {
        if let Some(v) = payload.get(field).and_then(|x| x.as_bool()) {
            db.set_setting(key, if v { "true" } else { "false" })?;
        }
    }
    if let Some(cat) = payload.get("global_catalogue").and_then(|x| x.as_str()) {
        db.set_setting("global_catalogue", cat.trim())?;
    }
    if let Some(arr) = payload.get("source_priority").and_then(|x| x.as_array()) {
        let joined: Vec<String> = arr
            .iter()
            .filter_map(|v| v.as_str().map(|s| s.trim().to_string()))
            .filter(|s| !s.is_empty())
            .collect();
        if !joined.is_empty() {
            db.set_setting("source_priority", &joined.join(","))?;
        }
    }
    sources_get_config(db)
}

// --- Kouzu (Muzo Data) ---

pub fn normalize_kouzu_key(raw: &str) -> Result<String, String> {
    let mut trimmed = raw.trim().to_string();
    if trimmed.len() >= 7 && trimmed[..7].eq_ignore_ascii_case("bearer ") {
        trimmed = trimmed[7..].trim().to_string();
    }
    if trimmed.is_empty() {
        return Err("API key cannot be empty.".to_string());
    }
    if trimmed.len() > 512 || trimmed.chars().any(|c| c.is_whitespace()) {
        return Err("Invalid Kouzu API key format.".to_string());
    }
    Ok(trimmed)
}

pub fn kouzu_set_key(db: &LibraryDb, raw_key: &str) -> Result<Value, String> {
    if raw_key.trim().is_empty() {
        db.delete_setting("kouzu_api_key")?;
        db.set_setting("kouzu_enabled", "false")?;
        return Ok(json!({ "has_key": false }));
    }
    let clean = normalize_kouzu_key(raw_key)?;
    db.set_setting("kouzu_api_key", &clean)?;
    db.set_setting("kouzu_enabled", "true")?;
    Ok(json!({ "has_key": true, "enabled": true }))
}

pub fn kouzu_check_usage(db: &LibraryDb) -> Result<Value, String> {
    let key = db
        .get_setting("kouzu_api_key")?
        .filter(|s| !s.is_empty())
        .ok_or_else(|| "Kouzu API key is not configured.".to_string())?;
    let resp = agent()
        .get(&format!("https://{KOUZU_HOST}/api/v1/user/usage"))
        .set("X-API-Key", &key)
        .set("Authorization", &format!("Bearer {key}"))
        .set("Accept", "application/json")
        .call()
        .map_err(|e| match e {
            ureq::Error::Status(401 | 403, _) => {
                "Your Kouzu API key was rejected. Update it in Online Sources.".to_string()
            }
            ureq::Error::Status(code, _) => format!("Kouzu usage check failed (HTTP {code})."),
            other => format!("Could not reach Kouzu: {other}"),
        })?;
    resp.into_json()
        .map_err(|e| format!("Invalid Kouzu usage JSON: {e}"))
}

fn kouzu_ytm_search_fallback(key: &str, query: &str, limit: usize) -> Result<Vec<OnlineTrack>, String> {
    let url = format!(
        "https://{KOUZU_HOST}/api/v1/ytm/search?q={}&limit={}",
        percent_encode(query.trim()),
        limit.clamp(1, 30)
    );
    let root: Value = agent()
        .get(&url)
        .set("X-API-Key", key)
        .set("Authorization", &format!("Bearer {key}"))
        .set("Accept", "application/json")
        .call()
        .map_err(|e| format!("Kouzu search fallback failed: {e}"))?
        .into_json()
        .map_err(|e| format!("Invalid Kouzu search JSON: {e}"))?;
    let mut out = Vec::new();
    let mut seen = HashSet::new();
    collect_ytm_items(&root, limit.clamp(1, 30), &mut seen, &mut out, 0);
    if !out.is_empty() {
        return Ok(out);
    }
    let rows = root
        .get("results")
        .or_else(|| root.get("tracks"))
        .or_else(|| root.get("data"))
        .and_then(|v| v.as_array())
        .cloned()
        .unwrap_or_default();
    for item in rows.into_iter().take(limit.clamp(1, 30)) {
        let vid = item
            .get("videoId")
            .or_else(|| item.get("id"))
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .trim()
            .to_string();
        let title = item
            .get("title")
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .trim()
            .to_string();
        if vid.is_empty() || title.is_empty() || !seen.insert(vid.clone()) {
            continue;
        }
        let artist = item
            .get("artist")
            .and_then(|v| v.as_str())
            .unwrap_or("Unknown Artist")
            .to_string();
        let album = item
            .get("album")
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .to_string();
        let dur_ms = item
            .get("durationMs")
            .or_else(|| item.get("duration_ms"))
            .and_then(|v| v.as_i64())
            .unwrap_or(0);
        let artwork = item
            .get("artworkUrl")
            .or_else(|| item.get("thumbnail"))
            .and_then(|v| v.as_str())
            .filter(|s| s.starts_with("https://"))
            .map(upgrade_ytm_artwork_url);
        out.push(OnlineTrack {
            id: vid.clone(),
            title,
            artist,
            album,
            duration_ms: dur_ms,
            artwork_url: artwork,
            stream_url: format!("https://music.youtube.com/watch?v={vid}"),
            headers: HashMap::new(),
            source_id: "kouzu".to_string(),
            source_name: "Kouzu".to_string(),
            codec: "FLAC".to_string(),
            quality: "LOSSLESS".to_string(),
            needs_stream_resolve: true,
        });
    }
    Ok(out)
}

pub fn kouzu_search(db: &LibraryDb, query: &str, limit: usize) -> Result<Vec<OnlineTrack>, String> {
    let key = db
        .get_setting("kouzu_api_key")?
        .filter(|s| !s.is_empty())
        .ok_or_else(|| "Kouzu (Muzo Data) requires an API key in Online Sources.".to_string())?;
    let ytm_hits = match ytm_guest_search(query, limit) {
        Ok(list) if !list.is_empty() => list,
        _ => kouzu_ytm_search_fallback(&key, query, limit)?,
    };
    let ids: Vec<String> = ytm_hits.iter().map(|t| t.id.clone()).take(20).collect();
    if !ids.is_empty() {
        let joined = ids.join(",");
        let key_clone = key.clone();
        let _ = std::thread::spawn(move || {
            let _ = agent()
                .get(&format!("https://{KOUZU_HOST}/api/v1/stream/add?id={joined}"))
                .set("X-API-Key", &key_clone)
                .set("Authorization", &format!("Bearer {key_clone}"))
                .call();
        });
    }
    Ok(ytm_hits
        .into_iter()
        .map(|mut t| {
            let vid = t.id.clone();
            t.stream_url = format!(
                "https://{KOUZU_HOST}/api/v1/stream?id={}",
                percent_encode(&vid)
            );
            t.headers = HashMap::new();
            t.source_id = "kouzu".to_string();
            t.source_name = "Kouzu".to_string();
            t.codec = "FLAC".to_string();
            t.quality = "LOSSLESS".to_string();
            t.artwork_url = t.artwork_url.map(|u| upgrade_ytm_artwork_url(&u));
            t.needs_stream_resolve = true;
            t
        })
        .collect())
}

fn probe_audio_head(
    url: &str,
    headers: &HashMap<String, String>,
    attach_host: Option<&str>,
) -> Result<(String, Option<u32>, Option<u8>), String> {
    let mut req = agent()
        .get(url)
        .set("Range", "bytes=0-63")
        .set("Accept", "audio/flac, audio/*, */*");
    let target_host = url_host_lower(url);
    let allow_auth = match (attach_host, target_host.as_deref()) {
        (Some(expected), Some(actual)) => actual == expected || actual.ends_with(&format!(".{expected}")),
        _ => true,
    };
    if allow_auth {
        for (k, v) in headers {
            req = req.set(k, v);
        }
    }
    let resp = req.call().map_err(|e| match e {
        ureq::Error::Status(code, _) => format!("HTTP {code}"),
        other => other.to_string(),
    })?;
    let final_url = resp.get_url().to_string();
    let mut buf = [0u8; 64];
    let mut reader = resp.into_reader();
    let mut read_total = 0usize;
    while read_total < buf.len() {
        match std::io::Read::read(&mut reader, &mut buf[read_total..]) {
            Ok(0) => break,
            Ok(n) => read_total += n,
            Err(_) => break,
        }
    }
    if read_total == 0 {
        return Err("Empty audio response".to_string());
    }
    let prefix = String::from_utf8_lossy(&buf[..read_total.min(48)]).trim_start().to_ascii_lowercase();
    if prefix.starts_with("<!doctype html") || prefix.starts_with("<html") || prefix.starts_with("<?xml") {
        return Err("Server returned HTML/XML instead of audio".to_string());
    }
    let (sr, bps) = parse_flac_streaminfo(&buf[..read_total])
        .map(|(s, b)| (Some(s), Some(b)))
        .unwrap_or((None, None));
    Ok((final_url, sr, bps))
}

pub fn kouzu_resolve_stream(db: &LibraryDb, video_id: &str, prefer_saver: bool) -> Result<Value, String> {
    let key = db
        .get_setting("kouzu_api_key")?
        .filter(|s| !s.is_empty())
        .ok_or_else(|| "Kouzu API key is not configured.".to_string())?;
    let vid = video_id.trim();
    if vid.is_empty() {
        return Err("Missing video ID for Kouzu stream.".to_string());
    }
    let meta_url = format!("https://{KOUZU_HOST}/api/v1/stream?id={}", percent_encode(vid));
    let add_url = format!("https://{KOUZU_HOST}/api/v1/stream/add?id={}", percent_encode(vid));

    let trigger_cache = || {
        let _ = agent()
            .get(&add_url)
            .timeout(Duration::from_secs(5))
            .set("X-API-Key", &key)
            .set("Authorization", &format!("Bearer {key}"))
            .call();
    };

    let fetch_meta = || -> Result<Option<Value>, String> {
        match agent()
            .get(&meta_url)
            .set("X-API-Key", &key)
            .set("Authorization", &format!("Bearer {key}"))
            .set("Accept", "application/json")
            .call()
        {
            Ok(resp) => resp
                .into_json::<Value>()
                .map(Some)
                .map_err(|e| format!("Invalid Kouzu stream JSON: {e}")),
            Err(ureq::Error::Status(401 | 403, _)) => Err(
                "Your Kouzu API key was rejected. Update it in Online Sources.".to_string(),
            ),
            Err(ureq::Error::Status(429, _)) => Err(
                "Your Kouzu daily stream quota has been reached.".to_string(),
            ),
            Err(ureq::Error::Status(404 | 202, _)) => Ok(None),
            Err(ureq::Error::Status(code, _)) => {
                Err(format!("Kouzu stream lookup failed (HTTP {code})."))
            }
            Err(other) => Err(format!("Could not reach Kouzu: {other}")),
        }
    };

    let extract_ordered = |body: &Value| -> (Vec<String>, Vec<String>) {
        let mut lossless_urls: Vec<String> = Vec::new();
        let mut m4a_urls: Vec<String> = Vec::new();
        let push_urls = |out: &mut Vec<String>, single: Option<&Value>, list: Option<&Value>| {
            if let Some(u) = single.and_then(|v| v.as_str()).filter(|s| s.starts_with("https://")) {
                out.push(u.to_string());
            }
            if let Some(arr) = list.and_then(|v| v.as_array()) {
                for item in arr {
                    if let Some(u) = item.as_str().filter(|s| s.starts_with("https://")) {
                        let s = u.to_string();
                        if !out.contains(&s) {
                            out.push(s);
                        }
                    }
                }
            }
        };
        let avail_lossless = body.pointer("/available/lossless").and_then(|v| v.as_bool()).unwrap_or(true);
        let avail_m4a = body.pointer("/available/m4a").and_then(|v| v.as_bool()).unwrap_or(true);
        if avail_lossless {
            push_urls(&mut lossless_urls, body.get("losslessUrl"), body.get("losslessUrls"));
        }
        if avail_m4a {
            push_urls(&mut m4a_urls, body.get("m4aUrl"), body.get("m4aUrls"));
        }
        (lossless_urls, m4a_urls)
    };

    let mut triggered = false;
    let mut lossless_urls: Vec<String> = Vec::new();
    let mut m4a_urls: Vec<String> = Vec::new();
    let retry_waits_ms = [0u64, 1200, 1800];
    for (attempt, wait_ms) in retry_waits_ms.iter().enumerate() {
        if *wait_ms > 0 {
            std::thread::sleep(Duration::from_millis(*wait_ms));
        }
        match fetch_meta()? {
            Some(body) => {
                let (l, m) = extract_ordered(&body);
                lossless_urls = l;
                m4a_urls = m;
                if !lossless_urls.is_empty() || !m4a_urls.is_empty() {
                    break;
                }
            }
            None => {}
        }
        if !triggered && attempt == 0 {
            triggered = true;
            trigger_cache();
        }
    }

    if lossless_urls.is_empty() && !prefer_saver && !triggered {
        let vid_owned = vid.to_string();
        let key_owned = key.clone();
        let _ = std::thread::spawn(move || {
            let _ = agent()
                .get(&format!("https://{KOUZU_HOST}/api/v1/stream/add?id={}", percent_encode(&vid_owned)))
                .set("X-API-Key", &key_owned)
                .set("Authorization", &format!("Bearer {key_owned}"))
                .call();
        });
    }

    let mut auth_headers = HashMap::new();
    auth_headers.insert("X-API-Key".to_string(), key.clone());
    auth_headers.insert("Authorization".to_string(), format!("Bearer {key}"));

    let ordered: Vec<(String, bool)> = if prefer_saver {
        m4a_urls.into_iter().map(|u| (u, false))
            .chain(lossless_urls.into_iter().map(|u| (u, true)))
            .collect()
    } else {
        lossless_urls.into_iter().map(|u| (u, true))
            .chain(m4a_urls.into_iter().map(|u| (u, false)))
            .collect()
    };

    if ordered.is_empty() {
        return Err("Kouzu has no cached stream for this track yet — queued for caching.".to_string());
    }

    let mut last_err = String::from("No reachable Kouzu stream mirror.");
    for (candidate, is_lossless) in ordered {
        match probe_audio_head(&candidate, &auth_headers, Some(KOUZU_HOST)) {
            Ok((final_url, sr, bps)) => {
                let final_is_kouzu = url_host_lower(&final_url)
                    .map(|h| h == KOUZU_HOST || h.ends_with(&format!(".{KOUZU_HOST}")))
                    .unwrap_or(false);
                let out_headers = if final_is_kouzu { auth_headers.clone() } else { HashMap::new() };
                let codec = if is_lossless { "FLAC" } else { "AAC" };
                let quality = if is_lossless {
                    if sr.unwrap_or(0) > 48_000 || bps.unwrap_or(0) > 16 { "HI-RES" } else { "LOSSLESS" }
                } else {
                    "HIGH"
                };
                return Ok(json!({
                    "stream_url": final_url,
                    "headers": out_headers,
                    "codec": codec,
                    "quality": quality,
                    "bitrate_kbps": if is_lossless { 1411 } else { 256 },
                    "sample_rate_hz": sr,
                    "bit_depth": bps
                }));
            }
            Err(e) => { last_err = e; }
        }
    }
    Err(format!("Kouzu stream unavailable: {last_err}"))
}

// --- Monochrome ---

pub fn monochrome_search(query: &str, limit: usize) -> Result<Vec<OnlineTrack>, String> {
    let text = query.trim();
    if text.is_empty() {
        return Ok(vec![]);
    }
    let safe_limit = limit.clamp(1, 50);
    let url = format!(
        "https://{MONOCHROME_HOST}{MONOCHROME_BASE}/search/tracks?q={}&limit={safe_limit}",
        percent_encode(text)
    );
    let call_once = || {
        agent().get(&url).set("Accept", "application/json").call().map_err(|e| match e {
            ureq::Error::Status(401, _) => {
                "Monochrome now requires Cloudflare Turnstile verification on monochrome.st and blocks third-party streaming and downloads.".to_string()
            }
            ureq::Error::Status(code, _) => format!("Monochrome HTTP {code}"),
            other => format!("Monochrome error: {other}"),
        })
    };
    let resp = match call_once() {
        Ok(r) => r,
        Err(msg) if msg.contains("HTTP 5") || msg.contains("429") => {
            std::thread::sleep(Duration::from_millis(350));
            call_once()?
        }
        Err(msg) => return Err(msg),
    };
    let val: Value = resp
        .into_json()
        .map_err(|e| format!("Invalid Monochrome JSON: {e}"))?;
    let rows = val
        .get("tracks")
        .and_then(|v| v.as_array())
        .ok_or_else(|| "Monochrome returned an unsupported catalogue response.".to_string())?;
    let mut out = Vec::new();
    let mut seen = HashSet::new();
    for entry in rows.iter().take(safe_limit) {
        let id = entry
            .get("trackId")
            .or_else(|| entry.get("id"))
            .and_then(|v| match v {
                Value::String(s) => Some(s.clone()),
                Value::Number(n) => Some(n.to_string()),
                _ => None,
            })
            .unwrap_or_default();
        if id.len() < 15 || !id.chars().all(|c| c.is_ascii_digit()) {
            continue;
        }
        if entry.get("playable").and_then(|v| v.as_bool()) == Some(false) || !seen.insert(id.clone())
        {
            continue;
        }
        let title = match entry.get("title").and_then(|v| v.as_str()) {
            Some(t) if !t.trim().is_empty() => t.trim().to_string(),
            _ => continue,
        };
        let artist = entry
            .get("artistNames")
            .and_then(|v| v.as_array())
            .map(|a| {
                a.iter()
                    .filter_map(|x| x.as_str())
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                    .take(8)
                    .collect::<Vec<_>>()
                    .join(", ")
            })
            .filter(|s| !s.is_empty())
            .or_else(|| {
                entry.get("artists").and_then(|v| v.as_array()).map(|a| {
                    a.iter()
                        .filter_map(|x| x.get("name").and_then(|n| n.as_str()))
                        .take(8)
                        .collect::<Vec<_>>()
                        .join(", ")
                })
            })
            .unwrap_or_else(|| "Artist not supplied".to_string());
        let album = entry
            .get("albumTitle")
            .or_else(|| entry.get("releaseTitle"))
            .or_else(|| entry.get("album"))
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .to_string();
        let dur_ms = entry
            .get("duration")
            .and_then(|v| v.as_f64())
            .map(|d| if d > 1000.0 { d as i64 } else { (d * 1000.0) as i64 })
            .unwrap_or(0);
        let artwork = entry
            .get("artwork")
            .or_else(|| entry.get("cover"))
            .and_then(|v| v.as_str())
            .filter(|s| s.starts_with("https://"))
            .map(|s| s.to_string());
        out.push(OnlineTrack {
            id: id.clone(),
            title,
            artist,
            album,
            duration_ms: dur_ms,
            artwork_url: artwork,
            stream_url: format!("https://{MONOCHROME_HOST}{MONOCHROME_BASE}/track/{id}"),
            headers: HashMap::new(),
            source_id: "monochrome".to_string(),
            source_name: "Monochrome".to_string(),
            codec: "FLAC".to_string(),
            quality: "LOSSLESS".to_string(),
            needs_stream_resolve: true,
        });
    }
    Ok(out)
}

pub fn monochrome_resolve_stream(track_id: &str) -> Result<Value, String> {
    let id = track_id.trim();
    if id.is_empty() {
        return Err("Missing Monochrome track ID.".to_string());
    }
    let url = format!("https://{MONOCHROME_HOST}{MONOCHROME_BASE}/track/{id}");
    match probe_audio_head(&url, &HashMap::new(), None) {
        Ok((final_url, sr, bps)) => Ok(json!({
            "stream_url": final_url,
            "headers": HashMap::<String, String>::new(),
            "codec": "FLAC",
            "quality": if sr.unwrap_or(0) > 48_000 || bps.unwrap_or(0) > 16 { "HI-RES" } else { "LOSSLESS" },
            "sample_rate_hz": sr,
            "bit_depth": bps
        })),
        Err(msg) if msg.contains("HTTP 401") => Err(
            "Monochrome now requires Cloudflare Turnstile verification on monochrome.st and blocks third-party streaming and downloads."
                .to_string(),
        ),
        Err(msg) => Err(format!("Monochrome stream unavailable: {msg}")),
    }
}

// --- SoundCloud ---

pub fn soundcloud_extract_client_id(content: &str) -> Option<String> {
    let is_id_byte = |b: u8| b.is_ascii_alphanumeric();
    let bytes = content.as_bytes();
    for key in ["client_id", "clientId"] {
        let mut idx = 0;
        while let Some(pos) = content[idx..].find(key) {
            let mut p = idx + pos + key.len();
            // skip optional closing quote and whitespace
            while p < bytes.len() && (bytes[p] == b'"' || bytes[p] == b'\'' || bytes[p].is_ascii_whitespace()) {
                p += 1;
            }
            if p < bytes.len() && bytes[p] == b':' {
                p += 1;
                while p < bytes.len() && bytes[p].is_ascii_whitespace() {
                    p += 1;
                }
                if p < bytes.len() && (bytes[p] == b'"' || bytes[p] == b'\'') {
                    let quote = bytes[p];
                    p += 1;
                    let start = p;
                    while p < bytes.len() && bytes[p] != quote {
                        p += 1;
                    }
                    let len = p - start;
                    if len == 32 && bytes[start..p].iter().all(|&b| is_id_byte(b)) {
                        return Some(content[start..p].to_string());
                    }
                }
            }
            idx = idx + pos + key.len();
        }
    }
    // Hydration fallback: apiClient ... "id":"<32 alnum>"
    let mut idx = 0;
    while let Some(pos) = content[idx..].find("apiClient") {
        let slice_start = idx + pos;
        let slice_end = (slice_start + 800).min(content.len());
        let window = &content[slice_start..slice_end];
        if let Some(id_pos) = window.find("\"id\"") {
            let mut p = slice_start + id_pos + 4;
            while p < bytes.len() && (bytes[p] == b':' || bytes[p].is_ascii_whitespace()) {
                p += 1;
            }
            if p < bytes.len() && bytes[p] == b'"' {
                p += 1;
                if p + 32 <= bytes.len() && bytes[p..p + 32].iter().all(|&b| is_id_byte(b)) {
                    if p + 32 == bytes.len() || bytes[p + 32] == b'"' {
                        return Some(content[p..p + 32].to_string());
                    }
                }
            }
        }
        idx = slice_start + 9;
    }
    None
}

pub fn soundcloud_upgrade_artwork(raw: Option<&str>) -> Option<String> {
    let url = raw?.trim();
    if !url.starts_with("https://") {
        return None;
    }
    Some(
        url.replace("-large.", "-t500x500.")
            .replace("-small.", "-t500x500.")
            .replace("-t120x120.", "-t500x500.")
            .replace("-t200x200.", "-t500x500."),
    )
}

fn soundcloud_client_id(fresh: bool) -> Result<String, String> {
    if !fresh && let Some(cached) = sc_cache().lock().clone() {
        return Ok(cached);
    }
    let html = agent()
        .get("https://soundcloud.com/")
        .call()
        .map_err(|e| format!("SoundCloud unavailable: {e}"))?
        .into_string()
        .map_err(|e| format!("SoundCloud HTML error: {e}"))?;
    if let Some(id) = soundcloud_extract_client_id(&html) {
        *sc_cache().lock() = Some(id.clone());
        return Ok(id);
    }
    let mut assets = Vec::new();
    let prefix = "https://a-v2.sndcdn.com/assets/";
    let mut idx = 0;
    while let Some(pos) = html[idx..].find(prefix) {
        let s = idx + pos;
        let rest = &html[s..];
        let end = rest.find('"').or_else(|| rest.find('\'')).unwrap_or(0);
        if end > prefix.len() && rest[..end].ends_with(".js") {
            let u = rest[..end].to_string();
            if !assets.contains(&u) {
                assets.push(u);
            }
        }
        idx = s + prefix.len();
    }
    for asset in assets.into_iter().rev().take(15) {
        if let Ok(resp) = agent().get(&asset).set("Range", "bytes=0-65535").call()
            && let Ok(js) = resp.into_string()
            && let Some(id) = soundcloud_extract_client_id(&js)
        {
            *sc_cache().lock() = Some(id.clone());
            return Ok(id);
        }
    }
    Err("SoundCloud public search is currently unavailable.".to_string())
}

pub fn soundcloud_search(query: &str, limit: usize) -> Result<Vec<OnlineTrack>, String> {
    let text = query.trim();
    if text.is_empty() {
        return Ok(vec![]);
    }
    let safe_limit = limit.clamp(1, 30);
    let mut last_err = String::new();
    for attempt in 0..2 {
        let cid = soundcloud_client_id(attempt == 1)?;
        let url = format!(
            "https://{SOUNDCLOUD_API_HOST}/search/tracks?q={}&limit={safe_limit}&client_id={}",
            percent_encode(text),
            percent_encode(&cid)
        );
        match agent().get(&url).set("Accept", "application/json").call() {
            Ok(resp) => {
                let val: Value = resp
                    .into_json()
                    .map_err(|e| format!("SoundCloud JSON error: {e}"))?;
                let col = val
                    .get("collection")
                    .and_then(|v| v.as_array())
                    .cloned()
                    .unwrap_or_default();
                let mut out = Vec::new();
                for rec in col.iter().take(safe_limit) {
                    if rec.get("access").and_then(|v| v.as_str()) == Some("preview")
                        || rec
                            .get("policy")
                            .and_then(|v| v.as_str())
                            .map(|s| s.eq_ignore_ascii_case("SNIP"))
                            .unwrap_or(false)
                    {
                        continue;
                    }
                    let id = rec
                        .get("id")
                        .and_then(|v| v.as_u64())
                        .map(|n| n.to_string())
                        .unwrap_or_default();
                    let title = match rec.get("title").and_then(|v| v.as_str()) {
                        Some(t) if !t.trim().is_empty() => t.trim().to_string(),
                        _ => continue,
                    };
                    if id.is_empty() {
                        continue;
                    }
                    let artist = rec
                        .get("user")
                        .and_then(|u| u.get("username"))
                        .and_then(|v| v.as_str())
                        .unwrap_or("SoundCloud Artist")
                        .to_string();
                    let dur_ms = rec.get("duration").and_then(|v| v.as_i64()).unwrap_or(0);
                    let art = soundcloud_upgrade_artwork(
                        rec.get("artwork_url")
                            .and_then(|v| v.as_str())
                            .or_else(|| {
                                rec.get("user")
                                    .and_then(|u| u.get("avatar_url"))
                                    .and_then(|v| v.as_str())
                            }),
                    );
                    let transcodings = rec
                        .get("media")
                        .and_then(|m| m.get("transcodings"))
                        .and_then(|t| t.as_array());
                    let best_trans = transcodings.and_then(|arr| {
                        arr.iter()
                            .find(|t| {
                                t.get("format")
                                    .and_then(|f| f.get("protocol"))
                                    .and_then(|p| p.as_str())
                                    == Some("progressive")
                            })
                            .or_else(|| {
                                arr.iter().find(|t| {
                                    t.get("format")
                                        .and_then(|f| f.get("protocol"))
                                        .and_then(|p| p.as_str())
                                        == Some("hls")
                                })
                            })
                    });
                    let trans_url = match best_trans
                        .and_then(|t| t.get("url"))
                        .and_then(|u| u.as_str())
                    {
                        Some(u) if u.starts_with("https://") => u.to_string(),
                        _ => continue,
                    };
                    out.push(OnlineTrack {
                        id,
                        title,
                        artist,
                        album: String::new(),
                        duration_ms: dur_ms,
                        artwork_url: art,
                        stream_url: trans_url,
                        headers: HashMap::new(),
                        source_id: "soundcloud".to_string(),
                        source_name: "SoundCloud".to_string(),
                        codec: "AAC/MP3".to_string(),
                        quality: "STANDARD".to_string(),
                        needs_stream_resolve: true,
                    });
                }
                return Ok(out);
            }
            Err(ureq::Error::Status(401 | 403, _)) => {
                *sc_cache().lock() = None;
                last_err = "SoundCloud refused the public client key.".to_string();
            }
            Err(e) => return Err(format!("SoundCloud search failed: {e}")),
        }
    }
    Err(last_err)
}

pub fn soundcloud_transcoding_rank(trans: &Value, allow_ogg_hls: bool) -> Option<(u8, bool, String, u32)> {
    let url = trans.get("url").and_then(|v| v.as_str())?;
    if !url.starts_with("https://api-v2.soundcloud.com/") && !url.starts_with("https://api.soundcloud.com/") {
        return None;
    }
    if trans.get("snipped").and_then(|v| v.as_bool()) == Some(true) || url.contains("/preview/") {
        return None;
    }
    let protocol = trans.pointer("/format/protocol").and_then(|v| v.as_str()).unwrap_or("").to_ascii_lowercase();
    if protocol.starts_with("encrypted") || protocol.contains("ctr") || protocol.contains("cbc") {
        return None;
    }
    let mime = trans.pointer("/format/mime_type").and_then(|v| v.as_str()).unwrap_or("").to_ascii_lowercase();
    let preset = trans.get("preset").and_then(|v| v.as_str()).unwrap_or("").to_ascii_lowercase();
    if mime.contains("mpegurl") && !protocol.contains("hls") {
        return None;
    }
    let is_hls = protocol == "hls";
    let is_ogg_opus = mime.contains("ogg") || mime.contains("opus") || mime.contains("vorbis") || preset.contains("opus");
    if is_hls && is_ogg_opus && !allow_ogg_hls {
        return None;
    }
    if protocol == "progressive" {
        let codec = if mime.contains("mpeg") { "MP3" } else { "AAC" };
        let br = if preset.contains("mp3_1") { 128 } else { 128 };
        return Some((0, false, codec.to_string(), br));
    }
    if is_hls {
        if preset.contains("aac_160") {
            return Some((1, true, "AAC".to_string(), 160));
        }
        if mime.contains("mp4") || mime.contains("aac") || preset.contains("aac") {
            return Some((2, true, "AAC".to_string(), 160));
        }
        if mime.contains("mpeg") || preset.contains("mp3") {
            return Some((3, true, "MP3".to_string(), 128));
        }
        if is_ogg_opus {
            return Some((4, true, "OPUS".to_string(), 64));
        }
        return Some((5, true, "AAC".to_string(), 128));
    }
    None
}

pub fn soundcloud_resolve_track(
    track_id: &str,
    transcoding_url_hint: Option<&str>,
    allow_ogg_hls: bool,
) -> Result<Value, String> {
    let tid = track_id.trim();
    if tid.is_empty() || !tid.chars().all(|c| c.is_ascii_digit()) {
        if let Some(hint) = transcoding_url_hint {
            let stream = soundcloud_resolve_stream(hint)?;
            let is_hls = stream.contains(".m3u8");
            return Ok(json!({
                "stream_url": stream,
                "codec": if is_hls { "AAC" } else { "MP3" },
                "quality": "STANDARD",
                "bitrate_kbps": 128,
                "is_hls": is_hls,
                "is_preview": false
            }));
        }
        return Err("Invalid SoundCloud track ID.".to_string());
    }

    let mut last_err = String::from("SoundCloud track resolve failed.");
    for attempt in 0..2 {
        let cid = soundcloud_client_id(attempt == 1)?;
        let track_url = format!(
            "https://{SOUNDCLOUD_API_HOST}/tracks/{tid}?client_id={}",
            percent_encode(&cid)
        );
        let track_val: Value = match agent().get(&track_url).set("Accept", "application/json").call() {
            Ok(r) => r.into_json().map_err(|e| format!("Invalid SoundCloud track JSON: {e}"))?,
            Err(ureq::Error::Status(401 | 403, _)) => {
                *sc_cache().lock() = None;
                last_err = "SoundCloud refused client key.".to_string();
                continue;
            }
            Err(e) => return Err(format!("SoundCloud track lookup failed: {e}")),
        };
        let auth = track_val
            .get("track_authorization")
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .trim()
            .to_string();
        let mut candidates: Vec<(u8, bool, String, u32, String)> = track_val
            .pointer("/media/transcodings")
            .and_then(|v| v.as_array())
            .map(|arr| {
                arr.iter()
                    .filter_map(|t| {
                        let (rank, is_hls, codec, br) = soundcloud_transcoding_rank(t, allow_ogg_hls)?;
                        let u = t.get("url")?.as_str()?.to_string();
                        Some((rank, is_hls, codec, br, u))
                    })
                    .collect()
            })
            .unwrap_or_default();
        candidates.sort_by_key(|c| c.0);
        if let Some((_, is_hls, codec, br, trans_url)) = candidates.into_iter().next() {
            let sep = if trans_url.contains('?') { '&' } else { '?' };
            let mut full = format!("{trans_url}{sep}client_id={}", percent_encode(&cid));
            if !auth.is_empty() {
                full.push_str("&track_authorization=");
                full.push_str(&percent_encode(&auth));
            }
            match agent().get(&full).set("Accept", "application/json").call() {
                Ok(r) => {
                    let val: Value = r.into_json().map_err(|e| format!("Invalid SoundCloud resolve JSON: {e}"))?;
                    if let Some(stream) = val.get("url").and_then(|v| v.as_str()).filter(|s| s.starts_with("https://")) {
                        return Ok(json!({
                            "stream_url": stream,
                            "codec": codec,
                            "quality": if br >= 160 { "HIGH" } else { "STANDARD" },
                            "bitrate_kbps": br,
                            "is_hls": is_hls || stream.contains(".m3u8"),
                            "is_preview": false
                        }));
                    }
                    last_err = "SoundCloud did not return a playable URL.".to_string();
                }
                Err(ureq::Error::Status(401 | 403, _)) => {
                    *sc_cache().lock() = None;
                    last_err = "SoundCloud refused transcoding authorization.".to_string();
                    continue;
                }
                Err(e) => last_err = format!("SoundCloud stream resolve failed: {e}"),
            }
        } else {
            last_err = "No compatible SoundCloud stream format available.".to_string();
            break;
        }
    }
    Err(last_err)
}

pub fn soundcloud_resolve_stream(transcoding_url: &str) -> Result<String, String> {
    if !transcoding_url.starts_with("https://api-v2.soundcloud.com/")
        && !transcoding_url.starts_with("https://api.soundcloud.com/")
    {
        return Err("Invalid SoundCloud transcoding URL.".to_string());
    }
    let mut last_err = String::from("SoundCloud stream resolve failed.");
    for attempt in 0..2 {
        let cid = soundcloud_client_id(attempt == 1)?;
        let sep = if transcoding_url.contains('?') { '&' } else { '?' };
        let url = format!("{transcoding_url}{sep}client_id={}", percent_encode(&cid));
        match agent().get(&url).set("Accept", "application/json").call() {
            Ok(resp) => {
                let val: Value = resp
                    .into_json()
                    .map_err(|e| format!("Invalid SoundCloud resolve JSON: {e}"))?;
                return val
                    .get("url")
                    .and_then(|v| v.as_str())
                    .filter(|s| s.starts_with("https://"))
                    .map(|s| s.to_string())
                    .ok_or_else(|| "SoundCloud did not return a playable URL.".to_string());
            }
            Err(ureq::Error::Status(401 | 403, _)) => {
                *sc_cache().lock() = None;
                last_err = "SoundCloud refused the client key.".to_string();
            }
            Err(e) => return Err(format!("SoundCloud stream resolve failed: {e}")),
        }
    }
    Err(last_err)
}

// --- YouTube Music Session & Stream Resolver ---

fn parse_cookie_map(cookies_json: &str) -> HashMap<String, String> {
    let mut map = HashMap::new();
    let trimmed = cookies_json.trim();
    if trimmed.is_empty() {
        return map;
    }
    if let Ok(Value::Object(obj)) = serde_json::from_str::<Value>(trimmed) {
        for (k, v) in obj {
            if let Some(s) = v.as_str() {
                if !k.trim().is_empty() && !s.is_empty() {
                    map.insert(k.trim().to_string(), s.to_string());
                }
            }
        }
    }
    map
}

fn build_sapisidhash(cookies: &HashMap<String, String>) -> Option<String> {
    let ts = Utc::now().timestamp();
    let origin = "https://music.youtube.com";
    let mut parts = Vec::new();
    if let Some(val) = cookies.get("SAPISID").or_else(|| cookies.get("__Secure-3PAPISID")).or_else(|| cookies.get("__Secure-1PAPISID")) {
        parts.push(format!("SAPISIDHASH {ts}_{}", sha1_hex(format!("{ts} {val} {origin}").as_bytes())));
    }
    if let Some(val) = cookies.get("__Secure-1PAPISID") {
        parts.push(format!("SAPISID1PHASH {ts}_{}", sha1_hex(format!("{ts} {val} {origin}").as_bytes())));
    }
    if let Some(val) = cookies.get("__Secure-3PAPISID") {
        parts.push(format!("SAPISID3PHASH {ts}_{}", sha1_hex(format!("{ts} {val} {origin}").as_bytes())));
    }
    if parts.is_empty() { None } else { Some(parts.join(" ")) }
}

pub fn ytm_get_session(db: &LibraryDb) -> Result<Value, String> {
    let cookies_json = db.get_setting("ytm_cookies_json")?.unwrap_or_default();
    let visitor_data = db.get_setting("ytm_visitor_data")?.unwrap_or_default();
    let client_version = db.get_setting("ytm_client_version")?.unwrap_or_default();
    let mut map = parse_cookie_map(&cookies_json);
    if !map.contains_key("SAPISID") {
        if let Some(fb) = map.get("__Secure-3PAPISID").or_else(|| map.get("__Secure-1PAPISID")).cloned() {
            map.insert("SAPISID".to_string(), fb);
        }
    }
    let cookie_header = map
        .iter()
        .map(|(k, v)| format!("{k}={v}"))
        .collect::<Vec<_>>()
        .join("; ");
    Ok(json!({
        "connected": !map.is_empty(),
        "cookies_json": cookies_json,
        "cookie_header": cookie_header,
        "visitor_data": visitor_data,
        "client_version": if client_version.is_empty() { YTM_DEFAULT_CLIENT_VERSION } else { &client_version }
    }))
}

fn decode_query_map(query: &str) -> HashMap<String, String> {
    let mut out = HashMap::new();
    for pair in query.split('&') {
        if let Some((k, v)) = pair.split_once('=') {
            out.insert(k.to_string(), percent_decode(v));
        }
    }
    out
}

fn percent_decode(s: &str) -> String {
    let bytes = s.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'%' && i + 2 < bytes.len() {
            if let Ok(val) = u8::from_str_radix(&s[i + 1..i + 3], 16) {
                out.push(val);
                i += 3;
                continue;
            }
        } else if bytes[i] == b'+' {
            out.push(b' ');
            i += 1;
            continue;
        }
        out.push(bytes[i]);
        i += 1;
    }
    String::from_utf8_lossy(&out).to_string()
}

fn solve_youtube_challenges(
    player_js: &str,
    sigs: &[String],
    ns: &[String],
) -> Result<(HashMap<String, String>, HashMap<String, String>), String> {
    let bootstrap = include_str!("../../../../assets/youtube/sandbox.js");
    let code = format!(
        "{}\nObject.assign(globalThis,lib);\n{}\nregisterExtension({{solve: input => jsc(input)}});",
        include_str!("../../../../assets/youtube/yt.solver.lib.min.js"),
        include_str!("../../../../assets/youtube/yt.solver.core.min.js")
    );
    let host: morneye::Host = std::sync::Arc::new(|_, _| Box::pin(async { "null".to_string() }));
    let engine = morneye::Engine::start(code, bootstrap.into(), r#"{"heapMb":256}"#.into(), host)?;
    let mut requests = Vec::new();
    if !sigs.is_empty() {
        requests.push(json!({ "type": "sig", "challenges": sigs }));
    }
    if !ns.is_empty() {
        requests.push(json!({ "type": "n", "challenges": ns }));
    }
    let input = json!([{
        "type": "player",
        "player": player_js,
        "requests": requests
    }]);
    let raw = futures::executor::block_on(engine.invoke("solve".into(), input.to_string(), 15_000))?;
    engine.close();
    let parsed: Value = serde_json::from_str(&raw).map_err(|e| e.to_string())?;
    let mut sig_map = HashMap::new();
    let mut n_map = HashMap::new();
    if let Some(resps) = parsed.get("responses").and_then(|v| v.as_array()) {
        let mut r_idx = 0;
        if !sigs.is_empty() {
            if let Some(data) = resps.get(r_idx).and_then(|r| r.get("data")).and_then(|d| d.as_object()) {
                for (k, v) in data {
                    if let Some(s) = v.as_str() {
                        sig_map.insert(k.clone(), s.to_string());
                    }
                }
            }
            r_idx += 1;
        }
        if !ns.is_empty() {
            if let Some(data) = resps.get(r_idx).and_then(|r| r.get("data")).and_then(|d| d.as_object()) {
                for (k, v) in data {
                    if let Some(s) = v.as_str() {
                        n_map.insert(k.clone(), s.to_string());
                    }
                }
            }
        }
    }
    Ok((sig_map, n_map))
}

fn fetch_yt_player_js_url(video_id: &str) -> Option<String> {
    let url = format!("https://music.youtube.com/embed/{video_id}");
    let html = agent().get(&url).call().ok()?.into_string().ok()?;
    let marker = "/s/player/";
    let start = html.find(marker)?;
    let rest = &html[start..];
    let end = rest.find(".js")? + 3;
    let path = &rest[..end];
    if path.contains('"') || path.contains('\'') {
        return None;
    }
    Some(format!("https://www.youtube.com{path}"))
}

fn extract_n_param(url: &str) -> Option<String> {
    let query = url.split_once('?')?.1;
    for pair in query.split('&') {
        if let Some(val) = pair.strip_prefix("n=") {
            return Some(percent_decode(val));
        }
    }
    None
}

fn replace_query_param(url: &str, key: &str, value: &str) -> String {
    let Some((base, query)) = url.split_once('?') else {
        return format!("{url}?{key}={}", percent_encode(value));
    };
    let mut found = false;
    let parts: Vec<String> = query
        .split('&')
        .map(|p| {
            if let Some((k, _)) = p.split_once('=') {
                if k == key {
                    found = true;
                    return format!("{key}={}", percent_encode(value));
                }
            }
            p.to_string()
        })
        .collect();
    if found {
        format!("{base}?{}", parts.join("&"))
    } else {
        format!("{base}?{}&{key}={}", parts.join("&"), percent_encode(value))
    }
}

pub fn ytm_resolve_stream(db: &LibraryDb, video_id: &str, prefer_mp4_only: bool) -> Result<Value, String> {
    let vid = video_id.trim();
    if vid.len() != 11 || !vid.chars().all(|c| c.is_ascii_alphanumeric() || c == '_' || c == '-') {
        return Err("Invalid YouTube video ID.".to_string());
    }
    let cookies_json = db.get_setting("ytm_cookies_json").ok().flatten().unwrap_or_default();
    let visitor_data = db.get_setting("ytm_visitor_data").ok().flatten().unwrap_or_default();
    let saved_client_ver = db.get_setting("ytm_client_version").ok().flatten().unwrap_or_default();
    let web_ver = if saved_client_ver.is_empty() { YTM_DEFAULT_CLIENT_VERSION } else { &saved_client_ver };
    let cookies = parse_cookie_map(&cookies_json);

    let clients: Vec<(&str, &str, &str, &str, bool)> = vec![
        ("ANDROID_VR", "28", "1.60.19", "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12; en_US; Quest 3; Build/SQ3A.220605.009.A1) gzip", false),
        ("IOS", "5", "20.10.4", "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)", false),
        ("ANDROID", "3", "20.10.38", "com.google.android.youtube/20.10.38 (Linux; U; Android 14) gzip", false),
        ("TVHTML5_SIMPLY_EMBEDDED_PLAYER", "85", "2.0", "Mozilla/5.0 (SmartHub; SMART-TV; U; Linux/SmartTV) AppleWebKit/538.1", false),
        ("WEB_REMIX", "67", web_ver, BROWSER_UA, !cookies.is_empty()),
    ];

    let mut player_js_cache: Option<String> = None;
    let mut last_err = String::from("No playable YouTube audio stream found.");

    for (client_name, client_id, client_ver, ua, use_auth) in clients {
        let mut client_obj = json!({
            "clientName": client_name,
            "clientVersion": client_ver,
            "hl": "en",
            "gl": "US"
        });
        if client_name == "ANDROID_VR" {
            client_obj["osName"] = json!("Android");
            client_obj["osVersion"] = json!("12");
            client_obj["deviceMake"] = json!("Oculus");
            client_obj["deviceModel"] = json!("Quest 3");
        } else if client_name == "IOS" {
            client_obj["deviceMake"] = json!("Apple");
            client_obj["deviceModel"] = json!("iPhone16,2");
            client_obj["osName"] = json!("iPhone");
            client_obj["osVersion"] = json!("18.3.2.22D82");
        }
        if !visitor_data.is_empty() {
            client_obj["visitorData"] = json!(visitor_data);
        }
        let body = json!({
            "context": { "client": client_obj },
            "videoId": vid,
            "contentCheckOk": true,
            "racyCheckOk": true
        });
        let endpoint = if client_name == "WEB_REMIX" {
            "https://music.youtube.com/youtubei/v1/player?prettyPrint=false"
        } else {
            "https://www.youtube.com/youtubei/v1/player?prettyPrint=false"
        };
        let mut req = agent()
            .post(endpoint)
            .set("User-Agent", ua)
            .set("X-YouTube-Client-Name", client_id)
            .set("X-YouTube-Client-Version", client_ver)
            .set("Origin", if client_name == "WEB_REMIX" { "https://music.youtube.com" } else { "https://www.youtube.com" });
        if !visitor_data.is_empty() {
            req = req.set("X-Goog-Visitor-Id", &visitor_data);
        }
        if use_auth {
            let cookie_str = cookies.iter().map(|(k, v)| format!("{k}={v}")).collect::<Vec<_>>().join("; ");
            req = req.set("Cookie", &cookie_str);
            if let Some(auth) = build_sapisidhash(&cookies) {
                req = req.set("Authorization", &auth);
            }
        }
        let resp_json: Value = match req.send_json(body) {
            Ok(r) => match r.into_json() {
                Ok(v) => v,
                Err(e) => { last_err = e.to_string(); continue; }
            },
            Err(e) => { last_err = e.to_string(); continue; }
        };
        let status = resp_json.pointer("/playabilityStatus/status").and_then(|v| v.as_str()).unwrap_or("");
        if status != "OK" {
            let reason = resp_json.pointer("/playabilityStatus/reason").and_then(|v| v.as_str()).unwrap_or(status);
            last_err = format!("{client_name}: {reason}");
            continue;
        }
        let formats = match resp_json.pointer("/streamingData/adaptiveFormats").and_then(|v| v.as_array()) {
            Some(a) => a,
            None => continue,
        };
        let mut audio_formats: Vec<&Value> = formats
            .iter()
            .filter(|f| {
                let mime = f.get("mimeType").and_then(|v| v.as_str()).unwrap_or("").to_ascii_lowercase();
                if !mime.starts_with("audio/") { return false; }
                if prefer_mp4_only && !mime.starts_with("audio/mp4") { return false; }
                f.get("url").is_some() || f.get("signatureCipher").is_some() || f.get("cipher").is_some()
            })
            .collect();
        audio_formats.sort_by(|a, b| {
            let a_mp4 = a.get("mimeType").and_then(|v| v.as_str()).unwrap_or("").starts_with("audio/mp4");
            let b_mp4 = b.get("mimeType").and_then(|v| v.as_str()).unwrap_or("").starts_with("audio/mp4");
            let a_br = a.get("bitrate").and_then(|v| v.as_u64()).unwrap_or(0);
            let b_br = b.get("bitrate").and_then(|v| v.as_u64()).unwrap_or(0);
            if prefer_mp4_only {
                b_br.cmp(&a_br)
            } else {
                b_br.cmp(&a_br).then_with(|| b_mp4.cmp(&a_mp4))
            }
        });

        for fmt in audio_formats.into_iter().take(3) {
            let mime = fmt.get("mimeType").and_then(|v| v.as_str()).unwrap_or("audio/mp4").to_string();
            let bitrate_bps = fmt.get("bitrate").and_then(|v| v.as_u64()).unwrap_or(128_000);
            let content_length = fmt.get("contentLength").and_then(|v| v.as_str()).and_then(|s| s.parse::<u64>().ok()).unwrap_or(0);
            let (mut stream_url, sig_s, sig_sp) = if let Some(u) = fmt.get("url").and_then(|v| v.as_str()) {
                (u.to_string(), None, None)
            } else if let Some(cipher) = fmt.get("signatureCipher").or_else(|| fmt.get("cipher")).and_then(|v| v.as_str()) {
                let map = decode_query_map(cipher);
                let Some(base_u) = map.get("url").cloned() else { continue };
                let s = map.get("s").cloned();
                let sp = map.get("sp").cloned().unwrap_or_else(|| "signature".to_string());
                (base_u, s, Some(sp))
            } else {
                continue;
            };

            let n_val = extract_n_param(&stream_url);
            if sig_s.is_some() || n_val.is_some() {
                if player_js_cache.is_none() {
                    if let Some(js_url) = fetch_yt_player_js_url(vid) {
                        player_js_cache = agent().get(&js_url).call().ok().and_then(|r| r.into_string().ok());
                    }
                }
                if let Some(ref player_js) = player_js_cache {
                    let sigs: Vec<String> = sig_s.iter().cloned().collect();
                    let ns: Vec<String> = n_val.iter().cloned().collect();
                    if let Ok((sig_map, n_map)) = solve_youtube_challenges(player_js, &sigs, &ns) {
                        if let (Some(orig_s), Some(sp)) = (&sig_s, &sig_sp) {
                            if let Some(dec) = sig_map.get(orig_s) {
                                stream_url = replace_query_param(&stream_url, sp, dec);
                            }
                        }
                        if let Some(orig_n) = &n_val {
                            if let Some(dec) = n_map.get(orig_n) {
                                stream_url = replace_query_param(&stream_url, "n", dec);
                            }
                        }
                    }
                }
            }

            let mut out_headers = HashMap::new();
            out_headers.insert("User-Agent".to_string(), ua.to_string());
            if client_name == "WEB_REMIX" {
                out_headers.insert("Origin".to_string(), "https://music.youtube.com".to_string());
                out_headers.insert("Referer".to_string(), "https://music.youtube.com/".to_string());
            } else if client_name == "TVHTML5_SIMPLY_EMBEDDED_PLAYER" {
                out_headers.insert("Origin".to_string(), "https://www.youtube.com".to_string());
                out_headers.insert("Referer".to_string(), "https://www.youtube.com/".to_string());
            }
            if probe_audio_head(&stream_url, &out_headers, None).is_ok() {
                let codec = if mime.starts_with("audio/mp4") { "AAC" } else { "OPUS" };
                return Ok(json!({
                    "stream_url": stream_url,
                    "headers": out_headers,
                    "codec": codec,
                    "bitrate_kbps": (bitrate_bps / 1000).max(64),
                    "content_length": content_length,
                    "client_name": client_name
                }));
            }
        }
    }
    Err(last_err)
}

// --- YouTube Music Guest Catalogue ---

pub fn ytm_guest_search(query: &str, limit: usize) -> Result<Vec<OnlineTrack>, String> {
    let text = query.trim();
    if text.is_empty() {
        return Ok(vec![]);
    }
    let payload = json!({
        "context": {
            "client": {
                "clientName": "WEB_REMIX",
                "clientVersion": YTM_DEFAULT_CLIENT_VERSION,
                "hl": "en",
                "gl": "US"
            }
        },
        "query": text,
        "params": YTM_SONGS_FILTER
    });
    let resp = agent()
        .post("https://music.youtube.com/youtubei/v1/search?prettyPrint=false")
        .set("Origin", "https://music.youtube.com")
        .set("X-YouTube-Client-Name", "67")
        .set("X-YouTube-Client-Version", YTM_DEFAULT_CLIENT_VERSION)
        .send_json(payload)
        .map_err(|e| format!("YouTube Music catalogue error: {e}"))?;
    let root: Value = resp
        .into_json()
        .map_err(|e| format!("Invalid YouTube Music JSON: {e}"))?;
    let mut out = Vec::new();
    let mut seen = HashSet::new();
    collect_ytm_items(&root, limit.clamp(1, 30), &mut seen, &mut out, 0);
    Ok(out)
}

fn collect_ytm_items(
    node: &Value,
    limit: usize,
    seen: &mut HashSet<String>,
    out: &mut Vec<OnlineTrack>,
    depth: usize,
) {
    if depth > 40 || out.len() >= limit {
        return;
    }
    match node {
        Value::Object(map) => {
            if let Some(row) = map.get("musicResponsiveListItemRenderer")
                && let Some(track) = parse_ytm_row(row)
                && seen.insert(track.id.clone())
            {
                out.push(track);
                if out.len() >= limit {
                    return;
                }
            }
            for v in map.values() {
                collect_ytm_items(v, limit, seen, out, depth + 1);
            }
        }
        Value::Array(arr) => {
            for v in arr {
                collect_ytm_items(v, limit, seen, out, depth + 1);
            }
        }
        _ => {}
    }
}

fn runs_text(val: Option<&Value>) -> String {
    val.and_then(|v| v.get("runs"))
        .and_then(|r| r.as_array())
        .map(|arr| {
            arr.iter()
                .filter_map(|x| x.get("text").and_then(|t| t.as_str()))
                .collect::<String>()
        })
        .unwrap_or_default()
}

fn parse_ytm_row(row: &Value) -> Option<OnlineTrack> {
    let vid = row
        .pointer("/playlistItemData/videoId")
        .or_else(|| row.pointer("/navigationEndpoint/watchEndpoint/videoId"))
        .or_else(|| {
            row.pointer("/flexColumns/0/musicResponsiveListItemFlexColumnRenderer/text/runs/0/navigationEndpoint/watchEndpoint/videoId")
        })
        .and_then(|v| v.as_str())?
        .to_string();
    if vid.len() != 11 {
        return None;
    }
    let title = runs_text(
        row.pointer("/flexColumns/0/musicResponsiveListItemFlexColumnRenderer/text"),
    )
    .trim()
    .to_string();
    if title.is_empty() {
        return None;
    }
    let meta = runs_text(
        row.pointer("/flexColumns/1/musicResponsiveListItemFlexColumnRenderer/text"),
    );
    let parts: Vec<&str> = meta.split(" • ").map(str::trim).collect();
    let artist = parts
        .first()
        .copied()
        .filter(|s| !s.is_empty())
        .unwrap_or("Unknown Artist")
        .to_string();
    let album = if parts.len() >= 3 {
        parts[1].to_string()
    } else {
        String::new()
    };
    let dur_ms = parts
        .last()
        .and_then(|s| parse_mm_ss(s))
        .unwrap_or(0);
    let thumb = row
        .pointer("/thumbnail/musicThumbnailRenderer/thumbnail/thumbnails")
        .and_then(|v| v.as_array())
        .and_then(|arr| arr.last())
        .and_then(|t| t.get("url"))
        .and_then(|u| u.as_str())
        .filter(|u| u.starts_with("https://"))
        .map(upgrade_ytm_artwork_url);
    Some(OnlineTrack {
        id: vid.clone(),
        title,
        artist,
        album,
        duration_ms: dur_ms,
        artwork_url: thumb,
        stream_url: format!("https://music.youtube.com/watch?v={vid}"),
        headers: HashMap::new(),
        source_id: "ytm".to_string(),
        source_name: "YouTube Music".to_string(),
        codec: "OPUS".to_string(),
        quality: "HIGH".to_string(),
        needs_stream_resolve: true,
    })
}

fn upgrade_ytm_artwork_url(raw: &str) -> String {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return String::new();
    }
    if trimmed.contains("googleusercontent.com") || trimmed.contains("ggpht.com") {
        if let Some(eq_idx) = trimmed.rfind('=') {
            let suffix = &trimmed[eq_idx + 1..];
            if suffix.starts_with('w') || suffix.starts_with('s') {
                return format!("{}=w1080-h1080-l90-rj", &trimmed[..eq_idx]);
            }
        }
    }
    if trimmed.contains("i.ytimg.com/vi/") {
        for small in ["/default.jpg", "/mqdefault.jpg"] {
            if trimmed.ends_with(small) {
                return trimmed.replace(small, "/hqdefault.jpg");
            }
        }
    }
    trimmed.to_string()
}

fn parse_mm_ss(s: &str) -> Option<i64> {
    let segs: Vec<i64> = s.split(':').map(|p| p.parse::<i64>().ok()).collect::<Option<_>>()?;
    match segs.as_slice() {
        [m, sec] => Some((m * 60 + sec) * 1000),
        [h, m, sec] => Some((h * 3600 + m * 60 + sec) * 1000),
        _ => None,
    }
}

// --- HTTP Music Add-ons (HTTPS manifest.json protocol) ---

fn extract_addon_token_from_url(url: &str) -> String {
    let path = url
        .split_once("://")
        .and_then(|(_, rest)| rest.find('/').map(|i| &rest[i..]))
        .unwrap_or("");
    let segs: Vec<&str> = path.split('/').filter(|s| !s.is_empty()).collect();
    for pair in segs.windows(2) {
        if pair[0] == "a" && !pair[1].is_empty() {
            return pair[1].to_string();
        }
    }
    String::new()
}

pub fn sign_addon_headers(signing_key: &str, token: &str, method: &str, full_path: &str) -> Vec<(String, String)> {
    let mut headers = Vec::new();
    if !signing_key.is_empty() {
        let ts = Utc::now().timestamp().to_string();
        let canonical = format!("{ts}\n{}\n{full_path}\n{token}", method.to_ascii_uppercase());
        let sig = hmac_sha256_hex(signing_key.as_bytes(), canonical.as_bytes());
        headers.push(("X-LW-TS".to_string(), ts));
        headers.push(("X-LW-Sign".to_string(), sig));
        headers.push(("X-LW-Intent".to_string(), "lokal-stream".to_string()));
    }
    if !token.is_empty() {
        headers.push(("Authorization".to_string(), format!("Bearer {token}")));
    }
    headers
}

pub fn http_addon_add(
    db: &LibraryDb,
    raw_url: &str,
    signing_key: &str,
) -> Result<HttpAddonRecord, String> {
    let trimmed = raw_url.trim();
    if !trimmed.starts_with("https://") {
        return Err("HTTP add-on URL must start with https://".to_string());
    }
    let clean = trimmed.trim_end_matches('/');
    let (manifest_url, endpoint) = if clean.ends_with("/manifest.json") {
        (clean.to_string(), clean.trim_end_matches("/manifest.json").to_string())
    } else {
        (format!("{clean}/manifest.json"), clean.to_string())
    };
    let path_part = manifest_url
        .split_once("://")
        .and_then(|(_, rest)| rest.find('/').map(|i| &rest[i..]))
        .unwrap_or("/manifest.json");
    let token = extract_addon_token_from_url(&manifest_url);
    let mut req = agent().get(&manifest_url).set("Accept", "application/json");
    for (k, v) in sign_addon_headers(signing_key.trim(), &token, "GET", path_part) {
        req = req.set(&k, &v);
    }
    let resp = req
        .call()
        .map_err(|e| format!("Could not verify add-on manifest: {e}"))?;
    let manifest: Value = resp
        .into_json()
        .map_err(|e| format!("Add-on manifest did not return valid JSON: {e}"))?;
    let label = manifest
        .get("name")
        .and_then(|v| v.as_str())
        .map(str::trim)
        .filter(|s| !s.is_empty() && !s.contains("://"))
        .unwrap_or("HTTP Source")
        .to_string();
    let addon = HttpAddonRecord {
        id: Uuid::new_v4().to_string()[..8].to_string(),
        label,
        endpoint,
        manifest_url: Some(manifest_url),
        signing_key: signing_key.trim().to_string(),
        enabled: true,
        created_at: Utc::now().timestamp_millis(),
    };
    db.upsert_http_addon(&addon)?;
    Ok(addon)
}

pub fn http_addons_search(
    db: &LibraryDb,
    query: &str,
    limit: usize,
) -> Result<Vec<OnlineTrack>, String> {
    let text = query.trim();
    if text.is_empty() {
        return Ok(vec![]);
    }
    let addons = db.list_http_addons()?;
    let mut out = Vec::new();
    for addon in addons.into_iter().filter(|a| a.enabled) {
        let endpoint = addon.endpoint.trim_end_matches('/');
        let base_path = endpoint
            .split_once("://")
            .and_then(|(_, rest)| rest.find('/').map(|i| &rest[i..]))
            .unwrap_or("");
        let search_path_no_q = format!("{base_path}/search");
        let url = format!("{endpoint}/search?q={}&limit={}", percent_encode(text), limit.clamp(1, 25));
        let token = extract_addon_token_from_url(endpoint);
        let mut req = agent().get(&url).set("Accept", "application/json");
        for (k, v) in sign_addon_headers(&addon.signing_key, &token, "GET", &search_path_no_q) {
            req = req.set(&k, &v);
        }
        let Ok(resp) = req.call() else { continue };
        let Ok(val) = resp.into_json::<Value>() else { continue };
        let items = val
            .get("tracks")
            .or_else(|| val.pointer("/data/tracks"))
            .or_else(|| val.get("results"))
            .or_else(|| val.get("items"))
            .or_else(|| val.get("data"))
            .and_then(|v| v.as_array())
            .cloned()
            .unwrap_or_default();
        for item in items.into_iter().take(limit) {
            let id = match item.get("id") {
                Some(Value::String(s)) if !s.trim().is_empty() => s.trim().to_string(),
                Some(Value::Number(n)) => n.to_string(),
                _ => continue,
            };
            let title = match item.get("title").and_then(|v| v.as_str()) {
                Some(s) if !s.is_empty() => s.to_string(),
                _ => continue,
            };
            let artist = item
                .get("artist")
                .or_else(|| item.get("artistName"))
                .and_then(|v| v.as_str())
                .unwrap_or("Unknown Artist")
                .to_string();
            let album = item
                .get("album")
                .or_else(|| item.get("albumTitle"))
                .and_then(|v| v.as_str())
                .unwrap_or("")
                .to_string();
            let dur_ms = item
                .get("duration_ms")
                .or_else(|| item.get("durationMs"))
                .and_then(|v| v.as_i64())
                .unwrap_or_else(|| {
                    item.get("duration")
                        .and_then(|v| v.as_i64())
                        .map(|d| if d > 1000 { d } else { d * 1000 })
                        .unwrap_or(0)
                });
            let artwork = item
                .get("artwork")
                .or_else(|| item.get("artworkURL"))
                .or_else(|| item.get("artworkUrl"))
                .or_else(|| item.get("albumArtworkURL"))
                .or_else(|| item.get("cover"))
                .and_then(|v| v.as_str())
                .filter(|s| s.starts_with("https://"))
                .map(|s| s.to_string());
            let stream_url = item
                .get("streamUrl")
                .or_else(|| item.get("streamURL"))
                .or_else(|| item.get("stream_url"))
                .and_then(|v| v.as_str())
                .filter(|s| s.starts_with("https://"))
                .map(|s| s.to_string())
                .unwrap_or_else(|| format!("{endpoint}/stream/{}", percent_encode(&id)));
            out.push(OnlineTrack {
                id,
                title,
                artist,
                album,
                duration_ms: dur_ms,
                artwork_url: artwork,
                stream_url,
                headers: HashMap::new(),
                source_id: format!("http:{}", addon.id),
                source_name: addon.label.clone(),
                codec: item
                    .get("codec")
                    .and_then(|v| v.as_str())
                    .unwrap_or("FLAC")
                    .to_string(),
                quality: item
                    .get("quality")
                    .and_then(|v| v.as_str())
                    .unwrap_or("LOSSLESS")
                    .to_string(),
                needs_stream_resolve: true,
            });
        }
    }
    Ok(out)
}

pub fn http_addon_resolve_stream(
    db: &LibraryDb,
    addon_id: &str,
    track_id: &str,
    cache_dir: Option<&str>,
) -> Result<Value, String> {
    let clean_id = addon_id.strip_prefix("http:").unwrap_or(addon_id);
    let addon = db
        .list_http_addons()?
        .into_iter()
        .find(|a| a.id == clean_id)
        .ok_or_else(|| "HTTP add-on not found.".to_string())?;
    let endpoint = addon.endpoint.trim_end_matches('/');
    let base_path = endpoint
        .split_once("://")
        .and_then(|(_, rest)| rest.find('/').map(|i| &rest[i..]))
        .unwrap_or("");
    let encoded_tid = percent_encode(track_id.trim());
    let full_path = format!("{base_path}/stream/{encoded_tid}");
    let url = format!("{endpoint}/stream/{encoded_tid}");
    let token = extract_addon_token_from_url(endpoint);
    let mut req = agent().get(&url).set("Accept", "application/json");
    for (k, v) in sign_addon_headers(&addon.signing_key, &token, "GET", &full_path) {
        req = req.set(&k, &v);
    }
    let root: Value = req
        .call()
        .map_err(|e| match e {
            ureq::Error::Status(code, _) => format!("{} stream lookup failed (HTTP {code}).", addon.label),
            other => format!("Could not reach {}: {other}", addon.label),
        })?
        .into_json()
        .map_err(|e| format!("Invalid {} stream JSON: {e}", addon.label))?;
    let obj = root
        .get("stream")
        .or_else(|| root.get("data"))
        .unwrap_or(&root);

    // Hybrid-v1 CENC decrypted local assembly
    if let Some(hybrid) = obj.get("hybrid") {
        let dir = cache_dir
            .filter(|d| !d.trim().is_empty())
            .ok_or_else(|| "Cache directory required for hybrid CENC stream.".to_string())?;
        let cdn_url = hybrid.get("cdnUrl").and_then(|v| v.as_str()).filter(|s| s.starts_with("https://"))
            .ok_or_else(|| "Hybrid stream missing cdnUrl.".to_string())?;
        let key_hex = hybrid.get("key").and_then(|v| v.as_str())
            .ok_or_else(|| "Hybrid stream missing key.".to_string())?;
        let key_bytes = hex_decode(key_hex).ok_or_else(|| "Hybrid stream has invalid hex key.".to_string())?;
        let init_range = hybrid.get("initRange").and_then(|v| v.as_str()).unwrap_or("");
        let mut out_bytes = Vec::new();
        let fetch_range = |r: &str| -> Result<Vec<u8>, String> {
            let resp = agent().get(cdn_url).set("Range", &format!("bytes={r}")).call()
                .map_err(|e| format!("Hybrid segment fetch failed: {e}"))?;
            let mut b = Vec::new();
            std::io::Read::read_to_end(&mut resp.into_reader(), &mut b).map_err(|e| e.to_string())?;
            Ok(b)
        };
        if !init_range.is_empty() {
            out_bytes.extend_from_slice(&fetch_range(init_range)?);
        }
        let iv_const = hybrid.get("constantIv").and_then(|v| v.as_str()).and_then(hex_decode);
        if let Some(ranges) = hybrid.get("ranges").and_then(|v| v.as_array()) {
            for (idx, seg) in ranges.iter().enumerate() {
                if let Some(r_str) = seg.as_str() {
                    let raw = fetch_range(r_str)?;
                    let mut iv = iv_const.clone().unwrap_or_else(|| {
                        let mut v = vec![0u8; 16];
                        v[8..16].copy_from_slice(&(idx as u64).to_be_bytes());
                        v
                    });
                    if iv.len() < 16 {
                        iv.resize(16, 0);
                    }
                    let dec = morneye_crypto::transform(&raw, "aes", "ctr", &key_bytes, &iv[..16], false, true)?;
                    out_bytes.extend_from_slice(&dec);
                }
            }
        }
        let _ = std::fs::create_dir_all(dir);
        let out_path = format!("{}/addon_{}_{}.m4a", dir.trim_end_matches('/'), clean_id, track_id.trim());
        std::fs::write(&out_path, &out_bytes).map_err(|e| format!("Failed writing decrypted stream: {e}"))?;
        return Ok(json!({
            "stream_url": format!("file://{out_path}"),
            "headers": HashMap::<String, String>::new(),
            "codec": obj.get("codec").and_then(|v| v.as_str()).unwrap_or("AAC"),
            "quality": obj.get("quality").and_then(|v| v.as_str()).unwrap_or("HIGH"),
            "is_dash": false,
            "is_hls": false
        }));
    }

    // Direct URL or DASH MPD
    let direct_url = ["url", "directUrl", "streamUrl", "streamURL", "downloadUrl", "mediaUrl"]
        .iter()
        .find_map(|k| obj.get(*k).and_then(|v| v.as_str()).filter(|s| s.starts_with("https://") || s.starts_with("http://")));
    if let Some(u) = direct_url {
        let is_dash = u.contains(".mpd") || obj.get("manifestXml").is_some();
        let is_hls = u.contains(".m3u8");
        let mut out_headers = HashMap::new();
        if let Some(hmap) = obj.get("headers").and_then(|v| v.as_object()) {
            for (k, v) in hmap {
                if let Some(s) = v.as_str() {
                    out_headers.insert(k.clone(), s.to_string());
                }
            }
        }
        return Ok(json!({
            "stream_url": u,
            "headers": out_headers,
            "codec": obj.get("codec").and_then(|v| v.as_str()).unwrap_or("FLAC"),
            "quality": obj.get("quality").and_then(|v| v.as_str()).unwrap_or("LOSSLESS"),
            "is_dash": is_dash,
            "is_hls": is_hls
        }));
    }
    Err(format!("{} did not return a playable stream URL.", addon.label))
}

// --- Unified Online Search ---

pub fn online_search_all(
    db: &LibraryDb,
    query: &str,
    limit_per_source: usize,
    source_filter: Option<&str>,
) -> Result<Value, String> {
    let cfg = sources_get_config(db)?;
    let lim = limit_per_source.clamp(1, 25);
    let mut results: Vec<OnlineTrack> = Vec::new();
    let mut errors: HashMap<String, String> = HashMap::new();

    for source_id in &cfg.source_priority {
        if let Some(filter) = source_filter
            && !filter.is_empty()
            && filter != "all"
            && filter != source_id
        {
            continue;
        }
        match source_id.as_str() {
            "kouzu" if cfg.kouzu_enabled && cfg.kouzu_has_key => {
                match kouzu_search(db, query, lim) {
                    Ok(mut v) => results.append(&mut v),
                    Err(e) => {
                        errors.insert("kouzu".to_string(), e);
                    }
                }
            }
            "monochrome" if cfg.monochrome_enabled => match monochrome_search(query, lim) {
                Ok(mut v) => results.append(&mut v),
                Err(e) => {
                    errors.insert("monochrome".to_string(), e);
                }
            },
            "soundcloud" if cfg.soundcloud_enabled => match soundcloud_search(query, lim) {
                Ok(mut v) => results.append(&mut v),
                Err(e) => {
                    errors.insert("soundcloud".to_string(), e);
                }
            },
            "ytm" if cfg.ytm_catalogue_enabled => match ytm_guest_search(query, lim) {
                Ok(mut v) => results.append(&mut v),
                Err(e) => {
                    errors.insert("ytm".to_string(), e);
                }
            },
            _ => {}
        }
    }
    if source_filter.is_none() || source_filter == Some("all") || source_filter == Some("http") {
        match http_addons_search(db, query, lim) {
            Ok(mut v) => results.append(&mut v),
            Err(e) => {
                errors.insert("http_addons".to_string(), e);
            }
        }
    }
    Ok(json!({ "tracks": results, "errors": errors }))
}

// --- Network Music Servers (Subsonic / Jellyfin / WebDAV) ---

pub fn build_subsonic_token(password: &str, salt_opt: Option<&str>) -> String {
    let salt = salt_opt
        .map(|s| s.to_string())
        .unwrap_or_else(|| Uuid::new_v4().simple().to_string()[..10].to_string());
    let digest = md5_hex(format!("{password}{salt}").as_bytes());
    format!("{salt}:{digest}")
}

fn subsonic_params(server: &NetworkServerRecord) -> Result<(String, String), String> {
    let (salt, token) = server
        .token
        .split_once(':')
        .ok_or_else(|| format!("Server '{}' has no stored credentials", server.label))?;
    Ok((salt.to_string(), token.to_string()))
}

fn subsonic_url(server: &NetworkServerRecord, method: &str, extra: &str) -> Result<String, String> {
    let (salt, token) = subsonic_params(server)?;
    let base = server.base_url.trim_end_matches('/');
    let sep = if extra.is_empty() { "" } else { "&" };
    Ok(format!(
        "{base}/rest/{method}.view?u={}&t={token}&s={salt}&v=1.16.1&c=lokal&f=json{sep}{extra}",
        percent_encode(&server.username)
    ))
}

fn jellyfin_auth_header(token_opt: Option<&str>) -> String {
    let base = "MediaBrowser Client=\"Lokal\", Device=\"LokalNative\", DeviceId=\"lokal-native-0001\", Version=\"3.1.0\"";
    match token_opt {
        Some(t) if !t.is_empty() => format!("{base}, Token=\"{t}\""),
        _ => base.to_string(),
    }
}

pub fn network_server_save(
    db: &LibraryDb,
    id_opt: Option<&str>,
    label: &str,
    protocol: &str,
    base_url: &str,
    username: &str,
    password: &str,
) -> Result<NetworkServerRecord, String> {
    let proto = protocol.trim().to_lowercase();
    if !matches!(proto.as_str(), "subsonic" | "jellyfin" | "webdav") {
        return Err("Supported protocols: subsonic, jellyfin, webdav".to_string());
    }
    let clean_url = base_url.trim().trim_end_matches('/').to_string();
    if !clean_url.starts_with("http://") && !clean_url.starts_with("https://") {
        return Err("Server URL must start with http:// or https://".to_string());
    }
    let existing = id_opt.and_then(|id| db.get_network_server(id).ok().flatten());
    let token = if password.is_empty() {
        existing.as_ref().map(|e| e.token.clone()).unwrap_or_default()
    } else {
        match proto.as_str() {
            "subsonic" => build_subsonic_token(password, None),
            "webdav" => base64_encode(format!("{username}:{password}").as_bytes()),
            "jellyfin" => {
                let auth_url = format!("{clean_url}/Users/AuthenticateByName");
                let resp = agent()
                    .post(&auth_url)
                    .set("X-Emby-Authorization", &jellyfin_auth_header(None))
                    .set("Content-Type", "application/json")
                    .send_json(json!({ "Username": username, "Pw": password }))
                    .map_err(|e| format!("Jellyfin login failed: {e}"))?;
                let val: Value = resp
                    .into_json()
                    .map_err(|e| format!("Invalid Jellyfin auth JSON: {e}"))?;
                let tok = val
                    .get("AccessToken")
                    .and_then(|v| v.as_str())
                    .ok_or_else(|| "Jellyfin did not return AccessToken".to_string())?;
                let uid = val
                    .pointer("/User/Id")
                    .and_then(|v| v.as_str())
                    .ok_or_else(|| "Jellyfin did not return User.Id".to_string())?;
                json!({ "userId": uid, "token": tok }).to_string()
            }
            _ => unreachable!(),
        }
    };
    let rec = NetworkServerRecord {
        id: existing
            .as_ref()
            .map(|e| e.id.clone())
            .unwrap_or_else(|| Uuid::new_v4().to_string()[..8].to_string()),
        label: label.trim().to_string(),
        protocol: proto,
        base_url: clean_url,
        username: username.trim().to_string(),
        has_credentials: !token.is_empty(),
        token,
        last_synced_at: existing.as_ref().and_then(|e| e.last_synced_at),
        track_count: existing.as_ref().map(|e| e.track_count).unwrap_or(0),
        created_at: existing
            .as_ref()
            .map(|e| e.created_at)
            .unwrap_or_else(|| Utc::now().timestamp_millis()),
    };
    db.upsert_network_server(&rec)?;
    Ok(rec)
}

pub fn network_server_test(db: &LibraryDb, id: &str) -> Result<Value, String> {
    let server = db
        .get_network_server(id)?
        .ok_or_else(|| "Server not found".to_string())?;
    match server.protocol.as_str() {
        "subsonic" => {
            let url = subsonic_url(&server, "ping", "")?;
            let val: Value = agent()
                .get(&url)
                .call()
                .map_err(|e| format!("Subsonic ping failed: {e}"))?
                .into_json()
                .map_err(|e| format!("Invalid Subsonic JSON: {e}"))?;
            let ok = val.pointer("/subsonic-response/status").and_then(|v| v.as_str()) == Some("ok");
            if !ok {
                let msg = val
                    .pointer("/subsonic-response/error/message")
                    .and_then(|v| v.as_str())
                    .unwrap_or("Authentication failed");
                return Err(msg.to_string());
            }
            Ok(json!({ "ok": true }))
        }
        "jellyfin" => {
            let creds: Value =
                serde_json::from_str(&server.token).map_err(|_| "Missing Jellyfin credentials")?;
            let uid = creds.get("userId").and_then(|v| v.as_str()).unwrap_or("");
            let tok = creds.get("token").and_then(|v| v.as_str()).unwrap_or("");
            agent()
                .get(&format!("{}/Users/{uid}", server.base_url.trim_end_matches('/')))
                .set("X-Emby-Authorization", &jellyfin_auth_header(Some(tok)))
                .call()
                .map_err(|e| format!("Jellyfin check failed: {e}"))?;
            Ok(json!({ "ok": true }))
        }
        "webdav" => {
            let resp = agent()
                .request("PROPFIND", &format!("{}/", server.base_url.trim_end_matches('/')))
                .set("Depth", "0")
                .set("Authorization", &format!("Basic {}", server.token))
                .call()
                .map_err(|e| format!("WebDAV connection failed: {e}"))?;
            let ok = (200..300).contains(&resp.status());
            Ok(json!({ "ok": ok, "status": resp.status() }))
        }
        other => Err(format!("Unsupported protocol: {other}")),
    }
}

pub fn network_server_sync(db: &mut LibraryDb, id: &str) -> Result<Value, String> {
    let server = db
        .get_network_server(id)?
        .ok_or_else(|| "Server not found".to_string())?;
    let inputs = match server.protocol.as_str() {
        "subsonic" => sync_subsonic(&server)?,
        "jellyfin" => sync_jellyfin(&server)?,
        "webdav" => sync_webdav(&server)?,
        other => return Err(format!("Unsupported protocol: {other}")),
    };
    let count = inputs.len();
    db.delete_tracks_by_prefix(&format!("net:{}:", server.id))?;
    db.upsert_tracks(&inputs)?;
    db.mark_network_server_synced(&server.id, count as i64)?;
    Ok(json!({ "synced": count, "server_id": server.id }))
}

fn sync_subsonic(server: &NetworkServerRecord) -> Result<Vec<TrackInput>, String> {
    let mut tracks = Vec::new();
    let mut offset = 0;
    loop {
        let url = subsonic_url(
            server,
            "getAlbumList2",
            &format!("type=alphabeticalByName&size=200&offset={offset}"),
        )?;
        let val: Value = agent()
            .get(&url)
            .call()
            .map_err(|e| format!("Subsonic sync error: {e}"))?
            .into_json()
            .map_err(|e| format!("Invalid Subsonic JSON: {e}"))?;
        let albums = val
            .pointer("/subsonic-response/albumList2/album")
            .and_then(|v| v.as_array())
            .cloned()
            .unwrap_or_default();
        if albums.is_empty() {
            break;
        }
        for alb in &albums {
            let alb_id = match alb.get("id").and_then(|v| v.as_str()) {
                Some(s) => s,
                None => continue,
            };
            let alb_url = subsonic_url(server, "getAlbum", &format!("id={}", percent_encode(alb_id)))?;
            let Ok(resp) = agent().get(&alb_url).call() else { continue };
            let Ok(detail) = resp.into_json::<Value>() else { continue };
            let songs = detail
                .pointer("/subsonic-response/album/song")
                .and_then(|v| v.as_array())
                .cloned()
                .unwrap_or_default();
            for s in songs {
                let sid = match s.get("id").and_then(|v| v.as_str()) {
                    Some(x) => x,
                    None => continue,
                };
                let title = s.get("title").and_then(|v| v.as_str()).unwrap_or("Untitled");
                let artist = s
                    .get("artist")
                    .and_then(|v| v.as_str())
                    .unwrap_or("Unknown Artist");
                let album_name = s.get("album").and_then(|v| v.as_str()).unwrap_or("");
                let dur_ms = s.get("duration").and_then(|v| v.as_i64()).unwrap_or(0) * 1000;
                let suffix = s.get("suffix").and_then(|v| v.as_str()).unwrap_or("flac");
                let stream_uri = subsonic_url(server, "stream", &format!("id={}", percent_encode(sid)))?;
                let art_uri = s
                    .get("coverArt")
                    .and_then(|v| v.as_str())
                    .and_then(|cid| subsonic_url(server, "getCoverArt", &format!("id={}&size=600", percent_encode(cid))).ok());
                tracks.push(TrackInput {
                    id: Some(format!("net:{}:{sid}", server.id)),
                    title: title.to_string(),
                    artist: artist.to_string(),
                    album: album_name.to_string(),
                    genre: s.get("genre").and_then(|v| v.as_str()).map(|x| x.to_string()),
                    duration_ms: dur_ms,
                    uri: stream_uri,
                    artwork_uri: art_uri,
                    codec: Some(suffix.to_lowercase()),
                    sample_rate_hz: s.get("samplingRate").and_then(|v| v.as_u64()).map(|n| n as u32),
                    bit_depth: s.get("bitDepth").and_then(|v| v.as_u64()).map(|n| n as u16),
                    bitrate_kbps: s.get("bitRate").and_then(|v| v.as_u64()).map(|n| n as u32),
                    folder_path: None,
                    year: s.get("year").and_then(|v| v.as_i64()).map(|n| n as i32),
                });
            }
        }
        offset += albums.len();
        if albums.len() < 200 || tracks.len() >= 5000 {
            break;
        }
    }
    Ok(tracks)
}

fn sync_jellyfin(server: &NetworkServerRecord) -> Result<Vec<TrackInput>, String> {
    let creds: Value =
        serde_json::from_str(&server.token).map_err(|_| "Missing Jellyfin credentials")?;
    let uid = creds.get("userId").and_then(|v| v.as_str()).unwrap_or("");
    let tok = creds.get("token").and_then(|v| v.as_str()).unwrap_or("");
    let base = server.base_url.trim_end_matches('/');
    let url = format!(
        "{base}/Users/{uid}/Items?IncludeItemTypes=Audio&Recursive=true&Fields=MediaSources,Genres&Limit=5000"
    );
    let val: Value = agent()
        .get(&url)
        .set("X-Emby-Authorization", &jellyfin_auth_header(Some(tok)))
        .call()
        .map_err(|e| format!("Jellyfin sync failed: {e}"))?
        .into_json()
        .map_err(|e| format!("Invalid Jellyfin JSON: {e}"))?;
    let items = val
        .get("Items")
        .and_then(|v| v.as_array())
        .cloned()
        .unwrap_or_default();
    let mut tracks = Vec::new();
    for item in items {
        let id = match item.get("Id").and_then(|v| v.as_str()) {
            Some(s) => s,
            None => continue,
        };
        let title = item.get("Name").and_then(|v| v.as_str()).unwrap_or("Untitled");
        let artist = item
            .get("AlbumArtist")
            .and_then(|v| v.as_str())
            .or_else(|| {
                item.get("Artists")
                    .and_then(|a| a.as_array())
                    .and_then(|a| a.first())
                    .and_then(|v| v.as_str())
            })
            .unwrap_or("Unknown Artist");
        let album = item.get("Album").and_then(|v| v.as_str()).unwrap_or("");
        let dur_ms = item
            .get("RunTimeTicks")
            .and_then(|v| v.as_i64())
            .map(|t| t / 10_000)
            .unwrap_or(0);
        let container = item
            .pointer("/MediaSources/0/Container")
            .and_then(|v| v.as_str())
            .unwrap_or("flac");
        let art = item
            .pointer("/ImageTags/Primary")
            .is_some()
            .then(|| format!("{base}/Items/{id}/Images/Primary?api_key={}", percent_encode(tok)));
        tracks.push(TrackInput {
            id: Some(format!("net:{}:{id}", server.id)),
            title: title.to_string(),
            artist: artist.to_string(),
            album: album.to_string(),
            genre: item
                .get("Genres")
                .and_then(|g| g.as_array())
                .and_then(|g| g.first())
                .and_then(|v| v.as_str())
                .map(|x| x.to_string()),
            duration_ms: dur_ms,
            uri: format!("{base}/Items/{id}/Download?api_key={}", percent_encode(tok)),
            artwork_uri: art,
            codec: Some(container.to_lowercase()),
            sample_rate_hz: item
                .pointer("/MediaSources/0/MediaStreams/0/SampleRate")
                .and_then(|v| v.as_u64())
                .map(|n| n as u32),
            bit_depth: item
                .pointer("/MediaSources/0/MediaStreams/0/BitDepth")
                .and_then(|v| v.as_u64())
                .map(|n| n as u16),
            bitrate_kbps: item
                .pointer("/MediaSources/0/Bitrate")
                .and_then(|v| v.as_u64())
                .map(|n| (n / 1000) as u32),
            folder_path: None,
            year: item.get("ProductionYear").and_then(|v| v.as_i64()).map(|n| n as i32),
        });
    }
    Ok(tracks)
}

fn sync_webdav(server: &NetworkServerRecord) -> Result<Vec<TrackInput>, String> {
    const AUDIO_EXTS: &[&str] = &["flac", "mp3", "m4a", "wav", "ogg", "opus", "aac", "aiff"];
    let base = server.base_url.trim_end_matches('/');
    let origin = base
        .find("://")
        .and_then(|i| base[i + 3..].find('/').map(|j| &base[..i + 3 + j]))
        .unwrap_or(base);
    let mut visited = HashSet::new();
    let mut queue = VecDeque::new();
    queue.push_back((format!("{base}/"), 0usize));
    let mut tracks = Vec::new();

    while let Some((dir_url, depth)) = queue.pop_front() {
        if depth > 5 || tracks.len() >= 2000 || !visited.insert(dir_url.clone()) {
            continue;
        }
        let Ok(resp) = agent()
            .request("PROPFIND", &dir_url)
            .set("Depth", "1")
            .set("Authorization", &format!("Basic {}", server.token))
            .call()
        else {
            continue;
        };
        let Ok(xml) = resp.into_string() else { continue };
        for href in extract_xml_hrefs(&xml) {
            let full = if href.starts_with("http://") || href.starts_with("https://") {
                href
            } else {
                format!("{origin}{}", if href.starts_with('/') { "" } else { "/" }).to_string() + &href
            };
            if full.trim_end_matches('/') == dir_url.trim_end_matches('/') {
                continue;
            }
            if full.ends_with('/') {
                queue.push_back((full, depth + 1));
                continue;
            }
            let lower = full.to_lowercase();
            if let Some(ext) = AUDIO_EXTS.iter().find(|e| lower.ends_with(&format!(".{e}"))) {
                let segs: Vec<&str> = full.trim_end_matches('/').split('/').collect();
                let filename = segs.last().copied().unwrap_or("Track");
                let title = filename
                    .rsplit_once('.')
                    .map(|(n, _)| n)
                    .unwrap_or(filename)
                    .replace("%20", " ");
                let album = segs
                    .len()
                    .checked_sub(2)
                    .and_then(|i| segs.get(i))
                    .map(|s| s.replace("%20", " "))
                    .unwrap_or_else(|| "WebDAV".to_string());
                let artist = segs
                    .len()
                    .checked_sub(3)
                    .and_then(|i| segs.get(i))
                    .map(|s| s.replace("%20", " "))
                    .unwrap_or_else(|| "Unknown Artist".to_string());
                let hash = md5_hex(full.as_bytes());
                let folder_path = Some(format!("WebDAV/{album}"));
                tracks.push(TrackInput {
                    id: Some(format!("net:{}:{}", server.id, &hash[..12])),
                    title,
                    artist,
                    album,
                    genre: None,
                    duration_ms: 0,
                    uri: full,
                    artwork_uri: None,
                    codec: Some((*ext).to_string()),
                    sample_rate_hz: None,
                    bit_depth: None,
                    bitrate_kbps: None,
                    folder_path,
                    year: None,
                });
                if tracks.len() >= 2000 {
                    break;
                }
            }
        }
    }
    Ok(tracks)
}

fn extract_xml_hrefs(xml: &str) -> Vec<String> {
    let mut out = Vec::new();
    let lower = xml.to_lowercase();
    let mut idx = 0;
    while let Some(pos) = lower[idx..].find("href>") {
        let start = idx + pos + 5;
        if let Some(end_rel) = lower[start..].find("</") {
            let val = xml[start..start + end_rel].trim();
            if !val.is_empty() {
                out.push(val.replace("&amp;", "&"));
            }
            idx = start + end_rel + 2;
        } else {
            break;
        }
    }
    out
}

// --- Internet Radio (1:1 Flutter RadioBrowser) ---

static RADIO_FAST_MIRROR: OnceLock<Mutex<usize>> = OnceLock::new();
static RADIO_SEARCH_CACHE: OnceLock<Mutex<HashMap<String, (std::time::Instant, Vec<RadioStation>)>>> = OnceLock::new();
static RADIO_NOW_PLAYING_CACHE: OnceLock<Mutex<HashMap<String, (std::time::Instant, Option<RadioNowPlaying>)>>> = OnceLock::new();
static RADIO_ART_CACHE: OnceLock<Mutex<HashMap<String, Option<String>>>> = OnceLock::new();

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct RadioNowPlaying {
    pub artist: String,
    pub title: String,
    pub display: String,
    pub artwork_url: Option<String>,
}

fn fast_radio_agent() -> ureq::Agent {
    ureq::AgentBuilder::new()
        .timeout_connect(Duration::from_secs(4))
        .timeout_read(Duration::from_secs(6))
        .timeout_write(Duration::from_secs(4))
        .user_agent("Lokal-Stations/10.0")
        .build()
}

fn is_lossless_radio_codec(codec: &str) -> bool {
    matches!(codec.trim().to_ascii_uppercase().as_str(), "FLAC" | "ALAC" | "WAV" | "PCM")
}

fn fetch_radio_mirror(query_string: &str) -> Result<Vec<Value>, String> {
    let mirror_lock = RADIO_FAST_MIRROR.get_or_init(|| Mutex::new(0));
    let start_idx = *mirror_lock.lock() % RADIO_BROWSER_MIRRORS.len();
    let mut last_err = String::from("All Radio Browser mirrors failed.");
    for step in 0..RADIO_BROWSER_MIRRORS.len() {
        let idx = (start_idx + step) % RADIO_BROWSER_MIRRORS.len();
        let mirror = RADIO_BROWSER_MIRRORS[idx];
        let url = format!("{mirror}?{query_string}");
        match fast_radio_agent()
            .get(&url)
            .set("Accept", "application/json")
            .call()
        {
            Ok(resp) => match resp.into_json::<Vec<Value>>() {
                Ok(arr) => {
                    *mirror_lock.lock() = idx;
                    return Ok(arr);
                }
                Err(e) => last_err = format!("Invalid radio JSON: {e}"),
            },
            Err(e) => last_err = format!("Radio mirror error: {e}"),
        }
    }
    Err(last_err)
}

fn parse_radio_station(s: &Value) -> Option<RadioStation> {
    let check_ok = match s.get("lastcheckok") {
        Some(Value::Bool(b)) => *b,
        Some(Value::Number(n)) => n.as_u64() != Some(0),
        Some(Value::String(str_v)) => str_v != "0" && !str_v.eq_ignore_ascii_case("false"),
        _ => true,
    };
    if !check_ok {
        return None;
    }
    let name = s.get("name").and_then(|v| v.as_str())?.trim();
    if name.is_empty() {
        return None;
    }
    let stream = s
        .get("url_resolved")
        .or_else(|| s.get("url"))
        .and_then(|v| v.as_str())?
        .trim()
        .to_string();
    if !stream.starts_with("http://") && !stream.starts_with("https://") {
        return None;
    }
    let uuid = s.get("stationuuid").and_then(|v| v.as_str()).unwrap_or("").trim();
    if uuid.is_empty() {
        return None;
    }
    let codec = s.get("codec").and_then(|v| v.as_str()).unwrap_or("MP3").trim().to_ascii_uppercase();
    let bitrate_kbps = s.get("bitrate").and_then(|v| v.as_u64()).unwrap_or(0) as u32;
    let is_lossless = is_lossless_radio_codec(&codec);
    if !is_lossless && bitrate_kbps < RADIO_MIN_LOSSY_KBPS {
        return None;
    }
    let country_code = s.get("countrycode").and_then(|v| v.as_str()).unwrap_or("").trim().to_ascii_uppercase();
    Some(RadioStation {
        id: format!("rb:{uuid}"),
        name: name.to_string(),
        url: stream,
        codec: if codec.is_empty() { "MP3".to_string() } else { codec },
        bitrate_kbps,
        country: s.get("country").and_then(|v| v.as_str()).unwrap_or("").trim().to_string(),
        country_code,
        tags: s.get("tags").and_then(|v| v.as_str()).unwrap_or("").trim().to_string(),
        favicon: s
            .get("favicon")
            .and_then(|v| v.as_str())
            .filter(|f| f.starts_with("https://"))
            .map(|f| f.to_string()),
        is_lossless,
    })
}

pub fn merge_and_sort_radio_stations(raw: Vec<RadioStation>, lossless_only: bool) -> Vec<RadioStation> {
    let mut seen_id = HashSet::new();
    let mut seen_url = HashSet::new();
    let mut seen_key = HashSet::new();
    let mut out = Vec::new();
    for st in raw {
        if lossless_only && !st.is_lossless {
            continue;
        }
        let norm_url = st.url.to_ascii_lowercase();
        let norm_title: String = st.name.to_ascii_lowercase().chars().filter(|c| c.is_alphanumeric()).collect();
        let key = format!("{}:{norm_title}", st.country_code);
        if !seen_id.insert(st.id.clone()) || !seen_url.insert(norm_url) || (!norm_title.is_empty() && !seen_key.insert(key)) {
            continue;
        }
        out.push(st);
    }
    out.sort_by(|a, b| {
        b.is_lossless
            .cmp(&a.is_lossless)
            .then_with(|| b.bitrate_kbps.cmp(&a.bitrate_kbps))
            .then_with(|| a.name.to_ascii_lowercase().cmp(&b.name.to_ascii_lowercase()))
    });
    out
}

pub fn radio_search_filtered(
    query: &str,
    country_code: &str,
    tag: &str,
    offset: usize,
    limit: usize,
    lossless_only: bool,
) -> Result<Vec<RadioStation>, String> {
    let safe_limit = limit.clamp(1, 80);
    let safe_offset = offset.min(20_000);
    let cache_key = format!(
        "{}|{}|{}|{}|{}|{}",
        query.trim().to_ascii_lowercase(),
        country_code.trim().to_ascii_uppercase(),
        tag.trim().to_ascii_lowercase(),
        safe_offset,
        safe_limit,
        lossless_only
    );
    let cache_lock = RADIO_SEARCH_CACHE.get_or_init(|| Mutex::new(HashMap::new()));
    if let Some((ts, cached)) = cache_lock.lock().get(&cache_key) {
        if ts.elapsed() < Duration::from_secs(300) {
            return Ok(cached.clone());
        }
    }

    let mut params = vec![
        "hidebroken=true".to_string(),
        "order=clickcount".to_string(),
        "reverse=true".to_string(),
        format!("offset={safe_offset}"),
    ];
    let q = query.trim();
    if !q.is_empty() {
        let clipped: String = q.chars().take(80).collect();
        params.push(format!("name={}", percent_encode(&clipped)));
    }
    let cc = country_code.trim().to_ascii_uppercase();
    if cc.len() == 2 && cc.chars().all(|c| c.is_ascii_alphabetic()) {
        params.push(format!("countrycode={cc}"));
    }
    let t = tag.trim();
    if !t.is_empty() {
        params.push(format!("tag={}", percent_encode(t)));
    }

    let mut primary_params = params.clone();
    primary_params.push(format!("limit={safe_limit}"));
    primary_params.push(if lossless_only {
        "codec=FLAC".to_string()
    } else {
        format!("bitrateMin={RADIO_MIN_LOSSY_KBPS}")
    });
    let primary_qs = primary_params.join("&");

    let mut collected: Vec<RadioStation> = if safe_offset == 0 && !lossless_only {
        let mut flac_params = params;
        flac_params.push("limit=25".to_string());
        flac_params.push("codec=FLAC".to_string());
        let flac_qs = flac_params.join("&");
        let (p_res, f_res) = std::thread::scope(|s| {
            let h1 = s.spawn(|| fetch_radio_mirror(&primary_qs));
            let h2 = s.spawn(|| fetch_radio_mirror(&flac_qs));
            (h1.join().unwrap_or(Err("join".into())), h2.join().unwrap_or(Err("join".into())))
        });
        let mut list: Vec<RadioStation> = p_res?.iter().filter_map(parse_radio_station).collect();
        if let Ok(extra) = f_res {
            list.extend(extra.iter().filter_map(parse_radio_station));
        }
        list
    } else {
        fetch_radio_mirror(&primary_qs)?
            .iter()
            .filter_map(parse_radio_station)
            .collect()
    };

    let merged = merge_and_sort_radio_stations(collected.drain(..).collect(), lossless_only);
    let mut g = cache_lock.lock();
    if g.len() > 64 {
        g.clear();
    }
    g.insert(cache_key, (std::time::Instant::now(), merged.clone()));
    Ok(merged)
}

fn radio_norm(s: &str) -> String {
    s.to_ascii_lowercase()
        .chars()
        .map(|c| if c.is_alphanumeric() { c } else { ' ' })
        .collect::<String>()
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ")
}

fn split_radio_artist_title(raw: &str) -> (String, String) {
    let trimmed = raw.trim();
    for sep in [" - ", " — ", " – ", " / "] {
        if let Some((a, t)) = trimmed.split_once(sep) {
            let a = a.trim();
            let t = t.trim();
            if !a.is_empty() && !t.is_empty() {
                return (a.to_string(), t.to_string());
            }
        }
    }
    (String::new(), trimmed.to_string())
}

fn lookup_itunes_song_cover(artist: &str, title: &str) -> Option<String> {
    let na = radio_norm(artist);
    let nt = radio_norm(title);
    if na.is_empty() || nt.is_empty() {
        return None;
    }
    let key = format!("{na}|{nt}");
    let art_cache = RADIO_ART_CACHE.get_or_init(|| Mutex::new(HashMap::new()));
    if let Some(hit) = art_cache.lock().get(&key) {
        return hit.clone();
    }
    let term = percent_encode(&format!("{artist} {title}"));
    let url = format!("https://itunes.apple.com/search?term={term}&media=music&entity=song&limit=5");
    let resolved = fast_radio_agent()
        .get(&url)
        .call()
        .ok()
        .and_then(|r| r.into_json::<Value>().ok())
        .and_then(|val| {
            let arr = val.get("results")?.as_array()?;
            for item in arr {
                let ra = radio_norm(item.get("artistName")?.as_str()?);
                let rt = radio_norm(item.get("trackName")?.as_str()?);
                if (ra == na || ra.contains(&na) || na.contains(&ra))
                    && (rt == nt || rt.contains(&nt) || nt.contains(&rt))
                {
                    if let Some(u) = item.get("artworkUrl100").and_then(|v| v.as_str()) {
                        return Some(u.replace("100x100bb.", "600x600bb.").replace("100x100bb-", "600x600bb-"));
                    }
                }
            }
            None
        });
    let mut g = art_cache.lock();
    if g.len() > 200 {
        g.clear();
    }
    g.insert(key, resolved.clone());
    resolved
}

fn extract_origin_and_path(url: &str) -> Option<(String, String, String)> {
    let (scheme, rest) = url.split_once("://")?;
    let (authority, path) = match rest.find('/') {
        Some(idx) => (&rest[..idx], &rest[idx..]),
        None => (rest, "/"),
    };
    let host = authority.split(':').next().unwrap_or(authority).to_ascii_lowercase();
    if host.is_empty()
        || host == "localhost"
        || host.ends_with(".local")
        || host.ends_with(".internal")
        || host.starts_with("127.")
        || host.starts_with("10.")
        || host.starts_with("192.168.")
    {
        return None;
    }
    Some((format!("{scheme}://{authority}"), host, path.to_string()))
}

pub fn radio_now_playing(station_url: &str, icy_title: Option<&str>) -> Option<RadioNowPlaying> {
    let icy_clean = icy_title.map(|s| s.trim()).filter(|s| !s.is_empty());

    // Fast path: if live ICY metadata gave us "Artist - Title", immediately enrich with iTunes 600x600 art
    if let Some(icy) = icy_clean {
        let (artist, title) = split_radio_artist_title(icy);
        let art = if !artist.is_empty() && !title.is_empty() {
            lookup_itunes_song_cover(&artist, &title)
        } else {
            None
        };
        if !title.is_empty() {
            return Some(RadioNowPlaying {
                display: if !artist.is_empty() { format!("{artist} — {title}") } else { title.clone() },
                artist,
                title,
                artwork_url: art,
            });
        }
    }

    let (origin, host, path) = extract_origin_and_path(station_url)?;
    let np_cache = RADIO_NOW_PLAYING_CACHE.get_or_init(|| Mutex::new(HashMap::new()));
    if let Some((ts, cached)) = np_cache.lock().get(station_url) {
        let ttl = if cached.is_some() { Duration::from_secs(45) } else { Duration::from_secs(300) };
        if ts.elapsed() < ttl {
            return cached.clone();
        }
    }

    let mut found: Option<RadioNowPlaying> = None;

    // 1. Radio Nova infomaniak endpoints (exact 1:1 Flutter _novaHosts channel mapping + shared 45s cache)
    let nova_code = match host.as_str() {
        "radionova.ice.infomaniak.ch" => Some("radio-nova"),
        "nova-vnt.ice.infomaniak.ch" => Some("nova-classics"),
        "nova-ln.ice.infomaniak.ch" => Some("nova-lanuit"),
        "nova-dance.ice.infomaniak.ch" => Some("nova-danse"),
        "nova-odn.ice.infomaniak.ch" => Some("nova-hip-hop"),
        "nova-reggae.ice.infomaniak.ch" => Some("nova-reggae"),
        "nova-soul.ice.infomaniak.ch" => Some("nova-soul"),
        "nova-nouvo.ice.infomaniak.ch" => Some("nouvo-nova"),
        "novalaplage.ice.infomaniak.ch" => Some("nova-la-plage"),
        _ => None,
    };
    if let Some(code) = nova_code {
        static NOVA_ALL_CACHE: OnceLock<Mutex<Option<(std::time::Instant, Value)>>> = OnceLock::new();
        let nova_val: Option<Value> = {
            let lock = NOVA_ALL_CACHE.get_or_init(|| Mutex::new(None));
            let cached = lock.lock().clone();
            if let Some((_ts, v)) = cached.filter(|(ts, _)| ts.elapsed() < Duration::from_secs(45)) {
                Some(v)
            } else {
                let fetched = fast_radio_agent()
                    .get("https://www.nova.fr/radios-data/www.nova.fr/all.json")
                    .call()
                    .ok()
                    .and_then(|r| r.into_json::<Value>().ok());
                if let Some(ref v) = fetched {
                    *lock.lock() = Some((std::time::Instant::now(), v.clone()));
                }
                fetched
            }
        };
        if let Some(val) = nova_val {
            let entries: Option<&Vec<Value>> = val
                .as_array()
                .or_else(|| val.get("radios").and_then(|r| r.as_array()));
            if let Some(arr) = entries {
                for entry in arr {
                    let entry_code = entry
                        .pointer("/radio/code")
                        .and_then(|v| v.as_str())
                        .unwrap_or("");
                    if !entry_code.eq_ignore_ascii_case(code) {
                        continue;
                    }
                    if let Some(ct) = entry.get("currentTrack") {
                        let t = ct.get("title").and_then(|v| v.as_str()).unwrap_or("").trim();
                        let a = ct.get("artist").and_then(|v| v.as_str()).unwrap_or("").trim();
                        if !t.is_empty() {
                            let img = ct
                                .get("image")
                                .and_then(|v| v.as_str())
                                .filter(|s| s.starts_with("http"))
                                .map(|s| s.to_string())
                                .or_else(|| if !a.is_empty() { lookup_itunes_song_cover(a, t) } else { None });
                            found = Some(RadioNowPlaying {
                                display: if !a.is_empty() { format!("{a} — {t}") } else { t.to_string() },
                                artist: a.to_string(),
                                title: t.to_string(),
                                artwork_url: img,
                            });
                            break;
                        }
                    }
                }
            }
        }
    }

    // 2. Icecast JSON (<origin>/status-json.xsl)
    if found.is_none() {
        if let Ok(resp) = fast_radio_agent().get(&format!("{origin}/status-json.xsl")).call() {
            if let Ok(val) = resp.into_json::<Value>() {
                let sources: Vec<&Value> = match val.pointer("/icestats/source") {
                    Some(Value::Array(arr)) => arr.iter().collect(),
                    Some(obj @ Value::Object(_)) => vec![obj],
                    _ => vec![],
                };
                let mount = path.split('?').next().unwrap_or(&path);
                let matched = sources
                    .iter()
                    .copied()
                    .find(|s| {
                        s.get("listenurl")
                            .and_then(|v| v.as_str())
                            .map(|u| !mount.is_empty() && u.ends_with(mount))
                            .unwrap_or(false)
                    })
                    .or_else(|| if sources.len() == 1 { Some(sources[0]) } else { None });
                if let Some(src) = matched {
                    let raw = src
                        .get("title")
                        .or_else(|| src.get("yp_currently_playing"))
                        .and_then(|v| v.as_str())
                        .unwrap_or("")
                        .trim();
                    if !raw.is_empty() {
                        let (a, t) = split_radio_artist_title(raw);
                        found = Some(RadioNowPlaying {
                            display: if !a.is_empty() { format!("{a} — {t}") } else { t.clone() },
                            artist: a,
                            title: t,
                            artwork_url: None,
                        });
                    }
                }
            }
        }
    }

    // 3. AzuraCast API (<origin>/api/nowplaying)
    if found.is_none() {
        if let Ok(resp) = fast_radio_agent().get(&format!("{origin}/api/nowplaying")).call() {
            if let Ok(val) = resp.into_json::<Value>() {
                let arr: Vec<&Value> = match &val {
                    Value::Array(a) => a.iter().collect(),
                    Value::Object(_) => vec![&val],
                    _ => vec![],
                };
                let matched = arr
                    .iter()
                    .copied()
                    .find(|st| {
                        st.pointer("/station/listen_url")
                            .and_then(|v| v.as_str())
                            .map(|u| u.eq_ignore_ascii_case(station_url))
                            .unwrap_or(false)
                    })
                    .or_else(|| if arr.len() == 1 { Some(arr[0]) } else { None });
                if let Some(st) = matched {
                    if let Some(song) = st.pointer("/now_playing/song") {
                        let title = song.get("title").and_then(|v| v.as_str()).unwrap_or("").trim();
                        let artist = song.get("artist").and_then(|v| v.as_str()).unwrap_or("").trim();
                        let text = song.get("text").and_then(|v| v.as_str()).unwrap_or("").trim();
                        let (a, t) = if !title.is_empty() {
                            (artist.to_string(), title.to_string())
                        } else {
                            split_radio_artist_title(text)
                        };
                        if !t.is_empty() {
                            let art = song.get("art").and_then(|v| v.as_str()).filter(|s| s.starts_with("http")).map(|s| s.to_string());
                            found = Some(RadioNowPlaying {
                                display: if !a.is_empty() { format!("{a} — {t}") } else { t.clone() },
                                artist: a,
                                title: t,
                                artwork_url: art,
                            });
                        }
                    }
                }
            }
        }
    }

    // 4. SHOUTcast v2 (<origin>/stats?sid=<sid>&json=1)
    if found.is_none() {
        let sid = path
            .split("/stream/")
            .nth(1)
            .and_then(|s| s.split(&['/', '?'][..]).next())
            .filter(|s| s.chars().all(|c| c.is_ascii_digit()) && !s.is_empty())
            .unwrap_or("1");
        if let Ok(resp) = fast_radio_agent().get(&format!("{origin}/stats?sid={sid}&json=1")).call() {
            if let Ok(val) = resp.into_json::<Value>() {
                let status = val.get("streamstatus").and_then(|v| v.as_i64()).unwrap_or(1);
                if status != 0 {
                    if let Some(raw) = val.get("songtitle").and_then(|v| v.as_str()).map(|s| s.trim()).filter(|s| !s.is_empty()) {
                        let (a, t) = split_radio_artist_title(raw);
                        found = Some(RadioNowPlaying {
                            display: if !a.is_empty() { format!("{a} — {t}") } else { t.clone() },
                            artist: a,
                            title: t,
                            artwork_url: None,
                        });
                    }
                }
            }
        }
    }

    if let Some(ref mut np) = found {
        if np.artwork_url.is_none() && !np.artist.is_empty() && !np.title.is_empty() {
            np.artwork_url = lookup_itunes_song_cover(&np.artist, &np.title);
        }
    }

    let mut g = np_cache.lock();
    if g.len() > 150 {
        g.clear();
    }
    g.insert(station_url.to_string(), (std::time::Instant::now(), found.clone()));
    found
}

pub fn radio_search(query: &str, limit: usize) -> Result<Vec<RadioStation>, String> {
    radio_search_filtered(query, "", "", 0, limit, false)
}

pub fn radio_favorites_list(db: &LibraryDb) -> Result<Vec<RadioStation>, String> {
    let raw = db.get_setting("radio_favorites_v1")?.unwrap_or_default();
    if raw.trim().is_empty() {
        return Ok(vec![]);
    }
    Ok(serde_json::from_str(&raw).unwrap_or_default())
}

pub fn radio_favorite_toggle(db: &LibraryDb, station: RadioStation) -> Result<Vec<RadioStation>, String> {
    let mut favs = radio_favorites_list(db)?;
    if let Some(pos) = favs.iter().position(|s| s.id == station.id || s.url == station.url) {
        favs.remove(pos);
    } else {
        favs.insert(0, station);
    }
    let json_str = serde_json::to_string(&favs).map_err(|e| e.to_string())?;
    db.set_setting("radio_favorites_v1", &json_str)?;
    Ok(favs)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn kouzu_key_normalization_strips_bearer_and_rejects_spaces() {
        assert_eq!(normalize_kouzu_key("Bearer abc123").unwrap(), "abc123");
        assert_eq!(normalize_kouzu_key("  xyz789  ").unwrap(), "xyz789");
        assert!(normalize_kouzu_key("bad key").is_err());
        assert!(normalize_kouzu_key("").is_err());
    }

    #[test]
    fn soundcloud_client_id_and_artwork_upgrade() {
        let js = r#"var cfg={client_id:"ABCDEFGHIJKLMNOPQRSTUVWXYZ012345"};"#;
        assert_eq!(
            soundcloud_extract_client_id(js).as_deref(),
            Some("ABCDEFGHIJKLMNOPQRSTUVWXYZ012345")
        );
        assert_eq!(
            soundcloud_upgrade_artwork(Some("https://i1.sndcdn.com/artworks-123-large.jpg")),
            Some("https://i1.sndcdn.com/artworks-123-t500x500.jpg".to_string())
        );
    }

    #[test]
    fn subsonic_token_matches_spec() {
        let tok = build_subsonic_token("sesame", Some("c19b2d"));
        assert_eq!(tok, "c19b2d:26719a1196d2a940705a59634eb18eab");
    }

    #[test]
    fn db_http_addons_and_network_servers_crud() {
        let db = LibraryDb::open(":memory:").unwrap();
        let addon = HttpAddonRecord {
            id: "a1".to_string(),
            label: "Demo".to_string(),
            endpoint: "https://example.com".to_string(),
            manifest_url: Some("https://example.com/manifest.json".to_string()),
            signing_key: "sec".to_string(),
            enabled: true,
            created_at: 1,
        };
        db.upsert_http_addon(&addon).unwrap();
        assert_eq!(db.list_http_addons().unwrap().len(), 1);
        db.set_http_addon_enabled("a1", false).unwrap();
        assert!(!db.list_http_addons().unwrap()[0].enabled);
        db.delete_http_addon("a1").unwrap();
        assert!(db.list_http_addons().unwrap().is_empty());

        let srv = network_server_save(
            &db,
            None,
            "My Navidrome",
            "subsonic",
            "https://music.example.com",
            "chey",
            "secret",
        )
        .unwrap();
        assert!(srv.has_credentials);
        assert!(srv.token.contains(':'));
        assert_eq!(db.list_network_servers().unwrap().len(), 1);
        db.delete_network_server(&srv.id).unwrap();
        assert!(db.list_network_servers().unwrap().is_empty());
    }

    #[test]
    fn soundcloud_extended_client_id_and_ranking() {
        let js = r#"window.__sc_hydration=[{"hydratable":"apiClient","data":{"id":"abcdef0123456789abcdef0123456789"}}];"#;
        assert_eq!(
            soundcloud_extract_client_id(js).as_deref(),
            Some("abcdef0123456789abcdef0123456789")
        );
        let opus_hls = json!({
            "url": "https://api-v2.soundcloud.com/media/1/stream/hls",
            "format": { "protocol": "hls", "mime_type": "audio/ogg; codecs=\"opus\"" },
            "preset": "opus_0_0"
        });
        assert!(soundcloud_transcoding_rank(&opus_hls, false).is_none());
        assert!(soundcloud_transcoding_rank(&opus_hls, true).is_some());
        let aac_hls = json!({
            "url": "https://api.soundcloud.com/media/1/stream/hls",
            "format": { "protocol": "hls", "mime_type": "audio/mp4; codecs=\"mp4a.40.2\"" },
            "preset": "aac_160k"
        });
        assert_eq!(soundcloud_transcoding_rank(&aac_hls, false).unwrap().0, 1);
    }

    #[test]
    fn http_addon_signing_uses_lokal_headers() {
        let headers = sign_addon_headers("secret", "tok123", "GET", "/a/tok123/search");
        assert!(headers.iter().any(|(k, _)| k == "X-LW-TS"));
        assert!(headers.iter().any(|(k, _)| k == "X-LW-Sign"));
        assert!(headers.iter().any(|(k, v)| k == "X-LW-Intent" && v == "lokal-stream"));
        assert!(headers.iter().any(|(k, v)| k == "Authorization" && v == "Bearer tok123"));
        assert_eq!(extract_addon_token_from_url("https://host.tld/a/myTok/manifest.json"), "myTok");
    }

    #[test]
    fn flac_streaminfo_parser_reads_sample_rate_and_depth() {
        let mut buf = [0u8; 42];
        buf[0..4].copy_from_slice(b"fLaC");
        buf[4] = 0x80; // last metadata block, type 0 = STREAMINFO
        // 96000 Hz = 0x17700 -> bytes 18..20: 0x17, 0x70, (0x0 << 4)
        // bps = 24 -> bps-1 = 23 = 0b10111 -> bit0 in byte20 (1), upper4 in byte21 (0x7 << 4)
        buf[18] = 0x17;
        buf[19] = 0x70;
        buf[20] = 0x01;
        buf[21] = 0x70;
        assert_eq!(parse_flac_streaminfo(&buf), Some((96_000, 24)));
    }

    #[test]
    fn radio_merge_dedupes_and_sorts_lossless_first() {
        let mk = |id: &str, name: &str, url: &str, br: u32, ll: bool| RadioStation {
            id: id.into(), name: name.into(), url: url.into(), codec: if ll { "FLAC" } else { "MP3" }.into(),
            bitrate_kbps: br, country: "US".into(), country_code: "US".into(), tags: "".into(), favicon: None, is_lossless: ll,
        };
        let list = merge_and_sort_radio_stations(
            vec![
                mk("rb:1", "Pop FM", "https://a.example/1", 320, false),
                mk("rb:2", "Pop FM", "https://b.example/2", 256, false),
                mk("rb:3", "Jazz FLAC", "https://c.example/3", 1000, true),
            ],
            false,
        );
        assert_eq!(list.len(), 2);
        assert_eq!(list[0].id, "rb:3");
        assert_eq!(list[1].id, "rb:1");
    }
}
