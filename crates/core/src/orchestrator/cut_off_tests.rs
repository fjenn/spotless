//! YouTube cuts files off after the first mebibyte, for a listener ([`Orchestrator::past_the_cut`])
//! or for album tracks whoever asks ([`Orchestrator::stand_in`]): the whole `resolve` against a
//! local stand-in that does the same. Ignored by default like `refused_rules`' `e2e_` tests, whose
//! proxy keeps everything else on this machine:
//! `cargo test -p encore-core --lib cut_off_tests -- --ignored`

use super::refused_rules::offline;
use super::*;
use innertube::Session;
use serde_json::{json, Value};
use std::io::{BufRead, BufReader, Read, Write};
use std::net::TcpListener;

#[derive(Clone, Copy)]
struct YouTube {
    /// What each `sw.js_data` hands out in turn. A visitor with `CUT` in its name gets files that
    /// stop early.
    visitors: &'static [&'static str],
    /// The pieces of a cut off song's playlist are served.
    hls_works: bool,
    /// The files of the artist's own uploads are.
    uploads_play: bool,
}

type Log = Arc<std::sync::Mutex<Vec<String>>>;

/// Every song but this one is called "Roads".
const GLORY_BOX: &str = "alb456abcXY";

fn title(id: &str) -> &'static str {
    if id == GLORY_BOX {
        "Glory Box"
    } else {
        "Roads"
    }
}

/// A videos search: a fan's upload first, then the artist's own, a video with an intro among them.
fn uploads() -> Value {
    let row = |id: &str, title: &str, by: &str, length: &str| {
        json!({ "musicResponsiveListItemRenderer": {
            "playlistItemData": { "videoId": id },
            "overlay": { "musicItemThumbnailOverlayRenderer": { "content": { "musicPlayButtonRenderer": {
                "playNavigationEndpoint": { "watchEndpoint": { "videoId": id,
                    "watchEndpointMusicSupportedConfigs": { "watchEndpointMusicConfig": {
                        "musicVideoType": "MUSIC_VIDEO_TYPE_OMV" } } } } } } } },
            "flexColumns": [
                { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": title }] } } },
                { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [
                    { "text": by }, { "text": " • " }, { "text": "2M views" }, { "text": " • " }, { "text": length }
                ] } } }
            ]
        }})
    };
    json!({ "contents": { "sectionListRenderer": { "contents": [{ "musicShelfRenderer": { "contents": [
        row("fanfanfanXY", "Portishead - Roads (Official Audio)", "MusicLover", "5:04"),
        row("introintrXY", "Portishead - Roads (Official Video)", "Portishead", "5:31"),
        row("uplupluplXY", "Portishead - Roads (Official Audio)", "Portishead", "5:05"),
        row("uplboxboxXY", "Portishead - Glory Box (Official Audio)", "Portishead", "5:04"),
    ] } }] } } })
}

