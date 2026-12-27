use serde::{Deserialize, Serialize};
use std::time::Duration;

use crate::db::LibraryDb;

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct LyricsWord {
    pub start_ms: i64,
    pub end_ms: Option<i64>,
    pub text: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct LyricsLine {
    pub start_ms: i64,
    pub end_ms: Option<i64>,
    pub text: String,
    pub words: Vec<LyricsWord>,
    #[serde(default)]
    pub is_backing: bool,
    #[serde(default)]
    pub is_gap: bool,
    #[serde(default)]
    pub end_stated: bool,
    #[serde(default)]
    pub background_text: Option<String>,
    #[serde(default)]
    pub background_words: Vec<LyricsWord>,
}

const MIN_INSTRUMENTAL_GAP_MS: i64 = 4_000;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct LyricsSearchCandidate {
    pub id: i64,
    pub title: String,
    pub artist: String,
    pub album: String,
    pub duration_sec: i64,
    pub synced: bool,
    pub provider: String,
    pub synced_lyrics: Option<String>,
    pub plain_lyrics: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct LyricsDocument {
    pub provider: String,
    pub format: String,
    pub synced: bool,
    pub word_synced: bool,
    pub lines: Vec<LyricsLine>,
    pub plain_text: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct ActiveLyricCursor {
    pub line_index: Option<usize>,
    pub word_index: Option<usize>,
}

pub fn lyrics_cache_key(artist: &str, title: &str, album: Option<&str>) -> String {
    format!(
        "{}|{}|{}",
        artist.trim().to_ascii_lowercase(),
        title.trim().to_ascii_lowercase(),
        album.unwrap_or("").trim().to_ascii_lowercase()
    )
}

/// Parse timestamp strings in formats:
/// - `mm:ss.xx`, `mm:ss.xxx`, `hh:mm:ss.xxx`, `mm:ss`
/// - `12.345s`, `12345ms`
pub fn parse_timestamp_ms(raw: &str) -> Option<i64> {
    let s = raw.trim();
    if s.is_empty() {
        return None;
    }
    if let Some(ms_str) = s.strip_suffix("ms") {
        return ms_str.trim().parse::<f64>().ok().map(|v| v.round() as i64);
    }
    if let Some(sec_str) = s.strip_suffix('s') {
        return sec_str
            .trim()
            .parse::<f64>()
            .ok()
            .map(|v| (v * 1000.0).round() as i64);
    }

    let parts: Vec<&str> = s.split(':').collect();
    match parts.as_slice() {
        [m_str, s_str] => {
            let mins: i64 = m_str.trim().parse().ok()?;
            let secs: f64 = s_str.trim().parse().ok()?;
            Some(mins * 60_000 + (secs * 1000.0).round() as i64)
        }
        [h_str, m_str, s_str] => {
            let hrs: i64 = h_str.trim().parse().ok()?;
            let mins: i64 = m_str.trim().parse().ok()?;
            let secs: f64 = s_str.trim().parse().ok()?;
            Some(hrs * 3_600_000 + mins * 60_000 + (secs * 1000.0).round() as i64)
        }
        _ => None,
    }
}

/// Strips leading voice/agent markers such as `v1:`, `v3:`, `v1000:`, `bg:`, `[v1:]`,
/// and fullwidth colon variants (`v1：`), repeatedly, without touching normal lyric text.
fn strip_voice_prefix(text: &str) -> &str {
    let mut s = text.trim_start();
    loop {
        let mut matched_len = 0usize;
        let bytes = s.as_bytes();
        // Optional opening '['
        let (has_bracket, start) = if bytes.first() == Some(&b'[') {
            (true, 1)
        } else {
            (false, 0)
        };
        let rest = &s[start..];
        let lower_prefix: Vec<u8> = rest.bytes().take(6).map(|b| b.to_ascii_lowercase()).collect();
        let after_token = if lower_prefix.first() == Some(&b'v') {
            let digits = rest[1..]
                .bytes()
                .take_while(|b| b.is_ascii_digit())
                .count();
            if (1..=4).contains(&digits) {
                Some(&rest[1 + digits..])
            } else {
                None
            }
        } else if lower_prefix.len() >= 2 && lower_prefix[0] == b'b' && lower_prefix[1] == b'g' {
            Some(&rest[2..])
        } else {
            None
        };
        if let Some(after_tok) = after_token {
            let mut cursor = after_tok.trim_start();
            if has_bracket {
                if let Some(after_colon) = cursor
                    .strip_prefix(':')
                    .or_else(|| cursor.strip_prefix('：'))
                {
                    let after_ws = after_colon.trim_start();
                    if let Some(after_close) = after_ws.strip_prefix(']') {
                        cursor = after_close.trim_start();
                        matched_len = s.len() - cursor.len();
                    }
                }
            } else if let Some(after_colon) = cursor
                .strip_prefix(':')
                .or_else(|| cursor.strip_prefix('：'))
            {
                cursor = after_colon.trim_start();
                matched_len = s.len() - cursor.len();
            }
        }
        if matched_len == 0 {
            break;
        }
        s = &s[matched_len..];
    }
    s
}

fn is_voice_bracket_tag(tag: &str) -> bool {
    let t = tag.trim();
    if let Some(inner) = t.strip_suffix(':').or_else(|| t.strip_suffix('：')) {
        let lower = inner.trim().to_ascii_lowercase();
        if lower == "bg" {
            return true;
        }
        if let Some(digits) = lower.strip_prefix('v') {
            return (1..=4).contains(&digits.len()) && digits.bytes().all(|b| b.is_ascii_digit());
        }
    }
    false
}

fn strip_voice_prefix_from_words(words: &mut Vec<LyricsWord>) {
    while let Some(first) = words.first_mut() {
        let stripped = strip_voice_prefix(&first.text);
        if stripped.len() == first.text.len() {
            break;
        }
        let cleaned = stripped.to_string();
        if cleaned.trim().is_empty() {
            words.remove(0);
        } else {
            first.text = cleaned;
            break;
        }
    }
    // Also handle split tokens like ["v1", ":", "Hello"] or ["v1:", "Hello"]
    if words.len() >= 2 {
        let w0 = words[0].text.trim().to_ascii_lowercase();
        let w1 = words[1].text.trim();
        let is_v_tok = w0 == "bg"
            || (w0.starts_with('v')
                && (2..=5).contains(&w0.len())
                && w0[1..].bytes().all(|b| b.is_ascii_digit()));
        if is_v_tok && (w1 == ":" || w1 == "：") {
            words.drain(0..2);
        }
    }
}

fn sanitize_document(mut doc: LyricsDocument) -> LyricsDocument {
    for line in &mut doc.lines {
        if line.is_gap {
            continue;
        }
        let clean_text = strip_voice_prefix(&line.text).trim().to_string();
        line.text = clean_text;
        strip_voice_prefix_from_words(&mut line.words);
        if let Some(bg) = line.background_text.take() {
            let clean_bg = strip_voice_prefix(&bg).trim().to_string();
            if !clean_bg.is_empty() {
                line.background_text = Some(clean_bg);
            }
        }
        strip_voice_prefix_from_words(&mut line.background_words);
    }
    if !doc.lines.is_empty() {
        doc.plain_text = doc
            .lines
            .iter()
            .filter(|l| !l.is_gap && !l.text.is_empty())
            .map(|l| l.text.as_str())
            .collect::<Vec<_>>()
            .join("\n");
    } else if !doc.plain_text.is_empty() {
        doc.plain_text = doc
            .plain_text
            .lines()
            .map(|l| strip_voice_prefix(l).trim_end())
            .collect::<Vec<_>>()
            .join("\n")
            .trim()
            .to_string();
    }
    doc
}

/// Parse standard LRC and Enhanced Word-Synced LRC (`<mm:ss.xx>word`).
pub fn parse_lrc(raw: &str, provider: &str) -> LyricsDocument {
    let mut lines: Vec<LyricsLine> = Vec::new();
    let mut has_word_sync = false;

    for raw_line in raw.lines() {
        let trimmed = raw_line.trim();
        if trimmed.is_empty() {
            continue;
        }
        let mut cursor = trimmed;
        let mut timestamps: Vec<i64> = Vec::new();

        while cursor.starts_with('[') {
            if let Some(close_idx) = cursor.find(']') {
                let tag = &cursor[1..close_idx];
                if let Some(ms) = parse_timestamp_ms(tag) {
                    timestamps.push(ms);
                    cursor = &cursor[close_idx + 1..];
                } else if !timestamps.is_empty()
                    && (tag.starts_with("bg:") || tag.starts_with("BG:"))
                {
                    // Trailing backing-vocal marker after timestamp(s) — keep timestamps and parse body below.
                    break;
                } else if !timestamps.is_empty() && is_voice_bracket_tag(tag) {
                    // Trailing voice/agent marker like [v1:] — skip tag and keep parsing line.
                    cursor = &cursor[close_idx + 1..];
                } else {
                    // Metadata tag like [ar:...], skip line
                    timestamps.clear();
                    break;
                }
            } else {
                break;
            }
        }

        if timestamps.is_empty() {
            continue;
        }

        let body = cursor.trim();
        // Explicit bare LRC timestamp (e.g. "[01:12.50]" with no text) marks the end of the
        // previous line and can open an instrumental break (1:1 Desktop Electron postprocess.js).
        if body.is_empty() {
            for ts in timestamps {
                lines.push(LyricsLine {
                    start_ms: ts,
                    end_ms: None,
                    text: String::new(),
                    words: Vec::new(),
                    is_backing: false,
                    is_gap: true,
                    end_stated: false,
                    background_text: None,
                    background_words: Vec::new(),
                });
            }
            continue;
        }
        let (is_backing, clean_body_raw) = if let Some(rest) = body
            .strip_prefix("[bg:")
            .or_else(|| body.strip_prefix("[BG:"))
        {
            (true, rest.trim_end_matches(']').trim())
        } else if let Some(rest) = body
            .strip_prefix("(bg)")
            .or_else(|| body.strip_prefix("(BG)"))
        {
            (true, rest.trim())
        } else {
            (false, body)
        };
        let clean_body = strip_voice_prefix(clean_body_raw);
        let (clean_text, words) = parse_enhanced_lrc_words(clean_body);
        if !words.is_empty() {
            has_word_sync = true;
        }

        for ts in timestamps {
            lines.push(LyricsLine {
                start_ms: ts,
                end_ms: None,
                text: clean_text.clone(),
                words: words.clone(),
                is_backing,
                is_gap: false,
                end_stated: false,
                background_text: None,
                background_words: Vec::new(),
            });
        }
    }

    lines.sort_by_key(|l| l.start_ms);
    let mut explicit_gaps = resolve_explicit_lrc_gaps(&mut lines);
    attach_backing_and_split_adlibs(&mut lines);
    for i in 0..lines.len() {
        let next_start = lines.get(i + 1).map(|l| l.start_ms);
        if lines[i].end_ms.is_none() {
            if let Some(ns) = next_start {
                lines[i].end_ms = Some(ns);
            }
        }
        let line_end = lines[i].end_ms;
        let words_len = lines[i].words.len();
        for w in 0..words_len {
            if lines[i].words[w].end_ms.is_none() {
                lines[i].words[w].end_ms = if w + 1 < words_len {
                    Some(lines[i].words[w + 1].start_ms)
                } else {
                    line_end
                };
            }
        }
        let bg_len = lines[i].background_words.len();
        for w in 0..bg_len {
            if lines[i].background_words[w].end_ms.is_none() {
                lines[i].background_words[w].end_ms = if w + 1 < bg_len {
                    Some(lines[i].background_words[w + 1].start_ms)
                } else {
                    line_end
                };
            }
        }
    }
    let lines = with_instrumental_gaps(lines, &mut explicit_gaps);

    let plain_text = if lines.is_empty() {
        raw.trim().to_string()
    } else {
        lines
            .iter()
            .filter(|l| !l.is_gap && !l.text.is_empty())
            .map(|l| l.text.as_str())
            .collect::<Vec<_>>()
            .join("\n")
    };

    sanitize_document(LyricsDocument {
        provider: provider.to_string(),
        format: if has_word_sync {
            "enhanced_lrc".to_string()
        } else if !lines.is_empty() {
            "lrc".to_string()
        } else {
            "plain".to_string()
        },
        synced: !lines.is_empty(),
        word_synced: has_word_sync,
        lines,
        plain_text,
    })
}

fn parse_enhanced_lrc_words(body: &str) -> (String, Vec<LyricsWord>) {
    let body = strip_voice_prefix(body);
    if !body.contains('<') || !body.contains('>') {
        return (body.to_string(), Vec::new());
    }

    let mut words: Vec<LyricsWord> = Vec::new();
    let mut rest = body;
    let mut full_text = String::new();

    while let Some(open_idx) = rest.find('<') {
        let before = &rest[..open_idx];
        if !before.is_empty() && words.is_empty() {
            let cleaned_before = strip_voice_prefix(before);
            if !cleaned_before.is_empty() {
                full_text.push_str(cleaned_before);
            }
        }
        let after_open = &rest[open_idx + 1..];
        let Some(close_idx) = after_open.find('>') else {
            break;
        };
        let tag = &after_open[..close_idx];
        let after_close = &after_open[close_idx + 1..];

        if let Some(ts) = parse_timestamp_ms(tag) {
            let next_open = after_close.find('<').unwrap_or(after_close.len());
            let mut word_text = after_close[..next_open].trim();
            if words.is_empty() {
                word_text = strip_voice_prefix(word_text).trim();
            }
            if !word_text.is_empty() {
                if !full_text.is_empty() && !full_text.ends_with(' ') {
                    full_text.push(' ');
                }
                full_text.push_str(word_text);
                words.push(LyricsWord {
                    start_ms: ts,
                    end_ms: None,
                    text: word_text.to_string(),
                });
            }
            rest = &after_close[next_open..];
        } else {
            full_text.push('<');
            full_text.push_str(tag);
            full_text.push('>');
            rest = after_close;
        }
    }

    strip_voice_prefix_from_words(&mut words);
    if words.is_empty() {
        (strip_voice_prefix(body).to_string(), Vec::new())
    } else {
        (strip_voice_prefix(full_text.trim()).trim().to_string(), words)
    }
}

/// Parse TTML lyrics (`<p begin="..." end="...">` and nested `<span begin="..." end="...">`).
pub fn parse_ttml(raw: &str, provider: &str) -> LyricsDocument {
    let mut lines: Vec<LyricsLine> = Vec::new();
    let mut has_word_sync = false;
    let mut scan = raw;

    while let Some(p_start) = find_tag_start(scan, "p") {
        let after_p = &scan[p_start..];
        let Some(open_end) = after_p.find('>') else {
            break;
        };
        let open_tag = &after_p[..open_end + 1];
        let body_start = &after_p[open_end + 1..];
        let Some(close_idx) = body_start.find("</p>") else {
            break;
        };
        let p_body = &body_start[..close_idx];

        let p_begin = extract_xml_attr(open_tag, "begin").and_then(|v| parse_timestamp_ms(&v));
        let p_end = extract_xml_attr(open_tag, "end").and_then(|v| parse_timestamp_ms(&v));
        let p_is_backing = extract_xml_attr(open_tag, "ttm:role")
            .or_else(|| extract_xml_attr(open_tag, "role"))
            .map(|r| r.eq_ignore_ascii_case("x-bg"))
            .unwrap_or(false);

        let mut words = Vec::new();
        let mut bg_words = Vec::new();
        let mut span_scan = p_body;
        let mut collected_text = String::new();
        let mut collected_bg_text = String::new();

        while let Some(s_start) = find_tag_start(span_scan, "span") {
            let after_s = &span_scan[s_start..];
            let Some(s_open_end) = after_s.find('>') else {
                break;
            };
            let s_open_tag = &after_s[..s_open_end + 1];
            let s_body_start = &after_s[s_open_end + 1..];
            let Some(s_close_idx) = find_matching_span_close(s_body_start) else {
                break;
            };
            let s_role = extract_xml_attr(s_open_tag, "ttm:role")
                .or_else(|| extract_xml_attr(s_open_tag, "role"))
                .unwrap_or_default()
                .to_ascii_lowercase();
            let s_inner = &s_body_start[..s_close_idx];
            if s_role == "x-translation" || s_role == "x-roman" {
                span_scan = &s_body_start[s_close_idx + "</span>".len()..];
                continue;
            }
            let s_is_bg = p_is_backing || s_role == "x-bg";
            let s_text = decode_xml_entities(&strip_xml_tags(s_inner));
            let s_begin =
                extract_xml_attr(s_open_tag, "begin").and_then(|v| parse_timestamp_ms(&v));
            let s_end = extract_xml_attr(s_open_tag, "end").and_then(|v| parse_timestamp_ms(&v));

            if s_is_bg && s_inner.contains("<span") {
                // Nested timed spans inside an x-bg wrapper span
                let mut bg_scan = s_inner;
                while let Some(bs) = find_tag_start(bg_scan, "span") {
                    let b_after = &bg_scan[bs..];
                    let Some(b_open_end) = b_after.find('>') else { break };
                    let b_open_tag = &b_after[..b_open_end + 1];
                    let b_body_start = &b_after[b_open_end + 1..];
                    let Some(b_close_idx) = b_body_start.find("</span>") else { break };
                    let b_txt = decode_xml_entities(&strip_xml_tags(&b_body_start[..b_close_idx]));
                    let b_begin = extract_xml_attr(b_open_tag, "begin").and_then(|v| parse_timestamp_ms(&v));
                    let b_end = extract_xml_attr(b_open_tag, "end").and_then(|v| parse_timestamp_ms(&v));
                    let cleaned = b_txt.trim();
                    if let Some(bb) = b_begin {
                        if !cleaned.is_empty() {
                            if !collected_bg_text.is_empty() && !collected_bg_text.ends_with(' ') {
                                collected_bg_text.push(' ');
                            }
                            collected_bg_text.push_str(cleaned);
                            bg_words.push(LyricsWord {
                                start_ms: bb,
                                end_ms: b_end,
                                text: cleaned.to_string(),
                            });
                        }
                    }
                    bg_scan = &b_body_start[b_close_idx + "</span>".len()..];
                }
            } else if let Some(sb) = s_begin {
                let cleaned = s_text.trim();
                if !cleaned.is_empty() {
                    if s_is_bg {
                        if !collected_bg_text.is_empty() && !collected_bg_text.ends_with(' ') {
                            collected_bg_text.push(' ');
                        }
                        collected_bg_text.push_str(cleaned);
                        bg_words.push(LyricsWord {
                            start_ms: sb,
                            end_ms: s_end,
                            text: cleaned.to_string(),
                        });
                    } else {
                        if !collected_text.is_empty() && !collected_text.ends_with(' ') {
                            collected_text.push(' ');
                        }
                        collected_text.push_str(cleaned);
                        words.push(LyricsWord {
                            start_ms: sb,
                            end_ms: s_end,
                            text: cleaned.to_string(),
                        });
                    }
                }
            } else if s_is_bg {
                let cleaned = s_text.trim();
                if !cleaned.is_empty() {
                    if !collected_bg_text.is_empty() && !collected_bg_text.ends_with(' ') {
                        collected_bg_text.push(' ');
                    }
                    collected_bg_text.push_str(cleaned);
                }
            }
            span_scan = &s_body_start[s_close_idx + "</span>".len()..];
        }

        let line_text = if !collected_text.is_empty() {
            collected_text.trim().to_string()
        } else if p_is_backing && !collected_bg_text.is_empty() {
            collected_bg_text.trim().to_string()
        } else {
            decode_xml_entities(&strip_xml_tags(p_body))
                .split_whitespace()
                .collect::<Vec<_>>()
                .join(" ")
        };

        if !words.is_empty() || !bg_words.is_empty() {
            has_word_sync = true;
        }

        if let Some(start_ms) = p_begin
            .or_else(|| words.first().map(|w| w.start_ms))
            .or_else(|| bg_words.first().map(|w| w.start_ms))
        {
            if !line_text.is_empty() {
                let bg_text_opt = if p_is_backing || collected_bg_text.trim().is_empty() {
                    None
                } else {
                    Some(collected_bg_text.trim().to_string())
                };
                lines.push(LyricsLine {
                    start_ms,
                    end_ms: p_end,
                    text: line_text,
                    words: if p_is_backing && words.is_empty() { bg_words.clone() } else { words },
                    is_backing: p_is_backing,
                    is_gap: false,
                    end_stated: p_end.is_some(),
                    background_text: bg_text_opt,
                    background_words: if p_is_backing { Vec::new() } else { bg_words },
                });
            }
        }

        scan = &body_start[close_idx + "</p>".len()..];
    }

    lines.sort_by_key(|l| l.start_ms);
    attach_backing_and_split_adlibs(&mut lines);
    let mut no_explicit = Vec::new();
    let lines = with_instrumental_gaps(lines, &mut no_explicit);
    let plain_text = lines
        .iter()
        .filter(|l| !l.is_gap && !l.text.is_empty())
        .map(|l| l.text.as_str())
        .collect::<Vec<_>>()
        .join("\n");

    sanitize_document(LyricsDocument {
        provider: provider.to_string(),
        format: "ttml".to_string(),
        synced: !lines.is_empty(),
        word_synced: has_word_sync,
        lines,
        plain_text,
    })
}

fn sanitize_lyrics_input(raw: &str) -> String {
    let cleaned: String = raw
        .trim_start_matches('\u{FEFF}')
        .chars()
        .filter(|&c| c == '\n' || c == '\t' || (c >= ' ' && c != '\u{007F}'))
        .collect();
    cleaned.trim().to_string()
}

/// Parses Lokal Desktop / Mobile `LOKAL_LYRICS` v1 private JSON format:
/// `{"lokal":1,"sync":"line"|"syllable"|"word"|"none","lines":[{"t":10.218,"e":14.316,"x":"...","w":[["word",start,end,spaced]],"b":"...","bw":[...],"a":"v1"|"bg"}]}`
pub fn parse_lokal_private_json(raw: &str, provider: &str) -> Option<LyricsDocument> {
    let trimmed = raw.trim();
    if !trimmed.starts_with('{') || !trimmed.contains("\"lokal\"") {
        return None;
    }
    let val: serde_json::Value = serde_json::from_str(trimmed).ok()?;
    if val.get("lokal").and_then(|v| v.as_i64()) != Some(1) {
        return None;
    }
    let arr = val.get("lines")?.as_array()?;
    let to_ms = |v: Option<&serde_json::Value>| -> Option<i64> {
        let s = v?.as_f64()?;
        if !s.is_finite() || s < 0.0 {
            return None;
        }
        Some((s * 1000.0).round() as i64)
    };
    let parse_units = |entries: Option<&serde_json::Value>| -> Vec<LyricsWord> {
        let Some(list) = entries.and_then(|v| v.as_array()) else {
            return Vec::new();
        };
        let mut out = Vec::new();
        for u in list {
            let Some(tuple) = u.as_array() else { continue };
            if tuple.len() < 3 { continue; }
            let Some(txt) = tuple[0].as_str() else { continue };
            let (Some(st), Some(en)) = (to_ms(Some(&tuple[1])), to_ms(Some(&tuple[2]))) else { continue };
            if en < st { continue; }
            let spaced = tuple.get(3).and_then(|v| v.as_i64()) == Some(1);
            out.push(LyricsWord {
                start_ms: st,
                end_ms: Some(en),
                text: if spaced { format!("{txt} ") } else { txt.to_string() },
            });
        }
        out
    };

    let mut lines = Vec::new();
    let mut has_word_sync = false;
    for entry in arr {
        let Some(start_ms) = to_ms(entry.get("t")) else { continue };
        let Some(text_raw) = entry.get("x").and_then(|v| v.as_str()) else { continue };
        let text = text_raw.trim().to_string();
        if text.is_empty() { continue; }
        let end_ms = to_ms(entry.get("e"));
        let words = parse_units(entry.get("w"));
        let bg_words = parse_units(entry.get("bw"));
        if !words.is_empty() || !bg_words.is_empty() {
            has_word_sync = true;
        }
        let bg_text = entry
            .get("b")
            .and_then(|v| v.as_str())
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty());
        let is_backing = entry
            .get("a")
            .and_then(|v| v.as_str())
            .map(|a| a.eq_ignore_ascii_case("bg") || a.eq_ignore_ascii_case("x-bg"))
            .unwrap_or(false);
        lines.push(LyricsLine {
            start_ms,
            end_ms,
            text,
            words,
            is_backing,
            is_gap: false,
            end_stated: end_ms.is_some(),
            background_text: bg_text,
            background_words: bg_words,
        });
    }
    if lines.is_empty() {
        return None;
    }

    lines.sort_by_key(|l| l.start_ms);
    attach_backing_and_split_adlibs(&mut lines);
    for i in 0..lines.len() {
        if lines[i].end_ms.is_none() {
            if let Some(ns) = lines.get(i + 1).map(|l| l.start_ms) {
                lines[i].end_ms = Some(ns);
            }
        }
    }
    let mut no_explicit = Vec::new();
    let lines = with_instrumental_gaps(lines, &mut no_explicit);
    let plain_text = lines
        .iter()
        .filter(|l| !l.is_gap && !l.text.is_empty())
        .map(|l| l.text.as_str())
        .collect::<Vec<_>>()
        .join("\n");

    let sync_kind = val.get("sync").and_then(|v| v.as_str()).unwrap_or("line");
    let synced = sync_kind != "none" && !lines.is_empty();
    let format = if has_word_sync {
        "lokal_syllable"
    } else if synced {
        "lokal_line"
    } else {
        "plain"
    };
    Some(sanitize_document(LyricsDocument {
        provider: provider.to_string(),
        format: format.to_string(),
        synced,
        word_synced: has_word_sync,
        lines,
        plain_text,
    }))
}

pub fn parse_auto(raw: &str, provider: &str) -> LyricsDocument {
    let cleaned = sanitize_lyrics_input(raw);
    let trimmed = cleaned.as_str();
    if let Some(doc) = parse_lokal_private_json(trimmed, provider) {
        return doc;
    }
    if trimmed.contains("<tt") || (trimmed.contains("<p ") && trimmed.contains("</p>")) {
        parse_ttml(trimmed, provider)
    } else {
        parse_lrc(trimmed, provider)
    }
}

/// Binary-search active line and active word for a playback position in milliseconds.
pub fn find_active_lyric(doc: &LyricsDocument, position_ms: i64) -> ActiveLyricCursor {
    if doc.lines.is_empty() || position_ms < doc.lines[0].start_ms {
        return ActiveLyricCursor {
            line_index: None,
            word_index: None,
        };
    }

    let idx = doc.lines.partition_point(|line| line.start_ms <= position_ms);
    let line_idx = idx.saturating_sub(1);
    let line = &doc.lines[line_idx];

    let word_index = if line.words.is_empty() || position_ms < line.words[0].start_ms {
        None
    } else {
        let w_idx = line.words.partition_point(|w| w.start_ms <= position_ms);
        Some(w_idx.saturating_sub(1))
    };

    ActiveLyricCursor {
        line_index: Some(line_idx),
        word_index,
    }
}

use std::sync::OnceLock;

fn shared_lyrics_agent() -> &'static ureq::Agent {
    static AGENT: OnceLock<ureq::Agent> = OnceLock::new();
    AGENT.get_or_init(|| {
        ureq::AgentBuilder::new()
            .timeout_connect(Duration::from_secs(5))
            .timeout_read(Duration::from_secs(8))
            .user_agent("Lokal-Mobile/3.8.0 (https://github.com/lokal-music/Mobile)")
            .build()
    })
}

/// Strip common video/noise tags like `(Official Video)`, `[MV]`, `(Lyrics)`, `(feat. ...)`.
pub fn clean_lyrics_query(raw: &str) -> String {
    let mut s = raw.trim().to_string();
    let lower = s.to_ascii_lowercase();
    for marker in [" feat.", " ft.", " featuring "] {
        if let Some(idx) = lower.find(marker) {
            if idx > 0 {
                s.truncate(idx);
                break;
            }
        }
    }
    let mut out = String::with_capacity(s.len());
    let chars: Vec<char> = s.chars().collect();
    let mut i = 0;
    while i < chars.len() {
        let ch = chars[i];
        if ch == '(' || ch == '[' {
            let close = if ch == '(' { ')' } else { ']' };
            if let Some(end_rel) = chars[i + 1..].iter().position(|&c| c == close) {
                let inner: String = chars[i + 1..i + 1 + end_rel].iter().collect();
                let il = inner.to_ascii_lowercase();
                let is_noise = [
                    "official", "video", "audio", "lyric", "lyrics", "mv", "visualizer",
                    "hd", "4k", "remaster", "remastered", "explicit", "clean", "feat", "ft.",
                    "live", "radio edit", "music video",
                ]
                .iter()
                .any(|kw| il.contains(kw));
                if is_noise {
                    i += end_rel + 2;
                    continue;
                }
            }
        }
        out.push(ch);
        i += 1;
    }
    out.split_whitespace().collect::<Vec<_>>().join(" ")
}

fn lyrics_quality_rank(doc: &LyricsDocument) -> u8 {
    if doc.word_synced && doc.synced && !doc.lines.is_empty() {
        3
    } else if doc.synced && !doc.lines.is_empty() {
        2
    } else if !doc.lines.is_empty() || !doc.plain_text.trim().is_empty() {
        1
    } else {
        0
    }
}

fn parse_by_format(raw: &str, provider: &str, format: &str) -> LyricsDocument {
    if format == "ttml" {
        parse_ttml(raw, provider)
    } else if format == "lrc" {
        parse_lrc(raw, provider)
    } else {
        parse_auto(raw, provider)
    }
}

/// Lock-free network fetch across all 8 Flutter lyrics providers.
/// Primary 7 race concurrently (`binilyrics`, `betterlyrics`, `betterlyrics_qq`,
/// `lyricsplus`, `unison`, `lrclib`, `kugou`); `lyricsovh` runs lazily only if all miss.
pub fn fetch_lyrics_network(
    artist: &str,
    title: &str,
    album: Option<&str>,
    duration_sec: Option<u64>,
    provider: &str,
) -> Option<(String, String, String, LyricsDocument)> {
    let agent = shared_lyrics_agent();
    let wanted = provider.trim().to_ascii_lowercase();

    let run_one = |name: &str| -> Option<(String, String, String)> {
        let res = match name {
            "binilyrics" => try_fetch_binilyrics(agent, artist, title, duration_sec),
            "betterlyrics" => try_fetch_better_lyrics(agent, artist, title, album, duration_sec),
            "betterlyrics_qq" => try_fetch_better_lyrics_qq(agent, artist, title, album, duration_sec),
            "lyricsplus" => try_fetch_lyrics_plus(agent, artist, title, album, duration_sec),
            "unison" => try_fetch_unison(agent, artist, title, album, duration_sec),
            "lrclib" => try_fetch_lrclib(agent, artist, title, album, duration_sec),
            "kugou" => try_fetch_kugou(agent, artist, title, duration_sec),
            "lyricsovh" => try_fetch_lyrics_ovh(agent, artist, title),
            _ => None,
        };
        res.map(|(raw, fmt)| (name.to_string(), raw, fmt))
    };

    if wanted != "auto" && !wanted.is_empty() {
        let (prov, raw, fmt) = run_one(&wanted)?;
        let doc = parse_by_format(&raw, &prov, &fmt);
        return if lyrics_quality_rank(&doc) > 0 {
            Some((prov, raw, fmt, doc))
        } else {
            None
        };
    }

    const PRIORITY: [&str; 7] = [
        "binilyrics",
        "betterlyrics",
        "betterlyrics_qq",
        "lyricsplus",
        "unison",
        "lrclib",
        "kugou",
    ];

    let results: Vec<Option<(String, String, String, LyricsDocument)>> = std::thread::scope(|s| {
        let handles: Vec<_> = PRIORITY
            .iter()
            .map(|&name| {
                s.spawn(move || {
                    let (prov, raw, fmt) = run_one(name)?;
                    let doc = parse_by_format(&raw, &prov, &fmt);
                    if lyrics_quality_rank(&doc) > 0 {
                        Some((prov, raw, fmt, doc))
                    } else {
                        None
                    }
                })
            })
            .collect();
        handles.into_iter().map(|h| h.join().ok().flatten()).collect()
    });

    // Prefer highest sync tier (word-synced > line-synced > plain), breaking ties by Flutter priority order.
    let mut best: Option<(u8, usize, String, String, String, LyricsDocument)> = None;
    for (prio_idx, item) in results.into_iter().enumerate() {
        let Some((prov, raw, fmt, doc)) = item else { continue };
        let rank = lyrics_quality_rank(&doc);
        let take = match &best {
            None => true,
            Some((best_rank, best_prio, ..)) => rank > *best_rank || (rank == *best_rank && prio_idx < *best_prio),
        };
        if take {
            best = Some((rank, prio_idx, prov, raw, fmt, doc));
        }
    }

    if let Some((_, _, prov, raw, fmt, doc)) = best {
        return Some((prov, raw, fmt, doc));
    }

    // Lazy fallback: lyrics.ovh (plain text only)
    let (prov, raw, fmt) = run_one("lyricsovh")?;
    let doc = parse_by_format(&raw, &prov, &fmt);
    if lyrics_quality_rank(&doc) > 0 {
        Some((prov, raw, fmt, doc))
    } else {
        None
    }
}

/// Look up cached lyrics in SQLite; if missing and `allow_network == true` (opt-in),
/// race all 8 Flutter lyrics providers and cache the winner.
pub fn fetch_or_get_lyrics(
    db: &LibraryDb,
    artist: &str,
    title: &str,
    album: Option<&str>,
    duration_sec: Option<u64>,
    allow_network: bool,
) -> Result<Option<LyricsDocument>, String> {
    let key = lyrics_cache_key(artist, title, album);
    if let Some((provider, format, raw)) = db.get_cached_lyrics(&key)? {
        return Ok(Some(parse_by_format(&raw, &provider, &format)));
    }
    if !allow_network {
        return Ok(None);
    }
    if let Some((prov, raw, fmt, doc)) = fetch_lyrics_network(artist, title, album, duration_sec, "auto") {
        let _ = db.put_cached_lyrics(&key, &prov, &fmt, &raw);
        return Ok(Some(doc));
    }
    Ok(None)
}

/// Fetch lyrics from a specific provider or `"auto"` (all 8 Flutter providers).
/// When `force_refresh` is true and the network misses, existing cached lyrics are preserved.
pub fn fetch_lyrics_from_provider(
    db: &LibraryDb,
    artist: &str,
    title: &str,
    album: Option<&str>,
    duration_sec: Option<u64>,
    provider: &str,
    force_refresh: bool,
) -> Result<Option<LyricsDocument>, String> {
    let key = lyrics_cache_key(artist, title, album);
    let existing = db.get_cached_lyrics(&key)?;
    let wanted = provider.trim().to_ascii_lowercase();

    if !force_refresh && wanted == "auto" {
        if let Some((prov, format, raw)) = existing {
            return Ok(Some(parse_by_format(&raw, &prov, &format)));
        }
    }

    if let Some((prov, raw, fmt, doc)) = fetch_lyrics_network(artist, title, album, duration_sec, &wanted) {
        let _ = db.put_cached_lyrics(&key, &prov, &fmt, &raw);
        return Ok(Some(doc));
    }

    if let Some((prov, format, raw)) = existing {
        return Ok(Some(parse_by_format(&raw, &prov, &format)));
    }

    Ok(None)
}

/// Manual online lyrics search via LRCLIB search endpoint.
pub fn search_lyrics_online(
    query: &str,
    artist: Option<&str>,
    title: Option<&str>,
) -> Result<Vec<LyricsSearchCandidate>, String> {
    let agent = ureq::AgentBuilder::new()
        .timeout_connect(Duration::from_secs(5))
        .timeout_read(Duration::from_secs(8))
        .user_agent("LokalNative/3.5.0")
        .build();

    let mut req = agent.get("https://lrclib.net/api/search");
    let t = title.unwrap_or("").trim();
    let a = artist.unwrap_or("").trim();
    let q = query.trim();
    if !t.is_empty() && !a.is_empty() {
        req = req.query("track_name", t).query("artist_name", a);
    } else if !q.is_empty() {
        req = req.query("q", q);
    } else if !t.is_empty() {
        req = req.query("q", t);
    } else {
        return Ok(Vec::new());
    }

    let resp = req
        .call()
        .map_err(|e| format!("lrclib search failed: {e}"))?;
    let arr: Vec<serde_json::Value> = resp
        .into_json()
        .map_err(|e| format!("lrclib search json failed: {e}"))?;

    let mut out = Vec::new();
    for item in arr.into_iter().take(25) {
        let id = item.get("id").and_then(|v| v.as_i64()).unwrap_or(0);
        let track_name = item
            .get("trackName")
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .to_string();
        let artist_name = item
            .get("artistName")
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .to_string();
        let album_name = item
            .get("albumName")
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .to_string();
        let duration_sec = item
            .get("duration")
            .and_then(|v| v.as_f64())
            .map(|d| d.round() as i64)
            .unwrap_or(0);
        let synced_lyrics = item
            .get("syncedLyrics")
            .and_then(|v| v.as_str())
            .filter(|s| !s.trim().is_empty())
            .map(|s| s.to_string());
        let plain_lyrics = item
            .get("plainLyrics")
            .and_then(|v| v.as_str())
            .filter(|s| !s.trim().is_empty())
            .map(|s| s.to_string());
        if synced_lyrics.is_none() && plain_lyrics.is_none() {
            continue;
        }
        out.push(LyricsSearchCandidate {
            id,
            title: track_name,
            artist: artist_name,
            album: album_name,
            duration_sec,
            synced: synced_lyrics.is_some(),
            provider: "lrclib".to_string(),
            synced_lyrics,
            plain_lyrics,
        });
    }
    Ok(out)
}

/// Persist a chosen lyrics candidate or imported lyrics text into SQLite and return the parsed doc.
pub fn save_lyrics_cache(
    db: &LibraryDb,
    artist: &str,
    title: &str,
    album: Option<&str>,
    provider: &str,
    format: &str,
    raw: &str,
) -> Result<LyricsDocument, String> {
    let key = lyrics_cache_key(artist, title, album);
    let doc = parse_by_format(raw, provider, format);
    db.put_cached_lyrics(&key, provider, format, raw)?;
    Ok(doc)
}

fn detect_lyrics_format(raw: &str) -> String {
    let t = raw.trim_start();
    if t.starts_with("<?xml") || t.starts_with("<tt") || t.contains("<tt ") {
        "ttml".to_string()
    } else if t.contains('[') && t.contains(':') && t.contains(']') {
        "lrc".to_string()
    } else {
        "plain".to_string()
    }
}

fn norm_match_token(s: &str) -> String {
    s.to_lowercase()
        .chars()
        .filter(|c| c.is_alphanumeric())
        .collect()
}

fn try_fetch_binilyrics(
    agent: &ureq::Agent,
    artist: &str,
    title: &str,
    duration_sec: Option<u64>,
) -> Option<(String, String)> {
    let clean_t = clean_lyrics_query(title);
    let clean_a = clean_lyrics_query(artist);
    let mut req = agent
        .get("https://lyrics-api.binimum.org/")
        .query("track", &clean_t)
        .query("artist", &clean_a);
    if let Some(dur) = duration_sec.filter(|&d| d > 0) {
        req = req.query("duration", &dur.to_string());
    }
    let json: serde_json::Value = req.call().ok()?.into_json().ok()?;
    let results = json.get("results")?.as_array()?;
    let target_t = norm_match_token(&clean_t);
    let target_a = norm_match_token(&clean_a);

    let mut best_score = -1i32;
    let mut best_url: Option<String> = None;
    for r in results {
        let lurl = r.get("lyricsUrl").and_then(|v| v.as_str()).unwrap_or("").trim();
        if !lurl.starts_with("https://") {
            continue;
        }
        let rt = norm_match_token(r.get("track_name").and_then(|v| v.as_str()).unwrap_or(""));
        let ra = norm_match_token(r.get("artist_name").and_then(|v| v.as_str()).unwrap_or(""));
        let mut score = 0i32;
        if rt == target_t {
            score += 4;
        } else if !rt.is_empty() && (rt.contains(&target_t) || target_t.contains(&rt)) {
            score += 2;
        } else {
            score -= 3;
        }
        if ra == target_a {
            score += 3;
        } else if !ra.is_empty() && (ra.contains(&target_a) || target_a.contains(&ra)) {
            score += 1;
        } else {
            score -= 2;
        }
        if let (Some(want), Some(got)) = (duration_sec.filter(|&d| d > 0), r.get("duration").and_then(|v| v.as_f64())) {
            let diff = (got - want as f64).abs();
            if diff <= 3.0 {
                score += 2;
            } else if diff > 12.0 {
                score -= 2;
            }
        }
        match r.get("timing_type").and_then(|v| v.as_str()).unwrap_or("") {
            "word" => score += 3,
            "line" => score += 1,
            _ => {}
        }
        if score > best_score {
            best_score = score;
            best_url = Some(lurl.to_string());
        }
    }
    let lyrics_url = best_url?;
    let raw = agent.get(&lyrics_url).call().ok()?.into_string().ok()?;
    let trimmed = raw.trim();
    if trimmed.is_empty() || trimmed.starts_with('{') {
        return None;
    }
    Some((trimmed.to_string(), detect_lyrics_format(trimmed)))
}

fn try_fetch_better_lyrics_common(
    agent: &ureq::Agent,
    endpoint: &str,
    artist: &str,
    title: &str,
    album: Option<&str>,
    duration_sec: Option<u64>,
) -> Option<(String, String)> {
    let mut req = agent
        .get(endpoint)
        .query("s", &clean_lyrics_query(title))
        .query("a", &clean_lyrics_query(artist));
    if let Some(alb) = album.filter(|a| !a.trim().is_empty()) {
        req = req.query("al", alb);
    }
    if let Some(dur) = duration_sec.filter(|&d| d > 0) {
        req = req.query("d", &dur.to_string());
    }
    let body = req.call().ok()?.into_string().ok()?;
    let trimmed = body.trim();
    if trimmed.is_empty() {
        return None;
    }
    // Reject JSON error payloads per Flutter betterlyrics contract; also accept JSON only if it has a non-empty `ttml` string.
    if trimmed.starts_with('{') {
        if let Ok(json) = serde_json::from_str::<serde_json::Value>(trimmed) {
            if let Some(ttml) = json.get("ttml").and_then(|v| v.as_str()).filter(|s| !s.trim().is_empty()) {
                return Some((ttml.trim().to_string(), detect_lyrics_format(ttml)));
            }
        }
        return None;
    }
    Some((trimmed.to_string(), detect_lyrics_format(trimmed)))
}

fn try_fetch_better_lyrics(
    agent: &ureq::Agent,
    artist: &str,
    title: &str,
    album: Option<&str>,
    duration_sec: Option<u64>,
) -> Option<(String, String)> {
    try_fetch_better_lyrics_common(agent, "https://lyrics-api.boidu.dev/getLyrics", artist, title, album, duration_sec)
}

fn try_fetch_better_lyrics_qq(
    agent: &ureq::Agent,
    artist: &str,
    title: &str,
    album: Option<&str>,
    duration_sec: Option<u64>,
) -> Option<(String, String)> {
    try_fetch_better_lyrics_common(agent, "https://lyrics-api.boidu.dev/qq/getLyrics", artist, title, album, duration_sec)
}

fn try_fetch_unison(
    agent: &ureq::Agent,
    artist: &str,
    title: &str,
    album: Option<&str>,
    duration_sec: Option<u64>,
) -> Option<(String, String)> {
    let mut req = agent
        .get("https://unison.boidu.dev/lyrics")
        .query("song", &clean_lyrics_query(title))
        .query("artist", &clean_lyrics_query(artist));
    if let Some(alb) = album.filter(|a| !a.trim().is_empty()) {
        req = req.query("album", alb);
    }
    if let Some(dur) = duration_sec.filter(|&d| d > 0) {
        req = req.query("duration", &dur.to_string());
    }
    let json: serde_json::Value = req.call().ok()?.into_json().ok()?;
    if json.get("success").and_then(|v| v.as_bool()) != Some(true) {
        return None;
    }
    let raw = json.get("data")?.get("lyrics")?.as_str()?.trim();
    if raw.is_empty() {
        return None;
    }
    Some((raw.to_string(), detect_lyrics_format(raw)))
}

fn fmt_lrc_ts(ms: u64) -> String {
    let mins = ms / 60_000;
    let secs = (ms % 60_000) / 1_000;
    let centis = (ms % 1_000) / 10;
    format!("{mins:02}:{secs:02}.{centis:02}")
}

/// Normalize LyricsPlus v2 JSON `{ "lyrics": [ { "time", "text", "syllabus": [...] } ] }` into enhanced LRC.
pub fn normalize_lyricsplus_v2(json: &serde_json::Value) -> Option<(String, String)> {
    if let Some(ttml) = json.get("ttml").and_then(|v| v.as_str()).filter(|s| !s.trim().is_empty()) {
        return Some((ttml.trim().to_string(), "ttml".to_string()));
    }
    if let Some(lrc) = json
        .get("lrc")
        .or_else(|| json.get("syncedLyrics"))
        .and_then(|v| v.as_str())
        .filter(|s| !s.trim().is_empty())
    {
        return Some((lrc.trim().to_string(), detect_lyrics_format(lrc)));
    }
    let arr = json.get("lyrics")?.as_array()?;
    let mut lines_out = Vec::new();
    let mut plain_out = Vec::new();
    let mut any_timed = false;
    for entry in arr {
        let line_ms = entry.get("time").and_then(|v| v.as_f64()).filter(|&t| t >= 0.0 && t.is_finite()).map(|t| t as u64);
        let text = entry.get("text").and_then(|v| v.as_str()).unwrap_or("").trim();
        let syllabus = entry.get("syllabus").and_then(|v| v.as_array());
        if let Some(ms) = line_ms {
            if let Some(syls) = syllabus.filter(|s| !s.is_empty()) {
                let mut row = format!("[{}]", fmt_lrc_ts(ms));
                let mut bg_row = String::new();
                let mut bg_ms: Option<u64> = None;
                let mut pushed_any = false;
                for syl in syls {
                    let stext = syl.get("text").and_then(|v| v.as_str()).unwrap_or("");
                    if stext.is_empty() {
                        continue;
                    }
                    let is_bg = syl.get("isBackground").and_then(|v| v.as_bool()).unwrap_or(false);
                    let sms_opt = syl.get("time").and_then(|v| v.as_f64()).filter(|&t| t >= 0.0 && t.is_finite()).map(|t| t as u64);
                    if is_bg {
                        if bg_ms.is_none() {
                            bg_ms = sms_opt.or(Some(ms));
                        }
                        if let Some(sms) = sms_opt {
                            bg_row.push_str(&format!("<{}>{}", fmt_lrc_ts(sms), stext));
                            any_timed = true;
                        } else {
                            bg_row.push_str(stext);
                        }
                    } else if let Some(sms) = sms_opt {
                        row.push_str(&format!("<{}>{}", fmt_lrc_ts(sms), stext));
                        pushed_any = true;
                        any_timed = true;
                    } else {
                        row.push_str(stext);
                        pushed_any = true;
                    }
                }
                if pushed_any {
                    lines_out.push(row);
                    if !text.is_empty() {
                        plain_out.push(text.to_string());
                    }
                }
                if !bg_row.trim().is_empty() {
                    lines_out.push(format!("[{}][bg:{}]", fmt_lrc_ts(bg_ms.unwrap_or(ms)), bg_row.trim()));
                    any_timed = true;
                }
                if pushed_any || !bg_row.trim().is_empty() {
                    continue;
                }
            }
            if !text.is_empty() {
                lines_out.push(format!("[{}]{text}", fmt_lrc_ts(ms)));
                plain_out.push(text.to_string());
                any_timed = true;
            }
        } else if !text.is_empty() {
            plain_out.push(text.to_string());
        }
    }
    if any_timed && !lines_out.is_empty() {
        Some((lines_out.join("\n"), "lrc".to_string()))
    } else if !plain_out.is_empty() {
        Some((plain_out.join("\n"), "plain".to_string()))
    } else {
        None
    }
}

fn try_fetch_lyrics_plus(
    agent: &ureq::Agent,
    artist: &str,
    title: &str,
    album: Option<&str>,
    duration_sec: Option<u64>,
) -> Option<(String, String)> {
    const HOSTS: [&str; 3] = [
        "lyricsplus.binimum.org",
        "lyricsplus.atomix.one",
        "lyricsplus.prjktla.my.id",
    ];
    let clean_t = clean_lyrics_query(title);
    let clean_a = clean_lyrics_query(artist);
    for host in HOSTS {
        let mut req = agent
            .get(&format!("https://{host}/v2/lyrics/get"))
            .query("title", &clean_t)
            .query("artist", &clean_a);
        if let Some(alb) = album.filter(|a| !a.trim().is_empty()) {
            req = req.query("album", alb);
        }
        if let Some(dur) = duration_sec.filter(|&d| d > 0) {
            req = req.query("duration", &dur.to_string());
        }
        if let Ok(resp) = req.call() {
            if let Ok(json) = resp.into_json::<serde_json::Value>() {
                if let Some(res) = normalize_lyricsplus_v2(&json) {
                    return Some(res);
                }
            }
        }
    }
    None
}

fn lrclib_get_one(
    agent: &ureq::Agent,
    artist: &str,
    title: &str,
    album: Option<&str>,
    duration_sec: Option<u64>,
) -> Option<(String, String)> {
    let mut req = agent
        .get("https://lrclib.net/api/get")
        .set("Accept", "application/json")
        .query("artist_name", artist)
        .query("track_name", title);
    if let Some(alb) = album.filter(|a| !a.trim().is_empty()) {
        req = req.query("album_name", alb);
    }
    if let Some(dur) = duration_sec.filter(|&d| d > 0) {
        req = req.query("duration", &dur.to_string());
    }
    let json: serde_json::Value = req.call().ok()?.into_json().ok()?;
    if let Some(synced) = json.get("syncedLyrics").and_then(|v| v.as_str()).filter(|s| !s.trim().is_empty()) {
        return Some((synced.to_string(), "lrc".to_string()));
    }
    if let Some(plain) = json.get("plainLyrics").and_then(|v| v.as_str()).filter(|s| !s.trim().is_empty()) {
        return Some((plain.to_string(), "plain".to_string()));
    }
    None
}

fn try_fetch_lrclib(
    agent: &ureq::Agent,
    artist: &str,
    title: &str,
    album: Option<&str>,
    duration_sec: Option<u64>,
) -> Option<(String, String)> {
    if let Some(hit) = lrclib_get_one(agent, artist, title, album, duration_sec) {
        return Some(hit);
    }
    let clean_t = clean_lyrics_query(title);
    let clean_a = clean_lyrics_query(artist);
    if clean_t != title || clean_a != artist {
        if let Some(hit) = lrclib_get_one(agent, &clean_a, &clean_t, album, duration_sec) {
            return Some(hit);
        }
    }
    // Search fallback filtered by ±5s duration and normalized title/artist match.
    let resp = agent
        .get("https://lrclib.net/api/search")
        .set("Accept", "application/json")
        .query("artist_name", &clean_a)
        .query("track_name", &clean_t)
        .call()
        .ok()?;
    let arr: Vec<serde_json::Value> = resp.into_json().ok()?;
    let target_t = norm_match_token(&clean_t);
    let target_a = norm_match_token(&clean_a);
    let mut best_plain: Option<String> = None;
    for item in arr {
        let rt = norm_match_token(item.get("trackName").and_then(|v| v.as_str()).unwrap_or(""));
        let ra = norm_match_token(item.get("artistName").and_then(|v| v.as_str()).unwrap_or(""));
        if rt != target_t && !rt.contains(&target_t) && !target_t.contains(&rt) {
            continue;
        }
        if ra != target_a && !ra.contains(&target_a) && !target_a.contains(&ra) {
            continue;
        }
        if let (Some(want), Some(got)) = (duration_sec.filter(|&d| d > 0), item.get("duration").and_then(|v| v.as_f64())) {
            if (got - want as f64).abs() > 5.0 {
                continue;
            }
        }
        if let Some(synced) = item.get("syncedLyrics").and_then(|v| v.as_str()).filter(|s| !s.trim().is_empty()) {
            return Some((synced.to_string(), "lrc".to_string()));
        }
        if best_plain.is_none() {
            if let Some(plain) = item.get("plainLyrics").and_then(|v| v.as_str()).filter(|s| !s.trim().is_empty()) {
                best_plain = Some(plain.to_string());
            }
        }
    }
    best_plain.map(|p| (p, "plain".to_string()))
}

pub fn base64_decode(input: &str) -> Option<Vec<u8>> {
    fn val(b: u8) -> Option<u8> {
        match b {
            b'A'..=b'Z' => Some(b - b'A'),
            b'a'..=b'z' => Some(b - b'a' + 26),
            b'0'..=b'9' => Some(b - b'0' + 52),
            b'+' | b'-' => Some(62),
            b'/' | b'_' => Some(63),
            _ => None,
        }
    }
    let bytes: Vec<u8> = input.bytes().filter(|b| !b.is_ascii_whitespace()).collect();
    let mut out = Vec::with_capacity(bytes.len() * 3 / 4);
    let mut i = 0;
    while i < bytes.len() {
        let a = val(bytes[i])?;
        let b = if i + 1 < bytes.len() && bytes[i + 1] != b'=' { val(bytes[i + 1])? } else { break };
        out.push((a << 2) | (b >> 4));
        if i + 2 < bytes.len() && bytes[i + 2] != b'=' {
            let c = val(bytes[i + 2])?;
            out.push(((b & 0x0f) << 4) | (c >> 2));
            if i + 3 < bytes.len() && bytes[i + 3] != b'=' {
                let d = val(bytes[i + 3])?;
                out.push(((c & 0x03) << 6) | d);
            }
        }
        i += 4;
    }
    Some(out)
}

fn try_fetch_kugou(
    agent: &ureq::Agent,
    artist: &str,
    title: &str,
    duration_sec: Option<u64>,
) -> Option<(String, String)> {
    let clean_t = clean_lyrics_query(title);
    let clean_a = clean_lyrics_query(artist);
    let keyword = format!("{clean_a} - {clean_t}");
    let dur_ms = duration_sec.unwrap_or(0) * 1000;
    let search_json: serde_json::Value = agent
        .get("https://lyrics.kugou.com/search")
        .query("ver", "1")
        .query("man", "yes")
        .query("client", "pc")
        .query("keyword", &keyword)
        .query("duration", &dur_ms.to_string())
        .call()
        .ok()?
        .into_json()
        .ok()?;
    let candidates = search_json.get("candidates")?.as_array()?;
    let chosen = candidates.iter().find(|c| {
        let cdur = c.get("duration").and_then(|v| v.as_f64()).unwrap_or(0.0);
        dur_ms == 0 || (cdur - dur_ms as f64).abs() <= 8000.0
    })?;
    let id = chosen.get("id").and_then(|v| v.as_str())?;
    let accesskey = chosen.get("accesskey").and_then(|v| v.as_str())?;
    let dl_json: serde_json::Value = agent
        .get("https://lyrics.kugou.com/download")
        .query("fmt", "lrc")
        .query("charset", "utf8")
        .query("client", "pc")
        .query("ver", "1")
        .query("id", id)
        .query("accesskey", accesskey)
        .call()
        .ok()?
        .into_json()
        .ok()?;
    let b64 = dl_json.get("content")?.as_str()?;
    let decoded = base64_decode(b64)?;
    let raw = String::from_utf8(decoded).ok()?;
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return None;
    }
    Some((trimmed.to_string(), detect_lyrics_format(trimmed)))
}

