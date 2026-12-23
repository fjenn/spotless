//! A song picked in a list that is playing shuffled starts that song and keeps the rest shuffled
//! (publik bug report e4e0836d: "I kept the playlist on shuffle and started it from a song I
//! picked, but the next song in list order played next"). Runs the real core (mpv included) on
//! local WAV files, so nothing touches the network.

use std::path::PathBuf;
use std::sync::Arc;

use innertube::SongItem;

use crate::host::Host;

struct Quiet(PathBuf);

impl Host for Quiet {
    fn emit_json(&self, _event: &str, _json: String) {}
    fn data_dir(&self) -> PathBuf {
        self.0.clone()
    }
}

/// One second of 8 kHz mono silence.
fn wav(path: &std::path::Path) {
    let n: u32 = 8000;
    let mut b = Vec::new();
    b.extend_from_slice(b"RIFF");
    b.extend_from_slice(&(36 + n * 2).to_le_bytes());
    b.extend_from_slice(b"WAVEfmt ");
    b.extend_from_slice(&16u32.to_le_bytes());
    b.extend_from_slice(&1u16.to_le_bytes());
    b.extend_from_slice(&1u16.to_le_bytes());
    b.extend_from_slice(&8000u32.to_le_bytes());
    b.extend_from_slice(&16000u32.to_le_bytes());
    b.extend_from_slice(&2u16.to_le_bytes());
    b.extend_from_slice(&16u16.to_le_bytes());
    b.extend_from_slice(b"data");
    b.extend_from_slice(&(n * 2).to_le_bytes());
    b.resize(b.len() + (n * 2) as usize, 0);
    std::fs::write(path, b).unwrap();
}

fn songs(dir: &std::path::Path, n: usize) -> Vec<SongItem> {
    (0..n)
        .map(|i| {
            let p = dir.join(format!("s{i:02}.wav"));
            wav(&p);
            let id = format!("{}{}", crate::local::SONG_PREFIX, p.display());
            SongItem { video_id: id.clone(), title: format!("song {i}"), artists: "Test".into(), ..Default::default() }
        })
        .collect()
}

/// (shuffle on?, the playing song, the upcoming songs) from the queue the UI is sent.
async fn queue(st: &Arc<crate::state::AppState>) -> (bool, String, Vec<String>) {
    let q = st.queue_snapshot().await;
    let cur = q["currentIndex"].as_u64().unwrap() as usize;
    let titles: Vec<String> =
        q["items"].as_array().unwrap().iter().map(|i| i["title"].as_str().unwrap_or("").to_owned()).collect();
    (q["shuffle"].as_bool().unwrap(), titles[cur].clone(), titles[cur + 1..].to_vec())
}

fn in_order(from: usize, n: usize) -> Vec<String> {
    (from..n).map(|i| format!("song {i}")).collect()
}

#[test]
fn a_song_picked_in_a_shuffled_list_keeps_the_rest_shuffled() {
    let dir = std::env::temp_dir().join(format!("encore-shufflepick-{}", std::process::id()));
    std::fs::create_dir_all(&dir).unwrap();
    const N: usize = 16;
    let items = songs(&dir, N);

    let db = crate::boot::open_db(&dir).unwrap();
    let Ok(booted) = crate::boot::assemble(Arc::new(Quiet(dir.clone())), db, None, None) else {
        eprintln!("no libmpv here; skipping");
        return;
    };
    let st = booted.state.clone();
    let _ = st.player.set_volume(0);

    crate::rt::handle().block_on(async {
        // 1. A playlist (Android: PlayContext.Kind.playlist, sourceId = the playlist id). Shuffle
        //    button, then a pick of song 5 in the same playlist.
        let pl = (Some("PLtest".to_owned()), Some("My playlist".to_owned()));
        st.play_tracks(items.clone(), None, pl.0.clone(), pl.1.clone(), true, None).await;
        st.play_tracks(items.clone(), Some(5), pl.0.clone(), pl.1.clone(), false, None).await;
        let (shuffled, now, next) = queue(&st).await;
        eprintln!("playlist: shuffle={shuffled} now={now} next={:?}", &next[..3]);
        assert_eq!(now, "song 5");
        assert!(shuffled, "playlist: shuffle went off after a pick");
        assert_ne!(next[..10], in_order(6, 16)[..10], "playlist: the rest plays in list order");

        // 2. A Your Mix (Android: PlayContext.Kind.dailyMix, which sends NO sourceId, only the
        //    mix title). Shuffle button, then a pick of song 5 in the same mix.
        let mix = (None, Some("Your Mix 1".to_owned()));
        st.play_tracks(items.clone(), None, mix.0.clone(), mix.1.clone(), true, None).await;
        st.play_tracks(items.clone(), Some(5), mix.0.clone(), mix.1.clone(), false, None).await;
        let (shuffled, now, next) = queue(&st).await;
        eprintln!("mix: shuffle={shuffled} now={now} next={:?}", &next[..3]);
        assert_eq!(now, "song 5");
        assert!(shuffled, "mix: shuffle went off after a pick, the next song is the next in list order");
        assert_ne!(next[..10], in_order(6, 16)[..10], "mix: the rest plays in list order");

        // 3. Shuffle on for one list, then a pick in ANOTHER list. Off by default (issue #117:
        //    a new list plays in order); "Keep shuffle on across queues" (sticky_shuffle) keeps
        //    it on. Android had no switch for it.
        let other = (Some("PLother".to_owned()), Some("Other".to_owned()));
        st.play_tracks(items.clone(), None, pl.0.clone(), pl.1.clone(), true, None).await;
        st.play_tracks(items.clone(), Some(5), other.0.clone(), other.1.clone(), false, None).await;
        let (shuffled, _, next) = queue(&st).await;
        eprintln!("other list, sticky off: shuffle={shuffled} next={:?}", &next[..3]);
        assert!(!shuffled, "sticky off: a new list plays in order");
        st.db.set_setting("sticky_shuffle", "true");
        st.play_tracks(items.clone(), None, pl.0.clone(), pl.1.clone(), true, None).await;
        st.play_tracks(items.clone(), Some(5), other.0.clone(), other.1.clone(), false, None).await;
        let (shuffled, now, next) = queue(&st).await;
        eprintln!("other list, sticky on: shuffle={shuffled} now={now} next={:?}", &next[..3]);
        assert_eq!(now, "song 5");
        assert!(shuffled, "sticky on: shuffle went off");
    });
    let _ = std::fs::remove_dir_all(&dir);
}
