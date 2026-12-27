use serde::{Deserialize, Serialize};
use serde_json::{Value, json};
use std::collections::{HashMap, HashSet};
use std::time::Duration;

use crate::db::LibraryDb;

const YTM_VIDEOS_FILTER: &str = "EgWKAQIQAWoMEA4QChADEAQQCRAF";
const YTM_CLIENT_VERSION: &str = "1.20250101.01.00";
const MAX_WALK_NODES: usize = 30_000;
const MAX_WALK_DEPTH: usize = 40;
const MAX_CANDIDATES: usize = 50;
const LEAD_SECONDS: i64 = 4;
const MAX_EXTRA_SECONDS: i64 = 240;

const KEPT_ARTISTS: &[&str] = &[
    "crosby, stills, nash & young",
    "crosby, stills & nash",
    "emerson, lake & palmer",
    "earth, wind & fire",
    "tyler, the creator",
    "simon & garfunkel",
    "syd barrett",
    "pete & bas",
    "pe & ne",
    "ac/dc",
];

const VERSION_KINDS: &[&str] = &[
    "drum and bass",
    "drum & bass",
    "bass boosted",
    "drum n bass",
    "future bass",
    "jersey club",
    "bassboosted",
    "deep house",
    "tech house",
    "uk garage",
    "instrumental",
    "remastered",
    "orchestral",
    "electronic",
    "breakbeat",
    "hardstyle",
    "hardcore",
    "nightcore",
    "brazilian",
    "synthwave",
    "cinematic",
    "reggaeton",
    "acoustic",
    "extended",
    "official",
    "original",
    "remaster",
    "hyperpop",
    "amapiano",
    "festival",
    "hip-hop",
    "hip hop",
    "bootleg",
    "dubstep",
    "electro",
    "ambient",
    "russian",
    "english",
    "speed up",
    "sped up",
    "mashup",
    "techno",
    "slowed",
    "reverb",
    "trance",
    "jungle",
    "garage",
    "remake",
    "radio",
    "short",
    "house",
    "phonk",
    "drill",
    "lo-fi",
    "piano",
    "metal",
    "chill",
    "club",
    "edit",
    "long",
    "live",
    "trap",
    "lofi",
    "jazz",
    "rock",
    "funk",
    "rave",
    "punk",
    "epic",
    "bass",
    "vip",
    "dub",
    "dnb",
    "d&b",
    "edm",
    "pop",
    "rap",
    "emo",
    "8d",
];

const OTHER_VERSION_WORDS: &[&str] = &[
    "live",
    "lyric",
    "lyrics",
    "visualizer",
    "visualiser",
    "audio",
    "cover",
    "slideshow",
    "photo",
    "static",
    "remix",
    "sped",
    "slowed",
    "reverb",
    "karaoke",
    "instrumental",
    "teaser",
    "trailer",
    "behind",
    "making",
    "reaction",
    "acoustic",
    "8d",
    "nightcore",
    "boosted",
    "extended",
    "piano",
    "tutorial",
    "practice",
    "performance",
    "session",
    "concert",
    "tour",
    "rehearsal",
    "shorts",
    "loop",
    "hour",
    "mashup",
    "parody",
];

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct MusicVideoMatchResult {
    pub video_id: Option<String>,
    pub thumbnail_url: Option<String>,
    pub cached: bool,
}

#[derive(Debug, Clone)]
struct VideoCandidate {
    id: String,
    title: String,
    artist: String,
    duration_sec: Option<i64>,
    music_video_type: Option<String>,
}

fn fold_latin_char(c: char) -> char {
    match c {
        'à' | 'á' | 'â' | 'ã' | 'ä' | 'å' | 'ā' | 'ă' | 'ą' => 'a',
        'æ' => 'a',
        'ç' | 'ć' | 'č' => 'c',
        'ď' | 'đ' => 'd',
        'è' | 'é' | 'ê' | 'ë' | 'ē' | 'ė' | 'ę' | 'ě' => 'e',
        'ì' | 'í' | 'î' | 'ï' | 'ī' | 'į' => 'i',
        'ł' => 'l',
        'ñ' | 'ń' | 'ň' => 'n',
        'ò' | 'ó' | 'ô' | 'õ' | 'ö' | 'ø' | 'ō' | 'ő' => 'o',
        'ř' => 'r',
        'ś' | 'š' | 'ş' => 's',
        'ť' => 't',
        'ù' | 'ú' | 'û' | 'ü' | 'ū' | 'ů' | 'ű' | 'ų' => 'u',
        'ý' | 'ÿ' => 'y',
        'ź' | 'ż' | 'ž' => 'z',
        'ß' => 's',
        '\u{0300}'..='\u{036f}' => '\0',
        other => other,
    }
}

