//! How much one search asks of YouTube, and what the app sends while YouTube refuses it.
//!
//! Reports from Dec 22 to 25, 2026: "I search over 5 songs, then nothing pops up, and it takes 20
//! minutes to reset". YouTube counts requests per address and answers a busy one with its "Sorry"
//! page. Every request in here goes to a stand-in on localhost, through the real core.

use std::io::{BufRead, BufReader, Read, Write};
use std::net::TcpListener;
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use serde_json::{json, Value};

use crate::host::Host;
use crate::search::CorrectionKind;
use crate::state::AppState;

struct Quiet(PathBuf);

impl Host for Quiet {
    fn emit_json(&self, _event: &str, _json: String) {}
    fn data_dir(&self) -> PathBuf {
        self.0.clone()
    }
}

/// YouTube Music on localhost. `refusing`: every answer is the "Sorry" page.
struct YouTube {
    base: String,
    refusing: Arc<AtomicBool>,
    seen: Arc<Mutex<Vec<(Instant, String)>>>,
}

fn row(title: &str, id: &str, second: Value) -> Value {
    json!({ "musicResponsiveListItemRenderer": {
        "playlistItemData": { "videoId": id },
        "flexColumns": [
            { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": title }] } } },
            { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": second } } }
        ]
    }})
}

/// An artist card on top (its page is read too, as for most real searches) and a few songs.
fn results(query: &str) -> Value {
    let by = json!([{ "text": query, "navigationEndpoint": { "browseEndpoint": { "browseId": "UCartist" } } }]);
    let songs: Vec<Value> = (0..5).map(|i| row(&format!("{query} {i}"), &format!("vid{i}"), by.clone())).collect();
    json!({ "contents": { "sectionListRenderer": { "contents": [
        { "musicCardShelfRenderer": {
            "title": { "runs": [{ "text": query, "navigationEndpoint": { "browseEndpoint": {
                "browseId": "UCartist",
                "browseEndpointContextSupportedConfigs": { "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ARTIST" } }
            } } }] },
            "subtitle": { "runs": [{ "text": "Artist" }] }
        } },
        { "musicShelfRenderer": { "contents": songs } }
    ] } } })
}

impl YouTube {
    fn start(sorry_after: Duration) -> Self {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let base = format!("http://{}/youtubei/v1/", listener.local_addr().unwrap());
        let refusing = Arc::new(AtomicBool::new(false));
        let seen: Arc<Mutex<Vec<(Instant, String)>>> = Default::default();
        let (refuse, log) = (refusing.clone(), seen.clone());
        std::thread::spawn(move || {
            for stream in listener.incoming() {
                let Ok(mut stream) = stream else { continue };
                let (refuse, log) = (refuse.clone(), log.clone());
                std::thread::spawn(move || {
                    let mut reader = BufReader::new(stream.try_clone().unwrap());
                    let mut line = String::new();
                    if reader.read_line(&mut line).unwrap_or(0) == 0 {
                        return;
                    }
                    let mut len = 0;
                    loop {
                        let mut h = String::new();
                        if reader.read_line(&mut h).unwrap_or(0) == 0 || h.trim().is_empty() {
                            break;
                        }
                        if let Some((k, v)) = h.split_once(':') {
                            if k.eq_ignore_ascii_case("content-length") {
                                len = v.trim().parse().unwrap_or(0);
                            }
                        }
                    }
                    let mut body = vec![0; len];
                    let _ = reader.read_exact(&mut body);
                    let body: Value = serde_json::from_slice(&body).unwrap_or(Value::Null);
                    let path = line.split_whitespace().nth(1).unwrap_or("");
                    let path = path.trim_start_matches("/youtubei/v1/").split('?').next().unwrap_or("").to_owned();
                    log.lock().unwrap().push((Instant::now(), path.clone()));
                    let (status, kind, reply) = if refuse.load(Ordering::SeqCst) {
                        std::thread::sleep(sorry_after);
                        ("403 Forbidden", "text/html; charset=UTF-8", "<html><title>Sorry...</title></html>".to_owned())
                    } else {
                        std::thread::sleep(Duration::from_millis(20));
                        let v = if path == "search" { results(body["query"].as_str().unwrap_or("x")) } else { json!({}) };
                        ("200 OK", "application/json", v.to_string())
                    };
                    let _ = write!(
                        stream,
                        "HTTP/1.1 {status}\r\ncontent-type: {kind}\r\ncontent-length: {}\r\nconnection: close\r\n\r\n{reply}",
                        reply.len()
                    );
                });
            }
        });
        YouTube { base, refusing, seen }
    }

    fn count(&self) -> usize {
        self.seen.lock().unwrap().len()
    }

    fn by_path(&self) -> std::collections::BTreeMap<String, usize> {
        let mut m = std::collections::BTreeMap::new();
        for (_, p) in self.seen.lock().unwrap().iter() {
            *m.entry(p.clone()).or_default() += 1;
        }
        m
    }
}

/// Searches of one process share the "newest goes on" list, so these take turns.
static TURN: Mutex<()> = Mutex::new(());

fn turn() -> std::sync::MutexGuard<'static, ()> {
    TURN.lock().unwrap_or_else(|e| e.into_inner())
}