/// YouTube for a phone: VISIONOS and IOS_PRODUCER play. A video id that starts with `alb` is an album track,
/// whose file stops early for everybody.
fn youtube(yt: YouTube) -> (String, Log) {
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let origin = format!("http://{}", listener.local_addr().unwrap());
    let base = format!("{origin}/youtubei/v1/");
    let log: Log = Default::default();
    let seen = log.clone();
    std::thread::spawn(move || {
        let mut visitors = yt.visitors.iter();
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
                let id = body["videoId"].as_str().unwrap_or_default();
                seen.lock().unwrap().push(format!("{name} {id}"));
                let (author, file) = match &id[..3.min(id.len())] {
                    "alb" => ("Portishead - Topic", "CUT"),
                    "upl" if !yt.uploads_play => ("Portishead", "CUT"),
                    "upl" => ("Portishead", "whole"),
                    _ => ("Somebody", visitor),
                };
                let reply = if name != "WEB_REMIX" {
                    json!({
                        "playabilityStatus": { "status": "OK" },
                        "videoDetails": { "videoId": id, "title": title(id), "author": author, "lengthSeconds": "304" },
                        "streamingData": {
                            "expiresInSeconds": "21540",
                            "hlsManifestUrl": format!("{origin}/api/manifest/hls_variant/id/x/playlist/index.m3u8"),
                            "adaptiveFormats": [
                                { "itag": 251, "url": format!("{origin}/file/{file}/{id}"), "bitrate": 130000,
                                  "mimeType": "audio/webm; codecs=\"opus\"", "audioQuality": "AUDIO_QUALITY_MEDIUM",
                                  "contentLength": "3678687" },
                                { "itag": 140, "url": format!("{origin}/file/{file}/{id}"), "bitrate": 129000,
                                  "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"", "audioQuality": "AUDIO_QUALITY_MEDIUM",
                                  "contentLength": "3370405", "loudnessDb": 4.5 }
                            ]
                        }
                    })
                } else {
                    json!({ "playabilityStatus": { "status": "UNPLAYABLE", "reason": "The page needs to be reloaded." } })
                };
                (200, reply.to_string())
            } else if path.contains("/search") {
                seen.lock()
                    .unwrap()
                    .push(format!("search {}", body["query"].as_str().unwrap_or_default()));
                (200, uploads().to_string())
            } else if path == "/sw.js_data" {
                match visitors.next() {
                    Some(vd) => {
                        seen.lock().unwrap().push("new visitor".into());
                        (200, format!(")]}}'\n{}", json!([[null, null, [vd]]])))
                    }
                    None => (500, String::new()),
                }
            } else if path.contains("CUT") {
                (403, String::new())
            } else if path.contains("hls_variant") {
                (200, format!("#EXTM3U\n#EXT-X-MEDIA:URI=\"{origin}/api/manifest/hls_playlist/itag/234/playlist/index.m3u8\",TYPE=AUDIO,GROUP-ID=\"234\",DEFAULT=YES\n"))
            } else if path.contains("hls_playlist") {
                (200, format!("#EXTM3U\n#EXTINF:7,\n{origin}/seg/1.ts\n#EXTINF:7,\n{origin}/seg/2.ts\n#EXT-X-ENDLIST\n"))
            } else if path.starts_with("/seg/") && !yt.hls_works {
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

const HOME: &str = "CgtCUTaaaaaaaaaaaaaaaaaaaa";

/// `ids` resolved one after the other by one listener, and what YouTube was asked for.
fn play(
    yt: YouTube,
    ids: &'static [&'static str],
) -> (Vec<Result<PlaybackData, ResolveError>>, Vec<String>) {
    offline();
    let (base, log) = youtube(yt);
    static N: std::sync::atomic::AtomicUsize = std::sync::atomic::AtomicUsize::new(0);
    let n = N.fetch_add(1, std::sync::atomic::Ordering::SeqCst);
    let dir = std::env::temp_dir().join(format!("spotless-cut-{}-{n}", std::process::id()));
    std::fs::create_dir_all(&dir).unwrap();
    let rt = tokio::runtime::Builder::new_multi_thread().enable_all().build().unwrap();
    let got = rt.block_on(async {
        let session = Session { visitor_data: Some(HOME.into()), ..Session::default() };
        let it = InnerTube::new(session, None).unwrap();
        it.set_base_url(&base);
        let config = Arc::new(crate::cipher::PlayerConfigStore::new(&dir));
        let cipher = Arc::new(CipherDeobfuscator::new(None, &dir, config));
        let db = Arc::new(crate::db::Db::open(&dir.join("t.sqlite")).unwrap());
        let o =
            Orchestrator::new(it, Clients::bundled(), cipher, Arc::new(PoTokenGenerator::new(db)));
        let mut got = Vec::new();
        for id in ids {
            got.push(o.resolve(id, false, AudioQuality::Auto, &HashSet::new()).await);
        }
        got
    });
    let _ = std::fs::remove_dir_all(&dir);
    let log = log.lock().unwrap().clone();
    (got, log)
}

fn count(log: &[String], what: &str) -> usize {
    log.iter().filter(|l| l.starts_with(what)).count()
}

/// The new visitor is not cut off: the file plays, and the next song asks as that one at once.
#[test]
#[ignore]
fn a_cut_off_listener_plays_as_someone_else() {
    let yt =
        YouTube { visitors: &["CgtFREEaaaaaaaaaaaaaaaaaaa"], hls_works: true, uploads_play: true };
    let (got, log) = play(yt, &["vid123abcXY", "vid456abcXY"]);
    for d in got {
        let d = d.expect("plays");
        assert!(d.stream_url.contains("/file/CgtFREE"), "{}", d.stream_url);
        assert_eq!((d.itag, d.live, d.stream_client.as_str()), (251, false, "VISIONOS"));
    }
    assert_eq!((count(&log, "new visitor"), count(&log, "VISIONOS")), (1, 3), "{log:?}");
}

/// No other visitor to be had for now: the same answer's playlist plays, for any song.
#[test]
#[ignore]
fn a_cut_off_song_plays_from_its_playlist() {
    let yt = YouTube { visitors: &[], hls_works: true, uploads_play: true };
    let (got, log) = play(yt, &["vid123abcXY", "alb123abcXY"]);
    for d in got {
        let d = d.expect("plays");
        assert!(player::is_playlist(&d.stream_url), "{}", d.stream_url);
        assert_eq!((d.itag, d.live, d.loudness_db), (140, false, Some(4.5)));
    }
    assert_eq!((count(&log, "VISIONOS"), count(&log, "search")), (2, 0), "{log:?}");
}

/// The playlist's sound refused as well: said as YouTube refusing us, never as a missing song. It
/// is no album track, so nothing is searched for.
#[test]
#[ignore]
fn a_song_with_no_way_past_the_cut_is_refused() {
    let yt = YouTube { visitors: &[], hls_works: false, uploads_play: true };
    let (mut got, log) = play(yt, &["vid123abcXY"]);
    let e = got.remove(0).err();
    assert!(matches!(e, Some(ResolveError::Refused(_))), "{e:?}");
    assert_eq!(count(&log, "search"), 0, "{log:?}");
}

/// publik's reports of Dec 28, 2026: every album track refused, whoever asks, uploads fine. The
/// artist's own upload plays, as the album track. After the first one the next songs get there
/// without asking again as somebody else, and a song heard before without a search.
#[test]
#[ignore]
fn an_album_track_refused_to_everybody_plays_from_the_artists_own_upload() {
    let visitors =
        &["CgtFREEaaaaaaaaaaaaaaaaaaa", "CgtFREEbbbbbbbbbbbbbbbbbbb", "CgtFREEccccccccccccccccccc"];
    let yt = YouTube { visitors, hls_works: false, uploads_play: true };
    let ids = &["alb123abcXY", "alb456abcXY", "alb123abcXY", "vid123abcXY"];
    let (mut got, log) = play(yt, ids);
    let own = got.pop().unwrap().expect("a video plays its own file");
    assert!(own.stream_url.ends_with("/vid123abcXY"), "{}", own.stream_url);
    for (d, id) in got.into_iter().zip(ids) {
        let d = d.expect("plays");
        let upload = if *id == GLORY_BOX { "uplboxboxXY" } else { "uplupluplXY" };
        assert!(d.stream_url.ends_with(&format!("/file/whole/{upload}")), "{}", d.stream_url);
        assert_eq!((d.video_id.as_str(), d.title.as_deref()), (*id, Some(title(id))));
        assert_eq!(
            (d.artists.as_deref(), d.stream_client.as_str()),
            (Some("Portishead"), "VISIONOS")
        );
    }
    assert_eq!(count(&log, "search"), 2, "{log:?}");
    assert_eq!(count(&log, "VISIONOS alb123abcXY"), 1 + SECOND_CHANCES + 1, "{log:?}");
    assert_eq!(count(&log, "VISIONOS alb456abcXY"), 1, "{log:?}");
    assert_eq!(count(&log, "new visitor"), VISITOR_REFRESHES, "{log:?}");
}

/// The uploads refused too: the listener's trouble, not the album tracks'. Said so, and the next
/// songs don't search again.
#[test]
#[ignore]
fn uploads_refused_as_well_are_not_searched_for_again_and_again() {
    let yt = YouTube { visitors: &[], hls_works: false, uploads_play: false };
    let (got, log) = play(yt, &["alb123abcXY", "alb456abcXY", "alb789abcXY"]);
    for d in got {
        assert!(matches!(d, Err(ResolveError::Refused(_))), "{:?}", d.err());
    }
    assert_eq!((count(&log, "search"), count(&log, "VISIONOS upl")), (1, 1), "{log:?}");
}