pub fn video_match_clean(raw: &str) -> String {
    let mut out = String::with_capacity(raw.len() + 8);
    let mut last_space = true;
    for ch in raw.chars() {
        for lc in ch.to_lowercase() {
            if lc == '&' {
                if !last_space {
                    out.push(' ');
                }
                out.push_str("and");
                out.push(' ');
                last_space = true;
                continue;
            }
            let folded = fold_latin_char(lc);
            if folded == '\0' {
                continue;
            }
            if folded.is_alphanumeric() {
                out.push(folded);
                last_space = false;
            } else if !last_space {
                out.push(' ');
                last_space = true;
            }
        }
    }
    out.trim().to_string()
}

fn is_word_boundary_char(c: Option<char>) -> bool {
    match c {
        None => true,
        Some(ch) => !ch.is_alphanumeric(),
    }
}

fn replace_case_insensitive_bounded(input: &str, needle: &str, placeholder: &str) -> Option<(String, String)> {
    let lower_in: Vec<char> = input.to_lowercase().chars().collect();
    let orig_chars: Vec<char> = input.chars().collect();
    // Bail out safely if lowercasing changed length
    if lower_in.len() != orig_chars.len() {
        return None;
    }
    let needle_chars: Vec<char> = needle.to_lowercase().chars().collect();
    if needle_chars.is_empty() || needle_chars.len() > lower_in.len() {
        return None;
    }
    let mut i = 0;
    let mut out = String::new();
    let mut captured: Option<String> = None;
    while i <= lower_in.len() - needle_chars.len() {
        if lower_in[i..i + needle_chars.len()] == needle_chars[..] {
            let before = if i == 0 { None } else { Some(orig_chars[i - 1]) };
            let after_idx = i + needle_chars.len();
            let after = orig_chars.get(after_idx).copied();
            if is_word_boundary_char(before) && is_word_boundary_char(after) {
                if captured.is_none() {
                    captured = Some(orig_chars[i..after_idx].iter().collect());
                }
                out.push_str(placeholder);
                i = after_idx;
                continue;
            }
        }
        out.push(orig_chars[i]);
        i += 1;
    }
    out.extend(orig_chars[i..].iter());
    captured.map(|cap| (out, cap))
}

fn is_version_kind_phrase(s: &str) -> bool {
    let lower = s.trim().to_lowercase();
    if lower.is_empty() {
        return false;
    }
    let mut tokens = lower.split(|c: char| c.is_whitespace() || c == '+' || c == '&' || c == '/' || c == '-');
    let mut saw_any = false;
    while let Some(tok) = tokens.next() {
        if tok.is_empty() {
            continue;
        }
        saw_any = true;
        let is_year = tok.len() == 4 && tok.chars().all(|c| c.is_ascii_digit());
        if is_year || VERSION_KINDS.contains(&tok) {
            continue;
        }
        // Check multi-word kinds
        let rest_ok = VERSION_KINDS
            .iter()
            .any(|k| k.contains(' ') && lower.contains(k));
        if !rest_ok {
            return false;
        }
    }
    saw_any
}

fn strip_role_prefix(inner: &str) -> Option<String> {
    let trimmed = inner.trim();
    let lower = trimmed.to_lowercase();
    for prefix in &[
        "featuring ",
        "feat. ",
        "feat ",
        "ft. ",
        "ft ",
        "remixed by ",
        "remix by ",
        "remix ",
        "remixed ",
        "produced by ",
        "prod. by ",
        "prod by ",
        "prod. ",
        "prod ",
        "instr. by ",
        "instr by ",
        "instr. ",
        "instr ",
    ] {
        if lower.starts_with(prefix) {
            let cut = prefix.len();
            if let Some(rest) = trimmed.get(cut..) {
                let r = rest.trim();
                if !r.is_empty() {
                    return Some(r.to_string());
                }
            }
        }
    }
    None
}