/// `None` without libmpv.
fn boot(name: &str, yt: &YouTube) -> Option<Arc<AppState>> {
    let dir = std::env::temp_dir().join(format!("spotless-load-{name}-{}", std::process::id()));
    let _ = std::fs::remove_dir_all(&dir);
    std::fs::create_dir_all(&dir).unwrap();
    let db = crate::boot::open_db(&dir).unwrap();
    let Ok(booted) = crate::boot::assemble(Arc::new(Quiet(dir)), db, None, None) else {
        eprintln!("no libmpv here; skipping");
        return None;
    };
    booted.state.it.set_base_url(&yt.base);
    Some(booted.state.clone())
}

/// Milliseconds between letters: thumbs on a phone, about 300 on average.
const KEYS: [u64; 8] = [180, 260, 420, 240, 300, 520, 210, 330];

/// What the iPhone and Android search screens do for one typed query (SearchView.swift,
/// SearchView.kt): on every key, the typeahead after 150 ms and the results after 180 ms, both
/// called off by the next key until they are sent, and never after.
async fn type_on_a_phone(st: &Arc<AppState>, text: &str) {
    let n = text.chars().count();
    let mut last = None;
    for i in 1..=n {
        let q: String = text.chars().take(i).collect();
        let (a, b) = (st.clone(), st.clone());
        let (qa, qb) = (q.clone(), q);
        let hint = tokio::spawn(async move {
            tokio::time::sleep(Duration::from_millis(150)).await;
            tokio::spawn(async move { crate::api::search_suggestions(&a, qa).await.is_ok() })
        });
        let full = tokio::spawn(async move {
            tokio::time::sleep(Duration::from_millis(180)).await;
            tokio::spawn(async move { crate::search::search_overview(&b, qb, false).await })
        });
        if i < n {
            tokio::time::sleep(Duration::from_millis(KEYS[i % KEYS.len()])).await;
            hint.abort();
            full.abort();
        } else {
            last = Some((hint, full));
        }
    }
    let (hint, full) = last.unwrap();
    let ov = full.await.unwrap().await.unwrap().expect("the last search answers");
    assert_eq!(ov.query, text);
    assert!(ov.correction.is_none() && !ov.songs.is_empty(), "YouTube's own results: {:?}", ov.correction);
    let _ = hint.await.unwrap().await;
}

#[test]
fn typing_five_songs_on_a_phone_stays_modest() {
    let _turn = turn();
    let yt = YouTube::start(Duration::ZERO);
    let Some(st) = boot("typed", &yt) else { return };
    crate::rt::handle().block_on(async {
        for q in ["blinding lights", "get lucky", "bad guy", "levitating", "as it was"] {
            let before = yt.count();
            type_on_a_phone(&st, q).await;
            tokio::time::sleep(Duration::from_millis(300)).await;
            eprintln!("{q}: {} requests", yt.count() - before);
        }
    });
    let sent = yt.by_path();
    eprintln!("five searches: {} requests {sent:?}", yt.count());
    // 176 before, on top of one small typeahead request per letter.
    assert!(sent["search"] <= 90, "{sent:?}");
}

#[test]
fn a_refused_phone_answers_at_once_asks_little_and_recovers_by_itself() {
    let _turn = turn();
    let yt = YouTube::start(Duration::ZERO);
    let Some(st) = boot("refused", &yt) else { return };
    let search = |q: &'static str| crate::search::search_overview(&st, q.into(), false);
    yt.refusing.store(true, Ordering::SeqCst);
    crate::rt::handle().block_on(async {
        let ov = search("abba").await.unwrap();
        assert_eq!(ov.correction.map(|c| c.kind), Some(CorrectionKind::Unreachable));
        let first = yt.count();
        assert!(first <= 12, "24 before: {first}");
        for q in ["queen", "toto", "the police"] {
            let t = Instant::now();
            let ov = search(q).await.unwrap();
            assert_eq!(ov.correction.map(|c| c.kind), Some(CorrectionKind::Unreachable));
            assert!(t.elapsed() < Duration::from_secs(1), "5 s before: {:?}", t.elapsed());
        }
        assert!(yt.count() <= first + 1, "72 more before: {}", yt.count() - first);

        // The app sits on "Can't reach YouTube": what its own asking again finds.
        yt.refusing.store(false, Ordering::SeqCst);
        tokio::time::sleep(Duration::from_secs(5)).await;
        let ov = search("the police").await.unwrap();
        assert!(ov.correction.is_none() && !ov.songs.is_empty(), "{:?}", ov.correction);
    });
}
