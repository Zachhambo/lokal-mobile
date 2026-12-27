use parking_lot::Mutex;
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};
use std::collections::{HashMap, HashSet};
use std::sync::OnceLock;
use std::time::{Duration, Instant};

use crate::accounts::percent_encode;
use crate::db::LibraryDb;
use crate::sources::sha1_hex;

const BROWSER_UA: &str = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/142.0.0.0 Safari/537.36";
const LOKAL_UA: &str = "Lokal/10.0 (https://lokal-music.github.io)";
const YTM_CLIENT_VERSION: &str = "1.20250901.03.00";
const SPOTIFY_HOME_HASH: &str = "5fb7da7a03ee2776c0670856609cb85a189a3cecc36cc160b91cde79063b9cf1";
const SPOTIFY_PLAYLIST_HASH: &str = "21ea11a6ac75a5f3e01fd365d29c18e0a4a8b7dc09f89bbb5d73910190c6acaf";
const SPOTIFY_LIBRARY_HASH: &str = "087278b20b743578a6262c2b0b4bcd20d879c503cc359a2285baf083ef944240";

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(default)]
pub struct DiscoveryTrack {
    pub id: String,
    pub title: String,
    pub artist: String,
    pub album: String,
    pub duration_ms: i64,
    pub artwork_url: Option<String>,
    pub video_id: Option<String>,
    pub source_provider: String,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(default)]
pub struct DiscoveryShelf {
    pub id: String,
    pub title: String,
    pub subtitle: String,
    pub artwork_url: Option<String>,
    pub tracks: Vec<DiscoveryTrack>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(default)]
pub struct DiscoveryArtist {
    pub name: String,
    pub subtitle: String,
    pub artwork_url: Option<String>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(default)]
pub struct DiscoveryAlbum {
    pub title: String,
    pub artist: String,
    pub artwork_url: Option<String>,
    pub year: Option<i32>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(default)]
pub struct DiscoveryFeed {
    pub provider: String,
    pub username: String,
    pub mixes: Vec<DiscoveryShelf>,
    pub fresh_finds: Vec<DiscoveryTrack>,
    pub quick_picks: Vec<DiscoveryTrack>,
    pub artists: Vec<DiscoveryArtist>,
    pub albums: Vec<DiscoveryAlbum>,
    pub error: Option<String>,
}

impl DiscoveryFeed {
    pub fn empty(provider: &str, username: &str, error: Option<String>) -> Self {
        Self {
            provider: provider.to_string(),
            username: username.to_string(),
            mixes: Vec::new(),
            fresh_finds: Vec::new(),
            quick_picks: Vec::new(),
            artists: Vec::new(),
            albums: Vec::new(),
            error,
        }
    }
}

static DISCOVERY_CACHE: OnceLock<Mutex<HashMap<String, (Instant, DiscoveryFeed)>>> = OnceLock::new();

fn cache() -> &'static Mutex<HashMap<String, (Instant, DiscoveryFeed)>> {
    DISCOVERY_CACHE.get_or_init(|| Mutex::new(HashMap::new()))
}

pub fn clear_provider_cache(provider: &str) {
    let prov = provider.trim().to_ascii_lowercase();
    let mut g = cache().lock();
    if prov.is_empty() || prov == "all" {
        g.clear();
    } else {
        g.remove(&format!("disc:{prov}"));
    }
}

pub fn clear_persistent_provider_cache(db: &LibraryDb, provider: &str) {
    clear_provider_cache(provider);
    let prov = provider.trim().to_ascii_lowercase();
    if prov.is_empty() || prov == "all" {
        for p in ["listenbrainz", "lastfm", "youtube", "ytm", "youtube_music", "spotify"] {
            let _ = db.set_setting(&format!("discovery_feed_cache_v1:{p}"), "");
        }
    } else {
        let _ = db.set_setting(&format!("discovery_feed_cache_v1:{prov}"), "");
    }
}

fn http_agent() -> ureq::Agent {
    ureq::AgentBuilder::new()
        .timeout_connect(Duration::from_secs(7))
        .timeout_read(Duration::from_secs(12))
        .timeout_write(Duration::from_secs(7))
        .user_agent(LOKAL_UA)
        .build()
}

fn browser_agent() -> ureq::Agent {
    ureq::AgentBuilder::new()
        .timeout_connect(Duration::from_secs(7))
        .timeout_read(Duration::from_secs(14))
        .timeout_write(Duration::from_secs(7))
        .user_agent(BROWSER_UA)
        .build()
}

fn norm_key(artist: &str, title: &str) -> String {
    let clean = |s: &str| -> String {
        s.to_ascii_lowercase()
            .chars()
            .filter(|c| c.is_alphanumeric())
            .collect()
    };
    format!("{}|{}", clean(artist), clean(title))
}

fn has_feed_content(feed: &DiscoveryFeed) -> bool {
    !feed.mixes.is_empty()
        || !feed.quick_picks.is_empty()
        || !feed.fresh_finds.is_empty()
        || !feed.artists.is_empty()
        || !feed.albums.is_empty()
}

pub fn fetch_discovery_feed(
    db: &LibraryDb,
    provider: &str,
    force_refresh: bool,
    spotify_access_token: Option<&str>,
    spotify_client_token: Option<&str>,
    spotify_hashes: Option<&Value>,
) -> DiscoveryFeed {
    let prov = provider.trim().to_ascii_lowercase();
    let cache_key = format!("disc:{prov}");
    let db_cache_key = format!("discovery_feed_cache_v1:{prov}");

    // 1:1 Flutter Discovery persistence: stay cached indefinitely across tab switches & restarts;
    // ONLY re-fetch from network when empty or when user explicitly triggers pull-to-refresh (`force_refresh`).
    if !force_refresh {
        if let Some((_, cached)) = cache().lock().get(&cache_key) {
            if cached.error.is_none() && has_feed_content(cached) {
                return cached.clone();
            }
        }
        if let Ok(Some(raw)) = db.get_setting(&db_cache_key) {
            if !raw.trim().is_empty() {
                if let Ok(persisted) = serde_json::from_str::<DiscoveryFeed>(&raw) {
                    if persisted.error.is_none() && has_feed_content(&persisted) {
                        cache().lock().insert(cache_key, (Instant::now(), persisted.clone()));
                        return persisted;
                    }
                }
            }
        }
    }

    let stale: Option<DiscoveryFeed> = db.get_setting(&db_cache_key).ok().flatten().and_then(|raw| serde_json::from_str::<DiscoveryFeed>(&raw).ok()).filter(|f| has_feed_content(f));
    let feed = match prov.as_str() {
        "listenbrainz" => fetch_listenbrainz(db),
        "lastfm" => fetch_lastfm(db),
        "youtube" | "ytm" | "youtube_music" => fetch_ytm(db),
        "spotify" => fetch_spotify(db, spotify_access_token, spotify_client_token, spotify_hashes),
        _ => DiscoveryFeed::empty(&prov, "", Some(format!("Unknown discovery provider: {prov}"))),
    };

    if feed.error.is_none() && has_feed_content(&feed) {
        cache().lock().insert(cache_key, (Instant::now(), feed.clone()));
        if let Ok(serialized) = serde_json::to_string(&feed) {
            let _ = db.set_setting(&db_cache_key, &serialized);
        }
    }
    // Network failed or came back empty: keep showing the last good persisted feed instead of an empty/error state.
    if (feed.error.is_some() || !has_feed_content(&feed)) && !force_refresh {
        if let Some(prev) = stale {
            return prev;
        }
    }
    feed
}

// ========================= LISTENBRAINZ =========================

fn lb_get(url: &str, token: &str) -> Result<Value, String> {
    let mut req = http_agent().get(url).set("Accept", "application/json");
    if !token.is_empty() {
        req = req.set("Authorization", &format!("Token {token}"));
    }
    req.call()
        .map_err(|e| format!("ListenBrainz request failed: {e}"))?
        .into_json()
        .map_err(|e| format!("Invalid ListenBrainz JSON: {e}"))
}

fn caa_art(mbid: Option<&str>) -> Option<String> {
    let id = mbid?.trim();
    if id.len() < 8 {
        return None;
    }
    Some(format!("https://coverartarchive.org/release/{id}/front-250"))
}