fn strip_role_suffix(inner: &str) -> Option<String> {
    let trimmed = inner.trim();
    let lower = trimmed.to_lowercase();
    for suffix in &[" remix", " prod.", " prod", " instr.", " instr"] {
        if lower.ends_with(suffix) {
            let end = trimmed.len().saturating_sub(suffix.len());
            if let Some(rest) = trimmed.get(..end) {
                let r = rest.trim();
                if !r.is_empty() {
                    return Some(r.to_string());
                }
            }
        }
    }
    None
}

fn is_not_a_credit(inner: &str) -> bool {
    let lower = inner.trim().to_lowercase();
    for tail in &[" remix", " cover", " mix", " edit", " version", " rework", " flip"] {
        if let Some(head) = lower.strip_suffix(tail) {
            let h = head.trim();
            if h.is_empty() || is_version_kind_phrase(h) {
                return true;
            }
        }
    }
    matches!(
        lower.as_str(),
        "remix" | "cover" | "mix" | "edit" | "version" | "rework" | "flip"
    ) || is_version_kind_phrase(&lower)
}

fn split_bare_roles(s: &str) -> Vec<String> {
    let mut parts = Vec::new();
    let mut current = String::new();
    let tokens: Vec<&str> = s.split_whitespace().collect();
    let mut i = 0;
    while i < tokens.len() {
        let low = tokens[i].to_lowercase();
        let next_low = tokens.get(i + 1).map(|t| t.to_lowercase()).unwrap_or_default();
        let role_len = if (low == "remixed" || low == "produced" || low == "prod." || low == "prod" || low == "instr." || low == "instr")
            && next_low == "by"
        {
            2
        } else if matches!(
            low.as_str(),
            "feat." | "feat" | "ft." | "ft" | "featuring" | "remix" | "remixed" | "prod." | "prod" | "instr." | "instr"
        ) {
            1
        } else {
            0
        };
        if role_len > 0 && !current.trim().is_empty() {
            parts.push(current.trim().to_string());
            current.clear();
            i += role_len;
            continue;
        }
        if !current.is_empty() {
            current.push(' ');
        }
        current.push_str(tokens[i]);
        i += 1;
    }
    if !current.trim().is_empty() {
        parts.push(current.trim().to_string());
    }
    parts
}

fn split_unless_tiny(s: &str, seps: &[&str]) -> Vec<String> {
    let mut out = vec![s.to_string()];
    for sep in seps {
        let mut next = Vec::new();
        for piece in out {
            let split: Vec<&str> = piece.split(sep).collect();
            if split.len() > 1 && split.iter().all(|p| p.trim().chars().count() >= 2) {
                next.extend(split.into_iter().map(|p| p.trim().to_string()));
            } else {
                next.push(piece);
            }
        }
        out = next;
    }
    out
}

fn split_smart_commas(s: &str) -> Vec<String> {
    let mut out = Vec::new();
    let mut start = 0;
    for (idx, ch) in s.char_indices() {
        if ch == ',' {
            let after = s[idx + 1..].trim_start();
            let first_char = after.chars().next();
            let first_word = after
                .split(|c: char| !c.is_alphanumeric())
                .next()
                .unwrap_or("")
                .to_lowercase();
            let keep_comma = first_char.map(|c| c.is_ascii_digit()).unwrap_or(false)
                || matches!(first_word.as_str(), "the" | "and" | "of" | "a" | "an");
            if !keep_comma {
                let piece = s[start..idx].trim();
                if !piece.is_empty() {
                    out.push(piece.to_string());
                }
                start = idx + 1;
            }
        }
    }
    let tail = s[start..].trim();
    if !tail.is_empty() {
        out.push(tail.to_string());
    }
    out
}

fn split_joiners(s: &str) -> Vec<String> {
    let mut tokens: Vec<&str> = s.split_whitespace().collect();
    if tokens.len() < 3 {
        return vec![s.to_string()];
    }
    let mut groups: Vec<String> = Vec::new();
    let mut buf: Vec<&str> = Vec::new();
    for tok in tokens.drain(..) {
        let low = tok.to_lowercase();
        if matches!(low.as_str(), "&" | "x" | "vs" | "vs.") && !buf.is_empty() {
            groups.push(buf.join(" "));
            buf.clear();
        } else {
            buf.push(tok);
        }
    }
    if !buf.is_empty() {
        groups.push(buf.join(" "));
    }
    if groups.len() > 1 && groups.iter().all(|g| g.trim().chars().count() >= 2) {
        groups
    } else {
        vec![s.to_string()]
    }
}

