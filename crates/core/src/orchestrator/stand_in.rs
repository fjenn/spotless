//! Another upload of a song YouTube won't hand over ([`Orchestrator::play`]).
//!
//! Since 2026-12-23 YouTube cuts the links of some listeners short after about a minute, and it
//! does so by upload: for the album tracks (the "- Topic" uploads) on every client, while the
//! artist's own uploads of the same song play (three reports on 1.0.10; signed in, on Wi-Fi, VPN
//! and mobile data alike). When neither its files nor its playlist play, the only way left to hear
//! the song is another upload of it: the artist's official audio, else a video of the recording.
//!
//! The song keeps its id, title, art, history and place in the queue; only the sound comes from
//! elsewhere.

use innertube::SongItem;

use super::*;
use crate::identity::{self, Gate, Track};

/// Uploads tried per song: each costs a whole resolve.
const TRIES: usize = 3;
/// The same recording: uploads of one track differ by the silence at their ends.
const SAME_LENGTH: f64 = 3.0;
/// A video's intro and outro. Longer than this and it is a short film with the song in it.
const VIDEO_EXTRA: f64 = 45.0;
/// The part of a song its video may leave out ("Rock with You" is 3:41 on the album, 3:22 in the
/// video). A teaser or a short leaves out more.
const VIDEO_CUT: f64 = 0.1;
/// Seconds. Nobody else uploads an episode or a mix.
const LONGEST: i64 = 20 * 60;
/// How long a refused song goes straight to the upload that played (being refused by every client
/// takes seconds each time), and the other album tracks ask for their own files only once.
const REFUSED_FOR: Duration = Duration::from_secs(30 * 60);
/// The uploads were refused too, so it isn't about this song: no more searches for this long.
const REST: Duration = Duration::from_secs(5 * 60);
/// Songs remembered. ponytail: cleared wholesale.
const KEEP: usize = 256;

#[derive(Default)]
pub(super) struct StandIns {
    /// What a refused song is, as YouTube says, with its watch-history ping.
    songs: HashMap<String, (VideoDetails, Option<PlaybackPing>)>,
    /// Song → the upload that played for it, and when.
    played: HashMap<String, (Instant, String)>,
    /// When an upload last played for an album track.
    needed: Option<Instant>,
    /// When the uploads were refused as well.
    refused: Option<Instant>,
}

/// One of the tracks YouTube generates for a release.
fn is_album_track(d: &VideoDetails) -> bool {
    d.author.as_deref().is_some_and(|a| a.ends_with(" - Topic")) || d.is_music_video() == Some(false)
}

impl Orchestrator {
    /// [`Self::resolve`], and when YouTube refuses the song every way there is, another upload of
    /// it. `file`: for a download, which is kept. It has to be a file, not a playlist, and the
    /// recording with nothing around it. `true` with it when the stream is the song's own.
    pub async fn play(
        &self,
        video_id: &str,
        is_upload: bool,
        quality: AudioQuality,
        disabled: &HashSet<String>,
        file: bool,
    ) -> Result<(PlaybackData, bool), ResolveError> {
        let known = self.stand_ins.lock().ok().and_then(|s| {
            s.played.get(video_id).filter(|(t, _)| !file && t.elapsed() < REFUSED_FOR).map(|(_, u)| u.clone())
        });
        if let Some(upload) = &known {
            if let Ok(d) = self.resolve_one(upload, false, quality, disabled, true).await {
                return Ok((self.sounds_like(video_id, d), false));
            }
        }
        let refused = match self.resolve(video_id, is_upload, quality, disabled).await {
            Ok(d) if file && !d.live && player::is_playlist(&d.stream_url) => {
                ResolveError::Refused(video_id.to_owned())
            }
            // `AllClientsFailed` too: rustypipe calls such a song "not available".
            Err(e @ (ResolveError::Refused(_) | ResolveError::AllClientsFailed(_))) if !is_upload => e,
            other => return other.map(|d| (d, true)),
        };
        let song = self.stand_ins.lock().ok().and_then(|s| {
            let resting = s.refused.is_some_and(|t| t.elapsed() < REST);
            s.songs.get(video_id).filter(|_| !resting).map(|(d, _)| d.clone())
        });
        let Some(song) = song else { return Err(refused) };
        let mut uploads_refused = false;
        for upload in self.find(&song, file).await.iter().take(TRIES).filter(|u| known.as_ref() != Some(u)) {
            match self.resolve_one(upload, false, quality, disabled, true).await {
                Ok(d) if d.live || (file && player::is_playlist(&d.stream_url)) => {}
                Ok(d) => {
                    tracing::info!(video_id, upload, client = %d.stream_client, "refused song: playing another upload of it");
                    if let Ok(mut s) = self.stand_ins.lock() {
                        if s.played.len() >= KEEP {
                            s.played.clear();
                        }
                        if !file {
                            s.played.insert(video_id.to_owned(), (Instant::now(), upload.clone()));
                        }
                        if is_album_track(&song) {
                            s.needed = Some(Instant::now());
                        }
                        s.refused = None;
                    }
                    return Ok((self.sounds_like(video_id, d), false));
                }
                Err(e) => uploads_refused |= matches!(e, ResolveError::Refused(_)),
            }
        }
        if uploads_refused {
            if let Ok(mut s) = self.stand_ins.lock() {
                s.refused = Some(Instant::now());
            }
        }
        Err(refused)
    }