fn fetch_listenbrainz(db: &LibraryDb) -> DiscoveryFeed {
    let user = db.get_setting("lb_username").ok().flatten().unwrap_or_default().trim().to_string();
    let token = db.get_setting("lb_token").ok().flatten().unwrap_or_default().trim().to_string();
    if user.is_empty() {
        return DiscoveryFeed::empty("listenbrainz", "", Some("Connect ListenBrainz in Accounts to load personalized mixes.".to_string()));
    }
    let enc_user = percent_encode(&user);

    let (mixes_res, cf_res, listens_res, artists_res, releases_res) = std::thread::scope(|s| {
        let h_mixes = s.spawn(|| {
            let url = format!("https://api.listenbrainz.org/1/user/{enc_user}/playlists/createdfor?count=25");
            let val = lb_get(&url, &token)?;
            let mut candidates: Vec<(u8, String, String, String)> = Vec::new();
            if let Some(arr) = val.get("playlists").and_then(|v| v.as_array()) {
                for item in arr {
                    let Some(pl) = item.get("playlist") else { continue };
                    let ident = pl.get("identifier").and_then(|v| v.as_str()).unwrap_or("");
                    let mbid = ident.rsplit('/').next().unwrap_or("").trim();
                    if mbid.is_empty() {
                        continue;
                    }
                    let title = pl.get("title").and_then(|v| v.as_str()).unwrap_or("ListenBrainz Mix").trim().to_string();
                    let patch = pl
                        .pointer("/extension/https:~1~1musicbrainz.org~1doc~1jspf#playlist/additional_metadata/algorithm_metadata/source_patch")
                        .and_then(|v| v.as_str())
                        .unwrap_or("")
                        .to_ascii_lowercase();
                    let prio = if patch.contains("daily-jams") {
                        0
                    } else if patch.contains("weekly-jams") {
                        1
                    } else if patch.contains("weekly-exploration") {
                        2
                    } else if patch.contains("weekly-new") {
                        3
                    } else if patch.contains("top-discoveries") {
                        4
                    } else {
                        5
                    };
                    let sub = if patch.is_empty() { "Created for you".to_string() } else { patch.replace('-', " ") };
                    candidates.push((prio, mbid.to_string(), title, sub));
                }
            }
            candidates.sort_by_key(|c| c.0);
            candidates.truncate(6);

            let mut shelves = Vec::new();
            for (_, mbid, title, sub) in candidates {
                let purl = format!("https://api.listenbrainz.org/1/playlist/{mbid}");
                let Ok(pval) = lb_get(&purl, &token) else { continue };
                let mut tracks = Vec::new();
                if let Some(tarr) = pval.pointer("/playlist/track").and_then(|v| v.as_array()) {
                    for (idx, t) in tarr.iter().take(30).enumerate() {
                        let ttitle = t.get("title").and_then(|v| v.as_str()).unwrap_or("").trim();
                        let artist = t.get("creator").and_then(|v| v.as_str()).unwrap_or("").trim();
                        if ttitle.is_empty() || artist.is_empty() {
                            continue;
                        }
                        let album = t.get("album").and_then(|v| v.as_str()).unwrap_or("").trim().to_string();
                        let dur = t.get("duration").and_then(|v| v.as_i64()).unwrap_or(0);
                        let caa = t
                            .pointer("/extension/https:~1~1musicbrainz.org~1doc~1jspf#track/additional_metadata/caa_release_mbid")
                            .and_then(|v| v.as_str());
                        tracks.push(DiscoveryTrack {
                            id: format!("lb:{mbid}:{idx}"),
                            title: ttitle.to_string(),
                            artist: artist.to_string(),
                            album,
                            duration_ms: dur,
                            artwork_url: caa_art(caa),
                            video_id: None,
                            source_provider: "listenbrainz".to_string(),
                        });
                    }
                }
                if !tracks.is_empty() {
                    let cover = tracks.iter().find_map(|t| t.artwork_url.clone());
                    shelves.push(DiscoveryShelf {
                        id: format!("lb_{mbid}"),
                        title,
                        subtitle: sub,
                        artwork_url: cover,
                        tracks,
                    });
                }
            }
            Ok::<Vec<DiscoveryShelf>, String>(shelves)
        });

        let h_cf = s.spawn(|| {
            let url = format!("https://api.listenbrainz.org/1/cf/recommendation/user/{enc_user}/recording?count=40");
            let val = lb_get(&url, &token)?;
            let mbids: Vec<String> = val
                .pointer("/payload/mbids")
                .and_then(|v| v.as_array())
                .map(|arr| {
                    arr.iter()
                        .filter_map(|x| x.get("recording_mbid").and_then(|v| v.as_str()).map(|s| s.to_string()))
                        .take(25)
                        .collect()
                })
                .unwrap_or_default();
            if mbids.is_empty() {
                return Ok::<Vec<DiscoveryTrack>, String>(Vec::new());
            }
            let csv = mbids.join(",");
            let murl = format!("https://api.listenbrainz.org/1/metadata/recording/?recording_mbids={csv}&inc=artist+release");
            let meta = lb_get(&murl, &token)?;
            let mut out = Vec::new();
            for mbid in mbids {
                let Some(entry) = meta.get(&mbid) else { continue };
                let title = entry.pointer("/recording/name").and_then(|v| v.as_str()).unwrap_or("").trim();
                let artist = entry
                    .pointer("/artist/name")
                    .or_else(|| entry.pointer("/artist/artist_credit_name"))
                    .or_else(|| entry.pointer("/artist/artists/0/name"))
                    .and_then(|v| v.as_str())
                    .unwrap_or("")
                    .trim();
                if title.is_empty() || artist.is_empty() {
                    continue;
                }
                let album = entry.pointer("/release/name").and_then(|v| v.as_str()).unwrap_or("").trim().to_string();
                let dur = entry.pointer("/recording/length").and_then(|v| v.as_i64()).unwrap_or(0);
                let caa = entry.pointer("/release/caa_release_mbid").and_then(|v| v.as_str());
                out.push(DiscoveryTrack {
                    id: format!("lb:cf:{mbid}"),
                    title: title.to_string(),
                    artist: artist.to_string(),
                    album,
                    duration_ms: dur,
                    artwork_url: caa_art(caa),
                    video_id: None,
                    source_provider: "listenbrainz".to_string(),
                });
            }
            Ok(out)
        });

        let h_listens = s.spawn(|| {
            let url = format!("https://api.listenbrainz.org/1/user/{enc_user}/listens?count=100");
            let val = lb_get(&url, &token)?;
            let mut counts: HashMap<String, (usize, DiscoveryTrack)> = HashMap::new();
            if let Some(arr) = val.pointer("/payload/listens").and_then(|v| v.as_array()) {
                for (idx, l) in arr.iter().enumerate() {
                    let Some(tm) = l.get("track_metadata") else { continue };
                    let title = tm.get("track_name").and_then(|v| v.as_str()).unwrap_or("").trim();
                    let artist = tm.get("artist_name").and_then(|v| v.as_str()).unwrap_or("").trim();
                    if title.is_empty() || artist.is_empty() {
                        continue;
                    }
                    let key = norm_key(artist, title);
                    let album = tm.get("release_name").and_then(|v| v.as_str()).unwrap_or("").trim().to_string();
                    let dur = tm.pointer("/additional_info/duration_ms").and_then(|v| v.as_i64()).unwrap_or(0);
                    let caa = tm.pointer("/mbid_mapping/caa_release_mbid").and_then(|v| v.as_str());
                    let entry = counts.entry(key).or_insert_with(|| {
                        (
                            0,
                            DiscoveryTrack {
                                id: format!("lb:qp:{idx}"),
                                title: title.to_string(),
                                artist: artist.to_string(),
                                album,
                                duration_ms: dur,
                                artwork_url: caa_art(caa),
                                video_id: None,
                                source_provider: "listenbrainz".to_string(),
                            },
                        )
                    });
                    entry.0 += 1;
                }
            }
            let mut ranked: Vec<(usize, DiscoveryTrack)> = counts.into_values().collect();
            ranked.sort_by(|a, b| b.0.cmp(&a.0));
            Ok::<Vec<DiscoveryTrack>, String>(ranked.into_iter().take(12).map(|(_, t)| t).collect())
        });

        let h_artists = s.spawn(|| {
            for range in ["month", "quarter", "all_time"] {
                let url = format!("https://api.listenbrainz.org/1/stats/user/{enc_user}/artists?range={range}&count=20");
                if let Ok(val) = lb_get(&url, &token) {
                    if let Some(arr) = val.pointer("/payload/artists").and_then(|v| v.as_array()) {
                        let list: Vec<DiscoveryArtist> = arr
                            .iter()
                            .filter_map(|a| {
                                let name = a.get("artist_name").and_then(|v| v.as_str())?.trim();
                                if name.is_empty() { return None; }
                                let plays = a.get("listen_count").and_then(|v| v.as_u64()).unwrap_or(0);
                                Some(DiscoveryArtist {
                                    name: name.to_string(),
                                    subtitle: format!("{plays} listens"),
                                    artwork_url: None,
                                })
                            })
                            .collect();
                        if !list.is_empty() {
                            return Ok::<Vec<DiscoveryArtist>, String>(list);
                        }
                    }
                }
            }
            Ok(Vec::new())
        });

        let h_releases = s.spawn(|| {
            for range in ["month", "quarter", "all_time"] {
                let url = format!("https://api.listenbrainz.org/1/stats/user/{enc_user}/releases?range={range}&count=20");
                if let Ok(val) = lb_get(&url, &token) {
                    if let Some(arr) = val.pointer("/payload/releases").and_then(|v| v.as_array()) {
                        let list: Vec<DiscoveryAlbum> = arr
                            .iter()
                            .filter_map(|r| {
                                let title = r.get("release_name").and_then(|v| v.as_str())?.trim();
                                let artist = r.get("artist_name").and_then(|v| v.as_str()).unwrap_or("").trim();
                                if title.is_empty() { return None; }
                                let caa = r.get("caa_release_mbid").and_then(|v| v.as_str());
                                Some(DiscoveryAlbum {
                                    title: title.to_string(),
                                    artist: artist.to_string(),
                                    artwork_url: caa_art(caa),
                                    year: None,
                                })
                            })
                            .collect();
                        if !list.is_empty() {
                            return Ok::<Vec<DiscoveryAlbum>, String>(list);
                        }
                    }
                }
            }
            Ok(Vec::new())
        });

        (
            h_mixes.join().unwrap_or(Ok(Vec::new())),
            h_cf.join().unwrap_or(Ok(Vec::new())),
            h_listens.join().unwrap_or(Ok(Vec::new())),
            h_artists.join().unwrap_or(Ok(Vec::new())),
            h_releases.join().unwrap_or(Ok(Vec::new())),
        )
    });

    let mixes = mixes_res.unwrap_or_default();
    let mut fresh = cf_res.unwrap_or_default();
    let quick = listens_res.unwrap_or_default();
    let artists = artists_res.unwrap_or_default();
    let albums = releases_res.unwrap_or_default();

    if fresh.is_empty() {
        for m in &mixes {
            if m.title.to_ascii_lowercase().contains("exploration") || m.title.to_ascii_lowercase().contains("discover") {
                fresh.extend(m.tracks.iter().take(15).cloned());
            }
        }
    }

    let err = if mixes.is_empty() && fresh.is_empty() && quick.is_empty() && artists.is_empty() {
        Some("No ListenBrainz discovery data available yet for this account.".to_string())
    } else {
        None
    };

    DiscoveryFeed {
        provider: "listenbrainz".to_string(),
        username: user,
        mixes,
        fresh_finds: fresh,
        quick_picks: quick,
        artists,
        albums,
        error: err,
    }
}