/// 1:1 port of Flutter's `splitArtistCredits` (`lib/core/utils/artist_credits.dart`).
pub fn split_artist_credits(raw: &str) -> Vec<String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return Vec::new();
    }

    let mut work = trimmed.to_string();
    let mut restored: Vec<String> = Vec::new();
    for name in KEPT_ARTISTS {
        let placeholder = format!("\u{E000}{}\u{E001}", restored.len());
        if let Some((replaced, orig)) = replace_case_insensitive_bounded(&work, name, &placeholder) {
            work = replaced;
            restored.push(orig);
        }
    }

    // Extract bracketed credits
    let mut main_text = String::new();
    let mut featured: Vec<String> = Vec::new();
    let chars: Vec<char> = work.chars().collect();
    let mut i = 0;
    while i < chars.len() {
        if chars[i] == '(' || chars[i] == '[' {
            let close = if chars[i] == '(' { ')' } else { ']' };
            if let Some(rel) = chars[i + 1..].iter().position(|&c| c == close) {
                let inner: String = chars[i + 1..i + 1 + rel].iter().collect();
                let before_role = strip_role_prefix(&inner);
                let after_role = strip_role_suffix(&inner);
                if let Some(names) = before_role.or(after_role) {
                    if !is_version_kind_phrase(&names) {
                        featured.push(names);
                        main_text.push(' ');
                        i += rel + 2;
                        continue;
                    }
                }
                if is_not_a_credit(&inner) {
                    main_text.push(' ');
                    i += rel + 2;
                    continue;
                }
                main_text.extend(chars[i..=i + 1 + rel].iter());
                i += rel + 2;
                continue;
            }
        }
        main_text.push(chars[i]);
        i += 1;
    }

    let mut seeds = split_bare_roles(&main_text);
    seeds.extend(featured);

    let mut result: Vec<String> = Vec::new();
    let mut seen: HashSet<String> = HashSet::new();
    for seed in seeds {
        for p1 in split_unless_tiny(&seed, &[";", "/", "\\"]) {
            for p2 in split_smart_commas(&p1) {
                for p3 in split_joiners(&p2) {
                    let mut final_name = p3;
                    for (idx, orig) in restored.iter().enumerate() {
                        let ph = format!("\u{E000}{idx}\u{E001}");
                        if final_name.contains(&ph) {
                            final_name = final_name.replace(&ph, orig);
                        }
                    }
                    let clean = final_name.trim().to_string();
                    if !clean.is_empty() && seen.insert(clean.clone()) {
                        result.push(clean);
                    }
                }
            }
        }
    }
    result
}

fn clean_artist_key(raw: &str) -> String {
    let mut c = video_match_clean(raw);
    for suffix in &[" vevo", " official", " topic"] {
        if let Some(stripped) = c.strip_suffix(suffix) {
            c = stripped.trim().to_string();
            break;
        }
    }
    c
}

fn same_artist(a: &str, b: &str) -> bool {
    let ca = clean_artist_key(a);
    let cb = clean_artist_key(b);
    if ca.is_empty() || cb.is_empty() {
        return false;
    }
    if ca == cb {
        return true;
    }
    let ka: String = ca.chars().filter(|ch| !ch.is_whitespace()).collect();
    let kb: String = cb.chars().filter(|ch| !ch.is_whitespace()).collect();
    ka == kb || ka == format!("the{kb}") || kb == format!("the{ka}")
}

const NOISE_WORDS: &[&str] = &[
    "official", "video", "hd", "hq", "4k", "remaster", "remastered", "explicit", "clean",
    "uncensored", "mv",
];

fn bracket_has_noise_word(inner: &str) -> bool {
    let low = inner.to_lowercase();
    // Flutter `\b(?:official|video|hd|hq|4k|remaster(?:ed)?|explicit|clean|uncensored|mv|m/v|music video)\b`
    let mut word = String::new();
    let mut words: Vec<String> = Vec::new();
    for ch in low.chars() {
        if ch.is_alphanumeric() || ch == '_' {
            word.push(ch);
        } else {
            if !word.is_empty() {
                words.push(std::mem::take(&mut word));
            }
        }
    }
    if !word.is_empty() {
        words.push(word);
    }
    words.iter().any(|w| NOISE_WORDS.contains(&w.as_str())) || low.contains("m/v")
}

