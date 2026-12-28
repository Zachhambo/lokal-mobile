pub mod accounts;
pub mod cast_dlna;
pub mod catalogue;
pub mod db;
pub mod discovery;
pub mod eq;
pub mod ffi;
pub mod isar_import;
#[cfg(target_os = "android")]
pub mod jni_bridge;
pub mod link_client;
pub mod morneye;
pub mod morneye_crypto;
#[cfg(target_os = "android")]
pub mod morneye_jni;
pub mod lyrics;
pub mod motion_art;
pub mod music_video;
pub mod quality;
pub mod recap;
pub mod shuffle;
pub mod sources;

use parking_lot::Mutex;
use serde::Deserialize;
use serde_json::{Value, json};
use std::sync::OnceLock;

use crate::db::{LibraryDb, TrackInput};
use crate::eq::eq_catalog;
use crate::link_client::{HandoffPushRequest, LinkDiscoveryManager, LinkHttpClient};
use crate::lyrics::{LyricsDocument, find_active_lyric, parse_auto};
use crate::quality::{SignalPathInput, classify_quality, evaluate_signal_path};
use crate::recap::compute_recap;
use crate::shuffle::{
    MAX_SESSION_RECENT_IDS, ShuffleCandidate, merge_recent_ids, push_session_recent, smart_shuffle,
};

pub struct LokalCore {
    db: Mutex<LibraryDb>,
    discovery: LinkDiscoveryManager,
    http: LinkHttpClient,
    session_recent_ids: Mutex<Vec<String>>,
}

static GLOBAL_CORE: OnceLock<Mutex<Option<LokalCore>>> = OnceLock::new();

fn global_slot() -> &'static Mutex<Option<LokalCore>> {
    GLOBAL_CORE.get_or_init(|| Mutex::new(None))
}

pub fn init_global(db_path: &str) -> Result<(), String> {
    let core = LokalCore::open(db_path)?;
    let mut guard = global_slot().lock();
    *guard = Some(core);
    Ok(())
}

pub fn dispatch_global(json_cmd: &str) -> String {
    let guard = global_slot().lock();
    match guard.as_ref() {
        Some(core) => core.dispatch(json_cmd),
        None => json!({
            "ok": false,
            "error": "lokal-mobile-core is not initialized; call lokal_core_init first"
        })
        .to_string(),
    }
}

#[derive(Debug, Deserialize)]
struct DispatchEnvelope {
    op: String,
    #[serde(default)]
    payload: Value,
}

impl LokalCore {
    pub fn open(db_path: &str) -> Result<Self, String> {
        let db = LibraryDb::open(db_path)?;
        Ok(Self {
            db: Mutex::new(db),
            discovery: LinkDiscoveryManager::new(),
            http: LinkHttpClient::new(),
            session_recent_ids: Mutex::new(Vec::new()),
        })
    }

    pub fn dispatch(&self, json_cmd: &str) -> String {
        let envelope: DispatchEnvelope = match serde_json::from_str(json_cmd) {
            Ok(env) => env,
            Err(err) => {
                return json!({
                    "ok": false,
                    "error": format!("invalid dispatch JSON: {err}")
                })
                .to_string();
            }
        };

        match self.handle_op(&envelope.op, &envelope.payload) {
            Ok(data) => json!({ "ok": true, "data": data }).to_string(),
            Err(error) => json!({ "ok": false, "error": error }).to_string(),
        }
    }