// ========================= LAST.FM =========================

fn lfm_value_list(v: Option<&Value>) -> Vec<&Value> {
    match v {
        Some(Value::Array(arr)) => arr.iter().collect(),
        Some(obj @ Value::Object(_)) => vec![obj],
        _ => Vec::new(),
    }
}

fn lfm_get(params: &[(&str, &str)]) -> Result<Value, (i64, String)> {
    let qs: String = params
        .iter()
        .map(|(k, v)| format!("{}={}", percent_encode(k), percent_encode(v)))
        .collect::<Vec<_>>()
        .join("&");
    let url = format!("https://ws.audioscrobbler.com/2.0/?{qs}&format=json");
    let val: Value = match http_agent().get(&url).call() {
        Ok(resp) => resp
            .into_json()
            .map_err(|e| (0, format!("Invalid Last.fm JSON: {e}")))?,
        Err(ureq::Error::Status(code, resp)) => {
            let body = resp.into_string().unwrap_or_default();
            if let Ok(j) = serde_json::from_str::<Value>(&body) {
                let err_code = j.get("error").and_then(|v| v.as_i64()).unwrap_or(code as i64);
                let msg = j
                    .get("message")
                    .and_then(|v| v.as_str())
                    .unwrap_or("Last.fm rejected the request")
                    .to_string();
                return Err((err_code, msg));
            }
            return Err((code as i64, format!("Last.fm returned HTTP {code}")));
        }
        Err(e) => return Err((0, format!("Last.fm network error: {e}"))),
    };
    if let Some(err_code) = val.get("error").and_then(|v| v.as_i64()) {
        let msg = val
            .get("message")
            .and_then(|v| v.as_str())
            .unwrap_or("Unknown Last.fm error")
            .to_string();
        return Err((err_code, msg));
    }
    Ok(val)
}

fn lfm_best_image(v: &Value) -> Option<String> {
    let arr = lfm_value_list(v.get("image"));
    for size in ["extralarge", "large", "medium"] {
        if let Some(u) = arr
            .iter()
            .find(|img| img.get("size").and_then(|s| s.as_str()) == Some(size))
            .and_then(|img| img.get("#text").and_then(|t| t.as_str()))
            .filter(|u| u.starts_with("http") && !u.contains("2a96cbd8b46e442fc41c2b86b821562f"))
        {
            return Some(u.replacen("http://", "https://", 1));
        }
    }
    None
}

fn lfm_top_with_fallback(method: &str, user: &str, api_key: &str, limit: &str, pointer: &str) -> Result<Value, (i64, String)> {
    let mut last_ok: Option<Value> = None;
    let mut last_err: Option<(i64, String)> = None;
    for period in ["1month", "3month", "overall"] {
        match lfm_get(&[("method", method), ("user", user), ("api_key", api_key), ("period", period), ("limit", limit)]) {
            Ok(val) => {
                if !lfm_value_list(val.pointer(pointer)).is_empty() {
                    return Ok(val);
                }
                last_ok = Some(val);
            }
            Err(e) => {
                // Stop cascading immediately on auth / pro / user-not-found errors
                if matches!(e.0, 6 | 10 | 17 | 26 | 33 | 403) {
                    return Err(e);
                }
                last_err = Some(e);
            }
        }
    }
    if let Some(v) = last_ok {
        Ok(v)
    } else {
        Err(last_err.unwrap_or((0, "Last.fm request failed".to_string())))
    }
}