/// 1:1 with Flutter `_baseTitle`: drop noise brackets, then everything from a `feat.`/`ft.`/`featuring`
/// marker through the next closing bracket (or end of string), then `videoMatchClean`.
fn strip_noise_brackets(raw: &str) -> String {
    let chars: Vec<char> = raw.chars().collect();
    let mut stage1 = String::new();
    let mut i = 0;
    while i < chars.len() {
        if chars[i] == '(' || chars[i] == '[' {
            if let Some(rel) = chars[i + 1..].iter().position(|&c| c == ')' || c == ']') {
                let inner: String = chars[i + 1..i + 1 + rel].iter().collect();
                if bracket_has_noise_word(&inner) {
                    stage1.push(' ');
                    i += rel + 2;
                    continue;
                }
            }
        }
        stage1.push(chars[i]);
        i += 1;
    }
    let s: Vec<char> = stage1.chars().collect();
    let lower: Vec<char> = stage1.to_lowercase().chars().collect();
    let mut out = String::new();
    let mut j = 0;
    while j < s.len() {
        let prev_boundary = j == 0 || !(lower.get(j - 1).map_or(false, |c| c.is_alphanumeric() || *c == '_'));
        let mut matched_len = 0usize;
        if prev_boundary && lower.len() == s.len() {
            for kw in ["featuring", "feat", "ft"] {
                let k: Vec<char> = kw.chars().collect();
                if lower[j..].starts_with(&k) {
                    let mut p = j + k.len();
                    if p < lower.len() && lower[p] == '.' {
                        p += 1;
                    }
                    if p < lower.len() && lower[p].is_whitespace() {
                        while p < s.len() && s[p] != ')' && s[p] != ']' {
                            p += 1;
                        }
                        if p < s.len() {
                            p += 1;
                        }
                        matched_len = p - j;
                        break;
                    }
                }
            }
        }
        if matched_len > 0 {
            // also drop one optional opening bracket just before the marker
            while out.ends_with(' ') {
                out.pop();
            }
            if out.ends_with('(') || out.ends_with('[') {
                out.pop();
            }
            out.push(' ');
            j += matched_len;
        } else {
            out.push(s[j]);
            j += 1;
        }
    }
    video_match_clean(&out)
}
fn is_official_video(cand: &VideoCandidate) -> bool {
    if let Some(mv_type) = cand.music_video_type.as_deref() {
        if mv_type == "MUSIC_VIDEO_TYPE_ATV" {
            return false;
        }
        if mv_type == "MUSIC_VIDEO_TYPE_OMV" {
            return true;
        }
    }
    let low_title = video_match_clean(&cand.title);
    if low_title.contains("official music video")
        || low_title.contains("official video")
        || low_title.contains("official mv")
        || low_title.contains("music video")
    {
        return true;
    }
    cand.artist.trim().to_lowercase().ends_with("vevo")
}

pub fn is_music_video_for(
    song_artist: &str,
    song_title: &str,
    song_duration_sec: Option<i64>,
    cand_title: &str,
    cand_artist: &str,
    cand_duration_sec: Option<i64>,
    music_video_type: Option<&str>,
) -> bool {
    let cand = VideoCandidate {
        id: String::new(),
        title: cand_title.to_string(),
        artist: cand_artist.to_string(),
        duration_sec: cand_duration_sec,
        music_video_type: music_video_type.map(|s| s.to_string()),
    };

    // Gate 1: Official video
    if !is_official_video(&cand) {
        return false;
    }

    // Gate 2: Artist match
    let song_artists = split_artist_credits(song_artist);
    let cand_artists = split_artist_credits(cand_artist);
    let artist_matches = !song_artists.is_empty()
        && cand_artists
            .iter()
            .any(|ca| song_artists.iter().any(|sa| same_artist(ca, sa)));
    if !artist_matches {
        return false;
    }

    // Gate 3: Base title exact match (stripping leading "Artist - " prefix when it matches song artist)
    let mut title_to_check = cand_title.trim().to_string();
    for sep in &[" - ", " – ", " — "] {
        if let Some((left, right)) = title_to_check.split_once(sep) {
            let left_artists = split_artist_credits(left);
            if left_artists
                .iter()
                .any(|la| song_artists.iter().any(|sa| same_artist(la, sa)))
            {
                title_to_check = right.trim().to_string();
                break;
            }
        }
    }
    let wanted = strip_noise_brackets(song_title);
    if wanted.is_empty() || strip_noise_brackets(&title_to_check) != wanted {
        return false;
    }

    // Gate 4: Alternate-version blocklist
    let song_words: HashSet<String> = video_match_clean(song_title)
        .split_whitespace()
        .map(|s| s.to_string())
        .collect();
    for word in video_match_clean(cand_title).split_whitespace() {
        if OTHER_VERSION_WORDS.contains(&word) && !song_words.contains(word) {
            return false;
        }
    }

    // Gate 5: Duration tolerance
    if let (Some(sd), Some(cd)) = (song_duration_sec, cand_duration_sec) {
        if sd > 0 && cd > 0 && (cd < sd - LEAD_SECONDS || cd > sd + MAX_EXTRA_SECONDS) {
            return false;
        }
    }

    true
}

