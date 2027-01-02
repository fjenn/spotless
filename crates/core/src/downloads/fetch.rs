//! Fetch one track to disk.
//!
//! 1. Resolve with the player's own chain (`Orchestrator::resolve`), reusing a still-valid cached
//!    stream URL first. RSS episodes download their enclosure.
//! 2. Pull bounded `Range` chunks (the `audioproxy` regime: googlevideo serves `bytes=X-Y` at full
//!    speed and throttles open-ended reads to ~2x realtime; yt-dlp's `http_chunk_size` does the
//!    same) into `tracks/<name>.part`, resuming from its length after a crash or restart.
//! 3. A 403/410 mid-way is an expired URL: evict it, re-resolve, carry on from the same byte.
//!    Only if it is the same stream still ([`stream_tag`]): another quality or format starts over.
//! 4. Check the length against `Content-Range`, then rename into place. The container is kept
//!    as served (opus/webm or m4a; mp3 for most RSS): mpv plays it, and EQ and loudness gain are
//!    mpv filters, so nothing is transcoded.

use std::collections::HashMap;
use std::io::Write;
use std::path::{Path, PathBuf};

use std::sync::Arc;

use futures_util::StreamExt;
use innertube::{AudioQuality, SongItem};

use super::store::Finished;
use crate::state::AppState;

/// Bounded request size, same as the audio proxy's.
const CHUNK: u64 = 4 * 1024 * 1024;

#[derive(Debug)]
pub enum JobError {
    /// No network (or YouTube unreachable): don't count it, wait for the network.
    Network(String),
    /// YouTube answered, but refused us rather than this track (a rate limit, a bot check, or it
    /// wants an account: `sign_in`). The network is fine and every other track would get the same
    /// answer, so the track isn't counted as failed and the whole queue rests for a while.
    Refused { sign_in: bool, error: String },
    /// Stopped on purpose: removed, paused, metered, offline mode.
    Stopped,
    /// YouTube says this track can't be had (removed, private, blocked here).
    Unavailable(String),
    /// This track failed; retry later with backoff.
    Failed(String),
}

impl std::fmt::Display for JobError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            JobError::Network(e) => write!(f, "network: {e}"),
            JobError::Refused { error, .. } => write!(f, "refused: {error}"),
            JobError::Stopped => write!(f, "stopped"),
            JobError::Unavailable(e) | JobError::Failed(e) => write!(f, "{e}"),
        }
    }
}

/// The one refusal that is about us whichever track it came on.
pub const TOO_MANY: &str = "HTTP 429";

/// What a failed resolve means for the queue. Only "nothing answered" is the network; a refusal
/// used to be filed there too, which paused the queue as "No internet connection" and then
/// resumed it 15 s later, when the probe saw that YouTube's homepage still answers (#1).
pub fn job_error(e: crate::orchestrator::ResolveError) -> JobError {
    use crate::orchestrator::ResolveError as R;
    let error = e.to_string();
    match e {
        R::Unreachable(_) => JobError::Network(error),
        R::Refused(_) => JobError::Refused { sign_in: false, error },
        R::SignInRequired(_) => JobError::Refused { sign_in: true, error },
        R::AllClientsFailed(_) => JobError::Unavailable(error),
        _ => JobError::Failed(error),
    }
}

/// A file-system-safe stem for an id. YouTube ids already are; an RSS id (a URL) is hashed.
pub fn file_stem(video_id: &str) -> String {
    let ok = !video_id.is_empty()
        && video_id.len() <= 64
        && video_id.chars().all(|c| c.is_ascii_alphanumeric() || c == '-' || c == '_');
    if ok {
        return video_id.to_owned();
    }
    use sha1::Digest;
    let h = sha1::Sha1::digest(video_id.as_bytes());
    h.iter().map(|b| format!("{b:02x}")).collect()
}