fn fetch_lastfm(db: &LibraryDb) -> DiscoveryFeed {
    let user = db.get_setting("lastfm_username").ok().flatten().unwrap_or_default().trim().to_string();
    let api_key = db.get_setting("lastfm_api_key").ok().flatten().unwrap_or_default().trim().to_string();
    let session_key = db.get_setting("lastfm_session_key").ok().flatten().unwrap_or_default().trim().to_string();
    if user.is_empty() || api_key.is_empty() {
        return DiscoveryFeed::empty("lastfm", &user, Some("Connect Last.fm in Accounts (with your API key & username) to load scrobble discovery.".to_string()));
    }

    let (recent_res, top_tracks_res, top_artists_res, top_albums_res) = std::thread::scope(|s| {
        let h1 = s.spawn(|| {
            let mut params = vec![
                ("method", "user.getRecentTracks"),
                ("user", user.as_str()),
                ("api_key", api_key.as_str()),
                ("limit", "100"),
                ("extended", "1"),
            ];
            if !session_key.is_empty() {
                params.push(("sk", session_key.as_str()));
            }
            match lfm_get(&params) {
                Ok(v) if !lfm_value_list(v.pointer("/recenttracks/track")).is_empty() => Ok(v),
                other => {
                    // Retry without extended=1 if empty or transient error
                    if matches!(&other, Err((33 | 403 | 10 | 6, _))) {
                        return other;
                    }
                    let mut basic = vec![
                        ("method", "user.getRecentTracks"),
                        ("user", user.as_str()),
                        ("api_key", api_key.as_str()),
                        ("limit", "100"),
                    ];
                    if !session_key.is_empty() {
                        basic.push(("sk", session_key.as_str()));
                    }
                    lfm_get(&basic).or(other)
                }
            }
        });
        let h2 = s.spawn(|| lfm_top_with_fallback("user.getTopTracks", &user, &api_key, "40", "/toptracks/track"));
        let h3 = s.spawn(|| lfm_top_with_fallback("user.getTopArtists", &user, &api_key, "20", "/topartists/artist"));
        let h4 = s.spawn(|| lfm_top_with_fallback("user.getTopAlbums", &user, &api_key, "20", "/topalbums/album"));
        (
            h1.join().unwrap_or_else(|_| Err((0, "join".into()))),
            h2.join().unwrap_or_else(|_| Err((0, "join".into()))),
            h3.join().unwrap_or_else(|_| Err((0, "join".into()))),
            h4.join().unwrap_or_else(|_| Err((0, "join".into()))),
        )
    });

    let mut api_errors: Vec<(i64, String)> = Vec::new();
    let mut heard_keys = HashSet::new();
    let mut quick_counts: HashMap<String, (usize, DiscoveryTrack)> = HashMap::new();
    match recent_res {
        Ok(val) => {
            for (idx, t) in lfm_value_list(val.pointer("/recenttracks/track")).into_iter().enumerate() {
                if t.pointer("/@attr/nowplaying").and_then(|v| v.as_str()) == Some("true") {
                    continue;
                }
                let title = t.get("name").and_then(|v| v.as_str()).unwrap_or("").trim();
                let artist = t.pointer("/artist/name").or_else(|| t.pointer("/artist/#text")).and_then(|v| v.as_str()).unwrap_or("").trim();
                if title.is_empty() || artist.is_empty() { continue; }
                let key = norm_key(artist, title);
                heard_keys.insert(key.clone());
                let album = t.pointer("/album/#text").and_then(|v| v.as_str()).unwrap_or("").trim().to_string();
                let art = lfm_best_image(t);
                let e = quick_counts.entry(key).or_insert_with(|| {
                    (0, DiscoveryTrack {
                        id: format!("lfm:qp:{idx}"),
                        title: title.to_string(),
                        artist: artist.to_string(),
                        album,
                        duration_ms: 0,
                        artwork_url: art,
                        video_id: None,
                        source_provider: "lastfm".to_string(),
                    })
                });
                e.0 += 1;
            }
        }
        Err(e) => api_errors.push(e),
    }
    let mut quick_ranked: Vec<(usize, DiscoveryTrack)> = quick_counts.into_values().collect();
    quick_ranked.sort_by(|a, b| b.0.cmp(&a.0));
    let quick_picks: Vec<DiscoveryTrack> = quick_ranked.into_iter().take(12).map(|(_, t)| t).collect();

    let mut top_tracks = Vec::new();
    match top_tracks_res {
        Ok(val) => {
            for (idx, t) in lfm_value_list(val.pointer("/toptracks/track")).into_iter().enumerate() {
                let title = t.get("name").and_then(|v| v.as_str()).unwrap_or("").trim();
                let artist = t.pointer("/artist/name").or_else(|| t.pointer("/artist/#text")).and_then(|v| v.as_str()).unwrap_or("").trim();
                if title.is_empty() || artist.is_empty() { continue; }
                let dur = t.get("duration").and_then(|v| v.as_str()).and_then(|s| s.parse::<i64>().ok()).unwrap_or(0) * 1000;
                top_tracks.push(DiscoveryTrack {
                    id: format!("lfm:top:{idx}"),
                    title: title.to_string(),
                    artist: artist.to_string(),
                    album: String::new(),
                    duration_ms: dur,
                    artwork_url: lfm_best_image(t),
                    video_id: None,
                    source_provider: "lastfm".to_string(),
                });
            }
        }
        Err(e) => api_errors.push(e),
    }

    let mut artists = Vec::new();
    match top_artists_res {
        Ok(val) => {
            for a in lfm_value_list(val.pointer("/topartists/artist")) {
                let name = a.get("name").and_then(|v| v.as_str()).unwrap_or("").trim();
                if name.is_empty() { continue; }
                let plays = a.get("playcount").and_then(|v| v.as_str()).unwrap_or("0");
                artists.push(DiscoveryArtist {
                    name: name.to_string(),
                    subtitle: format!("{plays} scrobbles"),
                    artwork_url: lfm_best_image(a),
                });
            }
        }
        Err(e) => api_errors.push(e),
    }

    let mut albums = Vec::new();
    match top_albums_res {
        Ok(val) => {
            for al in lfm_value_list(val.pointer("/topalbums/album")) {
                let title = al.get("name").and_then(|v| v.as_str()).unwrap_or("").trim();
                let artist = al.pointer("/artist/name").or_else(|| al.pointer("/artist/#text")).and_then(|v| v.as_str()).unwrap_or("").trim();
                if title.is_empty() { continue; }
                albums.push(DiscoveryAlbum {
                    title: title.to_string(),
                    artist: artist.to_string(),
                    artwork_url: lfm_best_image(al),
                    year: None,
                });
            }
        }
        Err(e) => api_errors.push(e),
    }

    // Fresh Finds via track.getSimilar on top 4 distinct-artist seeds
    let mut seeds = Vec::new();
    let mut seen_seed_artist = HashSet::new();
    for t in top_tracks.iter().chain(quick_picks.iter()) {
        let ak = t.artist.to_ascii_lowercase();
        if seen_seed_artist.insert(ak) {
            seeds.push((t.artist.clone(), t.title.clone()));
            if seeds.len() >= 4 { break; }
        }
    }

    let mut fresh_finds = Vec::new();
    let mut seen_fresh = heard_keys;
    std::thread::scope(|s| {
        let handles: Vec<_> = seeds
            .iter()
            .map(|(artist, title)| {
                let ak = api_key.clone();
                let a = artist.clone();
                let t = title.clone();
                s.spawn(move || {
                    lfm_get(&[("method", "track.getSimilar"), ("artist", &a), ("track", &t), ("autocorrect", "1"), ("limit", "20"), ("api_key", &ak)])
                })
            })
            .collect();
        for h in handles {
            if let Ok(Ok(val)) = h.join() {
                for (idx, tr) in lfm_value_list(val.pointer("/similartracks/track")).into_iter().enumerate() {
                    let title = tr.get("name").and_then(|v| v.as_str()).unwrap_or("").trim();
                    let artist = tr.pointer("/artist/name").or_else(|| tr.pointer("/artist/#text")).and_then(|v| v.as_str()).unwrap_or("").trim();
                    if title.is_empty() || artist.is_empty() { continue; }
                    let key = norm_key(artist, title);
                    if !seen_fresh.insert(key) { continue; }
                    fresh_finds.push(DiscoveryTrack {
                        id: format!("lfm:sim:{idx}:{}", fresh_finds.len()),
                        title: title.to_string(),
                        artist: artist.to_string(),
                        album: String::new(),
                        duration_ms: 0,
                        artwork_url: lfm_best_image(tr),
                        video_id: None,
                        source_provider: "lastfm".to_string(),
                    });
                    if fresh_finds.len() >= 25 { break; }
                }
            }
        }
    });

    let mut mixes = Vec::new();
    if !top_tracks.is_empty() {
        mixes.push(DiscoveryShelf {
            id: "lfm_top_month".to_string(),
            title: "Last.fm Top Tracks".to_string(),
            subtitle: format!("Most scrobbled by {user}"),
            artwork_url: top_tracks.iter().find_map(|t| t.artwork_url.clone()),
            tracks: top_tracks.into_iter().take(25).collect(),
        });
    }
    if !fresh_finds.is_empty() {
        mixes.push(DiscoveryShelf {
            id: "lfm_fresh_finds".to_string(),
            title: "Similar to Your Rotation".to_string(),
            subtitle: "Tracks matched from your Last.fm taste".to_string(),
            artwork_url: fresh_finds.iter().find_map(|t| t.artwork_url.clone()),
            tracks: fresh_finds.iter().take(20).cloned().collect(),
        });
    }

    let err = if mixes.is_empty() && quick_picks.is_empty() && artists.is_empty() && albums.is_empty() {
        let pro_req = api_errors.iter().any(|(code, msg)| {
            *code == 33 || msg.to_ascii_lowercase().contains("pro subscription") || (*code == 403 && msg.to_ascii_lowercase().contains("pro"))
        });
        if pro_req {
            Some("Last.fm Discovery now requires a Last.fm Pro subscription on the API key owner's account (scrobbling remains free). Switch to ListenBrainz, YouTube Music, or Spotify for free Discovery.".to_string())
        } else if let Some((code, msg)) = api_errors.first() {
            if *code == 17 {
                Some(format!("Last.fm listening history for {user} is set to private. Make recent tracks public in Last.fm Privacy settings or reconnect."))
            } else if *code == 10 {
                Some("Invalid Last.fm API key. Check your key in Settings → Accounts → Last.fm.".to_string())
            } else if *code == 6 {
                Some(format!("Last.fm user '{user}' was not found. Check your username in Accounts."))
            } else {
                Some(format!("Last.fm error: {msg}"))
            }
        } else {
            Some(format!("No Last.fm scrobbles found for '{user}' yet."))
        }
    } else {
        None
    };

    DiscoveryFeed {
        provider: "lastfm".to_string(),
        username: user,
        mixes,
        fresh_finds,
        quick_picks,
        artists,
        albums,
        error: err,
    }
}