fn is_valid_video_id(s: &str) -> bool {
    s.len() == 11
        && s.bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-')
}

fn parse_clock_sec(s: &str) -> Option<i64> {
    let trimmed = s.trim();
    let parts: Vec<&str> = trimmed.split(':').collect();
    match parts.as_slice() {
        [m, sec] => {
            let mins = m.parse::<i64>().ok()?;
            let secs = sec.parse::<i64>().ok()?;
            if secs < 60 {
                Some(mins * 60 + secs)
            } else {
                None
            }
        }
        [h, m, sec] => {
            let hrs = h.parse::<i64>().ok()?;
            let mins = m.parse::<i64>().ok()?;
            let secs = sec.parse::<i64>().ok()?;
            if mins < 60 && secs < 60 {
                Some(hrs * 3600 + mins * 60 + secs)
            } else {
                None
            }
        }
        _ => None,
    }
}

fn collect_runs_text(col: &Value) -> String {
    let mut out = String::new();
    if let Some(runs) = col
        .pointer("/musicResponsiveListItemFlexColumnRenderer/text/runs")
        .and_then(|v| v.as_array())
    {
        for r in runs {
            if let Some(t) = r.get("text").and_then(|v| v.as_str()) {
                out.push_str(t);
            }
        }
    }
    out.trim().to_string()
}

fn walk_ytm_response(
    node: &Value,
    depth: usize,
    nodes_seen: &mut usize,
    video_types: &mut HashMap<String, String>,
    raw_items: &mut Vec<VideoCandidate>,
    seen_ids: &mut HashSet<String>,
) {
    if depth > MAX_WALK_DEPTH || *nodes_seen >= MAX_WALK_NODES {
        return;
    }
    *nodes_seen += 1;

    match node {
        Value::Object(map) => {
            // Capture watchEndpoint musicVideoType
            if let Some(we) = map.get("watchEndpoint").and_then(|v| v.as_object()) {
                if let (Some(vid), Some(mvt)) = (
                    we.get("videoId").and_then(|v| v.as_str()),
                    we.get("watchEndpointMusicSupportedConfigs")
                        .and_then(|v| v.pointer("/watchEndpointMusicConfig/musicVideoType"))
                        .and_then(|v| v.as_str()),
                ) {
                    if is_valid_video_id(vid) {
                        video_types
                            .entry(vid.to_string())
                            .or_insert_with(|| mvt.to_string());
                    }
                }
            }

            // Capture musicResponsiveListItemRenderer
            if raw_items.len() < MAX_CANDIDATES {
                if let Some(item) = map.get("musicResponsiveListItemRenderer") {
                    if let Some(cand) = parse_ytm_item(item) {
                        if seen_ids.insert(cand.id.clone()) {
                            raw_items.push(cand);
                        }
                    }
                }
            }

            for val in map.values() {
                walk_ytm_response(val, depth + 1, nodes_seen, video_types, raw_items, seen_ids);
            }
        }
        Value::Array(arr) => {
            for val in arr {
                walk_ytm_response(val, depth + 1, nodes_seen, video_types, raw_items, seen_ids);
            }
        }
        _ => {}
    }
}