fn try_fetch_lyrics_ovh(
    agent: &ureq::Agent,
    artist: &str,
    title: &str,
) -> Option<(String, String)> {
    let url = format!(
        "https://api.lyrics.ovh/v1/{}/{}",
        crate::accounts::percent_encode(&clean_lyrics_query(artist)),
        crate::accounts::percent_encode(&clean_lyrics_query(title))
    );
    let json: serde_json::Value = agent.get(&url).call().ok()?.into_json().ok()?;
    let lyrics = json.get("lyrics")?.as_str()?.trim();
    if lyrics.is_empty() {
        return None;
    }
    Some((lyrics.to_string(), "plain".to_string()))
}

fn find_tag_start(haystack: &str, tag: &str) -> Option<usize> {
    let needle = format!("<{tag}");
    let mut offset = 0usize;
    while let Some(idx) = haystack[offset..].find(&needle) {
        let abs = offset + idx;
        let next_char = haystack[abs + needle.len()..].chars().next();
        if matches!(next_char, Some(' ' | '>' | '\t' | '\n' | '\r')) {
            return Some(abs);
        }
        offset = abs + needle.len();
    }
    None
}

fn extract_xml_attr(tag: &str, attr: &str) -> Option<String> {
    let pattern_dq = format!("{attr}=\"");
    if let Some(idx) = tag.find(&pattern_dq) {
        let rest = &tag[idx + pattern_dq.len()..];
        let end = rest.find('"')?;
        return Some(rest[..end].to_string());
    }
    let pattern_sq = format!("{attr}='");
    if let Some(idx) = tag.find(&pattern_sq) {
        let rest = &tag[idx + pattern_sq.len()..];
        let end = rest.find('\'')?;
        return Some(rest[..end].to_string());
    }
    None
}