    /// Is `d` an album track, and were those refused a moment ago while other uploads played?
    pub(super) fn album_tracks_refused(&self, d: &VideoDetails) -> bool {
        let lately = |t: Instant| t.elapsed() < REFUSED_FOR;
        is_album_track(d) && self.stand_ins.lock().is_ok_and(|s| s.needed.is_some_and(lately))
    }

    /// Every way to `video_id`'s own sound was refused; `d` is what it is.
    pub(super) fn was_refused(&self, video_id: &str, d: VideoDetails, ping: Option<PlaybackPing>) {
        let Ok(mut s) = self.stand_ins.lock() else { return };
        if s.songs.len() >= KEEP {
            s.songs.clear();
        }
        s.songs.insert(video_id.to_owned(), (d, ping));
    }

    /// The sound of `d` under the song's own id. Its row knows the song: what the upload calls
    /// itself must not replace that, nor may a video switch the player to its picture. The play
    /// goes into the watch history as the song.
    fn sounds_like(&self, video_id: &str, d: PlaybackData) -> PlaybackData {
        let ping = self.stand_ins.lock().ok().and_then(|s| s.songs.get(video_id)?.1.clone());
        PlaybackData {
            video_id: video_id.to_owned(),
            playback_ping: ping,
            title: None,
            artists: None,
            duration: None,
            thumbnail: None,
            is_video: Some(false),
            is_episode: None,
            ..d
        }
    }

    /// Uploads of `song`, the ones to try first in front.
    async fn find(&self, song: &VideoDetails, same_length: bool) -> Vec<String> {
        let (Some(row), Some(client)) = (row(song), self.clients.get(innertube::METADATA_CLIENT)) else {
            return Vec::new();
        };
        let query = crate::canonical::query_for(&row);
        let audio = format!("{query} official audio");
        let (a, b) =
            tokio::join!(self.it.search_uploads(client, &audio), self.it.search_uploads(client, &query));
        let found: Vec<SongItem> = [a, b].into_iter().flatten().flat_map(|r| r.items).collect();
        pick(&row, &found, same_length)
    }
}

/// The refused song as a row `identity` can read. `None` without a title and a length: nothing
/// could be told apart by those. Nor for an episode or a mix, which nobody else uploads.
fn row(song: &VideoDetails) -> Option<SongItem> {
    let secs: i64 = song.length_seconds.as_deref()?.parse().ok().filter(|s| (1..=LONGEST).contains(s))?;
    let author = song.author.clone()?;
    Some(SongItem {
        video_id: song.video_id.clone(),
        title: song.title.clone().filter(|t| !t.is_empty())?,
        artists: author.strip_suffix(" - Topic").unwrap_or(&author).to_owned(),
        duration: Some(format!("{}:{:02}", secs / 60, secs % 60)),
        ..SongItem::default()
    })
}

/// What people do to a song before they upload it, beside what `identity` calls a version.
const ALTERED: [&str; 14] = [
    "432", "432hz", "440hz", "8d", "16d", "bass", "boosted", "pitch", "pitched", "loop", "hour",
    "hours", "reaction", "tutorial",
];

