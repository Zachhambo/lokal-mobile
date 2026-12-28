use chrono::Utc;
use rusqlite::{Connection, OptionalExtension, params};
use serde::{Deserialize, Serialize};
use uuid::Uuid;

use crate::quality::classify_quality;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Track {
    pub id: String,
    pub title: String,
    pub artist: String,
    pub album: String,
    pub genre: String,
    pub duration_ms: i64,
    pub uri: String,
    pub artwork_uri: Option<String>,
    pub codec: String,
    pub sample_rate_hz: Option<u32>,
    pub bit_depth: Option<u16>,
    pub bitrate_kbps: Option<u32>,
    pub quality_tier: String,
    pub liked: bool,
    pub play_count: i64,
    pub last_played_at: Option<i64>,
    pub added_at: i64,
    #[serde(default)]
    pub folder_path: String,
    #[serde(default)]
    pub year: i32,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct TrackInput {
    pub id: Option<String>,
    pub title: String,
    pub artist: String,
    pub album: String,
    pub genre: Option<String>,
    pub duration_ms: i64,
    pub uri: String,
    pub artwork_uri: Option<String>,
    pub codec: Option<String>,
    pub sample_rate_hz: Option<u32>,
    pub bit_depth: Option<u16>,
    pub bitrate_kbps: Option<u32>,
    #[serde(default)]
    pub folder_path: Option<String>,
    #[serde(default)]
    pub year: Option<i32>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Playlist {
    pub id: String,
    pub name: String,
    pub description: String,
    pub track_count: i64,
    pub created_at: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PlayHistoryEntry {
    pub id: i64,
    pub track_id: String,
    pub title: String,
    pub artist: String,
    pub album: String,
    pub artwork_uri: Option<String>,
    pub duration_played_ms: i64,
    pub played_at: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PlayHistoryImportEntry {
    pub track_id: String,
    pub title: String,
    pub artist: String,
    pub duration_played_ms: i64,
    pub played_at_ms: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SmartMix {
    pub id: String,
    pub title: String,
    pub subtitle: String,
    pub tracks: Vec<Track>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct HttpAddonRecord {
    pub id: String,
    pub label: String,
    pub endpoint: String,
    pub manifest_url: Option<String>,
    pub signing_key: String,
    pub enabled: bool,
    pub created_at: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct NetworkServerRecord {
    pub id: String,
    pub label: String,
    pub protocol: String,
    pub base_url: String,
    pub username: String,
    #[serde(skip_serializing)]
    pub token: String,
    pub has_credentials: bool,
    pub last_synced_at: Option<i64>,
    pub track_count: i64,
    pub created_at: i64,
}

pub struct LibraryDb {
    conn: Connection,
}

impl LibraryDb {
    pub fn open(path: &str) -> Result<Self, String> {
        let conn = if path == ":memory:" {
            Connection::open_in_memory()
        } else {
            Connection::open(path)
        }
        .map_err(|e| format!("failed to open SQLite db: {e}"))?;

        conn.execute_batch(
            "
            PRAGMA journal_mode = WAL;
            PRAGMA synchronous = NORMAL;
            PRAGMA foreign_keys = ON;
            PRAGMA temp_store = MEMORY;

            CREATE TABLE IF NOT EXISTS tracks (
                id TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                artist TEXT NOT NULL,
                album TEXT NOT NULL,
                genre TEXT NOT NULL DEFAULT '',
                duration_ms INTEGER NOT NULL DEFAULT 0,
                uri TEXT NOT NULL UNIQUE,
                artwork_uri TEXT,
                codec TEXT NOT NULL DEFAULT 'unknown',
                sample_rate_hz INTEGER,
                bit_depth INTEGER,
                bitrate_kbps INTEGER,
                quality_tier TEXT NOT NULL DEFAULT 'Standard',
                liked INTEGER NOT NULL DEFAULT 0,
                play_count INTEGER NOT NULL DEFAULT 0,
                last_played_at INTEGER,
                added_at INTEGER NOT NULL
            );

            CREATE INDEX IF NOT EXISTS idx_tracks_title ON tracks(title COLLATE NOCASE);
            CREATE INDEX IF NOT EXISTS idx_tracks_artist ON tracks(artist COLLATE NOCASE);
            CREATE INDEX IF NOT EXISTS idx_tracks_album ON tracks(album COLLATE NOCASE);
            CREATE INDEX IF NOT EXISTS idx_tracks_added ON tracks(added_at DESC);
            CREATE INDEX IF NOT EXISTS idx_tracks_played ON tracks(last_played_at DESC);

            CREATE TABLE IF NOT EXISTS playlists (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                description TEXT NOT NULL DEFAULT '',
                created_at INTEGER NOT NULL
            );

            CREATE TABLE IF NOT EXISTS playlist_tracks (
                playlist_id TEXT NOT NULL,
                track_id TEXT NOT NULL,
                position INTEGER NOT NULL,
                added_at INTEGER NOT NULL,
                PRIMARY KEY (playlist_id, track_id),
                FOREIGN KEY (playlist_id) REFERENCES playlists(id) ON DELETE CASCADE,
                FOREIGN KEY (track_id) REFERENCES tracks(id) ON DELETE CASCADE
            );

            CREATE TABLE IF NOT EXISTS play_history (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                track_id TEXT NOT NULL,
                title TEXT NOT NULL,
                artist TEXT NOT NULL,
                duration_played_ms INTEGER NOT NULL,
                played_at INTEGER NOT NULL
            );

            CREATE INDEX IF NOT EXISTS idx_play_history_played_at ON play_history(played_at DESC);

            CREATE TABLE IF NOT EXISTS lyrics_cache (
                cache_key TEXT PRIMARY KEY,
                provider TEXT NOT NULL,
                format TEXT NOT NULL,
                raw_content TEXT NOT NULL,
                fetched_at INTEGER NOT NULL
            );

            CREATE TABLE IF NOT EXISTS settings (
                key TEXT PRIMARY KEY,
                value TEXT NOT NULL
            );

            CREATE TABLE IF NOT EXISTS http_addons (
                id TEXT PRIMARY KEY,
                label TEXT NOT NULL,
                endpoint TEXT NOT NULL UNIQUE,
                manifest_url TEXT,
                signing_key TEXT NOT NULL DEFAULT '',
                enabled INTEGER NOT NULL DEFAULT 1,
                created_at INTEGER NOT NULL
            );

            CREATE TABLE IF NOT EXISTS network_servers (
                id TEXT PRIMARY KEY,
                label TEXT NOT NULL,
                protocol TEXT NOT NULL,
                base_url TEXT NOT NULL,
                username TEXT NOT NULL DEFAULT '',
                token TEXT NOT NULL DEFAULT '',
                last_synced_at INTEGER,
                track_count INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL
            );

            CREATE TABLE IF NOT EXISTS music_video_matches (
                track_id TEXT PRIMARY KEY,
                video_id TEXT NOT NULL,
                updated_at INTEGER NOT NULL
            );

            CREATE TABLE IF NOT EXISTS motion_art_cache (
                cache_key TEXT PRIMARY KEY,
                url TEXT NOT NULL,
                vertical_url TEXT,
                source TEXT NOT NULL,
                is_spotify_canvas INTEGER NOT NULL DEFAULT 0,
                is_hls INTEGER NOT NULL DEFAULT 0,
                local_path TEXT,
                updated_at INTEGER NOT NULL
            );
            ",
        )
        .map_err(|e| format!("failed to initialize schema: {e}"))?;

        let _ = conn.execute("ALTER TABLE tracks ADD COLUMN folder_path TEXT NOT NULL DEFAULT ''", []);
        let _ = conn.execute("ALTER TABLE tracks ADD COLUMN year INTEGER NOT NULL DEFAULT 0", []);

        let db = Self { conn };
        let _ = db.cleanup_ghost_library_tracks();
        Ok(db)
    }

    /// Removes synthetic / unplayable history-import ghost rows (e.g. `flutter_event:*`,
    /// `flutter_song:*`, `codec = 'stream'`, or scheme-less invalid URIs) from `tracks`
    /// while leaving `play_history` completely intact.
    pub fn cleanup_ghost_library_tracks(&self) -> Result<usize, String> {
        self.conn
            .execute(
                "DELETE FROM tracks
                 WHERE id LIKE 'flutter_event:%'
                    OR id LIKE 'flutter_song:%'
                    OR uri LIKE 'flutter_event:%'
                    OR uri LIKE 'flutter_song:%'
                    OR lower(codec) = 'stream'
                    OR (uri NOT LIKE 'content://%'
                        AND uri NOT LIKE 'file://%'
                        AND uri NOT LIKE 'http://%'
                        AND uri NOT LIKE 'https://%'
                        AND uri NOT LIKE '/%')",
                [],
            )
            .map_err(|e| format!("failed to clean ghost tracks: {e}"))
    }

    pub fn get_motion_art(
        &self,
        cache_key: &str,
    ) -> Result<Option<(String, Option<String>, String, bool, bool, Option<String>, i64)>, String> {
        self.conn
            .query_row(
                "SELECT url, vertical_url, source, is_spotify_canvas, is_hls, local_path, updated_at
                 FROM motion_art_cache WHERE cache_key = ?1",
                params![cache_key],
                |row| {
                    Ok((
                        row.get::<_, String>(0)?,
                        row.get::<_, Option<String>>(1)?,
                        row.get::<_, String>(2)?,
                        row.get::<_, i64>(3)? != 0,
                        row.get::<_, i64>(4)? != 0,
                        row.get::<_, Option<String>>(5)?,
                        row.get::<_, i64>(6)?,
                    ))
                },
            )
            .optional()
            .map_err(|e| format!("get_motion_art error: {e}"))
    }

    pub fn put_motion_art(
        &self,
        cache_key: &str,
        url: &str,
        vertical_url: Option<&str>,
        source: &str,
        is_spotify_canvas: bool,
        is_hls: bool,
        local_path: Option<&str>,
    ) -> Result<(), String> {
        let now = Utc::now().timestamp_millis();
        self.conn
            .execute(
                "INSERT INTO motion_art_cache (cache_key, url, vertical_url, source, is_spotify_canvas, is_hls, local_path, updated_at)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)
                 ON CONFLICT(cache_key) DO UPDATE SET
                   url = excluded.url,
                   vertical_url = COALESCE(excluded.vertical_url, motion_art_cache.vertical_url),
                   source = excluded.source,
                   is_spotify_canvas = excluded.is_spotify_canvas,
                   is_hls = excluded.is_hls,
                   local_path = COALESCE(excluded.local_path, motion_art_cache.local_path),
                   updated_at = excluded.updated_at",
                params![
                    cache_key,
                    url,
                    vertical_url,
                    source,
                    if is_spotify_canvas { 1 } else { 0 },
                    if is_hls { 1 } else { 0 },
                    local_path,
                    now
                ],
            )
            .map_err(|e| format!("put_motion_art error: {e}"))?;
        Ok(())
    }

    pub fn connection(&self) -> &Connection {
        &self.conn
    }

    pub fn upsert_tracks(&mut self, inputs: &[TrackInput]) -> Result<usize, String> {
        let tx = self
            .conn
            .transaction()
            .map_err(|e| format!("transaction error: {e}"))?;
        let now = Utc::now().timestamp_millis();
        let mut upserted = 0usize;

        for input in inputs {
            let codec = input
                .codec
                .clone()
                .filter(|s| !s.trim().is_empty())
                .unwrap_or_else(|| infer_codec_from_uri(&input.uri));
            let tier = classify_quality(
                &codec,
                input.sample_rate_hz,
                input.bit_depth,
                input.bitrate_kbps,
            )
            .label()
            .to_string();

            let existing_id: Option<String> = tx
                .query_row(
                    "SELECT id FROM tracks WHERE uri = ?1",
                    params![&input.uri],
                    |row| row.get(0),
                )
                .optional()
                .map_err(|e| format!("lookup error: {e}"))?;

            let id = existing_id
                .or_else(|| input.id.clone().filter(|s| !s.trim().is_empty()))
                .unwrap_or_else(|| Uuid::new_v4().to_string());

            tx.execute(
                "
                INSERT INTO tracks (
                    id, title, artist, album, genre, duration_ms, uri, artwork_uri,
                    codec, sample_rate_hz, bit_depth, bitrate_kbps, quality_tier,
                    liked, play_count, last_played_at, added_at, folder_path, year
                ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, 0, 0, NULL, ?14, ?15, ?16)
                ON CONFLICT(uri) DO UPDATE SET
                    title = excluded.title,
                    artist = excluded.artist,
                    album = excluded.album,
                    genre = excluded.genre,
                    duration_ms = excluded.duration_ms,
                    artwork_uri = COALESCE(excluded.artwork_uri, tracks.artwork_uri),
                    codec = excluded.codec,
                    sample_rate_hz = excluded.sample_rate_hz,
                    bit_depth = excluded.bit_depth,
                    bitrate_kbps = excluded.bitrate_kbps,
                    quality_tier = excluded.quality_tier,
                    folder_path = CASE WHEN excluded.folder_path != '' THEN excluded.folder_path ELSE tracks.folder_path END,
                    year = CASE WHEN excluded.year > 0 THEN excluded.year ELSE tracks.year END
                ",
                params![
                    id,
                    input.title.trim(),
                    input.artist.trim(),
                    input.album.trim(),
                    input.genre.as_deref().unwrap_or("").trim(),
                    input.duration_ms.max(0),
                    input.uri.trim(),
                    input.artwork_uri,
                    codec,
                    input.sample_rate_hz,
                    input.bit_depth,
                    input.bitrate_kbps,
                    tier,
                    now,
                    input.folder_path.as_deref().unwrap_or("").trim().trim_end_matches('/'),
                    input.year.unwrap_or(0).max(0)
                ],
            )
            .map_err(|e| format!("upsert track error: {e}"))?;
            upserted += 1;
        }

        tx.commit().map_err(|e| format!("commit error: {e}"))?;
        Ok(upserted)
    }

    /// Minimum track duration threshold in milliseconds (defaults to 30s = 30_000ms).
    /// Setting `min_track_duration_sec` to "0" disables short-track filtering.
    pub fn min_track_duration_ms(&self) -> i64 {
        match self.get_setting("min_track_duration_sec").ok().flatten() {
            Some(raw) => match raw.trim().parse::<i64>() {
                Ok(sec) if sec <= 0 => 0,
                Ok(sec) => sec.saturating_mul(1000),
                Err(_) => 30_000,
            },
            None => 30_000,
        }
    }

    pub fn list_tracks(&self, limit: usize, offset: usize) -> Result<Vec<Track>, String> {
        let min_ms = self.min_track_duration_ms();
        let mut stmt = self
            .conn
            .prepare(
                "
                SELECT id, title, artist, album, genre, duration_ms, uri, artwork_uri,
                       codec, sample_rate_hz, bit_depth, bitrate_kbps, quality_tier,
                       liked, play_count, last_played_at, added_at, folder_path, year
                FROM tracks
                WHERE (?1 <= 0 OR duration_ms <= 0 OR duration_ms >= ?1)
                ORDER BY added_at DESC, title COLLATE NOCASE ASC
                LIMIT ?2 OFFSET ?3
                ",
            )
            .map_err(|e| format!("prepare list_tracks: {e}"))?;

        let rows = stmt
            .query_map(params![min_ms, limit as i64, offset as i64], row_to_track)
            .map_err(|e| format!("query list_tracks: {e}"))?;

        rows.collect::<Result<Vec<_>, _>>()
            .map_err(|e| format!("row map error: {e}"))
    }

    pub fn list_all_tracks_unfiltered(&self) -> Result<Vec<Track>, String> {
        let mut stmt = self
            .conn
            .prepare(
                "
                SELECT id, title, artist, album, genre, duration_ms, uri, artwork_uri,
                       codec, sample_rate_hz, bit_depth, bitrate_kbps, quality_tier,
                       liked, play_count, last_played_at, added_at, folder_path, year
                FROM tracks
                ORDER BY added_at DESC, title COLLATE NOCASE ASC
                ",
            )
            .map_err(|e| format!("prepare list_all_tracks_unfiltered: {e}"))?;

        let rows = stmt
            .query_map([], row_to_track)
            .map_err(|e| format!("query list_all_tracks_unfiltered: {e}"))?;

        rows.collect::<Result<Vec<_>, _>>()
            .map_err(|e| format!("row map error: {e}"))
    }

    pub fn search_tracks(&self, query: &str, limit: usize) -> Result<Vec<Track>, String> {
        let trimmed = query.trim();
        if trimmed.is_empty() {
            return self.list_tracks(limit, 0);
        }
        let min_ms = self.min_track_duration_ms();
        let like = format!("%{}%", trimmed.replace('%', "\\%").replace('_', "\\_"));
        let prefix = format!("{}%", trimmed.replace('%', "\\%").replace('_', "\\_"));

        let mut stmt = self
            .conn
            .prepare(
                "
                SELECT id, title, artist, album, genre, duration_ms, uri, artwork_uri,
                       codec, sample_rate_hz, bit_depth, bitrate_kbps, quality_tier,
                       liked, play_count, last_played_at, added_at, folder_path, year
                FROM tracks
                WHERE (?4 <= 0 OR duration_ms <= 0 OR duration_ms >= ?4)
                  AND (title LIKE ?1 ESCAPE '\\'
                   OR artist LIKE ?1 ESCAPE '\\'
                   OR album LIKE ?1 ESCAPE '\\'
                   OR genre LIKE ?1 ESCAPE '\\')
                ORDER BY
                    CASE
                        WHEN title LIKE ?2 ESCAPE '\\' THEN 0
                        WHEN artist LIKE ?2 ESCAPE '\\' THEN 1
                        WHEN album LIKE ?2 ESCAPE '\\' THEN 2
                        ELSE 3
                    END,
                    play_count DESC,
                    title COLLATE NOCASE ASC
                LIMIT ?3
                ",
            )
            .map_err(|e| format!("prepare search_tracks: {e}"))?;

        let rows = stmt
            .query_map(params![like, prefix, limit as i64, min_ms], row_to_track)
            .map_err(|e| format!("query search_tracks: {e}"))?;

        rows.collect::<Result<Vec<_>, _>>()
            .map_err(|e| format!("search row map error: {e}"))
    }

    pub fn toggle_like(&self, track_id: &str) -> Result<bool, String> {
        let current: Option<i64> = self
            .conn
            .query_row(
                "SELECT liked FROM tracks WHERE id = ?1",
                params![track_id],
                |r| r.get(0),
            )
            .optional()
            .map_err(|e| format!("toggle_like lookup: {e}"))?;

        let next = match current {
            Some(v) => v == 0,
            None => return Err(format!("track not found: {track_id}")),
        };

        self.conn
            .execute(
                "UPDATE tracks SET liked = ?1 WHERE id = ?2",
                params![if next { 1 } else { 0 }, track_id],
            )
            .map_err(|e| format!("toggle_like update: {e}"))?;

        Ok(next)
    }

    pub fn record_play(
        &self,
        track_id: &str,
        title: Option<&str>,
        artist: Option<&str>,
        duration_played_ms: i64,
        played_at_ms: Option<i64>,
    ) -> Result<(), String> {
        let ts = played_at_ms.unwrap_or_else(|| Utc::now().timestamp_millis());
        let existing: Option<(String, String)> = self
            .conn
            .query_row(
                "SELECT title, artist FROM tracks WHERE id = ?1",
                params![track_id],
                |r| Ok((r.get(0)?, r.get(1)?)),
            )
            .optional()
            .map_err(|e| format!("record_play lookup: {e}"))?;

        let (resolved_title, resolved_artist) = match existing {
            Some((t, a)) => {
                self.conn
                    .execute(
                        "UPDATE tracks SET play_count = play_count + 1, last_played_at = ?1 WHERE id = ?2",
                        params![ts, track_id],
                    )
                    .map_err(|e| format!("update play_count: {e}"))?;
                (t, a)
            }
            None => (
                title.unwrap_or("Unknown Track").to_string(),
                artist.unwrap_or("Unknown Artist").to_string(),
            ),
        };

        self.conn
            .execute(
                "
                INSERT INTO play_history (track_id, title, artist, duration_played_ms, played_at)
                VALUES (?1, ?2, ?3, ?4, ?5)
                ",
                params![
                    track_id,
                    resolved_title,
                    resolved_artist,
                    duration_played_ms.max(0),
                    ts
                ],
            )
            .map_err(|e| format!("insert play_history: {e}"))?;

        Ok(())
    }

    pub fn play_history_list(&self, limit: usize, offset: usize) -> Result<Vec<PlayHistoryEntry>, String> {
        let mut stmt = self
            .conn
            .prepare(
                "
                SELECT ph.id, ph.track_id, ph.title, ph.artist,
                       COALESCE(t.album, ''), t.artwork_uri,
                       ph.duration_played_ms, ph.played_at
                FROM play_history ph
                LEFT JOIN tracks t ON t.id = ph.track_id
                ORDER BY ph.played_at DESC
                LIMIT ?1 OFFSET ?2
                ",
            )
            .map_err(|e| format!("prepare play_history_list: {e}"))?;

        let rows = stmt
            .query_map(params![limit as i64, offset as i64], |r| {
                Ok(PlayHistoryEntry {
                    id: r.get(0)?,
                    track_id: r.get(1)?,
                    title: r.get(2)?,
                    artist: r.get(3)?,
                    album: r.get(4)?,
                    artwork_uri: r.get(5)?,
                    duration_played_ms: r.get(6)?,
                    played_at: r.get(7)?,
                })
            })
            .map_err(|e| format!("query play_history_list: {e}"))?;
        rows.collect::<Result<Vec<_>, _>>()
            .map_err(|e| format!("map play_history_list: {e}"))
    }

    pub fn import_play_history_batch(&self, entries: &[PlayHistoryImportEntry]) -> Result<usize, String> {
        if entries.is_empty() {
            return Ok(0);
        }
        let mut existing_keys = std::collections::HashSet::new();
        {
            let mut stmt = self
                .conn
                .prepare("SELECT track_id, played_at FROM play_history")
                .map_err(|e| format!("prepare existing play_history: {e}"))?;
            let rows = stmt
                .query_map([], |r| Ok((r.get::<_, String>(0)?, r.get::<_, i64>(1)?)))
                .map_err(|e| format!("query existing play_history: {e}"))?;
            for r in rows.flatten() {
                existing_keys.insert(r);
            }
        }

        let tx = self
            .conn
            .unchecked_transaction()
            .map_err(|e| format!("begin import_play_history tx: {e}"))?;
        let mut inserted = 0usize;
        let mut track_stats: std::collections::HashMap<String, (i64, i64)> = std::collections::HashMap::new();
        {
            let mut ins = tx
                .prepare(
                    "INSERT INTO play_history (track_id, title, artist, duration_played_ms, played_at)
                     VALUES (?1, ?2, ?3, ?4, ?5)",
                )
                .map_err(|e| format!("prepare import insert: {e}"))?;

            for e in entries {
                if e.played_at_ms <= 0 || e.track_id.is_empty() {
                    continue;
                }
                if !existing_keys.insert((e.track_id.clone(), e.played_at_ms)) {
                    continue;
                }
                ins.execute(params![
                    &e.track_id,
                    &e.title,
                    &e.artist,
                    e.duration_played_ms.max(0),
                    e.played_at_ms
                ])
                .map_err(|err| format!("insert imported play_history: {err}"))?;
                inserted += 1;
                let st = track_stats.entry(e.track_id.clone()).or_insert((0, 0));
                st.0 += 1;
                if e.played_at_ms > st.1 {
                    st.1 = e.played_at_ms;
                }
            }
        }
        if !track_stats.is_empty() {
            let mut upd = tx
                .prepare(
                    "UPDATE tracks
                     SET play_count = play_count + ?1,
                         last_played_at = MAX(COALESCE(last_played_at, 0), ?2)
                     WHERE id = ?3",
                )
                .map_err(|e| format!("prepare track_stats update: {e}"))?;
            for (tid, (cnt, max_ts)) in track_stats {
                let _ = upd.execute(params![cnt, max_ts, tid]);
            }
        }
        tx.commit().map_err(|e| format!("commit import_play_history: {e}"))?;
        Ok(inserted)
    }

    pub fn recently_played(&self, limit: usize) -> Result<Vec<Track>, String> {
        let mut stmt = self
            .conn
            .prepare(
                "
                SELECT id, title, artist, album, genre, duration_ms, uri, artwork_uri,
                       codec, sample_rate_hz, bit_depth, bitrate_kbps, quality_tier,
                       liked, play_count, last_played_at, added_at, folder_path, year
                FROM tracks
                WHERE last_played_at IS NOT NULL
                ORDER BY last_played_at DESC
                LIMIT ?1
                ",
            )
            .map_err(|e| format!("prepare recently_played: {e}"))?;

        let rows = stmt
            .query_map(params![limit as i64], row_to_track)
            .map_err(|e| format!("query recently_played: {e}"))?;

        rows.collect::<Result<Vec<_>, _>>()
            .map_err(|e| format!("recently_played map: {e}"))
    }

    pub fn recent_play_history_ids(&self, limit: usize) -> Result<Vec<String>, String> {
        let mut stmt = self
            .conn
            .prepare(
                "
                SELECT track_id
                FROM play_history
                ORDER BY played_at DESC
                LIMIT ?1
                ",
            )
            .map_err(|e| format!("prepare recent_play_history_ids: {e}"))?;

        let rows = stmt
            .query_map(params![(limit * 3).max(limit) as i64], |r| r.get::<_, String>(0))
            .map_err(|e| format!("query recent_play_history_ids: {e}"))?;

        let mut seen = std::collections::HashSet::with_capacity(limit);
        let mut out = Vec::with_capacity(limit);
        for row in rows {
            let id = row.map_err(|e| format!("recent_play_history_ids row: {e}"))?;
            if seen.insert(id.clone()) {
                out.push(id);
                if out.len() >= limit {
                    break;
                }
            }
        }
        Ok(out)
    }

    pub fn smart_mixes(&self) -> Result<Vec<SmartMix>, String> {
        let mut mixes = Vec::new();
        let min_ms = self.min_track_duration_ms();
        let dur_clause = if min_ms > 0 {
            format!("(duration_ms <= 0 OR duration_ms >= {min_ms})")
        } else {
            "1 = 1".to_string()
        };

        let favorites = self.query_tracks_sql(&format!(
            "
            SELECT id, title, artist, album, genre, duration_ms, uri, artwork_uri,
                   codec, sample_rate_hz, bit_depth, bitrate_kbps, quality_tier,
                   liked, play_count, last_played_at, added_at, folder_path, year
            FROM tracks
            WHERE {dur_clause} AND (liked = 1 OR play_count > 0)
            ORDER BY liked DESC, play_count DESC, added_at DESC
            LIMIT 20
            "
        ))?;
        if !favorites.is_empty() {
            mixes.push(SmartMix {
                id: "mix_favorites".to_string(),
                title: "Heavy Rotation".to_string(),
                subtitle: "Liked tracks & most played".to_string(),
                tracks: favorites,
            });
        }

        let hires = self.query_tracks_sql(&format!(
            "
            SELECT id, title, artist, album, genre, duration_ms, uri, artwork_uri,
                   codec, sample_rate_hz, bit_depth, bitrate_kbps, quality_tier,
                   liked, play_count, last_played_at, added_at, folder_path, year
            FROM tracks
            WHERE {dur_clause} AND quality_tier IN ('Hi-Res Lossless', 'Lossless')
            ORDER BY CASE WHEN quality_tier = 'Hi-Res Lossless' THEN 0 ELSE 1 END, play_count DESC
            LIMIT 20
            "
        ))?;
        if !hires.is_empty() {
            mixes.push(SmartMix {
                id: "mix_lossless".to_string(),
                title: "Lossless Vault".to_string(),
                subtitle: "FLAC, ALAC & Hi-Res local masters".to_string(),
                tracks: hires,
            });
        }

        let recent = self.list_tracks(20, 0)?;
        if !recent.is_empty() {
            mixes.push(SmartMix {
                id: "mix_recent".to_string(),
                title: "Fresh Arrivals".to_string(),
                subtitle: "Recently added to your device".to_string(),
                tracks: recent,
            });
        }

        let rediscover = self.query_tracks_sql(&format!(
            "
            SELECT id, title, artist, album, genre, duration_ms, uri, artwork_uri,
                   codec, sample_rate_hz, bit_depth, bitrate_kbps, quality_tier,
                   liked, play_count, last_played_at, added_at, folder_path, year
            FROM tracks
            WHERE {dur_clause} AND play_count = 0
            ORDER BY added_at ASC
            LIMIT 20
            "
        ))?;
        if !rediscover.is_empty() {
            mixes.push(SmartMix {
                id: "mix_rediscover".to_string(),
                title: "Deep Cuts".to_string(),
                subtitle: "Unplayed gems in your library".to_string(),
                tracks: rediscover,
            });
        }

        Ok(mixes)
    }

    pub fn create_playlist(&self, name: &str, description: &str) -> Result<Playlist, String> {
        let id = Uuid::new_v4().to_string();
        let now = Utc::now().timestamp_millis();
        self.conn
            .execute(
                "INSERT INTO playlists (id, name, description, created_at) VALUES (?1, ?2, ?3, ?4)",
                params![id, name.trim(), description.trim(), now],
            )
            .map_err(|e| format!("create_playlist: {e}"))?;

        Ok(Playlist {
            id,
            name: name.trim().to_string(),
            description: description.trim().to_string(),
            track_count: 0,
            created_at: now,
        })
    }

    pub fn list_playlists(&self) -> Result<Vec<Playlist>, String> {
        let mut stmt = self
            .conn
            .prepare(
                "
                SELECT p.id, p.name, p.description, p.created_at,
                       (SELECT COUNT(*) FROM playlist_tracks pt WHERE pt.playlist_id = p.id) AS track_count
                FROM playlists p
                ORDER BY p.created_at DESC
                ",
            )
            .map_err(|e| format!("prepare list_playlists: {e}"))?;

        let rows = stmt
            .query_map([], |row| {
                Ok(Playlist {
                    id: row.get(0)?,
                    name: row.get(1)?,
                    description: row.get(2)?,
                    created_at: row.get(3)?,
                    track_count: row.get(4)?,
                })
            })
            .map_err(|e| format!("query list_playlists: {e}"))?;

        rows.collect::<Result<Vec<_>, _>>()
            .map_err(|e| format!("list_playlists map: {e}"))
    }

    pub fn add_track_to_playlist(&self, playlist_id: &str, track_id: &str) -> Result<(), String> {
        let max_pos: i64 = self
            .conn
            .query_row(
                "SELECT COALESCE(MAX(position), -1) FROM playlist_tracks WHERE playlist_id = ?1",
                params![playlist_id],
                |r| r.get(0),
            )
            .map_err(|e| format!("max_pos query: {e}"))?;
        let now = Utc::now().timestamp_millis();
        self.conn
            .execute(
                "
                INSERT OR IGNORE INTO playlist_tracks (playlist_id, track_id, position, added_at)
                VALUES (?1, ?2, ?3, ?4)
                ",
                params![playlist_id, track_id, max_pos + 1, now],
            )
            .map_err(|e| format!("add_track_to_playlist: {e}"))?;
        Ok(())
    }

    pub fn playlist_tracks(&self, playlist_id: &str) -> Result<Vec<Track>, String> {
        let mut stmt = self
            .conn
            .prepare(
                "
                SELECT t.id, t.title, t.artist, t.album, t.genre, t.duration_ms, t.uri, t.artwork_uri,
                       t.codec, t.sample_rate_hz, t.bit_depth, t.bitrate_kbps, t.quality_tier,
                       t.liked, t.play_count, t.last_played_at, t.added_at, t.folder_path, t.year
                FROM tracks t
                INNER JOIN playlist_tracks pt ON pt.track_id = t.id
                WHERE pt.playlist_id = ?1
                ORDER BY pt.position ASC
                ",
            )
            .map_err(|e| format!("prepare playlist_tracks: {e}"))?;

        let rows = stmt
            .query_map(params![playlist_id], row_to_track)
            .map_err(|e| format!("query playlist_tracks: {e}"))?;

        rows.collect::<Result<Vec<_>, _>>()
            .map_err(|e| format!("playlist_tracks map: {e}"))
    }

    pub fn remove_track_from_playlist(&self, playlist_id: &str, track_id: &str) -> Result<(), String> {
        self.conn
            .execute(
                "DELETE FROM playlist_tracks WHERE playlist_id = ?1 AND track_id = ?2",
                params![playlist_id, track_id],
            )
            .map_err(|e| format!("remove_track_from_playlist: {e}"))?;
        Ok(())
    }

    pub fn rename_playlist(&self, playlist_id: &str, new_name: &str) -> Result<(), String> {
        let trimmed = new_name.trim();
        if trimmed.is_empty() {
            return Err("Playlist name cannot be empty.".to_string());
        }
        self.conn
            .execute(
                "UPDATE playlists SET name = ?1 WHERE id = ?2",
                params![trimmed, playlist_id],
            )
            .map_err(|e| format!("rename_playlist: {e}"))?;
        Ok(())
    }

    pub fn delete_playlist(&self, playlist_id: &str) -> Result<(), String> {
        self.conn
            .execute("DELETE FROM playlists WHERE id = ?1", params![playlist_id])
            .map_err(|e| format!("delete_playlist: {e}"))?;
        Ok(())
    }

    pub fn get_setting(&self, key: &str) -> Result<Option<String>, String> {
        self.conn
            .query_row(
                "SELECT value FROM settings WHERE key = ?1",
                params![key],
                |r| r.get(0),
            )
            .optional()
            .map_err(|e| format!("get_setting: {e}"))
    }

    pub fn set_setting(&self, key: &str, value: &str) -> Result<(), String> {
        self.conn
            .execute(
                "
                INSERT INTO settings (key, value) VALUES (?1, ?2)
                ON CONFLICT(key) DO UPDATE SET value = excluded.value
                ",
                params![key, value],
            )
            .map_err(|e| format!("set_setting: {e}"))?;
        Ok(())
    }

    pub fn delete_setting(&self, key: &str) -> Result<(), String> {
        self.conn
            .execute("DELETE FROM settings WHERE key = ?1", params![key])
            .map_err(|e| format!("delete_setting: {e}"))?;
        Ok(())
    }

    pub fn delete_tracks_by_prefix(&self, prefix: &str) -> Result<usize, String> {
        let pattern = format!("{prefix}%");
        self.conn
            .execute("DELETE FROM tracks WHERE id LIKE ?1", params![pattern])
            .map_err(|e| format!("delete_tracks_by_prefix: {e}"))
    }

    // --- HTTP Add-ons ---
    pub fn list_http_addons(&self) -> Result<Vec<HttpAddonRecord>, String> {
        let mut stmt = self
            .conn
            .prepare(
                "SELECT id, label, endpoint, manifest_url, signing_key, enabled, created_at
                 FROM http_addons ORDER BY created_at ASC",
            )
            .map_err(|e| format!("prepare list_http_addons: {e}"))?;
        let rows = stmt
            .query_map([], |r| {
                Ok(HttpAddonRecord {
                    id: r.get(0)?,
                    label: r.get(1)?,
                    endpoint: r.get(2)?,
                    manifest_url: r.get(3)?,
                    signing_key: r.get(4)?,
                    enabled: r.get::<_, i64>(5)? != 0,
                    created_at: r.get(6)?,
                })
            })
            .map_err(|e| format!("query list_http_addons: {e}"))?;
        rows.collect::<Result<Vec<_>, _>>()
            .map_err(|e| format!("map list_http_addons: {e}"))
    }

    pub fn upsert_http_addon(&self, addon: &HttpAddonRecord) -> Result<(), String> {
        self.conn
            .execute(
                "INSERT INTO http_addons (id, label, endpoint, manifest_url, signing_key, enabled, created_at)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)
                 ON CONFLICT(id) DO UPDATE SET
                   label = excluded.label,
                   endpoint = excluded.endpoint,
                   manifest_url = excluded.manifest_url,
                   signing_key = excluded.signing_key,
                   enabled = excluded.enabled",
                params![
                    addon.id,
                    addon.label,
                    addon.endpoint,
                    addon.manifest_url,
                    addon.signing_key,
                    if addon.enabled { 1 } else { 0 },
                    addon.created_at
                ],
            )
            .map_err(|e| format!("upsert_http_addon: {e}"))?;
        Ok(())
    }

    pub fn set_http_addon_enabled(&self, id: &str, enabled: bool) -> Result<(), String> {
        self.conn
            .execute(
                "UPDATE http_addons SET enabled = ?2 WHERE id = ?1",
                params![id, if enabled { 1 } else { 0 }],
            )
            .map_err(|e| format!("set_http_addon_enabled: {e}"))?;
        Ok(())
    }

    pub fn delete_http_addon(&self, id: &str) -> Result<(), String> {
        self.conn
            .execute("DELETE FROM http_addons WHERE id = ?1", params![id])
            .map_err(|e| format!("delete_http_addon: {e}"))?;
        Ok(())
    }

    // --- Network Servers ---
    pub fn list_network_servers(&self) -> Result<Vec<NetworkServerRecord>, String> {
        let mut stmt = self
            .conn
            .prepare(
                "SELECT id, label, protocol, base_url, username, token, last_synced_at, track_count, created_at
                 FROM network_servers ORDER BY lower(label) ASC",
            )
            .map_err(|e| format!("prepare list_network_servers: {e}"))?;
        let rows = stmt
            .query_map([], |r| {
                let token: String = r.get(5)?;
                Ok(NetworkServerRecord {
                    id: r.get(0)?,
                    label: r.get(1)?,
                    protocol: r.get(2)?,
                    base_url: r.get(3)?,
                    username: r.get(4)?,
                    has_credentials: !token.is_empty(),
                    token,
                    last_synced_at: r.get(6)?,
                    track_count: r.get(7)?,
                    created_at: r.get(8)?,
                })
            })
            .map_err(|e| format!("query list_network_servers: {e}"))?;
        rows.collect::<Result<Vec<_>, _>>()
            .map_err(|e| format!("map list_network_servers: {e}"))
    }

    pub fn get_network_server(&self, id: &str) -> Result<Option<NetworkServerRecord>, String> {
        self.conn
            .query_row(
                "SELECT id, label, protocol, base_url, username, token, last_synced_at, track_count, created_at
                 FROM network_servers WHERE id = ?1",
                params![id],
                |r| {
                    let token: String = r.get(5)?;
                    Ok(NetworkServerRecord {
                        id: r.get(0)?,
                        label: r.get(1)?,
                        protocol: r.get(2)?,
                        base_url: r.get(3)?,
                        username: r.get(4)?,
                        has_credentials: !token.is_empty(),
                        token,
                        last_synced_at: r.get(6)?,
                        track_count: r.get(7)?,
                        created_at: r.get(8)?,
                    })
                },
            )
            .optional()
            .map_err(|e| format!("get_network_server: {e}"))
    }

    pub fn upsert_network_server(&self, s: &NetworkServerRecord) -> Result<(), String> {
        self.conn
            .execute(
                "INSERT INTO network_servers (id, label, protocol, base_url, username, token, last_synced_at, track_count, created_at)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9)
                 ON CONFLICT(id) DO UPDATE SET
                   label = excluded.label,
                   protocol = excluded.protocol,
                   base_url = excluded.base_url,
                   username = excluded.username,
                   token = excluded.token,
                   last_synced_at = excluded.last_synced_at,
                   track_count = excluded.track_count",
                params![
                    s.id,
                    s.label,
                    s.protocol,
                    s.base_url,
                    s.username,
                    s.token,
                    s.last_synced_at,
                    s.track_count,
                    s.created_at
                ],
            )
            .map_err(|e| format!("upsert_network_server: {e}"))?;
        Ok(())
    }

    pub fn mark_network_server_synced(&self, id: &str, track_count: i64) -> Result<(), String> {
        let now = Utc::now().timestamp_millis();
        self.conn
            .execute(
                "UPDATE network_servers SET last_synced_at = ?2, track_count = ?3 WHERE id = ?1",
                params![id, now, track_count],
            )
            .map_err(|e| format!("mark_network_server_synced: {e}"))?;
        Ok(())
    }

    pub fn delete_network_server(&self, id: &str) -> Result<(), String> {
        self.conn
            .execute("DELETE FROM network_servers WHERE id = ?1", params![id])
            .map_err(|e| format!("delete_network_server: {e}"))?;
        let _ = self.delete_tracks_by_prefix(&format!("net:{id}:"));
        Ok(())
    }

    pub fn get_cached_lyrics(&self, cache_key: &str) -> Result<Option<(String, String, String)>, String> {
        self.conn
            .query_row(
                "SELECT provider, format, raw_content FROM lyrics_cache WHERE cache_key = ?1",
                params![cache_key],
                |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)),
            )
            .optional()
            .map_err(|e| format!("get_cached_lyrics: {e}"))
    }

    pub fn put_cached_lyrics(
        &self,
        cache_key: &str,
        provider: &str,
        format: &str,
        raw_content: &str,
    ) -> Result<(), String> {
        let now = Utc::now().timestamp_millis();
        self.conn
            .execute(
                "
                INSERT INTO lyrics_cache (cache_key, provider, format, raw_content, fetched_at)
                VALUES (?1, ?2, ?3, ?4, ?5)
                ON CONFLICT(cache_key) DO UPDATE SET
                    provider = excluded.provider,
                    format = excluded.format,
                    raw_content = excluded.raw_content,
                    fetched_at = excluded.fetched_at
                ",
                params![cache_key, provider, format, raw_content, now],
            )
            .map_err(|e| format!("put_cached_lyrics: {e}"))?;
        Ok(())
    }

    pub fn get_music_video_match(&self, track_id: &str) -> Result<Option<String>, String> {
        self.conn
            .query_row(
                "SELECT video_id FROM music_video_matches WHERE track_id = ?1",
                params![track_id],
                |row| row.get::<_, String>(0),
            )
            .optional()
            .map_err(|e| format!("get_music_video_match: {e}"))
    }

    /// Drops every remembered music-video match (used when matching rules change so wrong old clips are re-searched).
    pub fn clear_music_video_matches(&self) -> Result<(), String> {
        self.conn
            .execute("DELETE FROM music_video_matches", [])
            .map_err(|e| format!("clear_music_video_matches: {e}"))?;
        Ok(())
    }

    pub fn put_music_video_match(&self, track_id: &str, video_id: &str) -> Result<(), String> {
        let now = Utc::now().timestamp_millis();
        self.conn
            .execute(
                "INSERT INTO music_video_matches (track_id, video_id, updated_at)
                 VALUES (?1, ?2, ?3)
                 ON CONFLICT(track_id) DO UPDATE SET
                   video_id = excluded.video_id,
                   updated_at = excluded.updated_at",
                params![track_id, video_id, now],
            )
            .map_err(|e| format!("put_music_video_match: {e}"))?;
        Ok(())
    }

    pub fn list_music_video_matches(&self) -> Result<Vec<(String, String)>, String> {
        let mut stmt = self
            .conn
            .prepare(
                "SELECT track_id, video_id FROM music_video_matches
                 WHERE TRIM(video_id) != ''
                 ORDER BY updated_at DESC",
            )
            .map_err(|e| format!("prepare list_music_video_matches: {e}"))?;
        let rows = stmt
            .query_map([], |row| Ok((row.get::<_, String>(0)?, row.get::<_, String>(1)?)))
            .map_err(|e| format!("query list_music_video_matches: {e}"))?;
        rows.collect::<Result<Vec<_>, _>>()
            .map_err(|e| format!("list_music_video_matches map: {e}"))
    }

    fn query_tracks_sql(&self, sql: &str) -> Result<Vec<Track>, String> {
        let mut stmt = self
            .conn
            .prepare(sql)
            .map_err(|e| format!("prepare tracks sql: {e}"))?;
        let rows = stmt
            .query_map([], row_to_track)
            .map_err(|e| format!("query tracks sql: {e}"))?;
        rows.collect::<Result<Vec<_>, _>>()
            .map_err(|e| format!("tracks sql map: {e}"))
    }
}

fn row_to_track(row: &rusqlite::Row<'_>) -> rusqlite::Result<Track> {
    let liked_int: i64 = row.get(13)?;
    Ok(Track {
        id: row.get(0)?,
        title: row.get(1)?,
        artist: row.get(2)?,
        album: row.get(3)?,
        genre: row.get(4)?,
        duration_ms: row.get(5)?,
        uri: row.get(6)?,
        artwork_uri: row.get(7)?,
        codec: row.get(8)?,
        sample_rate_hz: row.get(9)?,
        bit_depth: row.get(10)?,
        bitrate_kbps: row.get(11)?,
        quality_tier: row.get(12)?,
        liked: liked_int != 0,
        play_count: row.get(14)?,
        last_played_at: row.get(15)?,
        added_at: row.get(16)?,
        folder_path: row.get::<_, String>(17).unwrap_or_default(),
        year: row.get::<_, i32>(18).unwrap_or(0),
    })
}

fn infer_codec_from_uri(uri: &str) -> String {
    let path = uri.split('?').next().unwrap_or(uri);
    let ext = path.rsplit('.').next().unwrap_or("").to_ascii_lowercase();
    match ext.as_str() {
        "flac" => "flac",
        "alac" => "alac",
        "wav" => "wav",
        "aif" | "aiff" => "aiff",
        "dsf" => "dsf",
        "dff" => "dff",
        "mp3" => "mp3",
        "m4a" | "aac" => "aac",
        "ogg" | "oga" => "ogg",
        "opus" => "opus",
        _ => "audio",
    }
    .to_string()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn cleanup_ghost_tracks_removes_synthetic_and_preserves_real_and_history() {
        let mut db = LibraryDb::open(":memory:").unwrap();
        db.upsert_tracks(&[
            TrackInput {
                id: Some("real-1".to_string()),
                title: "Real Song".to_string(),
                artist: "Real Artist".to_string(),
                album: "Real Album".to_string(),
                genre: None,
                duration_ms: 210_000,
                uri: "content://media/external/audio/media/42".to_string(),
                artwork_uri: None,
                codec: Some("flac".to_string()),
                sample_rate_hz: Some(44100),
                bit_depth: Some(16),
                bitrate_kbps: None,
                folder_path: None,
                year: None,
            },
            TrackInput {
                id: Some("flutter_event:abc".to_string()),
                title: "Ghost Stream".to_string(),
                artist: "Ghost".to_string(),
                album: String::new(),
                genre: None,
                duration_ms: 180_000,
                uri: "flutter_event:abc".to_string(),
                artwork_uri: None,
                codec: Some("stream".to_string()),
                sample_rate_hz: None,
                bit_depth: None,
                bitrate_kbps: None,
                folder_path: None,
                year: None,
            },
        ])
        .unwrap();
        db.import_play_history_batch(&[PlayHistoryImportEntry {
            track_id: "flutter_event:abc".to_string(),
            title: "Ghost Stream".to_string(),
            artist: "Ghost".to_string(),
            duration_played_ms: 120_000,
            played_at_ms: 1_700_000_000_000,
        }])
        .unwrap();

        let removed = db.cleanup_ghost_library_tracks().unwrap();
        assert_eq!(removed, 1);
        let tracks = db.list_tracks(50, 0).unwrap();
        assert_eq!(tracks.len(), 1);
        assert_eq!(tracks[0].id, "real-1");
        let hist = db.play_history_list(50, 0).unwrap();
        assert_eq!(hist.len(), 1);
        assert_eq!(hist[0].title, "Ghost Stream");
    }

    #[test]
    fn min_track_duration_filter_defaults_to_30s_and_is_configurable() {
        let mut db = LibraryDb::open(":memory:").unwrap();
        let mk = |id: &str, title: &str, dur_ms: i64| TrackInput {
            id: Some(id.to_string()),
            title: title.to_string(),
            artist: "Artist".to_string(),
            album: "Album".to_string(),
            genre: None,
            duration_ms: dur_ms,
            uri: format!("file:///{id}.flac"),
            artwork_uri: None,
            codec: Some("flac".to_string()),
            sample_rate_hz: Some(44100),
            bit_depth: Some(16),
            bitrate_kbps: None,
            folder_path: None,
            year: None,
        };
        db.upsert_tracks(&[
            mk("clip-12s", "Notification Clip", 12_000),
            mk("clip-29s", "Short Interlude", 29_900),
            mk("song-30s", "Thirty Second Track", 30_000),
            mk("song-45s", "Forty Five Track", 45_000),
            mk("song-180s", "Full Song", 180_000),
            mk("live-0s", "Unknown Duration Stream", 0),
        ])
        .unwrap();

        // Default (unset) => 30s minimum enabled by default!
        assert_eq!(db.min_track_duration_ms(), 30_000);
        let default_ids: Vec<String> = db.list_tracks(50, 0).unwrap().into_iter().map(|t| t.id).collect();
        assert!(!default_ids.contains(&"clip-12s".to_string()));
        assert!(!default_ids.contains(&"clip-29s".to_string()));
        assert!(default_ids.contains(&"song-30s".to_string()));
        assert!(default_ids.contains(&"song-45s".to_string()));
        assert!(default_ids.contains(&"song-180s".to_string()));
        assert!(default_ids.contains(&"live-0s".to_string()));

        // Off ("0") => keeps everything
        db.set_setting("min_track_duration_sec", "0").unwrap();
        assert_eq!(db.list_tracks(50, 0).unwrap().len(), 6);

        // 60s => hides 12s, 29s, 30s, 45s; keeps 180s and 0s
        db.set_setting("min_track_duration_sec", "60").unwrap();
        let sixty_ids: Vec<String> = db.list_tracks(50, 0).unwrap().into_iter().map(|t| t.id).collect();
        assert_eq!(sixty_ids.len(), 2);
        assert!(sixty_ids.contains(&"song-180s".to_string()));
        assert!(sixty_ids.contains(&"live-0s".to_string()));
    }
}