fn strip_xml_tags(input: &str) -> String {
    let mut out = String::with_capacity(input.len());
    let mut in_tag = false;
    for ch in input.chars() {
        match ch {
            '<' => in_tag = true,
            '>' => in_tag = false,
            _ if !in_tag => out.push(ch),
            _ => {}
        }
    }
    out
}

fn find_matching_span_close(s: &str) -> Option<usize> {
    let bytes = s.as_bytes();
    let mut i = 0usize;
    let mut depth = 1usize;
    while i < bytes.len() {
        if bytes[i] == b'<' {
            if s[i..].starts_with("</span>") {
                depth -= 1;
                if depth == 0 {
                    return Some(i);
                }
                i += "</span>".len();
                continue;
            }
            if s[i..].starts_with("<span") {
                let after = bytes.get(i + 5).copied();
                if matches!(after, Some(b' ' | b'\t' | b'\r' | b'\n' | b'>')) {
                    // Ignore self-closing <span ... />
                    if let Some(gt) = s[i..].find('>') {
                        let tag = &s[i..i + gt + 1];
                        if !tag.ends_with("/>") {
                            depth += 1;
                        }
                        i += gt + 1;
                        continue;
                    }
                }
            }
        }
        i += 1;
    }
    None
}

fn decode_xml_entities(input: &str) -> String {
    input
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&#39;", "'")
}

