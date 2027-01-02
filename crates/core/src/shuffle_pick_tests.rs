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

        // 3. Shuffle on for one list, then a pick in ANOTHER list. It stays on; with "Keep shuffle
        //    on across queues" (sticky_shuffle) off, a new list plays in order (issue #117).
        st.db.set_setting("sticky_shuffle", "false");
        let other = (Some("PLother".to_owned()), Some("Other".to_owned()));
        st.play_tracks(items.clone(), None, pl.0.clone(), pl.1.clone(), true, None).await;
        st.play_tracks(items.clone(), Some(5), other.0.clone(), other.1.clone(), false, None).await;
        let (shuffled, _, next) = queue(&st).await;
        eprintln!("other list, sticky off: shuffle={shuffled} next={:?}", &next[..3]);
        assert!(!shuffled, "sticky off: a new list plays in order");
        st.db.delete_setting("sticky_shuffle");
        st.play_tracks(items.clone(), None, pl.0.clone(), pl.1.clone(), true, None).await;
        st.play_tracks(items.clone(), Some(5), other.0.clone(), other.1.clone(), false, None).await;
        let (shuffled, now, next) = queue(&st).await;
        eprintln!("other list, sticky on: shuffle={shuffled} now={now} next={:?}", &next[..3]);
        assert_eq!(now, "song 5");
        assert!(shuffled, "sticky on: shuffle went off");
    });
    let _ = std::fs::remove_dir_all(&dir);
}

type St = Arc<crate::state::AppState>;

/// A new run of the app on the data in `dir`.
fn open(dir: &std::path::Path) -> Option<St> {
    std::fs::create_dir_all(dir).unwrap();
    let db = crate::boot::open_db(dir).unwrap();
    let st = crate::boot::assemble(Arc::new(Quiet(dir.to_owned())), db, None, None).ok()?.state;
    let _ = st.player.set_volume(0);
    Some(st)
}

/// Play the list `id` from `start`. Like a row or a Play button: it doesn't ask for shuffle.
async fn play(st: &St, items: &[SongItem], start: Option<usize>, id: &str) {
    let id = Some(id.to_owned());
    st.play_tracks(items.to_vec(), start, id.clone(), id, false, None).await;
}

/// The shuffle button, pressed until it shows `on`.
async fn press(st: &St, on: bool) {
    if queue(st).await.0 != on {
        st.toggle_shuffle().await;
    }
}

/// Song 5 of the list `id` is picked. Is the rest shuffled (`on`) or in order, and the button right?
async fn pick(st: &St, items: &[SongItem], id: &str, on: bool) -> bool {
    play(st, items, Some(5), id).await;
    let (shuffled, now, next) = queue(st).await;
    shuffled == on && now == "song 5" && (next[..10] != in_order(6, 16)[..]) == on
}

/// Shuffle is as the person left it: on until they turn it off, off until they turn it on. Another
/// list, a single song, a radio, an episode, an empty queue or a restart doesn't change it. Every
/// case runs before the test fails, so one run names all that are wrong.
#[test]
fn shuffle_stays_as_the_person_left_it() {
    let dir = std::env::temp_dir().join(format!("encore-shufflestays-{}", std::process::id()));
    let _ = std::fs::remove_dir_all(&dir);
    let Some(mut st) = open(&dir) else {
        eprintln!("no libmpv here; skipping");
        return;
    };
    let items = songs(&dir, 16);
    let episodes: Vec<SongItem> =
        items.iter().map(|i| SongItem { is_episode: true, ..i.clone() }).collect();

    let mut wrong: Vec<String> = Vec::new();
    let mut check = |on: bool, what: &str, ok: bool| {
        let what = format!("shuffle {}, {what}", if on { "on" } else { "off" });
        eprintln!("{what}: {}", if ok { "ok" } else { "WRONG" });
        if !ok {
            wrong.push(what);
        }
    };
    crate::rt::handle().block_on(async {
        for on in [true, false] {
            // Every case starts from the press, on a playlist that plays.
            play(&st, &items, Some(0), "PLfirst").await;
            press(&st, on).await;
            check(on, "a song in another playlist", pick(&st, &items, "PLother", on).await);

            press(&st, on).await;
            play(&st, &items, None, "OLAK5uy_album").await;
            let (shuffled, _, next) = queue(&st).await;
            check(on, "Play on an album", shuffled == on && (next != in_order(1, 16)) == on);

            press(&st, on).await;
            st.play_song(items[3].clone()).await;
            check(on, "a single song", queue(&st).await.0 == on);
            check(on, "a playlist after the song", pick(&st, &items, "PLother", on).await);

            // `start_radio` without its network: a new queue, or a radio behind the playing song.
            press(&st, on).await;
            check(on, "a radio", pick(&st, &items, "RDAMVMseed", on).await);
            play(&st, &items[..1], Some(0), "PLfirst").await;
            press(&st, on).await;
            st.splice_radio(items.clone(), "RDAMVMseed".into(), Some("Radio".into())).await;
            let (shuffled, _, next) = queue(&st).await;
            check(on, "a radio on this song", shuffled == on && (next != in_order(1, 16)) == on);
            check(on, "a playlist after the radio", pick(&st, &items, "PLother", on).await);

            press(&st, on).await;
            play(&st, &episodes, Some(5), "podcast").await;
            check(on, "episodes play in order", queue(&st).await.2 == in_order(6, 16));
            check(on, "a playlist after the episode", pick(&st, &items, "PLother", on).await);

            press(&st, on).await;
            st = open(&dir).unwrap();
            st.restore_queue().await;
            check(on, "a restart", queue(&st).await.0 == on);
            check(on, "a playlist after the restart", pick(&st, &items, "PLother", on).await);

            press(&st, on).await;
            play(&st, &episodes, Some(5), "podcast").await;
            st = open(&dir).unwrap();
            st.restore_queue().await;
            check(on, "a restart on an episode", pick(&st, &items, "PLother", on).await);
        }

        // Turned off on a single song: the playlist that Previous brings back is off too.
        play(&st, &items, Some(0), "PLfirst").await;
        press(&st, true).await;
        st.play_song(items[3].clone()).await;
        press(&st, false).await;
        st.restore_prev_context().await;
        check(false, "back to the playlist before", !queue(&st).await.0);

        // A press with nothing in the queue counts for the first list that plays.
        let st = open(&dir.join("empty")).unwrap();
        st.toggle_shuffle().await;
        check(true, "pressed on an empty queue", pick(&st, &items, "PLfirst", true).await);
    });
    let _ = std::fs::remove_dir_all(&dir);
    assert!(wrong.is_empty(), "shuffle did not stay as it was left:\n{}", wrong.join("\n"));
}