    fn handle_op(&self, op: &str, payload: &Value) -> Result<Value, String> {
        match op {
            "version" => Ok(json!({
                "version": env!("CARGO_PKG_VERSION"),
                "protocol": link_client::LOKAL_LINK_PROTO
            })),

            // --- Library & SQLite WAL ---
            "upsert_tracks" => {
                let tracks: Vec<TrackInput> = serde_json::from_value(
                    payload
                        .get("tracks")
                        .cloned()
                        .unwrap_or_else(|| payload.clone()),
                )
                .map_err(|e| format!("invalid tracks array: {e}"))?;
                let count = self.db.lock().upsert_tracks(&tracks)?;
                Ok(json!({ "upserted": count }))
            }
            "list_tracks" => {
                let limit = payload.get("limit").and_then(|v| v.as_u64()).unwrap_or(1_000_000) as usize;
                let offset = payload.get("offset").and_then(|v| v.as_u64()).unwrap_or(0) as usize;
                let tracks = self.db.lock().list_tracks(limit, offset)?;
                Ok(serde_json::to_value(tracks).map_err(|e| e.to_string())?)
            }
            "search_tracks" => {
                let query = payload.get("query").and_then(|v| v.as_str()).unwrap_or("");
                let limit = payload.get("limit").and_then(|v| v.as_u64()).unwrap_or(100_000) as usize;
                let tracks = self.db.lock().search_tracks(query, limit)?;
                Ok(serde_json::to_value(tracks).map_err(|e| e.to_string())?)
            }
            "toggle_like" => {
                let track_id = require_str(payload, "track_id")?;
                let liked = self.db.lock().toggle_like(track_id)?;
                Ok(json!({ "track_id": track_id, "liked": liked }))
            }
            "record_play" => {
                let track_id = require_str(payload, "track_id")?;
                let title = payload.get("title").and_then(|v| v.as_str());
                let artist = payload.get("artist").and_then(|v| v.as_str());
                let duration_played_ms = payload
                    .get("duration_played_ms")
                    .and_then(|v| v.as_i64())
                    .unwrap_or(0);
                let played_at_ms = payload.get("played_at_ms").and_then(|v| v.as_i64());
                self.db.lock().record_play(
                    track_id,
                    title,
                    artist,
                    duration_played_ms,
                    played_at_ms,
                )?;
                push_session_recent(&mut self.session_recent_ids.lock(), track_id);
                Ok(json!({ "recorded": true }))
            }
            "record_shuffle_visit" => {
                let track_id = require_str(payload, "track_id")?;
                let mut recent = self.session_recent_ids.lock();
                push_session_recent(&mut recent, track_id);
                Ok(json!({
                    "recorded": true,
                    "session_recent_count": recent.len()
                }))
            }
            "reset_shuffle_cooldown" => {
                self.session_recent_ids.lock().clear();
                Ok(json!({ "reset": true }))
            }
            "smart_shuffle" => {
                let candidates: Vec<ShuffleCandidate> = if let Some(arr) = payload.get("tracks") {
                    serde_json::from_value(arr.clone())
                        .map_err(|e| format!("invalid smart_shuffle tracks array: {e}"))?
                } else {
                    self.db
                        .lock()
                        .list_tracks(1_000_000, 0)?
                        .into_iter()
                        .map(|t| ShuffleCandidate {
                            id: t.id,
                            artist: t.artist,
                        })
                        .collect()
                };
                let pin_track_id = payload.get("pin_track_id").and_then(|v| v.as_str());
                let extra_recent: Vec<String> = payload
                    .get("recent_ids")
                    .and_then(|v| serde_json::from_value(v.clone()).ok())
                    .unwrap_or_default();
                let db_recent = self
                    .db
                    .lock()
                    .recent_play_history_ids(MAX_SESSION_RECENT_IDS)?;
                let session_recent = self.session_recent_ids.lock().clone();
                let merged_recent = merge_recent_ids(&session_recent, &db_recent, &extra_recent);
                let res = smart_shuffle(&candidates, &merged_recent, pin_track_id);
                Ok(serde_json::to_value(res).map_err(|e| e.to_string())?)
            }
            "recently_played" => {
                let limit = payload.get("limit").and_then(|v| v.as_u64()).unwrap_or(25) as usize;
                let tracks = self.db.lock().recently_played(limit)?;
                Ok(serde_json::to_value(tracks).map_err(|e| e.to_string())?)
            }
            "smart_mixes" => {
                let mixes = self.db.lock().smart_mixes()?;
                Ok(serde_json::to_value(mixes).map_err(|e| e.to_string())?)
            }

            // --- Playlists ---
            "create_playlist" => {
                let name = require_str(payload, "name")?;
                let description = payload
                    .get("description")
                    .and_then(|v| v.as_str())
                    .unwrap_or("");
                let pl = self.db.lock().create_playlist(name, description)?;
                Ok(serde_json::to_value(pl).map_err(|e| e.to_string())?)
            }
            "list_playlists" => {
                let playlists = self.db.lock().list_playlists()?;
                Ok(serde_json::to_value(playlists).map_err(|e| e.to_string())?)
            }
            "add_track_to_playlist" => {
                let playlist_id = require_str(payload, "playlist_id")?;
                let track_id = require_str(payload, "track_id")?;
                self.db.lock().add_track_to_playlist(playlist_id, track_id)?;
                Ok(json!({ "added": true }))
            }
            "playlist_tracks" => {
                let playlist_id = require_str(payload, "playlist_id")?;
                let tracks = self.db.lock().playlist_tracks(playlist_id)?;
                Ok(serde_json::to_value(tracks).map_err(|e| e.to_string())?)
            }
            "remove_track_from_playlist" => {
                let playlist_id = require_str(payload, "playlist_id")?;
                let track_id = require_str(payload, "track_id")?;
                self.db.lock().remove_track_from_playlist(playlist_id, track_id)?;
                Ok(json!({ "removed": true }))
            }
            "rename_playlist" => {
                let playlist_id = require_str(payload, "playlist_id")?;
                let name = require_str(payload, "name")?;
                self.db.lock().rename_playlist(playlist_id, name)?;
                Ok(json!({ "renamed": true }))
            }
            "delete_playlist" => {
                let playlist_id = require_str(payload, "playlist_id")?;
                self.db.lock().delete_playlist(playlist_id)?;
                Ok(json!({ "deleted": true }))
            }

            // --- Settings ---
            "get_setting" => {
                let key = require_str(payload, "key")?;
                let value = self.db.lock().get_setting(key)?;
                Ok(json!({ "key": key, "value": value }))
            }
            "set_setting" => {
                let key = require_str(payload, "key")?;
                let value = require_str(payload, "value")?;
                self.db.lock().set_setting(key, value)?;
                match key {
                    "spotify_web_tokens_v1" => {
                        discovery::clear_provider_cache("spotify");
                        motion_art::clear_motion_cache();
                    }
                    "spotify_cookie" => {
                        discovery::clear_persistent_provider_cache(&self.db.lock(), "spotify");
                        motion_art::clear_motion_cache();
                    }
                    "lastfm_api_key" | "lastfm_username" | "lastfm_session_key" => {
                        discovery::clear_persistent_provider_cache(&self.db.lock(), "lastfm");
                    }
                    "lb_token" | "lb_username" => {
                        discovery::clear_persistent_provider_cache(&self.db.lock(), "listenbrainz");
                    }
                    "ytm_cookies_json" => {
                        discovery::clear_persistent_provider_cache(&self.db.lock(), "youtube");
                    }
                    "motion_covers_enabled" | "motion_cover_sources" | "motion_spotify_first" => {
                        motion_art::clear_motion_cache();
                    }
                    _ => {}
                }
                Ok(json!({ "key": key, "value": value }))
            }

            // --- Honest Audio Quality & Signal Path ---
            "classify_quality" => {
                let codec = payload
                    .get("codec")
                    .and_then(|v| v.as_str())
                    .unwrap_or("unknown");
                let sample_rate_hz = payload
                    .get("sample_rate_hz")
                    .and_then(|v| v.as_u64())
                    .map(|v| v as u32);
                let bit_depth = payload
                    .get("bit_depth")
                    .and_then(|v| v.as_u64())
                    .map(|v| v as u16);
                let bitrate_kbps = payload
                    .get("bitrate_kbps")
                    .and_then(|v| v.as_u64())
                    .map(|v| v as u32);
                let tier = classify_quality(codec, sample_rate_hz, bit_depth, bitrate_kbps);
                Ok(json!({
                    "tier": tier,
                    "label": tier.label()
                }))
            }
            "evaluate_signal_path" => {
                let input: SignalPathInput = serde_json::from_value(payload.clone())
                    .map_err(|e| format!("invalid signal_path input: {e}"))?;
                let verdict = evaluate_signal_path(&input);
                Ok(serde_json::to_value(verdict).map_err(|e| e.to_string())?)
            }

            // --- EQ & Recap ---
            "eq_catalog" => Ok(serde_json::to_value(eq_catalog()).map_err(|e| e.to_string())?),
            "recap_stats" => {
                let top_limit = payload
                    .get("top_limit")
                    .and_then(|v| v.as_u64())
                    .unwrap_or(5) as usize;
                let stats = compute_recap(&self.db.lock(), top_limit)?;
                Ok(serde_json::to_value(stats).map_err(|e| e.to_string())?)
            }
            "recap_summary" => {
                let top_limit = payload
                    .get("top_limit")
                    .and_then(|v| v.as_u64())
                    .unwrap_or(5) as usize;
                let summary = recap::compute_recap_summary(&self.db.lock(), top_limit)?;
                Ok(serde_json::to_value(summary).map_err(|e| e.to_string())?)
            }

            // --- Lyrics ---
            "parse_lyrics" => {
                let raw = require_str(payload, "raw")?;
                let provider = payload
                    .get("provider")
                    .and_then(|v| v.as_str())
                    .unwrap_or("local");
                let doc = parse_auto(raw, provider);
                Ok(serde_json::to_value(doc).map_err(|e| e.to_string())?)
            }
            "fetch_lyrics" => {
                let artist = require_str(payload, "artist")?;
                let title = require_str(payload, "title")?;
                let album = payload.get("album").and_then(|v| v.as_str());
                let duration_sec = payload.get("duration_sec").and_then(|v| v.as_u64());
                let allow_network = payload
                    .get("allow_network")
                    .and_then(|v| v.as_bool())
                    .unwrap_or(false);
                let key = lyrics::lyrics_cache_key(artist, title, album);
                let cached = self.db.lock().get_cached_lyrics(&key)?;
                if let Some((provider, format, raw)) = cached {
                    let doc = if format == "ttml" {
                        lyrics::parse_ttml(&raw, &provider)
                    } else if format == "lrc" {
                        lyrics::parse_lrc(&raw, &provider)
                    } else {
                        parse_auto(&raw, &provider)
                    };
                    return serde_json::to_value(Some(doc)).map_err(|e| e.to_string());
                }
                if !allow_network {
                    return serde_json::to_value(Option::<LyricsDocument>::None).map_err(|e| e.to_string());
                }
                let fetched = lyrics::fetch_lyrics_network(artist, title, album, duration_sec, "auto");
                let doc = if let Some((prov, raw, fmt, doc)) = fetched {
                    let _ = self.db.lock().put_cached_lyrics(&key, &prov, &fmt, &raw);
                    Some(doc)
                } else {
                    None
                };
                Ok(serde_json::to_value(doc).map_err(|e| e.to_string())?)
            }
            "find_active_lyric" => {
                let doc: LyricsDocument = serde_json::from_value(
                    payload
                        .get("document")
                        .cloned()
                        .ok_or_else(|| "missing document".to_string())?,
                )
                .map_err(|e| format!("invalid lyrics document: {e}"))?;
                let position_ms = payload
                    .get("position_ms")
                    .and_then(|v| v.as_i64())
                    .unwrap_or(0);
                let cursor = find_active_lyric(&doc, position_ms);
                Ok(serde_json::to_value(cursor).map_err(|e| e.to_string())?)
            }

            // --- Lokal Link v2 Discovery, Remote & Seamless Handoff ---
            "link_start_discovery" => {
                let started = self.discovery.start()?;
                Ok(json!({ "running": started, "udp_port": link_client::LOKAL_LINK_UDP_PORT }))
            }
            "link_stop_discovery" => {
                self.discovery.stop();
                Ok(json!({ "running": false }))
            }
            "link_discovered_devices" => {
                let devices = self.discovery.list_devices();
                Ok(json!({
                    "running": self.discovery.is_running(),
                    "devices": devices
                }))
            }
            "link_info" => {
                let base_url = require_str(payload, "base_url")?;
                let pin = payload.get("pin").and_then(|v| v.as_str());
                self.http.get_info(base_url, pin)
            }
            "link_state" => {
                let base_url = require_str(payload, "base_url")?;
                let pin = payload.get("pin").and_then(|v| v.as_str());
                self.http.get_state(base_url, pin)
            }
            "link_devices" => {
                let base_url = require_str(payload, "base_url")?;
                let pin = payload.get("pin").and_then(|v| v.as_str());
                self.http.get_devices(base_url, pin)
            }
            "link_queue" => {
                let base_url = require_str(payload, "base_url")?;
                let pin = payload.get("pin").and_then(|v| v.as_str());
                self.http.get_queue(base_url, pin)
            }
            "link_lyrics" => {
                let base_url = require_str(payload, "base_url")?;
                let pin = payload.get("pin").and_then(|v| v.as_str());
                self.http.get_lyrics(base_url, pin)
            }
            "link_library" => {
                let base_url = require_str(payload, "base_url")?;
                let pin = payload.get("pin").and_then(|v| v.as_str());
                let query = payload.get("query").and_then(|v| v.as_str()).unwrap_or("");
                self.http.search_library(base_url, pin, query)
            }
            "link_register_device" => {
                let base_url = require_str(payload, "base_url")?;
                let pin = payload.get("pin").and_then(|v| v.as_str());
                let device_id = require_str(payload, "device_id")?;
                let device_name = require_str(payload, "device_name")?;
                let platform = payload
                    .get("platform")
                    .and_then(|v| v.as_str())
                    .unwrap_or("mobile");
                self.http
                    .register_device(base_url, pin, device_id, device_name, platform)
            }
            "link_command" => {
                let base_url = require_str(payload, "base_url")?;
                let pin = payload.get("pin").and_then(|v| v.as_str());
                let command = require_str(payload, "command")?;
                let args = payload.get("args").cloned();
                self.http.send_command(base_url, pin, command, args)
            }
            "link_handoff_pull" => {
                let base_url = require_str(payload, "base_url")?;
                let pin = payload.get("pin").and_then(|v| v.as_str());
                let resp = self.http.handoff_pull(base_url, pin)?;
                Ok(serde_json::to_value(resp).map_err(|e| e.to_string())?)
            }
            "link_handoff_push" => {
                let base_url = require_str(payload, "base_url")?;
                let pin = payload.get("pin").and_then(|v| v.as_str());
                let req = HandoffPushRequest {
                    track_id: require_str(payload, "track_id")?.to_string(),
                    title: payload
                        .get("title")
                        .and_then(|v| v.as_str())
                        .unwrap_or("")
                        .to_string(),
                    artist: payload
                        .get("artist")
                        .and_then(|v| v.as_str())
                        .unwrap_or("")
                        .to_string(),
                    position_ms: payload
                        .get("position_ms")
                        .and_then(|v| v.as_i64())
                        .unwrap_or(0),
                    play: payload.get("play").and_then(|v| v.as_bool()).unwrap_or(true),
                };
                self.http.handoff_push(base_url, pin, &req)
            }

            // --- Real Accounts & Scrobbling ---
            "accounts_status" => {
                let st = accounts::accounts_status(&self.db.lock())?;
                serde_json::to_value(st).map_err(|e| e.to_string())
            }
            "accounts_export_bundle" => accounts::accounts_export_bundle(&self.db.lock()),
            "accounts_import_bundle" => {
                let raw = require_str(payload, "bundle_json")?;
                accounts::accounts_import_bundle(&self.db.lock(), raw)
            }
            "fetch_apple_artist_visuals" => {
                let artist_name = require_str(payload, "artist")?;
                let known_titles: Vec<String> = payload
                    .get("known_titles")
                    .and_then(|v| serde_json::from_value(v.clone()).ok())
                    .unwrap_or_default();
                let force_refresh = payload
                    .get("refresh")
                    .and_then(|v| v.as_bool())
                    .unwrap_or(false);
                let cache_key = format!("apple_visuals_v1:{}", catalogue::normalize_key(artist_name));
                if !force_refresh {
                    if let Some(cached) = catalogue::read_db_cached::<catalogue::AppleArtistVisuals>(
                        &self.db.lock(),
                        &cache_key,
                        catalogue::VISUALS_TTL_MS,
                    ) {
                        return serde_json::to_value(Some(cached)).map_err(|e| e.to_string());
                    }
                }
                let vis = catalogue::fetch_apple_artist_visuals_network(artist_name, &known_titles)?;
                if let Some(ref v) = vis {
                    catalogue::write_db_cached(&self.db.lock(), &cache_key, v);
                }
                serde_json::to_value(vis).map_err(|e| e.to_string())
            }
            "fetch_online_artist_page" => {
                let artist_name = require_str(payload, "artist")?;
                let apple_artist_id = payload.get("apple_artist_id").and_then(|v| v.as_str());
                let force_refresh = payload
                    .get("refresh")
                    .and_then(|v| v.as_bool())
                    .unwrap_or(false);
                let cache_key = format!("artist_page_v1:{}", catalogue::normalize_key(artist_name));
                let lastfm_key = {
                    let db = self.db.lock();
                    if !force_refresh {
                        if let Some(cached) = catalogue::read_db_cached::<catalogue::OnlineArtistPage>(
                            &db,
                            &cache_key,
                            catalogue::CACHE_TTL_MS,
                        ) {
                            return serde_json::to_value(cached).map_err(|e| e.to_string());
                        }
                    }
                    db.get_setting("lastfm_api_key").ok().flatten()
                };
                let page = catalogue::fetch_online_artist_page_network(
                    artist_name,
                    apple_artist_id,
                    lastfm_key.as_deref(),
                )?;
                if !page.top_songs.is_empty() || !page.albums.is_empty() || page.hero_url.is_some() {
                    catalogue::write_db_cached(&self.db.lock(), &cache_key, &page);
                }
                serde_json::to_value(page).map_err(|e| e.to_string())
            }
            "fetch_online_album_page" => {
                let title = require_str(payload, "title")?;
                let artist = payload.get("artist").and_then(|v| v.as_str()).unwrap_or("");
                let collection_id = payload.get("collection_id").and_then(|v| v.as_str());
                let force_refresh = payload
                    .get("refresh")
                    .and_then(|v| v.as_bool())
                    .unwrap_or(false);
                let cache_key = format!(
                    "album_page_v2:{}:{}",
                    catalogue::normalize_key(artist),
                    catalogue::normalize_key(title)
                );
                if !force_refresh {
                    if let Some(cached) = catalogue::read_db_cached::<catalogue::OnlineAlbumPage>(
                        &self.db.lock(),
                        &cache_key,
                        catalogue::CACHE_TTL_MS,
                    ) {
                        return serde_json::to_value(cached).map_err(|e| e.to_string());
                    }
                }
                let page = catalogue::fetch_online_album_page_network(title, artist, collection_id)?;
                if !page.tracks.is_empty() {
                    catalogue::write_db_cached(&self.db.lock(), &cache_key, &page);
                }
                serde_json::to_value(page).map_err(|e| e.to_string())
            }
            "find_music_video" => {
                let track_id = payload.get("track_id").and_then(|v| v.as_str()).unwrap_or("");
                let artist = payload.get("artist").and_then(|v| v.as_str()).unwrap_or("");
                let title = require_str(payload, "title")?;
                let duration_ms = payload.get("duration_ms").and_then(|v| v.as_i64()).unwrap_or(0);
                let force = payload.get("force").and_then(|v| v.as_bool()).unwrap_or(false);
                let res = music_video::find_music_video(
                    &self.db.lock(),
                    track_id,
                    artist,
                    title,
                    duration_ms,
                    force,
                )?;
                serde_json::to_value(res).map_err(|e| e.to_string())
            }
            "get_cached_music_video" => {
                let track_id = require_str(payload, "track_id")?;
                let cached = self.db.lock().get_music_video_match(track_id)?;
                let video_id = cached.filter(|s| !s.is_empty());
                let thumbnail_url = video_id.as_deref().map(music_video::thumbnail_url_for);
                Ok(json!({
                    "video_id": video_id,
                    "thumbnail_url": thumbnail_url,
                    "cached": true
                }))
            }
            "list_cached_music_videos" => {
                let pairs = self.db.lock().list_music_video_matches()?;
                let items: Vec<Value> = pairs
                    .into_iter()
                    .map(|(track_id, video_id)| {
                        let thumb = music_video::thumbnail_url_for(&video_id);
                        json!({
                            "track_id": track_id,
                            "video_id": video_id,
                            "thumbnail_url": thumb
                        })
                    })
                    .collect();
                Ok(json!({ "items": items }))
            }
            "fetch_lyrics_provider" => {
                let artist = require_str(payload, "artist")?;
                let title = require_str(payload, "title")?;
                let album = payload.get("album").and_then(|v| v.as_str());
                let duration_sec = payload.get("duration_sec").and_then(|v| v.as_u64());
                let provider = payload.get("provider").and_then(|v| v.as_str()).unwrap_or("auto");
                let force_refresh = payload
                    .get("force_refresh")
                    .and_then(|v| v.as_bool())
                    .unwrap_or(true);
                let key = lyrics::lyrics_cache_key(artist, title, album);
                let wanted = provider.trim().to_ascii_lowercase();
                let existing = self.db.lock().get_cached_lyrics(&key)?;
                if !force_refresh && wanted == "auto" {
                    if let Some((prov, format, raw)) = existing {
                        let doc = if format == "ttml" {
                            lyrics::parse_ttml(&raw, &prov)
                        } else if format == "lrc" {
                            lyrics::parse_lrc(&raw, &prov)
                        } else {
                            parse_auto(&raw, &prov)
                        };
                        return Ok(json!({ "document": doc }));
                    }
                }
                let doc = if let Some((prov, raw, fmt, doc)) =
                    lyrics::fetch_lyrics_network(artist, title, album, duration_sec, &wanted)
                {
                    let _ = self.db.lock().put_cached_lyrics(&key, &prov, &fmt, &raw);
                    Some(doc)
                } else {
                    existing.map(|(prov, format, raw)| {
                        if format == "ttml" {
                            lyrics::parse_ttml(&raw, &prov)
                        } else if format == "lrc" {
                            lyrics::parse_lrc(&raw, &prov)
                        } else {
                            parse_auto(&raw, &prov)
                        }
                    })
                };
                Ok(json!({ "document": doc }))
            }
            "search_lyrics_online" => {
                let query = payload.get("query").and_then(|v| v.as_str()).unwrap_or("");
                let artist = payload.get("artist").and_then(|v| v.as_str());
                let title = payload.get("title").and_then(|v| v.as_str());
                let results = lyrics::search_lyrics_online(query, artist, title)?;
                serde_json::to_value(results).map_err(|e| e.to_string())
            }
            "apply_lyrics_candidate" => {
                let artist = require_str(payload, "artist")?;
                let title = require_str(payload, "title")?;
                let album = payload.get("album").and_then(|v| v.as_str());
                let provider = payload.get("provider").and_then(|v| v.as_str()).unwrap_or("lrclib");
                let format = payload.get("format").and_then(|v| v.as_str()).unwrap_or("lrc");
                let raw = require_str(payload, "raw")?;
                let doc = lyrics::save_lyrics_cache(
                    &self.db.lock(),
                    artist,
                    title,
                    album,
                    provider,
                    format,
                    raw,
                )?;
                Ok(json!({ "document": doc }))
            }
            "lb_connect" => {
                let token = require_str(payload, "token")?;
                accounts::connect_listenbrainz(&self.db.lock(), token)
            }
            "lb_disconnect" => accounts::disconnect_listenbrainz(&self.db.lock()),
            "lastfm_save_keys" => {
                let api_key = require_str(payload, "api_key")?;
                let shared_secret = require_str(payload, "shared_secret")?;
                accounts::save_lastfm_api_keys(&self.db.lock(), api_key, shared_secret)
            }
            "lastfm_request_token" => accounts::lastfm_request_auth_token(&self.db.lock()),
            "lastfm_exchange_session" => {
                let token = payload.get("token").and_then(|v| v.as_str());
                accounts::lastfm_exchange_session(&self.db.lock(), token)
            }
            "lastfm_disconnect" => accounts::disconnect_lastfm(&self.db.lock()),
            "spotify_save_session" => {
                let cookie = require_str(payload, "cookie")?;
                let username = payload.get("username").and_then(|v| v.as_str());
                let auto_update = payload.get("auto_update_playlists").and_then(|v| v.as_bool());
                let sync_likes = payload.get("sync_likes").and_then(|v| v.as_bool());
                accounts::spotify_save_session(
                    &self.db.lock(),
                    cookie,
                    username,
                    auto_update,
                    sync_likes,
                )
            }
            "spotify_update_flags" => {
                let auto_update = payload.get("auto_update_playlists").and_then(|v| v.as_bool());
                let sync_likes = payload.get("sync_likes").and_then(|v| v.as_bool());
                accounts::spotify_update_flags(&self.db.lock(), auto_update, sync_likes)
            }
            "spotify_disconnect" => accounts::spotify_disconnect(&self.db.lock()),
            "ytm_save_session" => {
                let cookies_json = require_str(payload, "cookies_json")?;
                let visitor_data = payload.get("visitor_data").and_then(|v| v.as_str());
                let client_version = payload.get("client_version").and_then(|v| v.as_str());
                let username = payload.get("username").and_then(|v| v.as_str());
                accounts::ytm_save_session(
                    &self.db.lock(),
                    cookies_json,
                    visitor_data,
                    client_version,
                    username,
                )
            }
            "ytm_disconnect" => accounts::ytm_disconnect(&self.db.lock()),
            "ytm_get_session" => sources::ytm_get_session(&self.db.lock()),
            "ytm_resolve_stream" => {
                let vid = require_str(payload, "video_id")?;
                let prefer_mp4_only = payload.get("prefer_mp4_only").and_then(|v| v.as_bool()).unwrap_or(false);
                sources::ytm_resolve_stream(&self.db.lock(), vid, prefer_mp4_only)
            }
            "scrobble_event" => {
                let title = require_str(payload, "title")?;
                let artist = require_str(payload, "artist")?;
                let album = payload.get("album").and_then(|v| v.as_str()).unwrap_or("");
                let duration_ms = payload.get("duration_ms").and_then(|v| v.as_i64()).unwrap_or(0);
                let now_playing = payload.get("now_playing").and_then(|v| v.as_bool()).unwrap_or(false);
                let ts = payload.get("timestamp_sec").and_then(|v| v.as_i64());
                accounts::scrobble_event(
                    &self.db.lock(),
                    title,
                    artist,
                    album,
                    duration_ms,
                    now_playing,
                    ts,
                )
            }

            // --- Online Sources, HTTP Add-ons, Network Servers & Radio ---
            "sources_get_config" => {
                let cfg = sources::sources_get_config(&self.db.lock())?;
                serde_json::to_value(cfg).map_err(|e| e.to_string())
            }
            "sources_update_config" => {
                let cfg = sources::sources_update_config(&self.db.lock(), payload)?;
                serde_json::to_value(cfg).map_err(|e| e.to_string())
            }
            "kouzu_set_key" => {
                let key = payload.get("api_key").and_then(|v| v.as_str()).unwrap_or("");
                sources::kouzu_set_key(&self.db.lock(), key)
            }
            "kouzu_check_usage" => sources::kouzu_check_usage(&self.db.lock()),
            "http_addons_list" => {
                let list = self.db.lock().list_http_addons()?;
                serde_json::to_value(list).map_err(|e| e.to_string())
            }
            "http_addon_add" => {
                let url = require_str(payload, "url")?;
                let signing_key = payload.get("signing_key").and_then(|v| v.as_str()).unwrap_or("");
                let rec = sources::http_addon_add(&self.db.lock(), url, signing_key)?;
                serde_json::to_value(rec).map_err(|e| e.to_string())
            }
            "http_addon_toggle" => {
                let id = require_str(payload, "id")?;
                let enabled = payload.get("enabled").and_then(|v| v.as_bool()).unwrap_or(true);
                self.db.lock().set_http_addon_enabled(id, enabled)?;
                Ok(json!({ "ok": true }))
            }
            "http_addon_delete" => {
                let id = require_str(payload, "id")?;
                self.db.lock().delete_http_addon(id)?;
                Ok(json!({ "ok": true }))
            }
            "online_search_all" => {
                let query = payload.get("query").and_then(|v| v.as_str()).unwrap_or("");
                let limit = payload.get("limit").and_then(|v| v.as_u64()).unwrap_or(15) as usize;
                let source_filter = payload.get("source").and_then(|v| v.as_str());
                sources::online_search_all(&self.db.lock(), query, limit, source_filter)
            }
            "soundcloud_resolve_stream" => {
                let url = require_str(payload, "transcoding_url")?;
                let stream = sources::soundcloud_resolve_stream(url)?;
                Ok(json!({ "stream_url": stream }))
            }
            "soundcloud_resolve_track" => {
                let tid = payload.get("track_id").and_then(|v| v.as_str()).unwrap_or("");
                let hint = payload.get("transcoding_url").and_then(|v| v.as_str());
                let allow_ogg = payload.get("allow_ogg_hls").and_then(|v| v.as_bool()).unwrap_or(true);
                sources::soundcloud_resolve_track(tid, hint, allow_ogg)
            }
            "kouzu_resolve_stream" => {
                let vid = require_str(payload, "video_id")?;
                let prefer_saver = payload.get("prefer_saver").and_then(|v| v.as_bool()).unwrap_or(false);
                sources::kouzu_resolve_stream(&self.db.lock(), vid, prefer_saver)
            }
            "monochrome_resolve_stream" => {
                let tid = require_str(payload, "track_id")?;
                sources::monochrome_resolve_stream(tid)
            }
            "http_addon_resolve_stream" => {
                let addon_id = require_str(payload, "addon_id")?;
                let track_id = require_str(payload, "track_id")?;
                let cache_dir = payload.get("cache_dir").and_then(|v| v.as_str());
                sources::http_addon_resolve_stream(&self.db.lock(), addon_id, track_id, cache_dir)
            }
            "network_servers_list" => {
                let list = self.db.lock().list_network_servers()?;
                serde_json::to_value(list).map_err(|e| e.to_string())
            }
            "network_server_save" => {
                let id = payload.get("id").and_then(|v| v.as_str());
                let label = require_str(payload, "label")?;
                let protocol = require_str(payload, "protocol")?;
                let base_url = require_str(payload, "base_url")?;
                let username = payload.get("username").and_then(|v| v.as_str()).unwrap_or("");
                let password = payload.get("password").and_then(|v| v.as_str()).unwrap_or("");
                let rec = sources::network_server_save(
                    &self.db.lock(),
                    id,
                    label,
                    protocol,
                    base_url,
                    username,
                    password,
                )?;
                serde_json::to_value(rec).map_err(|e| e.to_string())
            }
            "network_server_test" => {
                let id = require_str(payload, "id")?;
                sources::network_server_test(&self.db.lock(), id)
            }
            "network_server_sync" => {
                let id = require_str(payload, "id")?;
                sources::network_server_sync(&mut self.db.lock(), id)
            }
            "network_server_delete" => {
                let id = require_str(payload, "id")?;
                self.db.lock().delete_network_server(id)?;
                Ok(json!({ "ok": true }))
            }
            "radio_search" => {
                let query = payload.get("query").and_then(|v| v.as_str()).unwrap_or("");
                let country_code = payload.get("country_code").and_then(|v| v.as_str()).unwrap_or("");
                let tag = payload.get("tag").and_then(|v| v.as_str()).unwrap_or("");
                let offset = payload.get("offset").and_then(|v| v.as_u64()).unwrap_or(0) as usize;
                let limit = payload.get("limit").and_then(|v| v.as_u64()).unwrap_or(60) as usize;
                let lossless_only = payload.get("lossless_only").and_then(|v| v.as_bool()).unwrap_or(false);
                let stations = sources::radio_search_filtered(query, country_code, tag, offset, limit, lossless_only)?;
                serde_json::to_value(stations).map_err(|e| e.to_string())
            }
            "radio_favorites_list" => {
                let favs = sources::radio_favorites_list(&self.db.lock())?;
                serde_json::to_value(favs).map_err(|e| e.to_string())
            }
            "radio_favorite_toggle" => {
                let st_val = payload.get("station").unwrap_or(payload);
                let station: sources::RadioStation = serde_json::from_value(st_val.clone())
                    .map_err(|e| format!("Invalid radio station payload: {e}"))?;
                let favs = sources::radio_favorite_toggle(&self.db.lock(), station)?;
                serde_json::to_value(favs).map_err(|e| e.to_string())
            }
            "radio_now_playing" => {
                let url = payload.get("url").and_then(|v| v.as_str()).unwrap_or("");
                let icy_title = payload.get("icy_title").and_then(|v| v.as_str());
                let np = sources::radio_now_playing(url, icy_title);
                serde_json::to_value(np).map_err(|e| e.to_string())
            }
            "discovery_fetch" => {
                let provider = require_str(payload, "provider")?;
                let force = payload.get("force_refresh").and_then(|v| v.as_bool()).unwrap_or(false);
                let sp_access = payload.get("spotify_access_token").and_then(|v| v.as_str());
                let sp_client = payload.get("spotify_client_token").and_then(|v| v.as_str());
                let sp_hashes = payload.get("spotify_hashes");
                let feed = discovery::fetch_discovery_feed(
                    &self.db.lock(),
                    provider,
                    force,
                    sp_access,
                    sp_client,
                    sp_hashes,
                );
                serde_json::to_value(feed).map_err(|e| e.to_string())
            }
            "motion_cover_resolve" => {
                let title = payload.get("title").and_then(|v| v.as_str()).unwrap_or("");
                let artist = payload.get("artist").and_then(|v| v.as_str()).unwrap_or("");
                let album = payload.get("album").and_then(|v| v.as_str()).unwrap_or("");
                let sp_access = payload.get("spotify_access_token").and_then(|v| v.as_str());
                let sp_client = payload.get("spotify_client_token").and_then(|v| v.as_str());
                let sp_canvas_h = payload.get("spotify_canvas_hash").and_then(|v| v.as_str());
                let sp_search_h = payload.get("spotify_search_hash").and_then(|v| v.as_str());
                let offline_dir = payload.get("offline_dir").and_then(|v| v.as_str());
                let res = motion_art::resolve_motion_cover(
                    &self.db.lock(),
                    title,
                    artist,
                    album,
                    sp_access,
                    sp_client,
                    sp_canvas_h,
                    sp_search_h,
                    offline_dir,
                );
                serde_json::to_value(res).map_err(|e| e.to_string())
            }
            "import_flutter_motion_cache" => {
                let offline_dir = require_str(payload, "offline_dir")?;
                let count = motion_art::import_flutter_motion_cache(&self.db.lock(), offline_dir);
                Ok(json!({ "imported": count }))
            }
            "artist_portrait_resolve" => {
                let artist = require_str(payload, "artist")?;
                let cache_key = format!("portrait_v1:{}", catalogue::normalize_key(artist));
                let cached = self.db.lock().get_setting(&cache_key).ok().flatten();
                if let Some(val) = cached {
                    let url = if val == "NONE" { None } else { Some(val) };
                    return Ok(json!({ "url": url }));
                }
                let fetched = catalogue::fetch_artist_portrait_network(artist);
                let store = fetched.as_deref().unwrap_or("NONE");
                let _ = self.db.lock().set_setting(&cache_key, store);
                Ok(json!({ "url": fetched }))
            }
            "play_history_list" => {
                let limit = payload.get("limit").and_then(|v| v.as_u64()).unwrap_or(500) as usize;
                let offset = payload.get("offset").and_then(|v| v.as_u64()).unwrap_or(0) as usize;
                let entries = self.db.lock().play_history_list(limit, offset)?;
                serde_json::to_value(entries).map_err(|e| e.to_string())
            }
            "import_play_history" => {
                let entries: Vec<db::PlayHistoryImportEntry> = serde_json::from_value(
                    payload.get("entries").cloned().unwrap_or(Value::Array(vec![])),
                )
                .map_err(|e| format!("Invalid play history entries: {e}"))?;
                let imported = self.db.lock().import_play_history_batch(&entries)?;
                Ok(json!({ "imported": imported }))
            }
            "import_flutter_isar" => {
                let path = require_str(payload, "path")?;
                isar_import::import_flutter_isar_history(&mut self.db.lock(), path)
            }
            "import_flutter_playlists" => {
                let playlists_json = payload.get("playlists_json").and_then(|v| v.as_str()).unwrap_or("[]");
                let isar_path = payload.get("isar_path").and_then(|v| v.as_str()).filter(|s| !s.is_empty());
                let backup_songs_json = payload.get("backup_songs_json").and_then(|v| v.as_str()).filter(|s| !s.is_empty());
                isar_import::import_flutter_playlists(&mut self.db.lock(), playlists_json, isar_path, backup_songs_json)
            }

            // --- Sonos & DLNA/UPnP Casting + Embedded LAN HTTP Server ---
            "cast_dlna_discover" => {
                let timeout_ms = payload.get("timeout_ms").and_then(|v| v.as_u64()).unwrap_or(3500);
                let devices = cast_dlna::dlna_discover(timeout_ms)?;
                serde_json::to_value(devices).map_err(|e| e.to_string())
            }
            "cast_dlna_resolve_coordinator" => {
                let dev = cast_dlna::handle_json_device(
                    payload.get("device").unwrap_or(payload),
                )?;
                let resolved = cast_dlna::dlna_resolve_coordinator(&dev)?;
                serde_json::to_value(resolved).map_err(|e| e.to_string())
            }
            "cast_server_publish_file" => {
                let file_path = require_str(payload, "file_path")?;
                let filename = payload.get("filename").and_then(|v| v.as_str()).unwrap_or("audio.flac");
                let content_type = payload.get("content_type").and_then(|v| v.as_str()).unwrap_or("audio/flac");
                let url = cast_dlna::publish_file(file_path, filename, content_type)?;
                Ok(cast_dlna::server_url_json(url))
            }
            "cast_server_publish_relay" => {
                let remote_url = require_str(payload, "remote_url")?;
                let filename = payload.get("filename").and_then(|v| v.as_str()).unwrap_or("stream.mp3");
                let content_type = payload.get("content_type").and_then(|v| v.as_str()).unwrap_or("audio/mpeg");
                let headers: std::collections::HashMap<String, String> = payload
                    .get("headers")
                    .and_then(|v| serde_json::from_value(v.clone()).ok())
                    .unwrap_or_default();
                let url = cast_dlna::publish_relay(remote_url, filename, headers, content_type)?;
                Ok(cast_dlna::server_url_json(url))
            }
            "cast_dlna_load" => {
                let control_url = require_str(payload, "control_url")?;
                let media_url = require_str(payload, "media_url")?;
                let title = payload.get("title").and_then(|v| v.as_str()).unwrap_or("Unknown");
                let artist = payload.get("artist").and_then(|v| v.as_str()).unwrap_or("");
                let album = payload.get("album").and_then(|v| v.as_str()).unwrap_or("");
                let artwork = payload.get("artwork_url").and_then(|v| v.as_str());
                let content_type = payload.get("content_type").and_then(|v| v.as_str()).unwrap_or("audio/mpeg");
                let is_sonos = payload.get("is_sonos").and_then(|v| v.as_bool()).unwrap_or(false);
                let autoplay = payload.get("autoplay").and_then(|v| v.as_bool()).unwrap_or(true);
                cast_dlna::dlna_load(control_url, media_url, title, artist, album, artwork, content_type, is_sonos, autoplay)?;
                Ok(json!({ "ok": true }))
            }
            "cast_dlna_play" => {
                cast_dlna::dlna_play(require_str(payload, "control_url")?)?;
                Ok(json!({ "ok": true }))
            }
            "cast_dlna_pause" => {
                cast_dlna::dlna_pause(require_str(payload, "control_url")?)?;
                Ok(json!({ "ok": true }))
            }
            "cast_dlna_stop" => {
                cast_dlna::dlna_stop(require_str(payload, "control_url")?)?;
                Ok(json!({ "ok": true }))
            }
            "cast_dlna_seek" => {
                let pos = payload.get("position_ms").and_then(|v| v.as_i64()).unwrap_or(0);
                cast_dlna::dlna_seek(require_str(payload, "control_url")?, pos)?;
                Ok(json!({ "ok": true }))
            }
            "cast_dlna_get_position" => {
                let info = cast_dlna::dlna_get_position(require_str(payload, "control_url")?)?;
                serde_json::to_value(info).map_err(|e| e.to_string())
            }
            "cast_dlna_get_volume" => {
                let rc = payload.get("rendering_control_url").and_then(|v| v.as_str());
                let grc = payload.get("group_rendering_control_url").and_then(|v| v.as_str());
                let vol = cast_dlna::dlna_get_volume(rc, grc)?;
                Ok(json!({ "volume": vol }))
            }
            "cast_dlna_set_volume" => {
                let rc = payload.get("rendering_control_url").and_then(|v| v.as_str());
                let grc = payload.get("group_rendering_control_url").and_then(|v| v.as_str());
                let vol = payload.get("volume").and_then(|v| v.as_f64()).unwrap_or(0.5);
                cast_dlna::dlna_set_volume(rc, grc, vol)?;
                Ok(json!({ "ok": true }))
            }

            other => Err(format!("unknown operation: {other}")),
        }
    }
}