/// Resolves bare LRC end-stamps (`is_gap == true` lines from empty timestamps):
/// marks the preceding sung line's explicit `end_ms` and collects explicit gaps >= 4000ms.
fn resolve_explicit_lrc_gaps(lines: &mut Vec<LyricsLine>) -> Vec<LyricsLine> {
    let mut explicit_gaps = Vec::new();
    let mut sung: Vec<LyricsLine> = Vec::with_capacity(lines.len());
    for i in 0..lines.len() {
        if lines[i].is_gap {
            let stamp = lines[i].start_ms;
            if let Some(prev) = sung.last_mut() {
                if prev.words.is_empty() && !prev.end_stated && stamp > prev.start_ms {
                    prev.end_ms = Some(stamp);
                    prev.end_stated = true;
                }
            }
            if let Some(next_sung) = lines[i + 1..].iter().find(|l| !l.is_gap && !l.text.trim().is_empty()) {
                if next_sung.start_ms - stamp >= MIN_INSTRUMENTAL_GAP_MS {
                    explicit_gaps.push(LyricsLine {
                        start_ms: stamp,
                        end_ms: Some(next_sung.start_ms),
                        text: String::new(),
                        words: Vec::new(),
                        is_backing: false,
                        is_gap: true,
                        end_stated: true,
                        background_text: None,
                        background_words: Vec::new(),
                    });
                }
            }
        } else {
            sung.push(lines[i].clone());
        }
    }
    *lines = sung;
    explicit_gaps
}

