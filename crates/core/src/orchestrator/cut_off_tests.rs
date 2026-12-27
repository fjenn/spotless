//! YouTube cuts a listener's files off after the first mebibyte ([`Orchestrator::past_the_cut`]):
//! the whole `resolve` against a local stand-in that does the same, by visitorData. Ignored by
//! default like `refused_rules`' `e2e_` tests, whose proxy keeps everything else on this machine:
//! `cargo test -p encore-core --lib cut_off_tests -- --ignored`

use super::refused_rules::offline;
use super::*;
use innertube::Session;
use serde_json::{json, Value};
use std::io::{BufRead, BufReader, Read, Write};
use std::net::TcpListener;

type Log = Arc<std::sync::Mutex<Vec<String>>>;

/// YouTube for a phone: only VISIONOS plays. A visitor with `CUT` in its name gets
/// files that stop early; each `sw.js_data` hands out the next of `visitors`.
fn youtube(visitors: &'static [&'static str], hls_works: bool) -> (String, Log) {
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let origin = format!("http://{}", listener.local_addr().unwrap());
    let base = format!("{origin}/youtubei/v1/");
    let log: Log = Default::default();
    let seen = log.clone();
    std::thread::spawn(move || {
        let mut visitors = visitors.iter();
        for mut stream in listener.incoming().flatten() {
            let mut reader = BufReader::new(stream.try_clone().unwrap());
            let mut line = String::new();
            let _ = reader.read_line(&mut line);
            let mut len = 0;
            loop {
                let mut h = String::new();
                if reader.read_line(&mut h).unwrap_or(0) == 0 || h.trim().is_empty() {
                    break;
                }
                if let Some(v) = h.to_ascii_lowercase().strip_prefix("content-length:") {
                    len = v.trim().parse().unwrap_or(0);
                }
            }
            let mut body = vec![0; len];
            let _ = reader.read_exact(&mut body);
            let body: Value = serde_json::from_slice(&body).unwrap_or(Value::Null);
            let client = &body["context"]["client"];
            let path = line.split_whitespace().nth(1).unwrap_or_default().to_owned();
            let (status, reply) = if path.contains("/player") {
                let name = client["clientName"].as_str().unwrap_or_default();
                let visitor = client["visitorData"].as_str().unwrap_or_default();
                seen.lock().unwrap().push(format!("{name} {visitor}"));
                let reply = if name == "VISIONOS" {
                    json!({
                        "playabilityStatus": { "status": "OK" },
                        "streamingData": {
                            "expiresInSeconds": "21540",
                            "hlsManifestUrl": format!("{origin}/api/manifest/hls_variant/id/x/playlist/index.m3u8"),
                            "adaptiveFormats": [
                                { "itag": 251, "url": format!("{origin}/file/{visitor}"), "bitrate": 130000,
                                  "mimeType": "audio/webm; codecs=\"opus\"", "audioQuality": "AUDIO_QUALITY_MEDIUM",
                                  "contentLength": "3678687" },
                                { "itag": 140, "url": format!("{origin}/file/{visitor}"), "bitrate": 129000,
                                  "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"", "audioQuality": "AUDIO_QUALITY_MEDIUM",
                                  "contentLength": "3370405", "loudnessDb": 4.5 }
                            ]
                        }
                    })
                } else {
                    json!({ "playabilityStatus": { "status": "UNPLAYABLE", "reason": "The page needs to be reloaded." } })
                };
                (200, reply.to_string())
            } else if path == "/sw.js_data" {
                seen.lock().unwrap().push("new visitor".into());
                let vd = visitors.next().expect("a visitor left to hand out");
                (200, format!(")]}}'\n{}", json!([[null, null, [vd]]])))
            } else if path.contains("CUT") {
                (403, String::new())
            } else if path.contains("hls_variant") {
                (200, format!("#EXTM3U\n#EXT-X-MEDIA:URI=\"{origin}/api/manifest/hls_playlist/itag/234/playlist/index.m3u8\",TYPE=AUDIO,GROUP-ID=\"234\",DEFAULT=YES\n"))
            } else if path.contains("hls_playlist") {
                (200, format!("#EXTM3U\n#EXTINF:7,\n{origin}/seg/1.ts\n#EXTINF:7,\n{origin}/seg/2.ts\n#EXT-X-ENDLIST\n"))
            } else if path.starts_with("/seg/") && !hls_works {
                (403, String::new())
            } else {
                (200, "x".into())
            };
            let _ = write!(
                stream,
                "HTTP/1.1 {status} X\r\ncontent-type: application/json\r\ncontent-length: {}\r\nconnection: close\r\n\r\n{reply}",
                reply.len()
            );
        }
    });
    (base, log)
}