/// The extension for what the server sent: content type first, then the itag, then the URL.
pub fn extension(content_type: Option<&str>, itag: i64, url: &str) -> &'static str {
    let ct = content_type.unwrap_or("").to_ascii_lowercase();
    if ct.contains("webm") || ct.contains("opus") {
        return "webm";
    }
    if ct.contains("mp4") || ct.contains("m4a") || ct.contains("aac") {
        return "m4a";
    }
    if ct.contains("mpeg") || ct.contains("mp3") {
        return "mp3";
    }
    if ct.contains("ogg") {
        return "ogg";
    }
    match itag {
        249 | 250 | 251 | 774 => return "webm",
        139 | 140 | 141 => return "m4a",
        _ => {}
    }
    let path = url.split(['?', '#']).next().unwrap_or("");
    for ext in ["mp3", "m4a", "aac", "ogg", "opus", "webm"] {
        if path.to_ascii_lowercase().ends_with(&format!(".{ext}")) {
            return match ext {
                "aac" => "m4a",
                "opus" => "ogg",
                e => e,
            };
        }
    }
    "audio"
}

/// The total from `Content-Range: bytes 0-0/12345`.
pub fn total_from_content_range(v: &str) -> Option<u64> {
    v.rsplit_once('/')?.1.trim().parse().ok()
}

/// A bigger version of a Google thumbnail for the cached artwork.
pub fn art_url(url: &str) -> String {
    let re_wh = regex::Regex::new(r"=w\d+-h\d+").unwrap();
    if re_wh.is_match(url) {
        return re_wh.replace(url, "=w544-h544").into_owned();
    }
    let re_s = regex::Regex::new(r"=s\d+$").unwrap();
    if re_s.is_match(url) {
        return re_s.replace(url, "=s544").into_owned();
    }
    url.to_owned()
}

#[derive(Debug)]
pub struct Source {
    pub url: String,
    pub headers: HashMap<String, String>,
    pub itag: i64,
    pub loudness_db: Option<f64>,
}

fn quality(state: &AppState) -> AudioQuality {
    match state.db.get_setting("download_quality").as_deref() {
        Some("LOW") => AudioQuality::Low,
        _ => AudioQuality::High,
    }
}

async fn resolve(state: &AppState, video_id: &str, fresh: bool) -> Result<Source, JobError> {
    if let Some(url) = crate::podcasts::rss_url(video_id) {
        return Ok(Source { url: url.to_owned(), headers: HashMap::new(), itag: 0, loudness_db: None });
    }
    let now = crate::db::now_secs();
    if !fresh {
        // A URL the player resolved minutes ago is as good as a new one, at High only (the
        // cache holds whatever the streaming quality was).
        if quality(state) == AudioQuality::High && state.quality() != AudioQuality::Low {
            let kept = state.db.get_stream(video_id, now + 1800);
            if let Some(c) = kept.filter(|c| !player::is_playlist(&c.url)) {
                let headers = match c.client.as_deref() {
                    Some(k) => state.orchestrator.headers_for(k, false),
                    None => HashMap::new(),
                };
                return Ok(Source { url: c.url, headers, itag: c.itag, loudness_db: c.loudness_db });
            }
        }
    } else {
        state.db.evict_stream(video_id);
    }
    let (data, _) = state
        .orchestrator
        .play(video_id, false, quality(state), &state.disabled_clients(), true)
        .await
        .map_err(job_error)?;
    if data.live {
        return Err(JobError::Failed("live broadcasts can't be downloaded".into()));
    }
    Ok(Source {
        url: data.stream_url,
        headers: data.headers,
        itag: data.itag,
        loudness_db: data.loudness_db,
    })
}

/// Which stream the bytes of a `.part` came from, kept next to it: format and length. The same song
/// can come back as another stream (the download quality changed while the queue was paused, another
/// client answered), and a file made of two streams skips a part of the song or stops at the seam,
/// with the length check none the wiser.
fn stream_tag(itag: i64, total: u64) -> String {
    format!("{itag} {total}")
}

fn part_path(tracks: &Path, stem: &str) -> PathBuf {
    tracks.join(format!("{stem}.part"))
}

fn tag_path(tracks: &Path, stem: &str) -> PathBuf {
    tracks.join(format!("{stem}.part.tag"))
}