// ========================= YOUTUBE MUSIC =========================

fn parse_cookie_map(raw: &str) -> (String, HashMap<String, String>) {
    let mut map = HashMap::new();
    if let Ok(Value::Object(obj)) = serde_json::from_str::<Value>(raw) {
        for (k, v) in obj {
            if let Some(s) = v.as_str() {
                map.insert(k, s.to_string());
            }
        }
    } else if let Ok(Value::Array(arr)) = serde_json::from_str::<Value>(raw) {
        for item in arr {
            if let (Some(k), Some(v)) = (item.get("name").and_then(|x| x.as_str()), item.get("value").and_then(|x| x.as_str())) {
                map.insert(k.to_string(), v.to_string());
            }
        }
    } else {
        for part in raw.split(';') {
            if let Some((k, v)) = part.trim().split_once('=') {
                map.insert(k.trim().to_string(), v.trim().to_string());
            }
        }
    }
    let header = map.iter().map(|(k, v)| format!("{k}={v}")).collect::<Vec<_>>().join("; ");
    (header, map)
}

fn build_sapisid_auth(cookies: &HashMap<String, String>) -> Option<String> {
    let origin = "https://music.youtube.com";
    let ts = chrono::Utc::now().timestamp();
    let sapisid = cookies
        .get("SAPISID")
        .or_else(|| cookies.get("__Secure-3PAPISID"))
        .or_else(|| cookies.get("__Secure-1PAPISID"))?;
    let mut parts = vec![format!("SAPISIDHASH {ts}_{}", sha1_hex(format!("{ts} {sapisid} {origin}").as_bytes()))];
    if let Some(p1) = cookies.get("__Secure-1PAPISID") {
        parts.push(format!("SAPISID1PHASH {ts}_{}", sha1_hex(format!("{ts} {p1} {origin}").as_bytes())));
    }
    if let Some(p3) = cookies.get("__Secure-3PAPISID") {
        parts.push(format!("SAPISID3PHASH {ts}_{}", sha1_hex(format!("{ts} {p3} {origin}").as_bytes())));
    }
    Some(parts.join(" "))
}

fn upscale_ytm_thumb(url: &str) -> String {
    if let Some(idx) = url.find("=w") {
        format!("{}=w544-h544-l90-rj", &url[..idx])
    } else {
        url.to_string()
    }
}

fn extract_ytm_text(v: &Value) -> String {
    if let Some(runs) = v.get("runs").and_then(|r| r.as_array()) {
        return runs.iter().filter_map(|r| r.get("text").and_then(|t| t.as_str())).collect::<String>().trim().to_string();
    }
    v.get("simpleText").and_then(|s| s.as_str()).unwrap_or("").trim().to_string()
}

fn extract_ytm_thumb(v: &Value) -> Option<String> {
    let thumbs = v
        .pointer("/thumbnail/musicThumbnailRenderer/thumbnail/thumbnails")
        .or_else(|| v.pointer("/thumbnailRenderer/musicThumbnailRenderer/thumbnail/thumbnails"))
        .or_else(|| v.pointer("/thumbnail/thumbnails"))
        .and_then(|t| t.as_array())?;
    thumbs
        .last()
        .and_then(|t| t.get("url").and_then(|u| u.as_str()))
        .map(upscale_ytm_thumb)
}

fn parse_ytm_track_node(node: &Value) -> Option<DiscoveryTrack> {
    if let Some(r) = node.get("musicResponsiveListItemRenderer") {
        let vid = r
            .pointer("/playlistItemData/videoId")
            .or_else(|| r.pointer("/overlay/musicItemThumbnailOverlayRenderer/content/musicPlayButtonRenderer/playNavigationEndpoint/watchEndpoint/videoId"))
            .and_then(|v| v.as_str())?
            .trim();
        if vid.len() != 11 { return None; }
        let cols = r.get("flexColumns").and_then(|c| c.as_array())?;
        let title = cols
            .first()
            .and_then(|c| c.pointer("/musicResponsiveListItemFlexColumnRenderer/text"))
            .map(extract_ytm_text)
            .unwrap_or_default();
        if title.is_empty() { return None; }
        let sub_runs = cols
            .get(1)
            .and_then(|c| c.pointer("/musicResponsiveListItemFlexColumnRenderer/text/runs"))
            .and_then(|a| a.as_array());
        let mut artist = String::new();
        let mut album = String::new();
        if let Some(runs) = sub_runs {
            let parts: Vec<String> = runs
                .iter()
                .filter_map(|run| run.get("text").and_then(|t| t.as_str()))
                .map(|s| s.trim().to_string())
                .filter(|s| !s.is_empty() && s != "•" && s != "·" && s != "Song" && s != "Video")
                .collect();
            if let Some(a) = parts.first() { artist = a.clone(); }
            if let Some(al) = parts.get(1) {
                if !al.contains("plays") && !al.contains(':') { album = al.clone(); }
            }
        }
        return Some(DiscoveryTrack {
            id: format!("ytm:{vid}"),
            title,
            artist: if artist.is_empty() { "YouTube Music".to_string() } else { artist },
            album,
            duration_ms: 0,
            artwork_url: extract_ytm_thumb(r),
            video_id: Some(vid.to_string()),
            source_provider: "youtube".to_string(),
        });
    }
    if let Some(r) = node.get("musicTwoRowItemRenderer") {
        let vid = r
            .pointer("/navigationEndpoint/watchEndpoint/videoId")
            .or_else(|| r.pointer("/thumbnailOverlay/musicItemThumbnailOverlayRenderer/content/musicPlayButtonRenderer/playNavigationEndpoint/watchEndpoint/videoId"))
            .and_then(|v| v.as_str())?
            .trim();
        if vid.len() != 11 { return None; }
        let title = r.get("title").map(extract_ytm_text).unwrap_or_default();
        if title.is_empty() { return None; }
        let sub = r.get("subtitle").map(extract_ytm_text).unwrap_or_default();
        let artist = sub.split('•').next().unwrap_or("YouTube Music").trim().to_string();
        return Some(DiscoveryTrack {
            id: format!("ytm:{vid}"),
            title,
            artist: if artist.is_empty() { "YouTube Music".to_string() } else { artist },
            album: String::new(),
            duration_ms: 0,
            artwork_url: extract_ytm_thumb(r),
            video_id: Some(vid.to_string()),
            source_provider: "youtube".to_string(),
        });
    }
    None
}

fn walk_ytm_shelves(node: &Value, shelves: &mut Vec<DiscoveryShelf>, tracks_out: &mut Vec<DiscoveryTrack>) {
    match node {
        Value::Object(map) => {
            if let Some(carousel) = map.get("musicCarouselShelfRenderer") {
                let title = carousel
                    .pointer("/header/musicCarouselShelfBasicHeaderRenderer/title")
                    .map(extract_ytm_text)
                    .unwrap_or_default();
                let mut shelf_tracks = Vec::new();
                if let Some(contents) = carousel.get("contents").and_then(|c| c.as_array()) {
                    for item in contents {
                        if let Some(t) = parse_ytm_track_node(item) {
                            shelf_tracks.push(t);
                        }
                    }
                }
                if !title.is_empty() && !shelf_tracks.is_empty() {
                    let cover = shelf_tracks.iter().find_map(|t| t.artwork_url.clone());
                    shelves.push(DiscoveryShelf {
                        id: format!("ytm_shelf_{}", shelves.len()),
                        title,
                        subtitle: "YouTube Music".to_string(),
                        artwork_url: cover,
                        tracks: shelf_tracks,
                    });
                    return;
                }
            }
            if let Some(t) = parse_ytm_track_node(node) {
                tracks_out.push(t);
                return;
            }
            for v in map.values() {
                walk_ytm_shelves(v, shelves, tracks_out);
            }
        }
        Value::Array(arr) => {
            for v in arr {
                walk_ytm_shelves(v, shelves, tracks_out);
            }
        }
        _ => {}
    }
}