fn parse_ytm_item(item: &Value) -> Option<VideoCandidate> {
    let flex = item.get("flexColumns").and_then(|v| v.as_array())?;
    if flex.is_empty() {
        return None;
    }
    let vid = item
        .pointer("/playlistItemData/videoId")
        .or_else(|| item.pointer("/navigationEndpoint/watchEndpoint/videoId"))
        .or_else(|| {
            flex[0].pointer(
                "/musicResponsiveListItemFlexColumnRenderer/text/runs/0/navigationEndpoint/watchEndpoint/videoId",
            )
        })
        .and_then(|v| v.as_str())
        .filter(|s| is_valid_video_id(s))?
        .to_string();

    let title = collect_runs_text(&flex[0]);
    if title.is_empty() {
        return None;
    }

    let mut artists: Vec<String> = Vec::new();
    let mut artist_fallback: Option<String> = None;
    let mut duration_sec: Option<i64> = None;

    for col in flex.iter().skip(1) {
        if let Some(runs) = col
            .pointer("/musicResponsiveListItemFlexColumnRenderer/text/runs")
            .and_then(|v| v.as_array())
        {
            for r in runs {
                let text = r.get("text").and_then(|v| v.as_str()).unwrap_or("").trim();
                if text.is_empty() {
                    continue;
                }
                if duration_sec.is_none() {
                    if let Some(d) = parse_clock_sec(text) {
                        duration_sec = Some(d);
                        continue;
                    }
                }
                let browse_id = r
                    .pointer("/navigationEndpoint/browseEndpoint/browseId")
                    .and_then(|v| v.as_str())
                    .unwrap_or("");
                if browse_id.starts_with("UC") && !artists.iter().any(|a| a == text) {
                    artists.push(text.to_string());
                } else if artist_fallback.is_none()
                    && text != "Song"
                    && text != "Video"
                    && text != "•"
                    && text != "·"
                    && !text.ends_with("views")
                {
                    artist_fallback = Some(text.to_string());
                }
            }
        }
    }

    if duration_sec.is_none() {
        if let Some(fixed) = item.get("fixedColumns").and_then(|v| v.as_array()) {
            for col in fixed {
                if let Some(runs) = col
                    .pointer("/musicResponsiveListItemFixedColumnRenderer/text/runs")
                    .and_then(|v| v.as_array())
                {
                    for r in runs {
                        let text = r.get("text").and_then(|v| v.as_str()).unwrap_or("").trim();
                        if let Some(d) = parse_clock_sec(text) {
                            duration_sec = Some(d);
                            break;
                        }
                    }
                }
            }
        }
    }

    let artist = if !artists.is_empty() {
        artists.join(", ")
    } else {
        artist_fallback.unwrap_or_default()
    };

    Some(VideoCandidate {
        id: vid,
        title,
        artist,
        duration_sec,
        music_video_type: None,
    })
}

pub fn thumbnail_url_for(video_id: &str) -> String {
    format!("https://i.ytimg.com/vi/{video_id}/hqdefault.jpg")
}