/// Delete what is kept of an unfinished download.
pub fn drop_part(dir: &Path, video_id: &str) {
    let (tracks, stem) = (dir.join("tracks"), file_stem(video_id));
    let _ = std::fs::remove_file(part_path(&tracks, &stem));
    let _ = std::fs::remove_file(tag_path(&tracks, &stem));
}

/// Is a transport error the network being down, or just this request?
async fn classify(e: impl std::fmt::Display) -> JobError {
    if crate::http::network_reachable().await {
        JobError::Failed(e.to_string())
    } else {
        JobError::Network(e.to_string())
    }
}

/// Download `song` into `dir`. `progress(done, total)` is called as bytes land; `stop()` is polled
/// between reads and ends the job with [`JobError::Stopped`], keeping the `.part` for a resume.
pub async fn download(
    state: &Arc<AppState>,
    dir: &Path,
    song: &SongItem,
    progress: &(dyn Fn(u64, u64) + Send + Sync),
    stop: &(dyn Fn() -> bool + Send + Sync),
) -> Result<Finished, JobError> {
    let id = song.video_id.as_str();
    let stem = file_stem(id);
    let src = resolve(state, id, false).await?;
    let can_refresh = !crate::podcasts::is_rss_id(id);
    let refresh = || async move {
        if can_refresh {
            Some(resolve(state, id, true).await)
        } else {
            None
        }
    };
    let (file, bytes, src) = fetch_to_file(dir, &stem, src, refresh, CHUNK, progress, stop)
        .await
        .map_err(|e| match e {
            // A podcast host's rate limit is that one host's, not a reason to rest the queue.
            JobError::Refused { error, .. } if !can_refresh => JobError::Failed(error),
            e => e,
        })?;
    let art = match song.thumbnail.as_deref() {
        Some(t) => save_art(dir, &stem, t).await,
        None => None,
    };
    Ok(Finished {
        file,
        art,
        bytes: bytes as i64,
        itag: Some(src.itag).filter(|i| *i > 0),
        loudness_db: src.loudness_db,
    })
}