fn ytm_browse(
    browse_id: &str,
    cookie_header: &str,
    auth: &str,
    visitor_data: &str,
    client_ver: &str,
) -> Result<Value, String> {
    let body = json!({
        "context": {
            "client": {
                "clientName": "WEB_REMIX",
                "clientVersion": client_ver,
                "hl": "en",
                "gl": "US",
                "visitorData": visitor_data
            }
        },
        "browseId": browse_id
    });
    let mut req = browser_agent()
        .post("https://music.youtube.com/youtubei/v1/browse?prettyPrint=false")
        .set("Content-Type", "application/json")
        .set("Origin", "https://music.youtube.com")
        .set("Referer", "https://music.youtube.com/")
        .set("X-Origin", "https://music.youtube.com")
        .set("X-YouTube-Client-Name", "67")
        .set("X-YouTube-Client-Version", client_ver)
        .set("X-Goog-AuthUser", "0")
        .set("Authorization", auth)
        .set("Cookie", cookie_header);
    if !visitor_data.is_empty() {
        req = req.set("X-Goog-Visitor-Id", visitor_data);
    }
    req.send_json(body)
        .map_err(|e| format!("YouTube Music browse error: {e}"))?
        .into_json()
        .map_err(|e| format!("Invalid YouTube Music JSON: {e}"))
}

/// Strictly extracts tracks belonging to a YouTube Music playlist shelf
/// (`musicPlaylistShelfRenderer`, `musicPlaylistShelfContinuation`,
/// `appendContinuationItemsAction`, `reloadContinuationItemsCommand`).
/// Explicitly skips `musicShelfRenderer` ("Suggestions" / recommended songs)
/// and `musicCarouselShelfRenderer` ("Related") so recommended tracks never leak in.
fn parse_ytm_playlist_tracks_strict(root: &Value) -> Vec<DiscoveryTrack> {
    fn collect_direct_items(arr: &[Value], seen: &mut HashSet<String>, out: &mut Vec<DiscoveryTrack>) {
        for item in arr {
            if let Some(t) = parse_ytm_track_node(item) {
                if seen.insert(t.id.clone()) {
                    out.push(t);
                }
            }
        }
    }

    fn walk(node: &Value, seen: &mut HashSet<String>, out: &mut Vec<DiscoveryTrack>) {
        match node {
            Value::Object(map) => {
                // Skip non-playlist recommendation shelves completely.
                if map.contains_key("musicShelfRenderer")
                    || map.contains_key("musicShelfContinuation")
                    || map.contains_key("musicCarouselShelfRenderer")
                    || map.contains_key("musicCarouselShelfContinuation")
                {
                    return;
                }
                for key in ["musicPlaylistShelfRenderer", "musicPlaylistShelfContinuation"] {
                    if let Some(shelf) = map.get(key) {
                        if let Some(contents) = shelf.get("contents").and_then(|v| v.as_array()) {
                            collect_direct_items(contents, seen, out);
                        }
                        if let Some(items) = shelf.get("continuationItems").and_then(|v| v.as_array()) {
                            collect_direct_items(items, seen, out);
                        }
                        return;
                    }
                }
                for key in ["appendContinuationItemsAction", "reloadContinuationItemsCommand"] {
                    if let Some(action) = map.get(key) {
                        if let Some(items) = action.get("continuationItems").and_then(|v| v.as_array()) {
                            collect_direct_items(items, seen, out);
                        }
                        return;
                    }
                }
                for v in map.values() {
                    walk(v, seen, out);
                }
            }
            Value::Array(arr) => {
                for v in arr {
                    walk(v, seen, out);
                }
            }
            _ => {}
        }
    }

    let mut seen = HashSet::new();
    let mut out = Vec::new();
    walk(root, &mut seen, &mut out);
    out
}

fn fetch_ytm(db: &LibraryDb) -> DiscoveryFeed {
    let cookies_raw = db.get_setting("ytm_cookies_json").ok().flatten().unwrap_or_default();
    let username = db.get_setting("ytm_username").ok().flatten().unwrap_or_else(|| "YouTube Music".to_string());
    let visitor = db.get_setting("ytm_visitor_data").ok().flatten().unwrap_or_default();
    let client_ver = db
        .get_setting("ytm_client_version")
        .ok()
        .flatten()
        .filter(|s| !s.trim().is_empty())
        .unwrap_or_else(|| YTM_CLIENT_VERSION.to_string());
    if cookies_raw.trim().is_empty() {
        return DiscoveryFeed::empty("youtube", "", Some("Sign in to YouTube Music to load your mixes and Quick Picks.".to_string()));
    }
    let (cookie_header, cookie_map) = parse_cookie_map(&cookies_raw);
    let Some(auth) = build_sapisid_auth(&cookie_map) else {
        return DiscoveryFeed::empty("youtube", &username, Some("YouTube Music session is missing SAPISID — please sign in again.".to_string()));
    };

    let (home_res, liked_res) = std::thread::scope(|s| {
        let h1 = s.spawn(|| ytm_browse("FEmusic_home", &cookie_header, &auth, &visitor, &client_ver));
        let h2 = s.spawn(|| ytm_browse("VLLM", &cookie_header, &auth, &visitor, &client_ver));
        (
            h1.join().unwrap_or_else(|_| Err("join".into())),
            h2.join().unwrap_or_else(|_| Err("join".into())),
        )
    });

    let mut mixes = Vec::new();
    let mut loose_home = Vec::new();
    if let Ok(home) = home_res {
        walk_ytm_shelves(&home, &mut mixes, &mut loose_home);
    }
    let mut liked_shelves = Vec::new();
    let mut liked_tracks = Vec::new();
    if let Ok(liked) = liked_res {
        liked_tracks = parse_ytm_playlist_tracks_strict(&liked);
        if liked_tracks.is_empty() {
            walk_ytm_shelves(&liked, &mut liked_shelves, &mut liked_tracks);
        }
    }
    if !liked_tracks.is_empty() {
        let cover = liked_tracks.iter().find_map(|t| t.artwork_url.clone());
        mixes.push(DiscoveryShelf {
            id: "ytm_liked".to_string(),
            title: "Your Likes".to_string(),
            subtitle: format!("{} songs from YouTube Music", liked_tracks.len()),
            artwork_url: cover,
            tracks: liked_tracks.iter().take(25).cloned().collect(),
        });
    }

    let quick_picks: Vec<DiscoveryTrack> = mixes
        .iter()
        .find(|m| m.title.to_ascii_lowercase().contains("quick pick"))
        .map(|m| m.tracks.iter().take(12).cloned().collect())
        .unwrap_or_else(|| loose_home.iter().take(12).cloned().collect());
    let fresh_finds: Vec<DiscoveryTrack> = mixes
        .iter()
        .flat_map(|m| m.tracks.iter().take(5).cloned())
        .take(24)
        .collect();

    let err = if mixes.is_empty() && quick_picks.is_empty() {
        Some("YouTube Music returned no shelves — your Google session may have expired.".to_string())
    } else {
        None
    };

    DiscoveryFeed {
        provider: "youtube".to_string(),
        username,
        mixes,
        fresh_finds,
        quick_picks,
        artists: Vec::new(),
        albums: Vec::new(),
        error: err,
    }
}

// ========================= SPOTIFY =========================

fn spotify_mint_token_direct(sp_dc: &str) -> Option<String> {
    let resp = browser_agent()
        .get("https://open.spotify.com/get_access_token?reason=transport&productType=web_player")
        .set("Cookie", &format!("sp_dc={sp_dc}"))
        .set("Accept", "application/json")
        .set("App-Platform", "WebPlayer")
        .call()
        .ok()?;
    let val: Value = resp.into_json().ok()?;
    if val.get("isAnonymous").and_then(|v| v.as_bool()) == Some(true) {
        return None;
    }
    val.get("accessToken").and_then(|v| v.as_str()).map(|s| s.to_string())
}

fn spotify_pathfinder(
    op_name: &str,
    sha256: &str,
    variables: Value,
    access_token: &str,
    client_token: &str,
) -> Result<Value, String> {
    let body = json!({
        "variables": variables,
        "operationName": op_name,
        "extensions": {
            "persistedQuery": {
                "version": 1,
                "sha256Hash": sha256
            }
        }
    });
    let mut req = browser_agent()
        .post("https://api-partner.spotify.com/pathfinder/v2/query")
        .set("Authorization", &format!("Bearer {access_token}"))
        .set("App-Platform", "WebPlayer")
        .set("Origin", "https://open.spotify.com")
        .set("Referer", "https://open.spotify.com/")
        .set("Accept", "application/json")
        .set("Content-Type", "application/json");
    if !client_token.is_empty() {
        req = req.set("client-token", client_token);
    }
    req.send_json(body)
        .map_err(|e| format!("Spotify Pathfinder {op_name} failed: {e}"))?
        .into_json()
        .map_err(|e| format!("Invalid Spotify Pathfinder JSON: {e}"))
}