fn known_vocal_end_ms(line: &LyricsLine) -> Option<i64> {
    let lead_end = if let Some(last_w) = line.words.last() {
        last_w.end_ms.or(line.end_ms)
    } else if line.end_stated {
        line.end_ms
    } else {
        None
    };
    let bg_end = line.background_words.last().and_then(|w| w.end_ms);
    match (lead_end, bg_end) {
        (Some(a), Some(b)) => Some(a.max(b)),
        (Some(a), None) => Some(a),
        (None, Some(b)) => Some(b),
        (None, None) => None,
    }
}

/// 1:1 port of Desktop Electron `electron/lyrics/postprocess.js::withInstrumentalGaps`:
/// - Intro break if first sung line starts at >= 4000ms
/// - Explicit LRC bare-timestamp gaps preserved as given
/// - Interlude break between sung lines when known vocal end to next start >= 4000ms
fn with_instrumental_gaps(sung: Vec<LyricsLine>, explicit_gaps: &mut Vec<LyricsLine>) -> Vec<LyricsLine> {
    if sung.is_empty() {
        return sung;
    }
    let mut out = Vec::with_capacity(sung.len() + 4);
    if sung[0].start_ms >= MIN_INSTRUMENTAL_GAP_MS {
        out.push(LyricsLine {
            start_ms: 0,
            end_ms: Some(sung[0].start_ms),
            text: String::new(),
            words: Vec::new(),
            is_backing: false,
            is_gap: true,
            end_stated: true,
            background_text: None,
            background_words: Vec::new(),
        });
    }
    for i in 0..sung.len() {
        let line = &sung[i];
        out.push(line.clone());
        let Some(next) = sung.get(i + 1) else {
            continue;
        };
        // Skip gaps inside attached backing-only rows
        if line.is_backing || next.is_backing {
            continue;
        }
        if let Some(pos) = explicit_gaps
            .iter()
            .position(|g| g.start_ms >= line.start_ms && g.start_ms < next.start_ms && g.start_ms > 0)
        {
            out.push(explicit_gaps.remove(pos));
            continue;
        }
        if let Some(end_ms) = known_vocal_end_ms(line) {
            if end_ms > line.start_ms && next.start_ms - end_ms >= MIN_INSTRUMENTAL_GAP_MS {
                out.push(LyricsLine {
                    start_ms: end_ms,
                    end_ms: Some(next.start_ms),
                    text: String::new(),
                    words: Vec::new(),
                    is_backing: false,
                    is_gap: true,
                    end_stated: true,
                    background_text: None,
                    background_words: Vec::new(),
                });
            }
        }
    }
    out
}