/// More cases: a queue saved by 1.0.12 (no `shuffle_on`), songs queued by hand over two playlists,
/// the order after shuffle goes off, and the switch "Keep shuffle on across queues" off.
#[test]
fn shuffle_over_an_update_and_two_playlists() {
    let dir = std::env::temp_dir().join(format!("encore-shufflecheck-{}", std::process::id()));
    let _ = std::fs::remove_dir_all(&dir);
    let Some(mut st) = open(&dir) else {
        eprintln!("no libmpv here; skipping");
        return;
    };
    let items = songs(&dir, 16);
    crate::rt::handle().block_on(async {
        // 1.0.12 saved a queue, shuffled or not, and never wrote `shuffle_on`.
        for on in [true, false] {
            play(&st, &items, Some(0), "PLfirst").await;
            press(&st, on).await;
            st.db.delete_setting("shuffle_on");
            st = open(&dir).unwrap();
            st.restore_queue().await;
            assert_eq!(queue(&st).await.0, on, "the saved queue says it");
            assert!(pick(&st, &items, "PLother", on).await, "the next list after the update ({on})");
        }

        // Two playlists with shuffle on, songs queued by hand, then off: the second playlist's own
        // order, the queued songs still next, nothing twice, nothing lost.
        play(&st, &items[..8], Some(0), "PLfirst").await;
        press(&st, true).await;
        st.add_to_queue(vec![items[14].clone()], None, None).await;
        st.play_next(vec![items[15].clone()], None).await;
        play(&st, &items[..12], Some(5), "PLother").await;
        let (_, now, next) = queue(&st).await;
        assert_eq!((now.as_str(), &next[..2]), ("song 5", &["song 15".to_owned(), "song 14".to_owned()][..]));
        let mut all = next[2..].to_vec();
        all.sort();
        let mut rest: Vec<String> = in_order(0, 12).into_iter().filter(|t| t != "song 5").collect();
        rest.sort();
        assert_eq!(all, rest, "every other song once");
        press(&st, false).await;
        let (_, now, next) = queue(&st).await;
        let want: Vec<String> = ["song 15", "song 14"].map(str::to_owned).into_iter().chain(in_order(6, 12)).collect();
        assert_eq!((now.as_str(), next), ("song 5", want));

        // The switch off: shuffle ends with the list, and a page that asks gets it for its list only.
        st.clear_queued().await;
        st.db.set_setting("sticky_shuffle", "false");
        press(&st, true).await;
        assert!(pick(&st, &items, "PLfirst", false).await, "switch off: the next list is in order");
        press(&st, true).await;
        assert!(pick(&st, &items, "PLfirst", true).await, "switch off: the same list stays shuffled");
        st.play_song(items[3].clone()).await;
        assert!(!queue(&st).await.0, "switch off: a single song ends it");
        st.restore_prev_context().await;
        assert!(queue(&st).await.0, "switch off: back to the shuffled list, as it was left");
    });
    let _ = std::fs::remove_dir_all(&dir);
}