/// Fetches ALL tracks from a Spotify playlist via Pathfinder pagination (NO 100 or 1000 cap).
pub fn spotify_fetch_playlist_tracks_all(
    uri: &str,
    pl_hash: &str,
    access_token: &str,
    client_token: &str,
    max_tracks: Option<usize>,
) -> Vec<DiscoveryTrack> {
    let mut tracks = Vec::new();
    let mut offset = 0usize;
    let hard_pages = 10_000usize;
    for _page in 0..hard_pages {
        if let Some(cap) = max_tracks {
            if offset >= cap {
                break;
            }
        }
        let page_size = match max_tracks {
            Some(cap) => (cap - offset).clamp(1, 100),
            None => 100,
        };
        let Ok(pval) = spotify_pathfinder(
            "fetchPlaylist",
            pl_hash,
            json!({
                "uri": uri,
                "offset": offset,
                "limit": page_size,
                "enableWatchFeedEntrypoint": false,
                "includeEpisodeContentRatingsV2": false
            }),
            access_token,
            client_token,
        ) else {
            break;
        };
        let Some(content) = pval.pointer("/data/playlistV2/content") else {
            break;
        };
        let total = content.get("totalCount").and_then(|v| v.as_u64()).map(|n| n as usize);
        let Some(items) = content.get("items").and_then(|v| v.as_array()) else {
            break;
        };
        if items.is_empty() {
            break;
        }
        for (i, it) in items.iter().enumerate() {
            let Some(td) = it.pointer("/itemV2/data") else { continue };
            let title = td.get("name").and_then(|v| v.as_str()).unwrap_or("").trim();
            let artist = td
                .pointer("/artists/items")
                .and_then(|v| v.as_array())
                .map(|arr| {
                    arr.iter()
                        .filter_map(|a| a.pointer("/profile/name").and_then(|n| n.as_str()))
                        .collect::<Vec<_>>()
                        .join(", ")
                })
                .filter(|s| !s.is_empty())
                .unwrap_or_default();
            if title.is_empty() || artist.is_empty() {
                continue;
            }
            let album = td.pointer("/albumOfTrack/name").and_then(|v| v.as_str()).unwrap_or("").trim().to_string();
            let art = td
                .pointer("/albumOfTrack/coverArt/sources")
                .and_then(|v| v.as_array())
                .and_then(|srcs| srcs.iter().max_by_key(|s| s.get("width").and_then(|w| w.as_i64()).unwrap_or(0)))
                .and_then(|s| s.get("url").and_then(|u| u.as_str()))
                .map(|s| s.to_string());
            let dur = td
                .pointer("/trackDuration/totalMilliseconds")
                .or_else(|| td.pointer("/duration/totalMilliseconds"))
                .and_then(|v| v.as_i64())
                .unwrap_or(0);
            tracks.push(DiscoveryTrack {
                id: format!("sp:{uri}:{}", offset + i),
                title: title.to_string(),
                artist,
                album,
                duration_ms: dur,
                artwork_url: art,
                video_id: None,
                source_provider: "spotify".to_string(),
            });
        }
        offset += items.len();
        if let Some(tot) = total {
            if offset >= tot {
                break;
            }
        } else if items.len() < page_size {
            break;
        }
    }
    tracks
}

/// Fetches ALL liked songs from Spotify library via Pathfinder pagination (NO 100 or 1000 cap).
pub fn spotify_fetch_liked_tracks_all(
    lib_hash: &str,
    access_token: &str,
    client_token: &str,
    max_tracks: Option<usize>,
) -> Vec<DiscoveryTrack> {
    let mut liked = Vec::new();
    let mut offset = 0usize;
    let cap = max_tracks.unwrap_or(50_000);
    while offset < cap {
        let page_size = (cap - offset).clamp(1, 100);
        let Ok(lib_val) = spotify_pathfinder(
            "fetchLibraryTracks",
            lib_hash,
            json!({ "offset": offset, "limit": page_size }),
            access_token,
            client_token,
        ) else {
            break;
        };
        let Some(lib) = lib_val.pointer("/data/me/library/tracks") else {
            break;
        };
        let total = lib.get("totalCount").and_then(|v| v.as_u64()).map(|n| n as usize);
        let Some(items) = lib.get("items").and_then(|v| v.as_array()) else {
            break;
        };
        if items.is_empty() {
            break;
        }
        for (i, it) in items.iter().enumerate() {
            let Some(td) = it.pointer("/track/data") else { continue };
            let title = td.get("name").and_then(|v| v.as_str()).unwrap_or("").trim();
            let artist = td
                .pointer("/artists/items")
                .and_then(|v| v.as_array())
                .map(|arr| {
                    arr.iter()
                        .filter_map(|a| a.pointer("/profile/name").and_then(|n| n.as_str()))
                        .collect::<Vec<_>>()
                        .join(", ")
                })
                .filter(|s| !s.is_empty())
                .unwrap_or_default();
            if title.is_empty() || artist.is_empty() {
                continue;
            }
            let album = td.pointer("/albumOfTrack/name").and_then(|v| v.as_str()).unwrap_or("").trim().to_string();
            let art = td
                .pointer("/albumOfTrack/coverArt/sources")
                .and_then(|v| v.as_array())
                .and_then(|srcs| srcs.iter().max_by_key(|s| s.get("width").and_then(|w| w.as_i64()).unwrap_or(0)))
                .and_then(|s| s.get("url").and_then(|u| u.as_str()))
                .map(|s| s.to_string());
            let dur = td
                .pointer("/duration/totalMilliseconds")
                .or_else(|| td.pointer("/trackDuration/totalMilliseconds"))
                .and_then(|v| v.as_i64())
                .unwrap_or(0);
            liked.push(DiscoveryTrack {
                id: format!("sp:liked:{}", offset + i),
                title: title.to_string(),
                artist,
                album,
                duration_ms: dur,
                artwork_url: art,
                video_id: None,
                source_provider: "spotify".to_string(),
            });
        }
        offset += items.len();
        if let Some(tot) = total {
            if offset >= tot {
                break;
            }
        } else if items.len() < page_size {
            break;
        }
    }
    liked
}