fn require_str<'a>(payload: &'a Value, key: &str) -> Result<&'a str, String> {
    payload
        .get(key)
        .and_then(|v| v.as_str())
        .filter(|s| !s.is_empty())
        .ok_or_else(|| format!("missing required string field '{key}'"))
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::ffi::{CStr, CString};

    #[test]
    fn sqlite_roundtrip_search_likes_playlists_and_mixes() {
        let core = LokalCore::open(":memory:").expect("open in-memory db");
        let upsert_cmd = json!({
            "op": "upsert_tracks",
            "payload": {
                "tracks": [
                    {
                        "id": "t1",
                        "title": "Midnight Signal",
                        "artist": "Kiasmos",
                        "album": "II",
                        "genre": "Electronic",
                        "duration_ms": 245000,
                        "uri": "file:///music/midnight_signal.flac",
                        "codec": "flac",
                        "sample_rate_hz": 96000,
                        "bit_depth": 24
                    },
                    {
                        "id": "t2",
                        "title": "Amber Drift",
                        "artist": "Nils Frahm",
                        "album": "All Melody",
                        "genre": "Ambient",
                        "duration_ms": 310000,
                        "uri": "file:///music/amber_drift.mp3",
                        "codec": "mp3",
                        "bitrate_kbps": 320
                    }
                ]
            }
        })
        .to_string();
        let resp: Value = serde_json::from_str(&core.dispatch(&upsert_cmd)).unwrap();
        assert_eq!(resp["ok"], true);
        assert_eq!(resp["data"]["upserted"], 2);

        // Search
        let search_resp: Value = serde_json::from_str(
            &core.dispatch(&json!({"op": "search_tracks", "payload": {"query": "Kiasmos"}}).to_string()),
        )
        .unwrap();
        assert_eq!(search_resp["ok"], true);
        let hits = search_resp["data"].as_array().unwrap();
        assert_eq!(hits.len(), 1);
        assert_eq!(hits[0]["quality_tier"], "Hi-Res Lossless");

        // Toggle like
        let like_resp: Value = serde_json::from_str(
            &core.dispatch(&json!({"op": "toggle_like", "payload": {"track_id": "t1"}}).to_string()),
        )
        .unwrap();
        assert_eq!(like_resp["data"]["liked"], true);

        // Playlist CRUD
        let pl_resp: Value = serde_json::from_str(
            &core.dispatch(&json!({"op": "create_playlist", "payload": {"name": "Late Night"}}).to_string()),
        )
        .unwrap();
        let pl_id = pl_resp["data"]["id"].as_str().unwrap().to_string();
        let add_resp: Value = serde_json::from_str(
            &core.dispatch(
                &json!({"op": "add_track_to_playlist", "payload": {"playlist_id": pl_id, "track_id": "t1"}})
                    .to_string(),
            ),
        )
        .unwrap();
        assert_eq!(add_resp["ok"], true);

        let pl_tracks: Value = serde_json::from_str(
            &core.dispatch(&json!({"op": "playlist_tracks", "payload": {"playlist_id": pl_id}}).to_string()),
        )
        .unwrap();
        assert_eq!(pl_tracks["data"].as_array().unwrap().len(), 1);

        // Smart mixes
        let mixes_resp: Value = serde_json::from_str(
            &core.dispatch(&json!({"op": "smart_mixes"}).to_string()),
        )
        .unwrap();
        assert!(mixes_resp["data"].as_array().unwrap().len() >= 2);
    }

    #[test]
    fn honest_signal_path_never_marks_os_mixed_or_dsp_as_bit_perfect() {
        // Android Media3 OS-mixed lossless file MUST NOT be bit-perfect.
        let android_media3 = evaluate_signal_path(&SignalPathInput {
            platform: "Android".to_string(),
            engine: "Media3 ExoPlayer".to_string(),
            codec: "flac".to_string(),
            sample_rate_hz: Some(96_000),
            bit_depth: Some(24),
            bitrate_kbps: None,
            os_mixed: true,
            exclusive_hardware_transport: false,
            eq_enabled: false,
            dsp_enabled: false,
            playback_speed: 1.0,
            output_route: Some("Android OS Mixer".to_string()),
        });
        assert!(!android_media3.is_bit_perfect);
        assert_eq!(android_media3.quality_tier, quality::AudioQualityTier::HiResLossless);
        assert!(android_media3.verdict_title.contains("Non-Bit-Perfect"));

        // iOS AVAudioSession mixed output MUST NOT be bit-perfect.
        let ios_av = evaluate_signal_path(&SignalPathInput {
            platform: "iOS".to_string(),
            engine: "AVFoundation AVPlayer".to_string(),
            codec: "alac".to_string(),
            sample_rate_hz: Some(44_100),
            bit_depth: Some(16),
            bitrate_kbps: None,
            os_mixed: true,
            exclusive_hardware_transport: false,
            eq_enabled: false,
            dsp_enabled: false,
            playback_speed: 1.0,
            output_route: Some("iOS CoreAudio Mixer".to_string()),
        });
        assert!(!ios_av.is_bit_perfect);
        assert_eq!(ios_av.quality_tier, quality::AudioQualityTier::Lossless);

        // Even with exclusive hardware transport, enabling EQ or speed != 1.0 MUST disable bit-perfect!
        let dsp_active = evaluate_signal_path(&SignalPathInput {
            platform: "Android".to_string(),
            engine: "USB Direct".to_string(),
            codec: "flac".to_string(),
            sample_rate_hz: Some(192_000),
            bit_depth: Some(24),
            bitrate_kbps: None,
            os_mixed: false,
            exclusive_hardware_transport: true,
            eq_enabled: true,
            dsp_enabled: true,
            playback_speed: 1.0,
            output_route: Some("USB DAC".to_string()),
        });
        assert!(!dsp_active.is_bit_perfect);
        assert!(dsp_active.verdict_title.contains("DSP"));
    }

    #[test]
    fn lyrics_lrc_enhanced_and_ttml_parsing_with_binary_search() {
        let enhanced = "\
[ar:Lokal]
[00:05.00] <00:05.00>Hello <00:05.50>obsidian <00:06.20>night
[00:10.00] <00:10.00>Pure <00:10.40>native <00:11.00>sound
";
        let doc = lyrics::parse_lrc(enhanced, "test");
        assert!(doc.synced);
        assert!(doc.word_synced);
        assert_eq!(doc.lines.len(), 3);
        assert!(doc.lines[0].is_gap);
        assert_eq!(doc.lines[0].end_ms, Some(5_000));
        assert_eq!(doc.lines[1].words.len(), 3);
        let cursor = find_active_lyric(&doc, 5_600);
        assert_eq!(cursor.line_index, Some(1));
        assert_eq!(cursor.word_index, Some(1));

        let ttml = r#"
<tt xmlns="http://www.w3.org/ns/ttml">
  <body><div>
    <p begin="00:00:02.000" end="00:00:04.500">
      <span begin="00:00:02.000" end="00:00:02.600">Glass</span>
      <span begin="00:00:02.600" end="00:00:04.000"> &amp; Chrome</span>
    </p>
  </div></body>
</tt>"#;
        let ttml_doc = lyrics::parse_ttml(ttml, "betterlyrics");
        assert!(ttml_doc.synced);
        assert!(ttml_doc.word_synced);
        assert_eq!(ttml_doc.lines.len(), 1);
        assert_eq!(ttml_doc.lines[0].text, "Glass & Chrome");
        let cur = find_active_lyric(&ttml_doc, 3_000);
        assert_eq!(cur.line_index, Some(0));
        assert_eq!(cur.word_index, Some(1));
    }

    #[test]
    fn eq_presets_and_recap_stats() {
        let catalog = eq::eq_catalog();
        assert_eq!(catalog.bands.len(), 10);
        assert_eq!(catalog.presets.len(), 7);
        for preset in &catalog.presets {
            assert_eq!(preset.gains_db.len(), 10);
        }

        let core = LokalCore::open(":memory:").unwrap();
        let db = core.db.lock();
        db.record_play("t1", Some("Track A"), Some("Artist One"), 180_000, Some(1_700_000_000_000))
            .unwrap();
        db.record_play("t1", Some("Track A"), Some("Artist One"), 180_000, Some(1_700_003_600_000))
            .unwrap();
        db.record_play("t2", Some("Track B"), Some("Artist Two"), 240_000, Some(1_700_007_200_000))
            .unwrap();
        let stats = recap::compute_recap(&db, 5).unwrap();
        assert_eq!(stats.total_plays, 3);
        assert!((stats.total_listening_minutes - 10.0).abs() < 0.01);
        assert_eq!(stats.top_artists[0].artist, "Artist One");
        assert_eq!(stats.top_tracks[0].play_count, 2);
        assert_eq!(stats.hourly_clock.len(), 24);
    }

    #[test]
    fn lokal_link_v2_beacon_and_handoff_parsing() {
        let beacon_json = json!({
            "proto": "lokal-link-v2",
            "id": "desktop-studio-1",
            "name": "Studio Mac",
            "platform": "darwin",
            "version": "1.1.0",
            "host": "0.0.0.0",
            "port": 47831,
            "playing": true,
            "title": "Midnight Signal",
            "artist": "Kiasmos",
            "position_ms": 42123,
            "duration_ms": 245000,
            "pin_required": true
        })
        .to_string();

        let dev = link_client::parse_discovery_beacon(&beacon_json, Some("192.168.1.42"))
            .expect("valid v2 beacon");
        assert_eq!(dev.host, "192.168.1.42");
        assert_eq!(dev.base_url, "http://192.168.1.42:47831");
        assert!(dev.pin_required);

        // Wrong protocol must be rejected
        assert!(
            link_client::parse_discovery_beacon(r#"{"proto":"other","id":"x","name":"x","platform":"x","version":"1","host":"1.2.3.4","port":1}"#, None)
                .is_none()
        );

        let pull_raw = json!({
            "track": {
                "id": "track-99",
                "title": "Midnight Signal",
                "artist": "Kiasmos",
                "album": "II",
                "duration_ms": 245000,
                "stream_url": "/api/stream/track-99",
                "artwork_url": "/api/artwork/track-99",
                "codec": "flac",
                "sample_rate_hz": 96000,
                "bit_depth": 24
            },
            "position_ms": 42123,
            "stream_url": "/api/stream/track-99",
            "artwork_url": "/api/artwork/track-99",
            "playing": true,
            "queue": [
                {
                    "id": "track-100",
                    "title": "Looped",
                    "artist": "Kiasmos",
                    "album": "Kiasmos",
                    "duration_ms": 300000,
                    "stream_url": "/api/stream/track-100"
                }
            ]
        });
        let pulled = link_client::parse_handoff_pull_response(
            &pull_raw,
            "http://192.168.1.42:47831",
            Some("123456"),
        )
        .expect("parse handoff pull");
        assert_eq!(pulled.position_ms, 42123);
        assert_eq!(
            pulled.stream_url.as_deref(),
            Some("http://192.168.1.42:47831/api/stream/track-99?pin=123456")
        );
        assert_eq!(pulled.queue.len(), 1);
        assert_eq!(
            pulled.queue[0].stream_url.as_deref(),
            Some("http://192.168.1.42:47831/api/stream/track-100?pin=123456")
        );
    }

    #[test]
    fn lokal_link_v2_desktop_110_flat_handoff_and_wire_compat() {
        // Verify POST /api/command always includes "cmd" alongside "command"
        let cmd_body = link_client::build_command_payload("seek", Some(json!({"position_ms": 42000})));
        assert_eq!(cmd_body["cmd"], "seek");
        assert_eq!(cmd_body["command"], "seek");
        assert_eq!(cmd_body["position_ms"], 42000);

        // Verify POST /api/devices/register includes BOTH "device_id" and "id"
        let reg_body = link_client::build_register_device_payload("phone-42", "Pixel 9 Pro", "android");
        assert_eq!(reg_body["device_id"], "phone-42");
        assert_eq!(reg_body["id"], "phone-42");
        assert_eq!(reg_body["name"], "Pixel 9 Pro");
        assert_eq!(reg_body["platform"], "android");

        // Exact Desktop Lokal Rust 1.1.0 flat POST /api/handoff/pull payload
        let desktop_110_flat = json!({
            "track_id": "t1",
            "title": "Midnight Signal",
            "artist": "Kiasmos",
            "album": "II",
            "quality": "FLAC",
            "position_ms": 42000,
            "duration_ms": 215000,
            "was_playing": true,
            "shuffle": false,
            "repeat": "off",
            "stream_url": "http://192.168.1.42:47831/api/stream/t1",
            "artwork_url": "http://192.168.1.42:47831/api/artwork/t1",
            "queue": [
                {
                    "queue_index": 0,
                    "track_id": "t1",
                    "title": "Midnight Signal",
                    "artist": "Kiasmos",
                    "album": "II",
                    "duration_secs": 215.0,
                    "stream_url": "http://192.168.1.42:47831/api/stream/t1",
                    "artwork_url": "http://192.168.1.42:47831/api/artwork/t1"
                },
                {
                    "queue_index": 1,
                    "track_id": "t2",
                    "title": "Amber Drift",
                    "artist": "Nils Frahm",
                    "album": "All Melody",
                    "duration_secs": 310.5,
                    "stream_url": "/api/stream/t2",
                    "artwork_url": "/api/artwork/t2"
                }
            ]
        });

        let pulled = link_client::parse_handoff_pull_response(
            &desktop_110_flat,
            "http://192.168.1.42:47831",
            Some("654321"),
        )
        .expect("parse Desktop 1.1.0 flat handoff pull payload");

        let active = pulled.track.expect("active handoff track must be populated");
        assert_eq!(active.id, "t1");
        assert_eq!(active.title, "Midnight Signal");
        assert_eq!(active.artist, "Kiasmos");
        assert_eq!(active.album, "II");
        assert_eq!(active.duration_ms, 215000);
        assert_eq!(active.codec.as_deref(), Some("flac"));
        assert_eq!(pulled.position_ms, 42000);
        assert!(pulled.playing);
        assert_eq!(pulled.shuffle, Some(false));
        assert_eq!(pulled.repeat.as_deref(), Some("off"));
        assert_eq!(
            pulled.stream_url.as_deref(),
            Some("http://192.168.1.42:47831/api/stream/t1?pin=654321")
        );
        assert_eq!(
            pulled.artwork_url.as_deref(),
            Some("http://192.168.1.42:47831/api/artwork/t1?pin=654321")
        );
        assert_eq!(pulled.queue.len(), 2);
        assert_eq!(pulled.queue[0].id, "t1");
        assert_eq!(pulled.queue[0].duration_ms, 215000);
        assert_eq!(pulled.queue[1].id, "t2");
        assert_eq!(pulled.queue[1].duration_ms, 310500);
        assert_eq!(
            pulled.queue[1].stream_url.as_deref(),
            Some("http://192.168.1.42:47831/api/stream/t2?pin=654321")
        );
    }

    #[test]
    fn smart_shuffle_dispatch_and_visit_roundtrip() {
        let core = LokalCore::open(":memory:").unwrap();
        let visit: Value = serde_json::from_str(
            &core.dispatch(&json!({"op": "record_shuffle_visit", "payload": {"track_id": "t1"}}).to_string()),
        )
        .unwrap();
        assert_eq!(visit["ok"], true);
        assert_eq!(visit["data"]["session_recent_count"], 1);

        let shuf: Value = serde_json::from_str(
            &core.dispatch(
                &json!({
                    "op": "smart_shuffle",
                    "payload": {
                        "pin_track_id": "t2",
                        "tracks": [
                            {"id": "t1", "artist": "Kiasmos"},
                            {"id": "t2", "artist": "Nils Frahm"},
                            {"id": "t3", "artist": "Bonobo"},
                            {"id": "t4", "artist": "Four Tet"}
                        ]
                    }
                })
                .to_string(),
            ),
        )
        .unwrap();
        assert_eq!(shuf["ok"], true);
        let ids = shuf["data"]["ordered_ids"].as_array().unwrap();
        assert_eq!(ids.len(), 4);
        assert_eq!(ids[0], "t2");

        let reset: Value = serde_json::from_str(
            &core.dispatch(&json!({"op": "reset_shuffle_cooldown"}).to_string()),
        )
        .unwrap();
        assert_eq!(reset["ok"], true);
    }

    #[test]
    fn c_ffi_init_dispatch_and_free_roundtrip() {
        let db_path = CString::new(":memory:").unwrap();
        let init_ptr = unsafe { ffi::lokal_core_init(db_path.as_ptr()) };
        let init_str = unsafe { CStr::from_ptr(init_ptr) }.to_str().unwrap().to_string();
        unsafe { ffi::lokal_core_free_string(init_ptr) };
        let init_val: Value = serde_json::from_str(&init_str).unwrap();
        assert_eq!(init_val["ok"], true);

        let cmd = CString::new(r#"{"op":"eq_catalog","payload":{}}"#).unwrap();
        let resp_ptr = unsafe { ffi::lokal_core_dispatch(cmd.as_ptr()) };
        let resp_str = unsafe { CStr::from_ptr(resp_ptr) }.to_str().unwrap().to_string();
        unsafe { ffi::lokal_core_free_string(resp_ptr) };
        let resp_val: Value = serde_json::from_str(&resp_str).unwrap();
        assert_eq!(resp_val["ok"], true);
        assert_eq!(resp_val["data"]["presets"].as_array().unwrap().len(), 7);

        let ver_ptr = ffi::lokal_core_version();
        let ver_str = unsafe { CStr::from_ptr(ver_ptr) }.to_str().unwrap().to_string();
        unsafe { ffi::lokal_core_free_string(ver_ptr) };
        assert_eq!(ver_str, env!("CARGO_PKG_VERSION"));
    }
}