pub fn find_music_video(
    db: &LibraryDb,
    track_id: &str,
    artist: &str,
    title: &str,
    duration_ms: i64,
    force: bool,
) -> Result<MusicVideoMatchResult, String> {
    // One-time purge: matching rules now mirror Flutter 1:1, so drop matches made by the older looser rules.
    if db.get_setting("mv_match_rules").ok().flatten().as_deref() != Some("flutter-v1") {
        let _ = db.clear_music_video_matches();
        let _ = db.set_setting("mv_match_rules", "flutter-v1");
    }
    if !force && !track_id.trim().is_empty() {
        if let Some(cached) = db.get_music_video_match(track_id)? {
            if cached.is_empty() {
                return Ok(MusicVideoMatchResult {
                    video_id: None,
                    thumbnail_url: None,
                    cached: true,
                });
            }
            return Ok(MusicVideoMatchResult {
                thumbnail_url: Some(thumbnail_url_for(&cached)),
                video_id: Some(cached),
                cached: true,
            });
        }
    }

    let raw_query = format!("{} {}", artist.trim(), title.trim())
        .trim()
        .to_string();
    if raw_query.is_empty() {
        return Ok(MusicVideoMatchResult {
            video_id: None,
            thumbnail_url: None,
            cached: false,
        });
    }
    let query: String = raw_query.chars().take(200).collect();

    let agent = ureq::AgentBuilder::new()
        .timeout_connect(Duration::from_secs(6))
        .timeout_read(Duration::from_secs(12))
        .user_agent("Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0 Mobile Safari/537.36")
        .build();

    let body = json!({
        "context": {
            "client": {
                "clientName": "WEB_REMIX",
                "clientVersion": YTM_CLIENT_VERSION,
                "hl": "en",
                "gl": "US"
            }
        },
        "query": query,
        "params": YTM_VIDEOS_FILTER
    });

    let resp = agent
        .post("https://music.youtube.com/youtubei/v1/search?prettyPrint=false")
        .set("Accept", "application/json")
        .set("Content-Type", "application/json")
        .set("Origin", "https://music.youtube.com")
        .set("X-YouTube-Client-Name", "67")
        .set("X-YouTube-Client-Version", YTM_CLIENT_VERSION)
        .send_json(body)
        .map_err(|e| format!("youtube music search failed: {e}"))?;

    let json_val: Value = resp
        .into_json()
        .map_err(|e| format!("youtube music response parse failed: {e}"))?;

    let mut video_types = HashMap::new();
    let mut candidates = Vec::new();
    let mut seen_ids = HashSet::new();
    let mut nodes_seen = 0;

    if let Some(contents) = json_val.get("contents") {
        walk_ytm_response(
            contents,
            0,
            &mut nodes_seen,
            &mut video_types,
            &mut candidates,
            &mut seen_ids,
        );
    }

    let song_sec = if duration_ms > 0 {
        Some(duration_ms / 1000)
    } else {
        None
    };

    let mut matched: Option<String> = None;
    for mut cand in candidates {
        cand.music_video_type = video_types.get(&cand.id).cloned();
        if is_music_video_for(
            artist,
            title,
            song_sec,
            &cand.title,
            &cand.artist,
            cand.duration_sec,
            cand.music_video_type.as_deref(),
        ) {
            matched = Some(cand.id);
            break;
        }
    }

    if !track_id.trim().is_empty() {
        let _ = db.put_music_video_match(track_id, matched.as_deref().unwrap_or(""));
    }

    Ok(MusicVideoMatchResult {
        thumbnail_url: matched.as_deref().map(thumbnail_url_for),
        video_id: matched,
        cached: false,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn split_artist_credits_handles_protected_and_features() {
        assert_eq!(
            split_artist_credits("Tyler, the Creator feat. Kali Uchis"),
            vec!["Tyler, the Creator", "Kali Uchis"]
        );
        assert_eq!(
            split_artist_credits("Daft Punk & Pharrell Williams"),
            vec!["Daft Punk", "Pharrell Williams"]
        );
        assert_eq!(
            split_artist_credits("Song Artist (Radio Edit)"),
            vec!["Song Artist"]
        );
        assert_eq!(
            split_artist_credits("AC/DC"),
            vec!["AC/DC"]
        );
        assert_eq!(
            split_artist_credits("Earth, Wind & Fire, Emotions"),
            vec!["Earth, Wind & Fire", "Emotions"]
        );
        assert_eq!(
            split_artist_credits("Earth, Wind & Fire & The Emotions"),
            vec!["Earth, Wind & Fire", "The Emotions"]
        );
    }

    #[test]
    fn music_video_matcher_enforces_official_artist_title_blocklist_and_duration() {
        // Accepts exact official music video
        assert!(is_music_video_for(
            "Daft Punk",
            "Get Lucky",
            Some(248),
            "Daft Punk - Get Lucky (Official Video) ft. Pharrell Williams",
            "Daft Punk",
            Some(255),
            Some("MUSIC_VIDEO_TYPE_OMV"),
        ));
        // Rejects Art Track (ATV)
        assert!(!is_music_video_for(
            "Daft Punk",
            "Get Lucky",
            Some(248),
            "Get Lucky",
            "Daft Punk",
            Some(248),
            Some("MUSIC_VIDEO_TYPE_ATV"),
        ));
        // Rejects lyric video
        assert!(!is_music_video_for(
            "Daft Punk",
            "Get Lucky",
            Some(248),
            "Daft Punk - Get Lucky (Official Lyric Video)",
            "Daft Punk",
            Some(248),
            Some("MUSIC_VIDEO_TYPE_OMV"),
        ));
        // Rejects too short video (< song - 4s)
        assert!(!is_music_video_for(
            "Daft Punk",
            "Get Lucky",
            Some(248),
            "Get Lucky (Official Video)",
            "Daft Punk",
            Some(200),
            Some("MUSIC_VIDEO_TYPE_OMV"),
        ));
    }
}