fn fetch_spotify(
    db: &LibraryDb,
    access_token_arg: Option<&str>,
    client_token_arg: Option<&str>,
    hashes_arg: Option<&Value>,
) -> DiscoveryFeed {
    let sp_dc = db.get_setting("spotify_cookie").ok().flatten().unwrap_or_default().trim().to_string();
    let username = db.get_setting("spotify_username").ok().flatten().unwrap_or_else(|| "Spotify".to_string());
    if sp_dc.is_empty() && access_token_arg.unwrap_or("").is_empty() {
        return DiscoveryFeed::empty("spotify", "", Some("Connect Spotify (sp_dc cookie) in Accounts to load Mixed for You.".to_string()));
    }

    let cached_tokens: Value = db
        .get_setting("spotify_web_tokens_v1")
        .ok()
        .flatten()
        .and_then(|s| serde_json::from_str(&s).ok())
        .unwrap_or(Value::Null);
    let now_ms = chrono::Utc::now().timestamp_millis();
    let cached_valid = cached_tokens
        .get("expiresAtMs")
        .and_then(|v| v.as_i64())
        .map(|exp| exp > now_ms + 60_000)
        .unwrap_or(false);

    let access_token = access_token_arg
        .filter(|s| !s.is_empty())
        .map(|s| s.to_string())
        .or_else(|| {
            if cached_valid {
                cached_tokens.get("accessToken").and_then(|v| v.as_str()).filter(|s| !s.is_empty()).map(|s| s.to_string())
            } else {
                None
            }
        })
        .or_else(|| spotify_mint_token_direct(&sp_dc))
        .unwrap_or_default();
    let client_token = client_token_arg
        .filter(|s| !s.is_empty())
        .map(|s| s.to_string())
        .or_else(|| {
            if cached_valid {
                cached_tokens.get("clientToken").and_then(|v| v.as_str()).map(|s| s.to_string())
            } else {
                None
            }
        })
        .unwrap_or_default();

    if access_token.is_empty() {
        return DiscoveryFeed::empty(
            "spotify",
            &username,
            Some("SPOTIFY_NEEDS_WEB_SESSION: Refreshing Spotify Web Player session…".to_string()),
        );
    }

    let hash_for = |name: &str, default: &str| -> String {
        hashes_arg
            .and_then(|h| h.get(name))
            .or_else(|| cached_tokens.pointer(&format!("/queryHashes/{name}")))
            .and_then(|v| v.as_str())
            .filter(|s| s.len() == 64)
            .unwrap_or(default)
            .to_string()
    };

    let home_hash = hash_for("home", SPOTIFY_HOME_HASH);
    let pl_hash = hash_for("fetchPlaylist", SPOTIFY_PLAYLIST_HASH);
    let lib_hash = hash_for("fetchLibraryTracks", SPOTIFY_LIBRARY_HASH);

    let mut mixes = Vec::new();
    let mut quick_picks = Vec::new();

    if let Ok(home_val) = spotify_pathfinder(
        "home",
        &home_hash,
        json!({
            "homeEndUserIntegration": "INTEGRATION_WEB_PLAYER",
            "timeZone": "UTC",
            "sp_t": "",
            "facet": "",
            "sectionItemsLimit": 20,
            "includeHomeChapterVideoCards": false,
            "includeEpisodeContentRatingsV2": false
        }),
        &access_token,
        &client_token,
    ) {
        let mut personal_playlists: Vec<(String, String, String, Option<String>)> = Vec::new();
        let mut editorial_playlists: Vec<(String, String, String, Option<String>)> = Vec::new();
        let mut seen_uri = HashSet::new();
        if let Some(sections) = home_val.pointer("/data/home/sectionContainer/sections/items").and_then(|v| v.as_array()) {
            for sec in sections {
                if let Some(items) = sec.pointer("/sectionItems/items").and_then(|v| v.as_array()) {
                    for item in items {
                        let Some(data) = item.pointer("/content/data") else { continue };
                        if data.get("__typename").and_then(|v| v.as_str()) != Some("Playlist") {
                            continue;
                        }
                        let uri = data
                            .get("uri")
                            .or_else(|| item.get("uri"))
                            .and_then(|v| v.as_str())
                            .unwrap_or("");
                        let name = data.get("name").and_then(|v| v.as_str()).unwrap_or("").trim();
                        if uri.is_empty() || name.is_empty() || !seen_uri.insert(uri.to_string()) {
                            continue;
                        }
                        let owner = data.pointer("/ownerV2/data/name").and_then(|v| v.as_str()).unwrap_or("");
                        let is_personal = uri.starts_with("spotify:playlist:37i9dQZEVX") || uri.starts_with("spotify:playlist:37i9dQZF1E");
                        if !is_personal && owner != "Spotify" {
                            continue;
                        }
                        let art = data
                            .pointer("/images/items/0/sources")
                            .and_then(|v| v.as_array())
                            .and_then(|srcs| srcs.iter().max_by_key(|s| s.get("width").and_then(|w| w.as_i64()).unwrap_or(0)))
                            .and_then(|s| s.get("url").and_then(|u| u.as_str()))
                            .map(|s| s.to_string());
                        let desc = data.get("description").and_then(|v| v.as_str()).filter(|s| !s.trim().is_empty()).unwrap_or(if is_personal { "Spotify personal mix" } else { "Spotify" }).to_string();
                        if is_personal {
                            personal_playlists.push((uri.to_string(), name.to_string(), desc, art));
                        } else {
                            editorial_playlists.push((uri.to_string(), name.to_string(), desc, art));
                        }
                    }
                }
            }
        }
        // Preserve ALL Spotify Home mixes (personal mixes first, then Spotify mixes — matching Flutter's SpotifyWebApi.getPlaylists()!)
        let all_playlists: Vec<_> = personal_playlists.into_iter().chain(editorial_playlists).collect();

        // Fetch full tracks in parallel batches (4 threads at a time) with NO 25-track or 100-track truncation
        let fetched_shelves: Vec<Option<DiscoveryShelf>> = std::thread::scope(|s| {
            let mut results: Vec<Option<DiscoveryShelf>> = vec![None; all_playlists.len()];
            for chunk_start in (0..all_playlists.len()).step_by(6) {
                let chunk_end = (chunk_start + 6).min(all_playlists.len());
                let handles: Vec<_> = (chunk_start..chunk_end)
                    .map(|idx| {
                        let (uri, name, desc, cover) = &all_playlists[idx];
                        let pl_h = &pl_hash;
                        let acc = &access_token;
                        let cli = &client_token;
                        s.spawn(move || {
                            let tracks = spotify_fetch_playlist_tracks_all(uri, pl_h, acc, cli, None);
                            if tracks.is_empty() {
                                None
                            } else {
                                Some(DiscoveryShelf {
                                    id: uri.clone(),
                                    title: name.clone(),
                                    subtitle: desc.clone(),
                                    artwork_url: cover.clone().or_else(|| tracks.iter().find_map(|t| t.artwork_url.clone())),
                                    tracks,
                                })
                            }
                        })
                    })
                    .collect();
                for (offset_i, h) in handles.into_iter().enumerate() {
                    if let Ok(shelf) = h.join() {
                        results[chunk_start + offset_i] = shelf;
                    }
                }
            }
            results
        });

        for shelf in fetched_shelves.into_iter().flatten() {
            if quick_picks.is_empty() {
                quick_picks.extend(shelf.tracks.iter().take(12).cloned());
            }
            mixes.push(shelf);
        }
    }

    // Paginate Liked Songs cleanly (no 30/100/1000 cap)
    let liked = spotify_fetch_liked_tracks_all(&lib_hash, &access_token, &client_token, Some(500));
    if !liked.is_empty() {
        if quick_picks.is_empty() {
            quick_picks.extend(liked.iter().take(12).cloned());
        }
        mixes.push(DiscoveryShelf {
            id: "spotify_liked".to_string(),
            title: "Spotify Liked Songs".to_string(),
            subtitle: format!("{} tracks synced from your Spotify library", liked.len()),
            artwork_url: liked.iter().find_map(|t| t.artwork_url.clone()),
            tracks: liked,
        });
    }

    let fresh_finds: Vec<DiscoveryTrack> = mixes
        .iter()
        .flat_map(|m| m.tracks.iter().take(5).cloned())
        .take(30)
        .collect();
    let err = if mixes.is_empty() && quick_picks.is_empty() {
        Some("Spotify Web Player returned no shelves — refresh your sp_dc session cookie in Accounts.".to_string())
    } else {
        None
    };

    DiscoveryFeed {
        provider: "spotify".to_string(),
        username,
        mixes,
        fresh_finds,
        quick_picks,
        artists: Vec::new(),
        albums: Vec::new(),
        error: err,
    }
}


#[cfg(test)]
mod tests {
    use super::*;

    fn ytm_row(vid: &str, title: &str, artist: &str) -> Value {
        json!({
            "musicResponsiveListItemRenderer": {
                "playlistItemData": { "videoId": vid },
                "flexColumns": [
                    { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": title }] } } },
                    { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": artist }] } } }
                ]
            }
        })
    }

    #[test]
    fn ytm_playlist_parser_excludes_suggestions_and_related_shelves() {
        let payload = json!({
            "contents": {
                "twoColumnBrowseResultsRenderer": {
                    "secondaryContents": {
                        "sectionListRenderer": {
                            "contents": [
                                {
                                    "musicPlaylistShelfRenderer": {
                                        "contents": [
                                            ytm_row("aaaaaaaaaaa", "Real Track 1", "Artist A"),
                                            ytm_row("bbbbbbbbbbb", "Real Track 2", "Artist B")
                                        ]
                                    }
                                },
                                {
                                    "musicShelfRenderer": {
                                        "title": { "runs": [{ "text": "Suggestions" }] },
                                        "contents": [
                                            ytm_row("ccccccccccc", "Recommended 1", "Random Artist")
                                        ]
                                    }
                                },
                                {
                                    "musicCarouselShelfRenderer": {
                                        "header": {
                                            "musicCarouselShelfBasicHeaderRenderer": {
                                                "title": { "runs": [{ "text": "Related" }] }
                                            }
                                        },
                                        "contents": [
                                            ytm_row("ddddddddddd", "Related Track", "Other Artist")
                                        ]
                                    }
                                }
                            ]
                        }
                    }
                }
            },
            "onResponseReceivedActions": [
                {
                    "appendContinuationItemsAction": {
                        "continuationItems": [
                            ytm_row("eeeeeeeeeee", "Real Track 3 (Page 2)", "Artist C"),
                            ytm_row("aaaaaaaaaaa", "Real Track 1", "Artist A")
                        ]
                    }
                }
            ]
        });

        let parsed = parse_ytm_playlist_tracks_strict(&payload);
        let ids: Vec<&str> = parsed.iter().map(|t| t.id.as_str()).collect();
        assert_eq!(ids, vec!["ytm:aaaaaaaaaaa", "ytm:bbbbbbbbbbb", "ytm:eeeeeeeeeee"]);
    }
}
