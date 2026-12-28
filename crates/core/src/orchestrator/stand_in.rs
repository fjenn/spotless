//! An album track whose files YouTube refuses plays from the artist's own upload of the same
//! recording ([`Orchestrator::stand_in`]).
//!
//! Since December 2026 some listeners get HTTP 403 past the opening of every "Artist - Topic"
//! track (YouTube Music's generated album tracks), from every client, while the artists' own
//! uploads play in full (publik's reports of Dec 28, 2026, on 1.0.10, Mac and iPhone). The song
//! stays the album track everywhere: its id, title, cover, history. Only the sound comes from the
//! upload, and only from one that is that recording: the artist's own channel, the same version,
//! the same length.

use std::cmp::Reverse;

use futures_util::future::BoxFuture;
use innertube::{SongItem, VideoDetails};

use super::*;
use crate::identity::{self, Gate, Track};

/// The furthest an upload's length may be from the album track's. A music video with an intro, or
/// a cut of another length, is not the same sound.
const SAME_LENGTH_SECS: f64 = 3.0;
/// Uploads tried for one song.
const TRIES: usize = 2;
/// Once an upload had to stand in, how long the album tracks' own files are asked for only once
/// before theirs are.
const REFUSED_FOR: Duration = Duration::from_secs(30 * 60);
/// The uploads were refused too, so it isn't about album tracks: no more searches for this long.
const REST: Duration = Duration::from_secs(5 * 60);
/// Songs whose uploads are remembered.
const KEEP: usize = 500;

#[derive(Default)]
pub(super) struct StandIns {
    /// Song → its uploads, best first; empty when the search had none.
    found: HashMap<String, Vec<String>>,
    /// When an upload last played where the album track's own file was refused.
    needed: Option<Instant>,
    /// When the uploads were refused as well.
    refused: Option<Instant>,
}

/// What `/player` says of a song: enough to search for its upload. `None` for one that is an
/// upload itself, an episode, or that it says too little about.
pub(super) fn album_track(video_id: &str, about: Option<&VideoDetails>) -> Option<SongItem> {
    let v = about?;
    if v.is_music_video() == Some(true) || v.is_podcast_episode() == Some(true) {
        return None;
    }
    let author = v.author.as_deref()?.trim();
    // Outside YouTube Music the channel's name, which is how those clients say what this is.
    let topic = author.strip_suffix(" - Topic");
    if topic.is_none() && v.is_music_video().is_none() {
        return None;
    }
    let artists = topic.unwrap_or(author).trim();
    let secs: u64 = v.length_seconds.as_deref()?.parse().ok().filter(|s| *s > 0)?;
    let title = v.title.as_deref()?.trim();
    if artists.is_empty() || title.is_empty() {
        return None;
    }
    Some(SongItem {
        video_id: video_id.to_owned(),
        title: title.to_owned(),
        artists: artists.to_owned(),
        duration: Some(format!("{}:{:02}", secs / 60, secs % 60)),
        ..SongItem::default()
    })
}

/// The uploads among `found` (a videos search, YouTube's order) that are `song`'s recording from
/// the artist's own channel, the ones that are only sound first.
fn own_uploads(song: &SongItem, found: &[SongItem]) -> Vec<String> {
    let src = Track::from_song(song);
    let name = |s: &str| identity::norm(s).trim_end_matches("vevo").trim().to_owned();
    // The whole line first: "Tyler, The Creator" is one name.
    let mut names = vec![name(&song.artists)];
    names.extend(song.artists.split([',', '&']).next().map(name));
    names.retain(|n| !n.is_empty());
    let mut own: Vec<_> = found
        .iter()
        .enumerate()
        .filter(|(_, c)| c.is_video && !c.is_episode && c.video_id != song.video_id)
        .filter(|(_, c)| {
            // The channel, never the title: anybody can call an upload "Artist - Song".
            names.contains(&name(&c.artists))
                || c.artist_runs.iter().any(|r| names.contains(&name(&r.text)))
        })
        .filter_map(|(i, c)| {
            let cand = Track::from_song(c);
            let off = (src.duration? - cand.duration?).abs();
            let s = identity::score(&src, &cand, i);
            let other = s.gates.iter().any(|g| matches!(g, Gate::Version | Gate::Title));
            (off <= SAME_LENGTH_SECS && !other).then(|| {
                let sound = identity::norm(&c.title).split(' ').any(|w| w == "audio");
                (Reverse(sound), off, s.rank, c.video_id.clone())
            })
        })
        .collect();
    own.sort_by(|a, b| a.0.cmp(&b.0).then(a.1.total_cmp(&b.1)).then(b.2.total_cmp(&a.2)));
    own.into_iter().map(|c| c.3).take(TRIES).collect()
}

impl Orchestrator {
    /// Album tracks' own files were refused a moment ago, and an artist's upload played.
    pub(super) fn album_tracks_refused(&self) -> bool {
        self.stand_ins.lock().unwrap().needed.is_some_and(|t| t.elapsed() < REFUSED_FOR)
    }