/// Uploaded by the artist: the channel's name, never the title. Anybody can call an upload
/// "Artist - Song".
fn own_upload(song: &SongItem, cand: &SongItem) -> bool {
    let name = |s: &str| identity::norm(s).trim_end_matches("vevo").trim().to_owned();
    // The whole line first: "Tyler, The Creator" is one name.
    let mut names = vec![name(&song.artists)];
    names.extend(song.artists.split([',', '&']).next().map(name));
    names.retain(|n| !n.is_empty());
    names.contains(&name(&cand.artists))
        || cand.artists.split([',', '&']).any(|a| names.contains(&name(a)))
        || cand.artist_runs.iter().any(|r| names.contains(&name(&r.text)))
}

/// Somebody else's upload that says it is the recording: "Artist - Title" and nothing more, or with
/// "lyrics" / "audio". Anything else in the title may be a cover ("Song (Artist) - Guitarist").
fn says_recording(src: &Track, cand: &SongItem) -> bool {
    let title = identity::norm(&cand.title);
    title == format!("{} {}", identity::norm(&src.primary()), src.parsed().base)
        || title.split(' ').any(|w| matches!(w, "lyrics" | "lyric" | "audio"))
}

fn altered(song: &SongItem, cand: &SongItem) -> bool {
    let title = identity::norm(&song.title);
    identity::norm(&cand.title)
        .split(' ')
        .any(|w| ALTERED.contains(&w) && !title.split(' ').any(|t| t == w))
}