/// The transfer itself, independent of how the URL was found: bounded `chunk`-sized ranges into
/// `tracks/<stem>.part` (resumed from its length, if it is of the same stream), `refresh()` once on
/// 403/410 (`None` = can't),
/// a 429 is [`JobError::Refused`], then a length check and the rename. Returns `(relative file, bytes, the source used)`.
pub async fn fetch_to_file<F, Fut>(
    dir: &Path,
    stem: &str,
    mut src: Source,
    refresh: F,
    chunk: u64,
    progress: &(dyn Fn(u64, u64) + Send + Sync),
    stop: &(dyn Fn() -> bool + Send + Sync),
) -> Result<(String, u64, Source), JobError>
where
    F: Fn() -> Fut,
    Fut: std::future::Future<Output = Option<Result<Source, JobError>>>,
{
    let tracks = dir.join("tracks");
    std::fs::create_dir_all(&tracks).map_err(|e| JobError::Failed(e.to_string()))?;
    let (part, tag) = (part_path(&tracks, stem), tag_path(&tracks, stem));
    let mut refreshed = false;
    // Bytes from an earlier try, or from before the URL was renewed: theirs is the stream to match.
    let mut unchecked = true;
    let mut have = std::fs::metadata(&part).map(|m| m.len()).unwrap_or(0);
    let mut total: Option<u64> = None;
    let mut content_type: Option<String> = None;
    let mut restarted = false;

    loop {
        if stop() {
            return Err(JobError::Stopped);
        }
        if let Some(t) = total {
            if have >= t {
                break;
            }
        }
        let end = match total {
            Some(t) => (have + chunk - 1).min(t - 1),
            None => have + chunk - 1,
        };
        let mut req = crate::http::client_for(&src.url)
            .get(&src.url)
            .header("Range", format!("bytes={have}-{end}"))
            .header("Accept-Encoding", "identity");
        for (k, v) in &src.headers {
            req = req.header(k.as_str(), v.as_str());
        }
        let resp = match crate::audioproxy::no_stall(req.send()).await {
            Ok(Ok(r)) => r,
            Ok(Err(e)) => return Err(classify(e).await),
            Err(e) => return Err(classify(e).await),
        };
        let status = resp.status().as_u16();
        match status {
            206 => {
                if let Some(t) = resp
                    .headers()
                    .get("content-range")
                    .and_then(|v| v.to_str().ok())
                    .and_then(total_from_content_range)
                {
                    total = Some(t);
                }
                if unchecked {
                    unchecked = false;
                    let now = stream_tag(src.itag, total.unwrap_or(0));
                    if have > 0 && std::fs::read_to_string(&tag).ok().as_deref() != Some(now.as_str()) {
                        tracing::info!(stem, "download: another stream than the one begun, starting over");
                        let _ = std::fs::remove_file(&part);
                        have = 0;
                        total = None;
                        unchecked = true;
                        continue;
                    }
                    std::fs::write(&tag, now).map_err(|e| JobError::Failed(e.to_string()))?;
                }
            }
            200 => {
                // The server ignored the range (some podcast hosts): take the whole body, from 0.
                if have > 0 {
                    have = 0;
                    let _ = std::fs::remove_file(&part);
                }
                total = resp.content_length();
            }
            416 => {
                // Asked past the end: the `.part` is complete if we knew the size, else start over.
                if total.is_some_and(|t| have >= t) {
                    break;
                }
                if restarted {
                    return Err(JobError::Failed("range not satisfiable".into()));
                }
                restarted = true;
                let _ = std::fs::remove_file(&part);
                have = 0;
                continue;
            }
            403 | 410 if !refreshed => {
                refreshed = true;
                match refresh().await {
                    Some(fresh) => {
                        tracing::info!(stem, status, "download: stream URL expired, re-resolved");
                        src = fresh?;
                        total = None;
                        unchecked = true;
                        continue;
                    }
                    None => return Err(JobError::Failed(format!("HTTP {status}"))),
                }
            }
            // Too many requests: the server is rate limiting us, whatever the track.
            429 => return Err(JobError::Refused { sign_in: false, error: TOO_MANY.into() }),
            s => return Err(JobError::Failed(format!("HTTP {s}"))),
        }
        if content_type.is_none() {
            content_type = resp
                .headers()
                .get("content-type")
                .and_then(|v| v.to_str().ok())
                .map(str::to_owned);
        }
        let whole = status == 200;
        let mut file = std::fs::OpenOptions::new()
            .create(true)
            .append(true)
            .open(&part)
            .map_err(|e| JobError::Failed(e.to_string()))?;
        let mut body = resp.bytes_stream();
        loop {
            let next = match crate::audioproxy::no_stall(body.next()).await {
                Ok(n) => n,
                Err(e) => {
                    let _ = file.flush();
                    return Err(classify(e).await);
                }
            };
            match next {
                Some(Ok(bytes)) => {
                    file.write_all(&bytes).map_err(|e| JobError::Failed(format!("disk: {e}")))?;
                    have += bytes.len() as u64;
                    progress(have, total.unwrap_or(0));
                    if stop() {
                        let _ = file.flush();
                        return Err(JobError::Stopped);
                    }
                }
                Some(Err(e)) => {
                    let _ = file.flush();
                    return Err(classify(e).await);
                }
                None => break,
            }
        }
        file.flush().map_err(|e| JobError::Failed(e.to_string()))?;
        if whole {
            total = Some(have);
            break;
        }
    }

    let total = total.unwrap_or(have);
    let _ = std::fs::remove_file(&tag);
    if have != total || have == 0 {
        let _ = std::fs::remove_file(&part);
        return Err(JobError::Failed(format!("incomplete: {have} of {total} bytes")));
    }
    let ext = extension(content_type.as_deref(), src.itag, &src.url);
    let name = format!("{stem}.{ext}");
    std::fs::rename(&part, tracks.join(&name)).map_err(|e| JobError::Failed(e.to_string()))?;
    Ok((format!("tracks/{name}"), have, src))
}