/// Attach standalone backing rows (`is_backing`) to the nearest preceding lead line
/// and split trailing parenthesized replies like `"Line text (oh yeah)"` into
/// `background_text` / `background_words` when no backing track is already attached.
fn attach_backing_and_split_adlibs(lines: &mut [LyricsLine]) {
    let has_lead = lines.iter().any(|l| !l.is_backing);
    if !has_lead {
        return;
    }

    // 1. Attach standalone backing lines to the latest preceding lead (`lead.start_ms <= bg.start_ms + 20ms`).
    for i in 0..lines.len() {
        if !lines[i].is_backing {
            continue;
        }
        let bg_start = lines[i].start_ms;
        let bg_text = lines[i].text.trim().to_string();
        if bg_text.is_empty() {
            continue;
        }
        let bg_words = lines[i].words.clone();
        if let Some(lead_idx) = (0..i)
            .rev()
            .find(|&j| !lines[j].is_backing && lines[j].start_ms <= bg_start + 20)
        {
            let lead = &mut lines[lead_idx];
            if lead.background_text.as_deref().unwrap_or("").is_empty() {
                lead.background_text = Some(bg_text);
                lead.background_words = bg_words;
            }
        }
    }

    // 2. Split trailing parenthesized adlib replies on lead lines that have no explicit backing vocal.
    for line in lines.iter_mut() {
        if line.is_backing || line.background_text.as_deref().map(|s| !s.is_empty()).unwrap_or(false) {
            continue;
        }
        let t = line.text.trim();
        if !t.ends_with(')') {
            continue;
        }
        let Some(open_idx) = t.rfind(" (") else {
            continue;
        };
        let lead_part = t[..open_idx].trim();
        let bg_part = t[open_idx + 2..t.len() - 1].trim();
        if lead_part.is_empty() || bg_part.len() < 2 {
            continue;
        }
        if bg_part.contains('(') || bg_part.contains(')') {
            continue;
        }
        let bg_words_slice: Vec<LyricsWord>;
        let lead_words_slice: Vec<LyricsWord>;
        if !line.words.is_empty() {
            if let Some(split_w) = line.words.iter().position(|w| w.text.trim_start().starts_with('(')) {
                lead_words_slice = line.words[..split_w].to_vec();
                bg_words_slice = line.words[split_w..]
                    .iter()
                    .enumerate()
                    .map(|(k, w)| {
                        let mut wt = w.text.as_str();
                        if k == 0 {
                            wt = wt.trim_start_matches('(');
                        }
                        if k + 1 == line.words.len() - split_w {
                            wt = wt.trim_end_matches(')');
                        }
                        LyricsWord {
                            start_ms: w.start_ms,
                            end_ms: w.end_ms,
                            text: wt.trim().to_string(),
                        }
                    })
                    .filter(|w| !w.text.is_empty())
                    .collect();
            } else {
                lead_words_slice = line.words.clone();
                bg_words_slice = Vec::new();
            }
        } else {
            lead_words_slice = Vec::new();
            bg_words_slice = Vec::new();
        }
        let lead_owned = lead_part.to_string();
        let bg_owned = bg_part.to_string();
        line.text = lead_owned;
        line.words = lead_words_slice;
        line.background_text = Some(bg_owned);
        line.background_words = bg_words_slice;
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn clean_lyrics_query_strips_video_noise() {
        assert_eq!(clean_lyrics_query("Vamp Anthem (Official Video)"), "Vamp Anthem");
        assert_eq!(clean_lyrics_query("Sky [MV] (Lyrics)"), "Sky");
        assert_eq!(clean_lyrics_query("Track Name feat. Someone"), "Track Name");
    }

    #[test]
    fn normalize_lyricsplus_v2_builds_enhanced_lrc() {
        let json = serde_json::json!({
            "lyrics": [{
                "time": 1000,
                "text": "Hello world",
                "syllabus": [
                    { "time": 1000, "text": "Hello " },
                    { "time": 1500, "text": "world" }
                ]
            }]
        });
        let (raw, fmt) = normalize_lyricsplus_v2(&json).expect("normalized");
        assert_eq!(fmt, "lrc");
        assert!(raw.contains("[00:01.00]<00:01.00>Hello <00:01.50>world"));
    }

    #[test]
    fn normalize_lyricsplus_v2_preserves_background_vocals() {
        let json = serde_json::json!({
            "lyrics": [{
                "time": 2000,
                "text": "Lead line",
                "syllabus": [
                    { "time": 2000, "text": "Lead " },
                    { "time": 2400, "text": "line" },
                    { "time": 2600, "text": "oh yeah", "isBackground": true }
                ]
            }]
        });
        let (raw, _) = normalize_lyricsplus_v2(&json).expect("normalized");
        assert!(raw.contains("[bg:<00:02.60>oh yeah]"), "raw was: {raw}");
    }

    #[test]
    fn parse_lrc_attaches_bg_and_splits_trailing_adlibs() {
        let raw = "[00:01.00]Lead singing (oh yeah)\n[00:05.00]Next lead\n[00:05.40][bg:echo back]";
        let doc = parse_lrc(raw, "test");
        assert_eq!(doc.lines[0].text, "Lead singing");
        assert_eq!(doc.lines[0].background_text.as_deref(), Some("oh yeah"));
        assert_eq!(doc.lines[1].text, "Next lead");
        assert_eq!(doc.lines[1].background_text.as_deref(), Some("echo back"));
    }

    #[test]
    fn parse_ttml_routes_x_bg_spans_to_background_words() {
        let raw = r#"<tt><body><div><p begin="1.0s" end="4.0s"><span begin="1.0s" end="2.0s">Main</span> <span ttm:role="x-bg"><span begin="2.5s" end="3.5s">echo</span></span></p></div></body></tt>"#;
        let doc = parse_ttml(raw, "test");
        assert_eq!(doc.lines.len(), 1);
        assert_eq!(doc.lines[0].text, "Main");
        assert_eq!(doc.lines[0].background_text.as_deref(), Some("echo"));
        assert_eq!(doc.lines[0].background_words.len(), 1);
    }

    #[test]
    fn parse_auto_handles_lokal_private_json_v1_embedded_lyrics() {
        let raw = r#"{"lokal":1,"sync":"line","source":"binilyrics","language":"en","duet":false,"lines":[{"t":10.218,"x":"You keep on takin' from me, but where's my 10%?","e":14.316,"s":1,"a":"v1"},{"t":14.676,"x":"You keep on takin' from me, I wonder where you went?","e":18.784,"s":1,"a":"v1"}]}"#;
        let doc = parse_auto(raw, "local:embedded");
        assert!(doc.synced);
        assert_eq!(doc.provider, "local:embedded");
        let vocal: Vec<_> = doc.lines.iter().filter(|l| !l.is_gap).collect();
        assert_eq!(vocal.len(), 2);
        assert_eq!(vocal[0].start_ms, 10218);
        assert_eq!(vocal[0].end_ms, Some(14316));
        assert_eq!(vocal[0].text, "You keep on takin' from me, but where's my 10%?");
        assert!(doc.lines[0].is_gap, "10.2s intro should generate 3-dots instrumental break");
    }

    #[test]
    fn instrumental_gaps_match_desktop_electron_4s_threshold() {
        // Intro >= 4s + interlude >= 4s in TTML
        let ttml = r#"<tt><body><div>
            <p begin="6.0s" end="8.0s"><span begin="6.0s" end="8.0s">First</span></p>
            <p begin="14.5s" end="16.0s"><span begin="14.5s" end="16.0s">Second</span></p>
            <p begin="18.0s" end="20.0s"><span begin="18.0s" end="20.0s">Third</span></p>
        </div></body></tt>"#;
        let doc = parse_ttml(ttml, "test");
        assert_eq!(doc.lines.len(), 5);
        assert!(doc.lines[0].is_gap);
        assert_eq!(doc.lines[0].start_ms, 0);
        assert_eq!(doc.lines[0].end_ms, Some(6_000));
        assert_eq!(doc.lines[1].text, "First");
        assert!(doc.lines[2].is_gap);
        assert_eq!(doc.lines[2].start_ms, 8_000);
        assert_eq!(doc.lines[2].end_ms, Some(14_500));
        assert_eq!(doc.lines[3].text, "Second");
        assert_eq!(doc.lines[4].text, "Third");

        // Explicit bare LRC timestamp gap >= 4s
        let lrc = "[00:01.00]Start\n[00:03.00]\n[00:08.50]Resume";
        let lrc_doc = parse_lrc(lrc, "test");
        assert_eq!(lrc_doc.lines.len(), 3);
        assert_eq!(lrc_doc.lines[0].text, "Start");
        assert!(lrc_doc.lines[1].is_gap);
        assert_eq!(lrc_doc.lines[1].start_ms, 3_000);
        assert_eq!(lrc_doc.lines[1].end_ms, Some(8_500));
        assert_eq!(lrc_doc.lines[2].text, "Resume");
    }

    #[test]
    fn base64_decode_handles_kugou_lrc() {
        let decoded = base64_decode("WzAwOjAxLjAwXUhlbGxv").expect("decoded");
        assert_eq!(String::from_utf8(decoded).unwrap(), "[00:01.00]Hello");
    }

    #[test]
    fn strips_voice_agent_prefixes_everywhere() {
        let raw = concat!(
            "[00:01.00]v1: I deserve to be\n",
            "[00:03.00]v3: All you gotta do is meet me halfway there\n",
            "[00:05.00] v1: <00:05.00>With <00:05.40>somebody\n",
            "[00:07.00][v1:]Hello\n",
            "[00:09.00]v1：Fullwidth colon\n",
            "[00:11.00]<00:11.00>v2: <00:11.30>Nested"
        );
        let doc = parse_lrc(raw, "test");
        let vocal: Vec<_> = doc.lines.iter().filter(|l| !l.is_gap).collect();
        assert_eq!(vocal[0].text, "I deserve to be");
        assert_eq!(vocal[1].text, "All you gotta do is meet me halfway there");
        assert_eq!(vocal[2].text, "With somebody");
        assert_eq!(vocal[2].words[0].text, "With");
        assert_eq!(vocal[3].text, "Hello");
        assert_eq!(vocal[4].text, "Fullwidth colon");
        assert_eq!(vocal[5].text, "Nested");
        assert_eq!(vocal[5].words[0].text, "Nested");
        assert!(!doc.plain_text.contains("v1:"));
        assert!(!doc.plain_text.contains("v3:"));
    }
}