/// Which of `found` are `song`: the same title, artist and version. The artist's own that are as
/// long as the song first (best match first), then their videos with something around it or cut (the
/// closest in length first), then what others uploaded in the song's length. With `same_length`
/// only the first kind.
fn pick(song: &SongItem, found: &[SongItem], same_length: bool) -> Vec<String> {
    let src = Track::from_song(song);
    let mut same: Vec<(f64, &str)> = Vec::new();
    let mut video: Vec<(f64, &str)> = Vec::new();
    let mut others: Vec<(f64, &str)> = Vec::new();
    for (i, c) in found.iter().enumerate() {
        let cand = Track::from_song(c);
        let (Some(a), Some(b)) = (src.duration, cand.duration) else { continue };
        if c.video_id == song.video_id || c.is_episode || c.is_upload {
            continue;
        }
        let s = identity::score(&src, &cand, i);
        if s.gates.iter().any(|g| matches!(g, Gate::Version | Gate::Artist | Gate::Title)) {
            continue;
        }
        let (own, as_long) = (own_upload(song, c), (a - b).abs() <= SAME_LENGTH);
        if altered(song, c) {
            continue;
        } else if own && as_long {
            // Only the sound before a video of the same length.
            let audio = identity::norm(&c.title).split(' ').any(|w| w == "audio");
            same.push((-s.rank - f64::from(u8::from(audio)), &c.video_id));
        } else if own && !same_length && b - a <= VIDEO_EXTRA && a - b <= a * VIDEO_CUT {
            video.push(((a - b).abs(), &c.video_id));
        } else if as_long && !same_length && says_recording(&src, c) {
            others.push((-s.rank, &c.video_id));
        }
    }
    for list in [&mut same, &mut video, &mut others] {
        list.sort_by(|x, y| x.0.total_cmp(&y.0));
    }
    let mut out: Vec<String> = Vec::new();
    for (_, id) in same.into_iter().chain(video).chain(others) {
        if !out.iter().any(|o| o == id) {
            out.push(id.to_owned());
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    fn video(id: &str, title: &str, artist: &str, duration: &str) -> SongItem {
        SongItem {
            video_id: id.into(),
            title: title.into(),
            artists: artist.into(),
            duration: Some(duration.into()),
            is_video: true,
            ..SongItem::default()
        }
    }

    fn song() -> SongItem {
        row(&VideoDetails {
            video_id: "lYBUbBu4W08".into(),
            title: Some("Never Gonna Give You Up".into()),
            author: Some("Rick Astley - Topic".into()),
            length_seconds: Some("214".into()),
            is_live: None,
            music_video_type: None,
            thumbnail: None,
        })
        .unwrap()
    }

    #[test]
    fn the_same_recording_first_then_the_video_around_it() {
        assert_eq!(song().artists, "Rick Astley");
        let found = [
            video("tuned", "Rick Astley - Never Gonna Give You Up (432Hz)", "Some Channel", "3:34"),
            video("fan", "Rick Astley - Never Gonna Give You Up (Lyrics)", "Some Channel", "3:34"),
            video("plain", "Rick Astley - Never Gonna Give You Up", "Some Channel", "3:35"),
            video("guitar", "(Rick Astley) Never Gonna Give You Up - A Guitarist", "A Guitarist", "3:34"),
            video("film", "Rick Astley - Never Gonna Give You Up (Short Film)", "Rick Astley", "9:12"),
            video("clip", "Rick Astley - Never Gonna Give You Up (Official Video)", "Rick Astley", "3:58"),
            video("audio", "Never Gonna Give You Up (Official Audio)", "Rick Astley", "3:33"),
            video("lYBUbBu4W08", "Never Gonna Give You Up", "Rick Astley", "3:34"),
            video("audio", "Never Gonna Give You Up (Official Audio)", "Rick Astley", "3:33"),
        ];
        assert_eq!(pick(&song(), &found, false), ["audio", "clip", "plain", "fan"]);
        assert_eq!(pick(&song(), &found, true), ["audio"], "a download is the recording only");
    }

    #[test]
    fn never_another_song_artist_or_version() {
        let found = [
            video("live", "Rick Astley - Never Gonna Give You Up (Live 2016)", "Rick Astley", "3:34"),
            video("cover", "Never Gonna Give You Up (Cover)", "Some Band", "3:34"),
            video("karaoke", "Never Gonna Give You Up (Karaoke Version)", "Sing King", "3:34"),
            video("other", "Rick Astley - Together Forever (Official Video)", "Rick Astley", "3:34"),
            video("short", "Rick Astley - Never Gonna Give You Up (Official Video)", "Rick Astley", "1:02"),
        ];
        assert!(pick(&song(), &found, false).is_empty(), "{:?}", pick(&song(), &found, false));
    }

    struct Quiet(std::path::PathBuf);
    impl crate::host::Host for Quiet {
        fn emit_json(&self, _: &str, _: String) {}
        fn data_dir(&self) -> std::path::PathBuf {
            self.0.clone()
        }
        #[cfg(target_vendor = "apple")]
        fn js_engine(&self) -> Option<std::sync::Arc<dyn crate::js::JsEngine>> {
            Some(std::sync::Arc::new(crate::js::InProcEngine::jsc()))
        }
    }

    /// The whole core, with YouTube refusing the songs of the reports: they play all the same, keep
    /// their id, and a download only takes the recording itself.
    ///
    /// `SPOTLESS_REFUSE=lYBUbBu4W08,cU1e2-0G3XE cargo test -p encore-core --lib live_refused_songs_sound -- --ignored --nocapture`
    #[test]
    #[ignore]
    fn live_refused_songs_sound() {
        let ids = std::env::var("SPOTLESS_REFUSE").expect("SPOTLESS_REFUSE=id,id");
        let dir = std::env::temp_dir().join(format!("spotless-standin-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let db = crate::boot::open_db(&dir).unwrap();
        let booted = crate::boot::assemble(std::sync::Arc::new(Quiet(dir.clone())), db, None, None).ok().unwrap();
        let st = booted.state.clone();
        crate::rt::handle().block_on(async {
            let vd = InnerTube::new(Default::default(), None).unwrap().fetch_visitor_data().await.unwrap();
            st.it.set_visitor_data(Some(vd));
            for id in ids.split(',') {
                for round in ["first", "again"] {
                    let t = Instant::now();
                    let (d, own) = st.orchestrator.play(id, false, AudioQuality::High, &HashSet::new(), false).await.expect(id);
                    println!("{id} {round}: own={own} {} itag {} in {} ms", d.stream_client, d.itag, t.elapsed().as_millis());
                    assert!(!own && d.video_id == id && d.title.is_none());
                }
                let kept = st.orchestrator.play(id, false, AudioQuality::High, &HashSet::new(), true).await;
                println!("{id} download: {:?}", kept.map(|(d, _)| d.stream_client));
                let song = st.orchestrator.stand_ins.lock().unwrap().songs[id].0.clone();
                println!("   {:?} {:?}: {:?}", song.title, song.author, st.orchestrator.find(&song, false).await);
            }
        });
        let _ = std::fs::remove_dir_all(&dir);
    }
}