/// Save artwork as `art/<stem>.jpg`; returns its relative path. Best effort.
pub async fn save_art(dir: &Path, stem: &str, url: &str) -> Option<String> {
    if !url.starts_with("http") {
        return None;
    }
    let art_dir: PathBuf = dir.join("art");
    std::fs::create_dir_all(&art_dir).ok()?;
    let rel = format!("art/{stem}.jpg");
    let path = dir.join(&rel);
    if path.is_file() {
        return Some(rel);
    }
    let resp = crate::audioproxy::no_stall(crate::http::client().get(art_url(url)).send())
        .await
        .ok()?
        .ok()?;
    if !resp.status().is_success() {
        return None;
    }
    let bytes = crate::audioproxy::no_stall(resp.bytes()).await.ok()?.ok()?;
    std::fs::write(&path, &bytes).ok()?;
    Some(rel)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn stems_are_safe() {
        assert_eq!(file_stem("dQw4w9WgXcQ"), "dQw4w9WgXcQ");
        let h = file_stem("PODURL:https://x.com/a.mp3?b=1");
        assert_eq!(h.len(), 40);
        assert!(h.chars().all(|c| c.is_ascii_hexdigit()));
    }

    #[test]
    fn extensions_follow_type_then_itag_then_url() {
        assert_eq!(extension(Some("audio/webm"), 0, ""), "webm");
        assert_eq!(extension(Some("audio/mp4"), 0, ""), "m4a");
        assert_eq!(extension(Some("audio/mpeg"), 0, ""), "mp3");
        assert_eq!(extension(None, 251, ""), "webm");
        assert_eq!(extension(Some("application/octet-stream"), 140, ""), "m4a");
        assert_eq!(extension(None, 0, "https://cdn/x/ep.MP3?t=1"), "mp3");
        assert_eq!(extension(None, 0, "https://cdn/x"), "audio");
    }

    #[test]
    fn content_range_and_art_urls() {
        assert_eq!(total_from_content_range("bytes 0-0/3456"), Some(3456));
        assert_eq!(total_from_content_range("bytes 0-0/*"), None);
        assert_eq!(art_url("https://lh3.g/x=w60-h60-l90-rj"), "https://lh3.g/x=w544-h544-l90-rj");
        assert_eq!(art_url("https://yt3.g/x=s120"), "https://yt3.g/x=s544");
        assert_eq!(art_url("https://i.ytimg.com/vi/a/hq.jpg"), "https://i.ytimg.com/vi/a/hq.jpg");
    }

    #[test]
    fn only_no_answer_at_all_is_the_network() {
        use crate::orchestrator::ResolveError as R;
        let v = || "abc".to_owned();
        assert!(matches!(job_error(R::Unreachable(v())), JobError::Network(_)));
        assert!(matches!(job_error(R::Refused(v())), JobError::Refused { sign_in: false, .. }));
        assert!(matches!(job_error(R::SignInRequired(v())), JobError::Refused { sign_in: true, .. }));
        assert!(matches!(job_error(R::AllClientsFailed(v())), JobError::Unavailable(_)));
    }

    /// A server that answers every request with `status` and an empty body.
    async fn serve(status: &'static str) -> String {
        use tokio::io::{AsyncReadExt, AsyncWriteExt};
        let l = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let url = format!("http://{}/a", l.local_addr().unwrap());
        tokio::spawn(async move {
            while let Ok((mut s, _)) = l.accept().await {
                let mut buf = [0u8; 2048];
                let _ = s.read(&mut buf).await;
                let _ = s
                    .write_all(format!("HTTP/1.1 {status}\r\ncontent-length: 0\r\nconnection: close\r\n\r\n").as_bytes())
                    .await;
            }
        });
        url
    }

    #[tokio::test]
    async fn a_rate_limited_transfer_is_a_refusal_and_keeps_the_part() {
        let dir = std::env::temp_dir().join(format!("encore-dl-429-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(dir.join("tracks")).unwrap();
        std::fs::write(dir.join("tracks/x.part"), b"half").unwrap();
        let src = |url| Source { url, headers: HashMap::new(), itag: 251, loudness_db: None };
        let (p, never) = (|_: u64, _: u64| {}, || false);
        let r = fetch_to_file(&dir, "x", src(serve("429 Too Many Requests").await), || async { None }, 1024, &p, &never).await;
        assert!(matches!(r, Err(JobError::Refused { sign_in: false, .. })), "{r:?}");
        assert_eq!(std::fs::read(dir.join("tracks/x.part")).unwrap(), b"half", "the download resumes from here");
        // Any other status is still this track's own failure.
        let r = fetch_to_file(&dir, "x", src(serve("500 Internal Server Error").await), || async { None }, 1024, &p, &never).await;
        assert!(matches!(r, Err(JobError::Failed(_))), "{r:?}");
        let _ = std::fs::remove_dir_all(&dir);
    }

    /// A server with one file that answers ranges, `403` from byte `expires` on. Answers its URL and
    /// the first byte of every range asked for.
    async fn serve_file(body: Vec<u8>, expires: usize) -> (String, Arc<std::sync::Mutex<Vec<usize>>>) {
        use tokio::io::{AsyncReadExt, AsyncWriteExt};
        let l = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let url = format!("http://{}/a", l.local_addr().unwrap());
        let asked = Arc::new(std::sync::Mutex::new(Vec::new()));
        let log = asked.clone();
        tokio::spawn(async move {
            while let Ok((mut s, _)) = l.accept().await {
                let mut buf = [0u8; 2048];
                let n = s.read(&mut buf).await.unwrap_or(0);
                let req = String::from_utf8_lossy(&buf[..n]).to_ascii_lowercase();
                let range = req.split("bytes=").nth(1).and_then(|r| r.lines().next()).unwrap_or("0-");
                let (from, to) = range.split_once('-').unwrap();
                let from: usize = from.parse().unwrap();
                let to = to.parse().unwrap_or(usize::MAX).min(body.len() - 1);
                log.lock().unwrap().push(from);
                let head = |status: &str, len: usize, more: String| {
                    format!("HTTP/1.1 {status}\r\ncontent-length: {len}\r\nconnection: close\r\n{more}\r\n")
                };
                if from >= expires {
                    let _ = s.write_all(head("403 Forbidden", 0, String::new()).as_bytes()).await;
                } else if from >= body.len() {
                    let _ = s.write_all(head("416 Range Not Satisfiable", 0, String::new()).as_bytes()).await;
                } else {
                    let part = &body[from..=to];
                    let range = format!("content-range: bytes {from}-{to}/{}\r\n", body.len());
                    let _ = s.write_all(head("206 Partial Content", part.len(), range).as_bytes()).await;
                    let _ = s.write_all(part).await;
                }
            }
        });
        (url, asked)
    }

    /// The bytes kept of one stream are never finished with another's: the download quality was
    /// changed while the queue was paused, or another client answered with another format.
    #[tokio::test]
    async fn a_download_resumed_from_another_stream_starts_over() {
        let src = |url: &str, itag| Source { url: url.into(), headers: HashMap::new(), itag, loudness_db: None };
        let (high, low) = (vec![b'H'; 5000], vec![b'L'; 3000]);
        let seen = std::sync::atomic::AtomicU64::new(0);
        let progress = |done: u64, _: u64| seen.store(done, std::sync::atomic::Ordering::SeqCst);
        let stop_early = || seen.load(std::sync::atomic::Ordering::SeqCst) >= 1000;
        let never = || false;
        let dir = std::env::temp_dir().join(format!("encore-dl-mix-{}", std::process::id()));
        let fresh = || {
            let _ = std::fs::remove_dir_all(&dir);
            seen.store(0, std::sync::atomic::Ordering::SeqCst);
        };
        let first_letters = |file: &str| {
            let d = std::fs::read(dir.join(file)).unwrap();
            (d.len(), d.iter().filter(|b| **b == b'H').count())
        };

        // Paused, then resumed with the same stream under a new URL: on from the same byte.
        fresh();
        let (url, _) = serve_file(high.clone(), usize::MAX).await;
        let r = fetch_to_file(&dir, "x", src(&url, 251), || async { None }, 1000, &progress, &stop_early).await;
        assert!(matches!(r, Err(JobError::Stopped)), "{r:?}");
        let (url, asked) = serve_file(high.clone(), usize::MAX).await;
        let (file, ..) = fetch_to_file(&dir, "x", src(&url, 251), || async { None }, 1000, &progress, &never).await.unwrap();
        assert_eq!(first_letters(&file), (5000, 5000));
        assert_eq!(asked.lock().unwrap()[0], 1000, "what was there is kept");

        // Paused, then resumed with another stream.
        fresh();
        let (url, _) = serve_file(high.clone(), usize::MAX).await;
        let r = fetch_to_file(&dir, "x", src(&url, 251), || async { None }, 1000, &progress, &stop_early).await;
        assert!(matches!(r, Err(JobError::Stopped)), "{r:?}");
        let (url, _) = serve_file(low.clone(), usize::MAX).await;
        let (file, ..) = fetch_to_file(&dir, "x", src(&url, 249), || async { None }, 1000, &progress, &never).await.unwrap();
        assert_eq!(first_letters(&file), (3000, 0), "resumed: bytes of the other stream in the file");

        // The URL expired half way and the new one is another stream.
        fresh();
        let (url, _) = serve_file(high, 2000).await;
        let (other, _) = serve_file(low, usize::MAX).await;
        let refresh = || async { Some(Ok(src(&other, 249))) };
        let (file, ..) = fetch_to_file(&dir, "x", src(&url, 251), refresh, 1000, &progress, &never).await.unwrap();
        assert_eq!(first_letters(&file), (3000, 0), "re-resolved: bytes of the other stream in the file");
        let left: Vec<_> = std::fs::read_dir(dir.join("tracks")).unwrap().flatten().map(|e| e.file_name()).collect();
        assert_eq!(left.len(), 1, "only the song is left: {left:?}");
        let _ = std::fs::remove_dir_all(&dir);
    }

    /// Live: fetch a real track the way a download does (bounded ranges into a `.part`), stop it
    /// half way, resume from the `.part`, and check the result is the whole, playable file.
    /// Uses the rustypipe resolver, the only one that runs without the app's cipher webview.
    ///   LIBRARY_PATH=/opt/homebrew/lib cargo test -p limusic-app --lib downloads::fetch::tests::live -- --ignored --nocapture
    #[tokio::test]
    #[ignore]
    async fn live_download_resumes_and_completes() {
        const ID: &str = "jNQXAC9IVRw"; // "Me at the zoo", 19 s
        let resolve = || async {
            let c = innertube::rustypipe_fallback::resolve(ID, true).await.expect("resolve");
            Source { url: c.url, headers: HashMap::new(), itag: c.itag as i64, loudness_db: None }
        };
        let dir = std::env::temp_dir().join(format!("encore-dl-live-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        let seen = std::sync::atomic::AtomicU64::new(0);
        let progress = |done: u64, _t: u64| seen.store(done, std::sync::atomic::Ordering::SeqCst);
        // First pass: stop after the first 64 KiB chunk lands.
        let stop_early = || seen.load(std::sync::atomic::Ordering::SeqCst) >= 64 * 1024;
        let r = fetch_to_file(&dir, ID, resolve().await, || async { None }, 64 * 1024, &progress, &stop_early).await;
        assert!(matches!(r, Err(JobError::Stopped)), "{r:?}");
        let part = std::fs::metadata(dir.join(format!("tracks/{ID}.part"))).unwrap().len();
        assert!(part >= 64 * 1024, "part kept: {part}");
        // Second pass: resume (fresh URL, as after a restart) to the end.
        let never = || false;
        let (file, bytes, src) = fetch_to_file(&dir, ID, resolve().await, || async { None }, 256 * 1024, &progress, &never)
            .await
            .expect("resume");
        let data = std::fs::read(dir.join(&file)).unwrap();
        eprintln!("downloaded {file}: {bytes} bytes, itag {}", src.itag);
        assert_eq!(data.len() as u64, bytes);
        assert!(bytes > 100_000);
        let webm = data.starts_with(&[0x1a, 0x45, 0xdf, 0xa3]);
        let mp4 = data.get(4..8) == Some(b"ftyp");
        assert!(webm || mp4, "a real audio container");
        assert!(!dir.join(format!("tracks/{ID}.part")).exists());
        let _ = std::fs::remove_dir_all(&dir);
    }
}
