//! A song that plays from an HLS playlist (`Orchestrator::past_the_cut`), through real libmpv.
//! The segments are what googlevideo sends for audio rendition 234: AAC in ADTS under a `.ts`
//! name, each behind an ID3 tag with its start time, chunked, with no length.
use super::*;
use std::collections::HashMap;
use std::io::{BufRead, BufReader, Write};
use std::sync::atomic::AtomicUsize;
use std::time::Instant;

const SEGMENTS: [&[u8]; 3] = [
    include_bytes!("../tests/fixtures/hls/0.ts"),
    include_bytes!("../tests/fixtures/hls/1.ts"),
    include_bytes!("../tests/fixtures/hls/2.ts"),
];

fn wait_for(label: &str, timeout: f64, mut ready: impl FnMut() -> bool) {
    let deadline = Instant::now() + Duration::from_secs_f64(timeout);
    while !ready() {
        assert!(Instant::now() < deadline, "timed out: {label}");
        std::thread::sleep(Duration::from_millis(5));
    }
}

/// Serves the song's playlist at the returned URL and counts what was asked for. The second
/// segment is refused three times.
fn song() -> (String, Arc<AtomicUsize>) {
    let listener = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
    let origin = format!("http://{}", listener.local_addr().unwrap());
    let url = format!("{origin}/api/manifest/hls_playlist/id/x/itag/234/playlist/index.m3u8");
    let served = Arc::new(AtomicUsize::new(0));
    let count = served.clone();
    std::thread::spawn(move || {
        let refused = AtomicUsize::new(0);
        for mut stream in listener.incoming().flatten() {
            let mut reader = BufReader::new(stream.try_clone().unwrap());
            let mut line = String::new();
            let _ = reader.read_line(&mut line);
            loop {
                let mut h = String::new();
                if reader.read_line(&mut h).unwrap_or(0) == 0 || h.trim().is_empty() {
                    break;
                }
            }
            let path = line.split_whitespace().nth(1).unwrap_or_default().to_owned();
            if path.ends_with(".m3u8") {
                let body = format!(
                    "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-PLAYLIST-TYPE:VOD\n#EXT-X-TARGETDURATION:2\n{}#EXT-X-ENDLIST\n",
                    (0..3).map(|i| format!("#EXTINF:2.0,\n{origin}/videoplayback/sq/{i}/file/seg.ts\n")).collect::<String>()
                );
                let _ = write!(stream, "HTTP/1.1 200 OK\r\ncontent-type: application/vnd.apple.mpegurl\r\ncontent-length: {}\r\nconnection: close\r\n\r\n{body}", body.len());
                continue;
            }
            let i: usize = path.split("/sq/").nth(1).and_then(|p| p[..1].parse().ok()).unwrap_or(0);
            if i == 1 && refused.fetch_add(1, Ordering::SeqCst) < 3 {
                let _ = write!(stream, "HTTP/1.1 503 X\r\ncontent-length: 0\r\nconnection: close\r\n\r\n");
                continue;
            }
            count.fetch_add(1, Ordering::SeqCst);
            let _ = write!(stream, "HTTP/1.1 200 OK\r\ncontent-type: application/octet-stream\r\ntransfer-encoding: chunked\r\nconnection: close\r\n\r\n");
            for c in SEGMENTS[i].chunks(1000) {
                let _ = write!(stream, "{:x}\r\n", c.len());
                let _ = stream.write_all(c);
                let _ = stream.write_all(b"\r\n");
            }
            let _ = stream.write_all(b"0\r\n\r\n");
        }
    });
    (url, served)
}

fn frames(output: &std::path::Path) -> usize {
    std::fs::metadata(output).map_or(0, |m| m.len() as usize / 4)
}

/// Play `url` from `start` to its end; seconds of sound that came out, and the length mpv saw.
fn play(url: &str, start: Option<f64>) -> (f64, f64) {
    let dir = tempfile::tempdir().unwrap();
    let output = dir.path().join("out.pcm");
    let p = Player::new(dir.path().to_str().unwrap()).unwrap();
    let mpv = p.mpv();
    mpv.set_property("ao", "pcm").unwrap();
    mpv.set_property("ao-pcm-file", output.to_str().unwrap()).unwrap();
    mpv.set_property("ao-pcm-waveheader", false).unwrap();
    mpv.set_property("audio-format", "s16").unwrap();
    mpv.set_property("audio-samplerate", 44_100_i64).unwrap();
    mpv.set_property("audio-channels", "stereo").unwrap();
    mpv.set_property("pause", true).unwrap();
    p.load(url, &HashMap::new(), None, start, false).unwrap();
    wait_for("the playlist opens", 10.0, || {
        p.mpv().get_property::<f64>("duration").is_ok_and(|d| d > 0.0)
    });
    let length = p.mpv().get_property::<f64>("duration").unwrap();
    p.play().unwrap();
    let mut last = (0, Instant::now());
    wait_for("the song ends", 20.0, || {
        let n = frames(&output);
        if n != last.0 {
            last = (n, Instant::now());
        }
        n > 0 && last.1.elapsed() > Duration::from_millis(700)
    });
    (frames(&output) as f64 / 44_100.0, length)
}

#[test]
fn a_song_plays_whole_from_its_playlist_and_from_the_middle() {
    let (url, served) = song();
    assert!(is_playlist(&url));
    let (heard, length) = play(&url, None);
    assert!((length - 6.0).abs() < 0.1, "a song has a length: {length}");
    // A refused segment neither ends the song nor leaves a hole, and none is played twice.
    assert!((heard - 6.0).abs() < 0.3, "{heard} s of 6");
    // Newer FFmpegs fetch a part ahead and drop it again, so not exactly once each.
    assert!((3..=6).contains(&served.load(Ordering::SeqCst)), "{} fetches of 3 parts", served.load(Ordering::SeqCst));
    let (heard, _) = play(&url, Some(3.0));
    assert!((heard - 3.0).abs() < 0.3, "{heard} s after resuming at 3 of 6");
}

#[test]
fn only_googles_playlists_count() {
    assert!(is_playlist("https://manifest.googlevideo.com/api/manifest/hls_variant/id/1/playlist/index.m3u8"));
    assert!(!is_playlist("https://rr5---sn-abc.googlevideo.com/videoplayback?n=x"));
    assert!(!is_playlist("https://example.com/show/live.m3u8"));
}