fn listener(base: &str, dir: &std::path::Path) -> Orchestrator {
    std::fs::create_dir_all(dir).unwrap();
    let session = Session { visitor_data: Some(HOME.into()), ..Session::default() };
    let it = InnerTube::new(session, None).unwrap();
    it.set_base_url(base);
    let config = Arc::new(crate::cipher::PlayerConfigStore::new(dir));
    let cipher = Arc::new(CipherDeobfuscator::new(None, dir, config));
    let db = Arc::new(crate::db::Db::open(&dir.join("t.sqlite")).unwrap());
    Orchestrator::new(it, Clients::bundled(), cipher, Arc::new(PoTokenGenerator::new(db)))
}

const HOME: &str = "CgtCUTaaaaaaaaaaaaaaaaaaaa";

/// One listener, three songs. One test, because a new visitor is rationed per process.
#[test]
#[ignore]
fn a_cut_off_listener_plays_as_someone_else_or_from_the_playlist() {
    offline();
    let dir = std::env::temp_dir().join(format!("spotless-cut-{}", std::process::id()));
    let rt = tokio::runtime::Builder::new_multi_thread().enable_all().build().unwrap();
    let songs = |o: Orchestrator, ids: &'static [&'static str]| {
        rt.block_on(async move {
            let mut got = Vec::new();
            for id in ids {
                got.push(o.resolve(id, false, AudioQuality::Auto, &HashSet::new()).await);
            }
            got
        })
    };
    let new_visitors =
        |log: &Log| log.lock().unwrap().iter().filter(|l| *l == "new visitor").count();

    // The new visitor is not cut off: the file plays, and the next song asks as that one at once.
    let (base, log) = youtube(&["CgtFREEaaaaaaaaaaaaaaaaaaa"], true);
    for d in songs(listener(&base, &dir.join("a")), &["vid123abcXY", "vid456abcXY"]) {
        let d = d.expect("plays");
        assert!(d.stream_url.contains("/file/CgtFREE"), "{}", d.stream_url);
        assert_eq!((d.itag, d.live, d.stream_client.as_str()), (251, false, "VISIONOS"));
    }
    assert_eq!(new_visitors(&log), 1);
    let asked = log.lock().unwrap().iter().filter(|l| l.starts_with("VISIONOS")).count();
    assert_eq!(asked, 3, "{:?}", log.lock().unwrap());

    // No other visitor to be had for now: the same answer's playlist plays.
    let (base, log) = youtube(&[], true);
    let d = songs(listener(&base, &dir.join("b")), &["vid123abcXY"]).remove(0).expect("plays");
    assert!(player::is_playlist(&d.stream_url), "{}", d.stream_url);
    assert_eq!((d.itag, d.live, d.loudness_db), (140, false, Some(4.5)));
    assert_eq!(log.lock().unwrap().iter().filter(|l| l.starts_with("VISIONOS")).count(), 1);

    // The playlist's sound refused as well: said as YouTube refusing us, never as a missing song.
    let (base, _) = youtube(&[], false);
    let e = songs(listener(&base, &dir.join("c")), &["vid123abcXY"]).remove(0).err();
    assert!(matches!(e, Some(ResolveError::Refused(_))), "{e:?}");
    let _ = std::fs::remove_dir_all(&dir);
}