    /// `song`'s files are refused: its stream from the artist's own upload of it, if there is one
    /// and that plays. Everything but the sound is the caller's to put back.
    pub(super) fn stand_in<'a>(
        &'a self,
        song: &'a SongItem,
        quality: AudioQuality,
        disabled: &'a HashSet<String>,
    ) -> BoxFuture<'a, Option<PlaybackData>> {
        Box::pin(async move {
            let id = song.video_id.as_str();
            let known = {
                let s = self.stand_ins.lock().unwrap();
                if s.refused.is_some_and(|t| t.elapsed() < REST) {
                    return None;
                }
                s.found.get(id).cloned()
            };
            let uploads = match known {
                Some(u) => u,
                None => {
                    let client = self.clients.get(innertube::METADATA_CLIENT)?;
                    let query = crate::canonical::query_for(song);
                    let found = match self.it.search_uploads(client, &query).await {
                        Ok(r) => own_uploads(song, &r.items),
                        Err(e) => {
                            tracing::info!(video_id = id, error = %e, "no search for its upload");
                            return None;
                        }
                    };
                    let mut s = self.stand_ins.lock().unwrap();
                    if s.found.len() >= KEEP {
                        s.found.clear();
                    }
                    s.found.insert(id.to_owned(), found.clone());
                    found
                }
            };
            // A stream that died in the player went under the song's id, not the upload's.
            let mut disabled = disabled.clone();
            if blacklist_blocks(&*self.web_remix_failed.lock().await, id, Instant::now()) {
                disabled.insert(MAIN_CLIENT.to_owned());
            }
            let mut refused = false;
            for upload in &uploads {
                match self.resolve_one(upload, false, quality, &disabled, true).await {
                    Ok(d) if !d.live => {
                        tracing::info!(
                            video_id = id,
                            upload,
                            "files refused, playing the artist's own upload"
                        );
                        let mut s = self.stand_ins.lock().unwrap();
                        s.needed = Some(Instant::now());
                        s.refused = None;
                        return Some(d);
                    }
                    Ok(_) => {}
                    Err(e) => refused |= e.is_transient(),
                }
            }
            if refused {
                self.stand_ins.lock().unwrap().refused = Some(Instant::now());
            }
            tracing::info!(
                video_id = id,
                tried = uploads.len(),
                "files refused, and no upload plays"
            );
            None
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn details(author: &str, kind: Option<&str>) -> VideoDetails {
        serde_json::from_value(serde_json::json!({
            "videoId": "a", "title": "Roads", "author": author, "lengthSeconds": "304",
            "musicVideoType": kind,
        }))
        .unwrap()
    }

    #[test]
    fn only_an_album_track_gets_a_stand_in() {
        let of = |author: &str, kind: Option<&str>| album_track("a", Some(&details(author, kind)));
        let song = of("Portishead - Topic", None).expect("the phones' answer");
        assert_eq!((song.artists.as_str(), song.duration.as_deref()), ("Portishead", Some("5:04")));
        assert_eq!(of("Portishead", Some("MUSIC_VIDEO_TYPE_ATV")).unwrap().artists, "Portishead");
        assert!(of("Portishead", Some("MUSIC_VIDEO_TYPE_OMV")).is_none());
        assert!(of("Portishead", Some("MUSIC_VIDEO_TYPE_UGC")).is_none());
        assert!(of("A show", Some("MUSIC_VIDEO_TYPE_PODCAST_EPISODE")).is_none());
        assert!(of("Somebody", None).is_none(), "an upload, as far as anyone said");
        assert!(album_track("a", None).is_none());
    }

    fn upload(id: &str, title: &str, by: &str, length: &str) -> SongItem {
        SongItem {
            video_id: id.into(),
            title: title.into(),
            artists: by.into(),
            duration: Some(length.into()),
            is_video: true,
            ..SongItem::default()
        }
    }

    #[test]
    fn the_artists_own_upload_of_the_same_length_and_version() {
        let song = album_track("a", Some(&details("Portishead - Topic", None))).unwrap();
        let found = [
            upload("fan", "Portishead - Roads (Official Audio)", "MusicLover", "5:04"),
            upload("fans", "Portishead - Roads", "Portishead Fans", "5:04"),
            upload("video", "Portishead - Roads (Official Video)", "Portishead", "5:04"),
            upload("intro", "Portishead - Roads (Official Video)", "Portishead", "5:31"),
            upload("live", "Portishead - Roads (Live at Roseland NYC)", "Portishead", "5:04"),
            upload("audio", "Roads (Official Audio)", "PortisheadVEVO", "5:06"),
            upload("other", "Portishead - Glory Box (Official Audio)", "Portishead", "5:04"),
            upload("remix", "Portishead - Roads (Somebody Remix)", "Portishead", "5:04"),
            SongItem { duration: None, ..upload("nolength", "Roads", "Portishead", "") },
        ];
        assert_eq!(own_uploads(&song, &found), ["audio", "video"]);
        assert!(own_uploads(&song, &found[..2]).is_empty(), "never somebody else's upload");
    }

    #[test]
    fn a_name_with_a_comma_and_a_song_by_two() {
        let by =
            |artists: &str| SongItem { is_video: false, ..upload("a", "Song", artists, "3:00") };
        let own = |artists: &str, channel: &str| {
            own_uploads(&by(artists), &[upload("u", "Song", channel, "3:01")]).len()
        };
        assert_eq!(own("Tyler, The Creator", "Tyler, The Creator"), 1);
        assert_eq!(own("Beyoncé & JAY-Z", "Beyoncé"), 1);
        assert_eq!(own("Beyoncé", "JAY-Z"), 0);
    }
}
