//! The brain: videoId → a playable stream. Full context/06 algorithm.
//!
//! Phase 2: WEB_REMIX is the primary client (STS + PoToken + cipher/n-transform), with the
//! direct-URL client (VISIONOS) as graceful fallback and rustypipe as the
//! last-ditch net. The context/06 critical behaviors are preserved: metadata from MAIN, the
//! per-videoId WEB_REMIX failure memory, the HIGH two-pass, off-hot-path self-heal, and graceful
//! PoToken/cipher degradation. Every client is HEAD-validated (see the note in `resolve`); for an
//! upload a failed HEAD demotes the URL instead of rejecting it, because there is no anonymous
//! chain behind an upload to fall through to.

use std::collections::{HashMap, HashSet, VecDeque};
use std::sync::Arc;
use std::time::{Duration, Instant};

use innertube::{
    find_format, find_video_format, last_hls_segment, pick_hls_audio, pick_hls_variant,
    rustypipe_fallback, AudioQuality, Clients,
    Format, InnerTube, Live, PlayerResponse, StreamingData, VideoDetails, YouTubeClient, MAIN_CLIENT,
    STREAM_FALLBACK_ORDER, UPLOAD_FALLBACK_ORDER,
};
use tokio::sync::Mutex;

mod stand_in;

use crate::cipher::CipherDeobfuscator;
use crate::potoken::PoTokenGenerator;

/// Whether the main client's stream is the last resort rather than the first choice (iOS and
/// Android: no BotGuard there, so no PoToken for the main client).
/// `ENCORE_IOS_CHAIN` turns the iOS chain on elsewhere, for the latency bench
/// (`firstaudio_bench.rs`).
pub fn main_stream_last() -> bool {
    cfg!(any(target_os = "ios", target_os = "android")) || std::env::var_os("ENCORE_IOS_CHAIN").is_some()
}

/// Everything the player + UI + media layer need for one track. context/06 PlaybackData.
#[derive(Debug, Clone, serde::Serialize)]
pub struct PlaybackData {
    pub video_id: String,
    pub stream_url: String,
    pub itag: i64,
    /// HTTP headers mpv must send (User-Agent; Phase 3 adds Cookie).
    #[serde(skip)]
    pub headers: std::collections::HashMap<String, String>,
    pub expires_in_seconds: i64,
    pub loudness_db: Option<f64>,
    /// Where to register this play in watch history (context/01). `None` when no client that
    /// answered carried the tracking block.
    pub playback_ping: Option<PlaybackPing>,
    pub title: Option<String>,
    pub artists: Option<String>,
    pub duration: Option<String>,
    pub thumbnail: Option<String>,
    /// YouTube's own `musicVideoType` for this videoId: `Some(true)` = a video upload, `Some(false)`
    /// = the generated audio track, `None` = the metadata client never answered. The player view's
    /// music-video mode believes this over the queue row's flag, which several rows arrive without
    /// (a card played from a shelf, a Listen Together mirror, an album row swapped to its audio id).
    pub is_video: Option<bool>,
    /// The same field read as "a podcast episode" (#500), `None` on the same terms.
    pub is_episode: Option<bool>,
    /// A broadcast on air (#424): `stream_url` is an HLS playlist (one rendition, or the master),
    /// not a file. mpv reads the playlist itself, so it bypasses the chunking proxy, is never
    /// cached (the playlist outlives nothing), and `duration` is `None`, not YouTube's `"0"`.
    pub live: bool,
    /// Which client produced the stream (diagnostics). context/06.
    pub stream_client: String,
}

/// The watch-history ping for one play: `playbackTracking.videostatsPlaybackUrl.baseUrl` plus the
/// registry key of the client whose `/player` response carried it (context/01 §registerPlayback).
///
/// The two travel together because the ping's `c=` param, and its headers, have to be the client
/// that was issued the URL. Reading the URL off one client's response and sending it as another's
/// is what YouTube sees as a mismatch.
#[derive(Debug, Clone, serde::Serialize)]
pub struct PlaybackPing {
    pub url: String,
    pub client: String,
}

#[derive(Debug, thiserror::Error)]
pub enum ResolveError {
    #[error("no client could resolve a playable stream for {0}")]
    AllClientsFailed(String),
    /// One of the user's own uploads that no authenticated client would stream. Distinct from
    /// `AllClientsFailed` because "unavailable" reads as "the song is gone", and the likely cause
    /// here is a session that needs signing in again. Issue #71.
    #[error("this upload could not be played. Try signing in to YouTube Music again ({0})")]
    UploadUnavailable(String),
    /// Every client YouTube answered for this track wanted an account, and there is no session.
    /// Distinct from `AllClientsFailed` because the user can fix this one: some networks and
    /// regions get `LOGIN_REQUIRED` from every anonymous client, and signing in is the whole fix
    /// (issue #292).
    #[error("YouTube wants you to sign in before it plays this. Sign in to YouTube Music, or pause your VPN if you use one.")]
    SignInRequired(String),
    /// A local file that was in the library but is no longer on disk (context: local.rs).
    #[error("this file is no longer on your disk: {0}")]
    LocalMissing(String),
    /// Nothing answered at all: no client's `/player` call came back, and neither did the
    /// rustypipe net. That is the network, a dead proxy or a captive portal, and it says nothing
    /// about this particular track, so the queue must not skip past it or drop it.
    #[error("could not reach YouTube. Check your connection and try again ({0})")]
    Unreachable(String),
    /// YouTube answered, but refused *us* rather than this video: a bot check, a 403/429, a
    /// consent or "Sorry" page, stream URLs that would not serve. Nothing in it says the track is
    /// gone, so it must not be marked unavailable or skipped: on the owner's iPhone (TestFlight
    /// 1.0.1 build 13) treating this as "unavailable" walked ~70 tracks in two minutes. Only a
    /// per-video playability answer (removed, private, region-locked, age-gated) is a verdict on
    /// the track, and that stays `AllClientsFailed`.
    #[error("{REFUSED_MESSAGE}")]
    Refused(String),
}

/// What the user is told when YouTube is refusing requests, and when playback stops after
/// [`crate::state::MAX_FAILURE_STREAK`] tracks in a row would not resolve.
pub const REFUSED_MESSAGE: &str =
    "YouTube isn't playing songs for you right now. If you use a VPN, pause it, then try again in a moment.";

impl ResolveError {
    /// Would every other track in the queue fail this way too? A caller deciding whether to skip
    /// forward, or to delete a row, has to know: skipping is right for a track YouTube refused and
    /// wrong for an outage, where it walks the whole queue and deletes what it passes.
    pub fn affects_every_track(&self) -> bool {
        matches!(
            self,
            ResolveError::Unreachable(_) | ResolveError::SignInRequired(_) | ResolveError::Refused(_)
        )
    }

    /// The source is refusing or unreachable right now, which is what the resolve backoff
    /// (`firstaudio::Backoff`) holds speculative and lookahead resolves back for.
    pub fn is_transient(&self) -> bool {
        matches!(self, ResolveError::Unreachable(_) | ResolveError::Refused(_))
    }
}

/// Client keys that need the `n`-transform applied to their stream URLs. context/06.
const NEEDS_N_TRANSFORM: [&str; 4] = ["WEB", "WEB_REMIX", "WEB_CREATOR", "TVHTML5"];

// WEB_REMIX is validated like every other client, see `validate_stream`.

/// A remembered best-but-not-ideal stream, for the HIGH two-pass (context/06 §4).
struct Candidate {
    format: Format,
    url: String,
    expires: i64,
    client: String,
    ping: Option<PlaybackPing>,
}

pub struct Orchestrator {
    it: InnerTube,
    clients: Clients,
    cipher: Arc<CipherDeobfuscator>,
    potoken: Arc<PoTokenGenerator>,
    /// videoId → when its WEB_REMIX stream last 403'd on the real GET, so the next resolve skips
    /// WEB_REMIX for it (context/06 §2). Cleared when the cipher self-heals. `Arc` so the
    /// off-hot-path self-heal task can clear it. Entries expire: the bar only has to survive the
    /// retry that follows the failure, and a permanent one meant a single bad minute cost that
    /// track its best client for the rest of the session.
    web_remix_failed: Arc<Mutex<HashMap<String, Instant>>>,
    /// videoId → (usable until, the `streamingData` of a music video's WEB_REMIX reply). `resolve`
    /// already paid for that reply and it lists the picture next to the audio, so
    /// [`resolve_video`](Self::resolve_video) takes it from here instead of asking again. Taken
    /// once: the URL made from it is cached upstream (`AppState::video_urls`).
    /// ponytail: cleared wholesale at 8 entries, like `video_urls`.
    video_replies: std::sync::Mutex<HashMap<String, (Instant, StreamingData)>>,
    /// videoId → when its picture failed to load after it was handed out. Same TTL as
    /// `web_remix_failed`; see [`mark_video_failed`](Self::mark_video_failed).
    video_failed: std::sync::Mutex<HashMap<String, Instant>>,
    /// When the last fresh visitorData were fetched. Held while one is, so songs refused together
    /// (a tap, its hint, the lookahead) share it.
    visitor_refreshes: Mutex<Vec<Instant>>,
    /// Other uploads that play where a song itself is refused.
    stand_ins: std::sync::Mutex<stand_in::StandIns>,
    /// When a song last had to play from its HLS playlist ([`Self::past_the_cut`]).
    playlist_played: std::sync::Mutex<Option<Instant>>,
}

const WEB_REMIX_BLACKLIST_TTL: Duration = Duration::from_secs(30 * 60);

/// How often the off-hot-path self-heal may run. It deletes the session PoToken, the cached
/// `player.js` and the cipher webview, so re-running it per failed probe is expensive; and the
/// probe it reacts to cannot tell a stale signature from a video whose URL googlevideo simply caps
/// (see `validate_stream` and KNOWN-ISSUES KI-11), so most of what used to trigger it was not
/// evidence about the cipher at all. Matches `cipher::config`'s own registry cooldown.
const HEAL_COOLDOWN: Duration = Duration::from_secs(5 * 60);

/// One self-heal at a time, and not more than one per [`HEAL_COOLDOWN`]. Same shape as
/// `session::claim_refresh`, and for the same reason: one bad minute throws off a burst of
/// identical signals and each one used to pay the full price.
/// ponytail: process-global, fine with one `Orchestrator` per process; move it onto `self` if a
/// second one is ever built.
fn claim_heal() -> bool {
    static LAST: std::sync::Mutex<Option<Instant>> = std::sync::Mutex::new(None);
    claim_every(&LAST, HEAL_COOLDOWN)
}

/// How often the anonymous clients may be handed a fresh visitorData after a refusal
/// ([`Orchestrator::refresh_anon_visitor`]): [`VISITOR_REFRESHES`] `sw.js_data` GETs in this long,
/// never a burst of them. Two, because a fresh one can be refused as well, and a phone has no
/// PoToken client behind these.
const VISITOR_REFRESH_EVERY: Duration = Duration::from_secs(10 * 60);
///
/// Four since 2026-12-28: that evening 13 of 48 fresh ones got links cut short, a month before none.
const VISITOR_REFRESHES: usize = 4;

/// How often one resolve asks a refused anonymous client again as somebody else.
const SECOND_CHANCES: usize = 3;
/// How long after a song needed its playlist the next ones go to theirs without asking again as
/// somebody else first.
const PLAYLIST_FOR: Duration = Duration::from_secs(10 * 60);

/// Who an anonymous request went out as (`InnerTube::sent_as`): over IPv4 only or not, and the
/// visitorData.
type SentAs = (bool, Option<String>);

/// YouTube refused who asked, not what for: a bot check, or an HTTP status that has nothing on the
/// video. The status, 0 for a bot check.
fn refused_asker(answer: &Result<PlayerResponse, innertube::Error>) -> Option<u16> {
    match answer {
        Ok(r) => {
            let p = &r.playability_status;
            (!p.is_ok() && p.reason.as_deref().is_some_and(crate::import::is_bot_check)).then_some(0)
        }
        Err(e) => e.status().filter(|s| matches!(s, 400 | 401 | 403 | 429)),
    }
}

/// `true` at most once per `every`, process-wide.
fn claim_every(last: &std::sync::Mutex<Option<Instant>>, every: Duration) -> bool {
    let Ok(mut last) = last.lock() else { return false };
    if last.is_some_and(|t| t.elapsed() < every) {
        return false;
    }
    *last = Some(Instant::now());
    true
}

/// A not-OK playability answer that is about this video (removed, private, region-locked,
/// age-gated), as opposed to a bot check, which is about us. The reason is matched on words
/// because a bot check arrives as a plain `UNPLAYABLE` or `LOGIN_REQUIRED` in the app's language.
fn is_verdict(p: &innertube::models::player::PlayabilityStatus) -> bool {
    !p.is_ok() && !p.reason.as_deref().is_some_and(crate::import::is_bot_check)
}

/// Did YouTube ask for an account or a bot check? Bot checks arrive as either
/// `LOGIN_REQUIRED` or `UNPLAYABLE` with a localized bot-check reason.
fn asks_for_login(p: &innertube::models::player::PlayabilityStatus) -> bool {
    p.status == "LOGIN_REQUIRED"
        || (!p.is_ok() && p.reason.as_deref().is_some_and(crate::import::is_bot_check))
}

/// Stream fallback order for one resolve call. When the user is signed in to their own YouTube
/// account and WEB_REMIX plus the anonymous fallbacks fail (common on VPN or flagged IPs), try
/// TVHTML5 with that session before giving up: it supports login and needs no Web PoToken.
fn fallback_order(is_upload: bool, logged_in: bool) -> Vec<&'static str> {
    if is_upload {
        return UPLOAD_FALLBACK_ORDER.to_vec();
    }
    let mut order = STREAM_FALLBACK_ORDER.to_vec();
    if logged_in && !order.contains(&"TVHTML5") {
        order.push("TVHTML5");
    }
    order
}

/// One attempt's outcome for the failure log: `CLIENT: STATUS (reason)`.
fn playability_note(client: &str, p: &innertube::models::player::PlayabilityStatus) -> String {
    format!("{client}: {} ({})", p.status, p.reason.as_deref().unwrap_or(""))
}

/// Record a failure, dropping expired entries on the way so the map cannot grow.
fn blacklist_insert(map: &mut HashMap<String, Instant>, video_id: &str, now: Instant) {
    map.retain(|_, at| now.duration_since(*at) < WEB_REMIX_BLACKLIST_TTL);
    map.insert(video_id.to_owned(), now);
}

/// Is WEB_REMIX still barred for this id? An entry past the TTL counts as absent.
fn blacklist_blocks(map: &HashMap<String, Instant>, video_id: &str, now: Instant) -> bool {
    map.get(video_id).is_some_and(|at| now.duration_since(*at) < WEB_REMIX_BLACKLIST_TTL)
}

impl Orchestrator {
    pub fn new(
        it: InnerTube,
        clients: Clients,
        cipher: Arc<CipherDeobfuscator>,
        potoken: Arc<PoTokenGenerator>,
    ) -> Self {
        Orchestrator {
            it,
            clients,
            cipher,
            potoken,
            web_remix_failed: Arc::new(Mutex::new(HashMap::new())),
            video_replies: Default::default(),
            video_failed: Default::default(),
            visitor_refreshes: Default::default(),
            stand_ins: Default::default(),
            playlist_played: Default::default(),
        }
    }

    /// The picture for `video_id` failed after it was handed out: the `<video>` element errored, or
    /// mpv could not open it. Its next [`resolve_video`](Self::resolve_video) tries VISIONOS first,
    /// and the kept WEB_REMIX reply goes, because the dead URL came out of it. `true` only the
    /// first time within the TTL, so a caller that retries on failure retries once, not forever.
    pub fn mark_video_failed(&self, video_id: &str) -> bool {
        if let Ok(mut kept) = self.video_replies.lock() {
            kept.remove(video_id);
        }
        let Ok(mut failed) = self.video_failed.lock() else { return false };
        let now = Instant::now();
        let first = !blacklist_blocks(&failed, video_id, now);
        blacklist_insert(&mut failed, video_id, now);
        first
    }

    /// Record that a WEB_REMIX stream for `video_id` failed on the real GET (called by the player
    /// layer on a playback 403). The next resolve for this id bypasses WEB_REMIX. context/06 §2.
    pub async fn mark_web_remix_failed(&self, video_id: &str) {
        blacklist_insert(&mut *self.web_remix_failed.lock().await, video_id, Instant::now());
    }

    /// Resolve a videoId to a playable stream. context/06 full algorithm.
    pub async fn resolve(
        &self,
        video_id: &str,
        is_upload: bool,
        quality: AudioQuality,
        disabled: &HashSet<String>,
    ) -> Result<PlaybackData, ResolveError> {
        self.resolve_one(video_id, is_upload, quality, disabled, false).await
    }

    /// [`Self::resolve`] for exactly this video. `standing_in`: it is one that may play for a song
    /// YouTube refuses, so what that song just went through (asking again as somebody else, the
    /// last resort) is not gone through again, and nothing stands in for it.
    async fn resolve_one(
        &self,
        video_id: &str,
        is_upload: bool,
        quality: AudioQuality,
        disabled: &HashSet<String>,
        standing_in: bool,
    ) -> Result<PlaybackData, ResolveError> {
        let prefer_high = matches!(quality, AudioQuality::High | AudioQuality::Auto);
        let logged_in = self.it.is_logged_in();
        let visitor = self.it.visitor_data();
        // An upload only streams to an authenticated client, so it gets its own chain and never
        // falls through to the anonymous ones (context: clients::UPLOAD_FALLBACK_ORDER, issue #71).
        let order = fallback_order(is_upload, logged_in);
        // Without the uploads-playlist context YouTube hands back upload URLs that expire in about
        // 32 seconds (Metrolist PR #3857). Harmless for ordinary tracks, so scoped to uploads.
        let playlist_id = is_upload.then_some("MLPT");

        // 1. Signature timestamp from the deciphering player.js (context/05).
        let sts = self.cipher.signature_timestamp().await;

        // 2. Session PoToken for the main web client's /player body (context/04). Cached in Rust
        // with its TTL, so this is usually free; may be None (timeout / broken webview) —
        // degrade gracefully.
        let main_client = self.clients.get(MAIN_CLIENT);
        // The token belongs to the *session*, not to WEB_REMIX. Gating the mint on the main
        // client was harmless while WEB_REMIX was the only thing that wanted one; with
        // TVHTML5_SIMPLY in the chain it meant that turning WEB_REMIX off silently turned off
        // every other PoToken client with it, and they then skipped themselves for want of a
        // token that was sitting valid in the cache. So ask whether anything we are actually
        // going to try wants one.
        let wants_pot = std::iter::once(MAIN_CLIENT)
            .chain(order.iter().copied())
            .filter(|k| !disabled.contains(*k))
            .any(|k| self.clients.get(k).is_some_and(|c| c.use_web_po_tokens));
        let session_pot_owned = match &visitor {
            Some(vd) if wants_pot => self.potoken.get_session_po_token(vd).await,
            _ => None,
        };
        let session_pot = session_pot_owned.as_deref();
        crate::firstaudio::mark("resolve:sts+pot"); // stream: firstaudio

        // 3. Main request as WEB_REMIX (metadata source even when a fallback wins the stream).
        //
        // On the iOS chain the first direct client's stream is the one that plays, and asking for
        // it does not depend on the WEB_REMIX answer, so both go out together: a tap waits one
        // `/player` round trip instead of two (docs/bench/firstaudio.md). The loop below takes
        // the early answer instead of asking again.
        let early_key = order
            .first()
            .copied()
            .filter(|_| main_stream_last())
            .filter(|k| !disabled.contains(*k))
            .filter(|k| {
                self.clients.get(k).is_some_and(|c| {
                    (logged_in || !c.login_required)
                        && (session_pot.is_some() || !c.use_web_po_tokens)
                })
            });
        let main_call = async {
            match main_client {
                Some(c) if !disabled.contains(MAIN_CLIENT) => {
                    Some(self.it.player(c, video_id, playlist_id, sts, session_pot).await)
                }
                _ => None,
            }
        };
        // A direct client's URL needs nothing from the cipher, so its probe (and the warm of its
        // opening bytes) can run while WEB_REMIX is still answering. The loop reuses the verdict
        // when it reaches the same URL.
        let early_call = async {
            let key = early_key?;
            let c = self.clients.get(key)?;
            let sent_as = self.it.sent_as(c);
            let pot = if c.use_web_po_tokens { session_pot } else { None };
            let c_sts = if c.use_signature_timestamp { sts } else { None };
            let answered = self.it.player(c, video_id, playlist_id, c_sts, pot).await;
            let direct = answered
                .as_ref()
                .ok()
                .filter(|r| r.playability_status.is_ok() && matches!(r.live(), Live::No))
                .and_then(|r| find_format(r.streaming_data.as_ref()?, quality))
                .filter(|_| !c.use_web_po_tokens && !NEEDS_N_TRANSFORM.contains(&key))
                .and_then(|f| Some((f.direct_url()?.to_owned(), content_length(f))));
            let probed = match direct {
                Some((url, len)) => {
                    let headers =
                        stream_headers(Some(c.user_agent.clone()), self.it.cookie(), is_upload);
                    if crate::audioproxy::wants_head() && !is_upload {
                        crate::audioproxy::warm(&url, &headers);
                    }
                    let ok = self.validate_stream(&url, &headers, len).await;
                    Some((url, ok))
                }
                None => None,
            };
            Some(((sent_as, answered), probed))
        };
        let (main_res, early) = tokio::join!(main_call, early_call);
        let (mut early, mut probed) = match early {
            Some((a, p)) => (Some(a), p),
            None => (None, None),
        };
        // What each client said, for the one WARN a failed resolve logs (the next phone log has to
        // say whether VISIONOS got a 403, a bot check or something else). Kept short and only
        // logged on failure, so a working session logs nothing new.
        let mut notes: Vec<String> = Vec::new();
        // Did any client say something about *this video* (removed, region-locked, age-gated)?
        // Only that makes the failure a verdict on the track; everything else is a refusal.
        let mut verdict = false;
        let mut main_resp = match main_res {
            Some(Ok(r)) => Some(r),
            Some(Err(e)) => {
                notes.push(format!("{MAIN_CLIENT}: {e}"));
                None
            }
            None => None,
        };

        crate::firstaudio::mark("resolve:player"); // stream: firstaudio
        // Which client `main_resp` actually came from — WEB_CREATOR can replace it just below, and
        // a tracking URL has to be pinged as the client that was issued it.
        let mut main_key = MAIN_CLIENT;

        // Age/login gate on WEB_REMIX → retry with WEB_CREATOR (login-only). context/06 §4, seam #7.
        // ponytail: WEB_CREATOR streams are ciphered, so this depends on the whole web path working
        // (decipher, then a PoToken googlevideo accepts). Both do since 2026-08-25 (KI-1), so an
        // age-gated track now has a real chance here; when the path fails it still falls through to
        // the direct clients / rustypipe exactly as before.
        if logged_in && main_resp.as_ref().is_some_and(|r| r.playability_status.is_age_gated()) {
            if let Some(cc) = self.clients.get("WEB_CREATOR") {
                let cc_pot = if cc.use_web_po_tokens { session_pot } else { None };
                let cc_sts = if cc.use_signature_timestamp { sts } else { None };
                tracing::info!(video_id, "WEB_REMIX age/login-gated → retrying WEB_CREATOR");
                if let Ok(r) = self.it.player(cc, video_id, playlist_id, cc_sts, cc_pot).await {
                    main_resp = Some(r);
                    main_key = "WEB_CREATOR";
                }
            }
        }

        let main_ok = main_resp.as_ref().is_some_and(|r| r.playability_status.is_ok());
        if main_ok && main_key == MAIN_CLIENT {
            self.keep_video_reply(video_id, main_resp.as_ref().unwrap());
        }
        // The main response's status was the one thing the log never showed, so a report where
        // nothing played could not be told apart from one where only the fallbacks failed
        // (issue #292). `reason` is YouTube's own sentence, which is what separates a country
        // block from a bot check.
        let mut login_wanted = false;
        if let Some(r) = main_resp.as_ref().filter(|_| !main_ok) {
            login_wanted = asks_for_login(&r.playability_status);
            crate::import::note_playability(r.playability_status.reason.as_deref());
            // Without a PoToken WEB_REMIX answers UNPLAYABLE ("The page needs to be reloaded")
            // for every video (the iPhone, always): that says nothing about this one.
            verdict |= session_pot.is_some() && is_verdict(&r.playability_status);
            let pot = if session_pot.is_some() { "" } else { " [no PoToken]" };
            notes.push(format!("{}{pot}", playability_note(main_key, &r.playability_status)));
        }
        let has_high = main_resp
            .as_ref()
            .and_then(|r| r.streaming_data.as_ref())
            .is_some_and(|s| s.adaptive_formats.iter().any(is_high));
        let mut audio_config_loudness = main_resp.as_ref().and_then(main_loudness);
        // Prefer main's tracking block: a ping sent as WEB_REMIX is what registers the play as a
        // YouTube *Music* one. But `playbackTracking` is only present on an OK response, so when
        // main degraded (no PoToken, age gate, a stale cipher) it isn't there at all and the play
        // would go unregistered even though a fallback client streamed it fine. Take that client's
        // block instead — it carries the same `docid`/`ei`/`of` for this videoId. Issue #83.
        let main_ping = main_resp.as_ref().and_then(|r| playback_ping(r, main_key));

        // 4. Fallback loop. idx == -1 reuses the main response; 0.. are the fallback clients.
        let mut best: Option<Candidate> = None;
        // Did YouTube answer anything at all? A refusal is information about the track; silence is
        // information about the network, and the two want opposite handling upstream.
        let mut reached = main_resp.is_some();
        // A login client's upload URL that failed HEAD. Used only if nothing validates.
        let mut upload_fallback: Option<Candidate> = None;
        let last_idx = order.len() as isize - 1;
        // iOS tries the direct clients before WEB_REMIX's stream (VISIONOS → TVHTML5_SIMPLY →
        // WEB_REMIX, docs/research/23-ios-plan.md §3): it has no BotGuard, and without a PoToken
        // googlevideo serves a WEB_REMIX URL's first range only (docs/streams/ios-js.md). The
        // WEB_REMIX response above is still fetched first, as the metadata source.
        let mut visit: VecDeque<isize> = if main_stream_last() {
            (0..=last_idx).chain([-1]).collect()
        } else {
            (-1..=last_idx).collect()
        };

        let mut details = main_resp.as_ref().and_then(|r| r.video_details.clone());
        let mut second_chances = if standing_in { 0 } else { SECOND_CHANCES };
        // The first direct client's answer whose file was cut short: its playlist is asked last.
        let mut cut: Option<(String, PlayerResponse, Format)> = None;
        while let Some(idx) = visit.pop_front() {
            // Set for a client that never logs in: what a refusal is about (`change_asker`).
            let mut anonymous: Option<SentAs> = None;
            let (key, resp): (String, PlayerResponse) = if idx == -1 {
                // A WEB_REMIX stream that already died in the player is not retried for this
                // video: it passed HEAD and failed anyway, so validation has nothing left to say.
                // Uploads included. This used to exempt them, on the belief that skipping this
                // slot left the retry with nothing, but the rest of `UPLOAD_FALLBACK_ORDER`
                // (TVHTML5, then WEB_CREATOR) is exactly what the retry is for. Exempting them
                // meant the second attempt re-resolved the same dead WEB_REMIX URL and failed
                // identically, which is the loop issue #71 has been stuck in.
                if !main_ok
                    || disabled.contains(MAIN_CLIENT)
                    || blacklist_blocks(
                        &*self.web_remix_failed.lock().await,
                        video_id,
                        Instant::now(),
                    )
                {
                    continue;
                }
                (MAIN_CLIENT.to_owned(), main_resp.clone().unwrap())
            } else {
                let key = order[idx as usize];
                if disabled.contains(key) {
                    continue;
                }
                let Some(client) = self.clients.get(key) else { continue };
                if client.login_required && !logged_in {
                    continue;
                }
                let client_pot = if client.use_web_po_tokens { session_pot } else { None };
                // A PoToken client with no token is a guaranteed UNPLAYABLE ("The page needs to
                // be reloaded"), so spend nothing on it when minting degraded. The direct clients
                // ahead of it need no token, which is what keeps the chain alive in that state
                // (context/06 §graceful PoToken degradation).
                if client.use_web_po_tokens && client_pot.is_none() {
                    tracing::debug!(client = key, "no PoToken, skipping");
                    notes.push(format!("{key}: skipped, no PoToken"));
                    continue;
                }
                let client_sts = if client.use_signature_timestamp { sts } else { None };
                let (sent_as, answered) = match early.take().filter(|_| idx == 0) {
                    Some(a) => a,
                    None => (
                        self.it.sent_as(client),
                        self.it.player(client, video_id, playlist_id, client_sts, client_pot).await,
                    ),
                };
                if !client.login_supported {
                    if let Some(status) = refused_asker(&answered).filter(|_| second_chances > 0) {
                        // A 400 is about the visitorData alone: the same over both addresses.
                        if self.change_asker(&sent_as, status != 400).await {
                            second_chances -= 1;
                            notes.push(match &answered {
                                Ok(r) => playability_note(key, &r.playability_status),
                                Err(e) => format!("{key}: {e}"),
                            });
                            visit.push_front(idx);
                            continue;
                        }
                    }
                    anonymous = Some(sent_as);
                }
                reached |= answered.is_ok();
                match answered {
                    Ok(r) if r.playability_status.is_ok() => (key.to_owned(), r),
                    Ok(r) => {
                        login_wanted |= asks_for_login(&r.playability_status);
                        crate::import::note_playability(r.playability_status.reason.as_deref());
                        verdict |= is_verdict(&r.playability_status);
                        notes.push(playability_note(key, &r.playability_status));
                        continue;
                    }
                    Err(e) => {
                        notes.push(format!("{key}: {e}"));
                        continue;
                    }
                }
            };

            if details.is_none() {
                details = resp.video_details.clone();
            }
            // Who the stream's PoToken is for. googlevideo looks (measured 2026-12-28): a
            // WEB_REMIX link plays with a token for its own song and no other, an anonymous
            // client's with one for the visitorData that asked. That is not the session's any more
            // once a refusal changed it, and then every TVHTML5_SIMPLY link answered 403.
            let pot_for = match &anonymous {
                Some((_, Some(visitor))) => visitor.clone(),
                _ => video_id.to_owned(),
            };
            let Some(streaming) = resp.streaming_data.as_ref() else { continue };
            let Some(expires) = streaming.expires_in_seconds else { continue };
            // A broadcast has no file to pick: its `adaptiveFormats` are segment bases that pass
            // HEAD and then die in mpv as "unrecognized format", and the proxy's ranged probe 502s
            // on them. Its one stream is the HLS playlist, read by mpv directly, with a plain GET
            // to validate, since the playlist has no byte length to probe. A client that knows it
            // is live but holds the playlist back (iOS does) is passed over. #424.
            match resp.live() {
                Live::No => {}
                Live::NoManifest => {
                    tracing::debug!(client = %key, "live, but no HLS playlist from this client");
                    continue;
                }
                Live::Hls(manifest) => {
                    let client = self.clients.get(&key);
                    // A web client's playlist carries its `n` challenge in the path, and its
                    // segments 403 until that is solved: the playlist itself opens either way,
                    // so an unsolved one passes validation and fails in mpv. `sign` solves it
                    // and adds the PoToken (as a path segment here, see `with_pot`).
                    //
                    // mpv fetches the pieces itself, over IPv6 where there is any, and those of a
                    // playlist asked for over IPv4 answer 403 there: ask for one that isn't.
                    let again = match client.filter(|_| self.it.sent_as_ipv4()) {
                        Some(c) => {
                            let pot = if c.use_web_po_tokens { session_pot } else { None };
                            let c_sts = if c.use_signature_timestamp { sts } else { None };
                            let any = self.it.over_any_address();
                            Some(any.player(c, video_id, playlist_id, c_sts, pot).await)
                        }
                        None => None,
                    };
                    let manifest = match again.as_ref().map(|r| r.as_ref().map(PlayerResponse::live)) {
                        None => manifest,
                        Some(Ok(Live::Hls(m))) => m,
                        Some(_) => {
                            login_wanted |= again
                                .is_some_and(|r| r.is_ok_and(|r| asks_for_login(&r.playability_status)));
                            notes.push(format!("{key}: live, but not over IPv6"));
                            continue;
                        }
                    };
                    let mut url = manifest.to_owned();
                    if client.is_some_and(|c| c.use_web_po_tokens)
                        || NEEDS_N_TRANSFORM.contains(&key.as_str())
                    {
                        url = self.sign(url, client, &pot_for, visitor.as_deref()).await;
                        fn n(u: &str) -> Option<&str> {
                            crate::cipher::n_param_span(u).map(|(a, b)| &u[a..b])
                        }
                        if n(&url).is_some() && n(&url) == n(manifest) {
                            tracing::debug!(client = %key, "live: n challenge unsolved, next");
                            continue;
                        }
                    }
                    let headers = stream_headers(
                        client.map(|c| c.user_agent.clone()),
                        self.it.cookie(),
                        is_upload,
                    );
                    let Some(master) = self.fetch_manifest(&url, &headers).await else {
                        notes.push(format!("{key}: HLS playlist refused"));
                        continue;
                    };
                    if let Some(variant) = pick_hls_variant(&master, quality) {
                        url = variant.to_owned();
                    }
                    let ping = main_ping.clone().or_else(|| playback_ping(&resp, &key));
                    return Ok(self.build(
                        video_id,
                        None,
                        url,
                        expires,
                        &key,
                        audio_config_loudness.or_else(|| main_loudness(&resp)),
                        &main_resp,
                        ping,
                        headers,
                    ));
                }
            }
            let Some(format) = find_format(streaming, quality) else {
                notes.push(format!("{key}: no audio format"));
                continue;
            };
            crate::firstaudio::mark("resolve:format"); // stream: firstaudio
            if audio_config_loudness.is_none() {
                audio_config_loudness = main_loudness(&resp);
            }

            // Resolve the URL: direct, else decipher (context/05). A ciphered format with no
            // working cipher webview lands here, and for an upload that is fatal: every client on
            // its chain is a web client, so the whole chain produces nothing and the user sees
            // "sign-in needed" for what is really a broken extraction runtime. Issues #71/#128.
            let Some(mut url) = self.find_url(format, video_id).await else {
                notes.push(format!("{key}: no stream URL (deciphering unavailable?)"));
                continue;
            };

            // n-transform + &pot= for web clients (context/05, 06). YouTube's own stream hosts
            // only: an RSS-feed podcast's URL is the feed's own host, which must not be handed a
            // PoToken (#294). Uploads stream from `c.youtube.com` and do need both (#308).
            let client = self.clients.get(&key);
            let needs_n = is_youtube_stream(&url)
                && (client.is_some_and(|c| c.use_web_po_tokens)
                    || NEEDS_N_TRANSFORM.contains(&key.as_str()));
            crate::firstaudio::mark("resolve:url"); // stream: firstaudio
            if needs_n {
                url = self.sign(url, client, &pot_for, visitor.as_deref()).await;
                crate::firstaudio::mark("resolve:sign"); // stream: firstaudio
            }

            // HIGH two-pass: remember the best non-HIGH and keep looking if a HIGH exists elsewhere.
            if prefer_high && !is_high(format) && has_high {
                if better(format, best.as_ref().map(|c| &c.format)) {
                    let ping = main_ping.clone().or_else(|| playback_ping(&resp, &key));
                    best =
                        Some(Candidate { format: format.clone(), url, expires, client: key, ping });
                }
                continue;
            }

            // EVERY client is validated, including WEB_REMIX and the last one in the chain. Both
            // used to be accepted blind and both were wrong for an mpv-backed player:
            //
            // - The last client had rustypipe behind it, so there was never nothing to fall
            //   through to; skipping the check only hid a dead URL until playback.
            // - WEB_REMIX skipped it on Metrolist's note that its authed URLs 403 on HEAD but
            //   stream on GET. That holds for ExoPlayer, which fetches in bounded ranges, and
            //   for the videos where googlevideo caps a WEB_REMIX URL (only the first ~768 KiB is
            //   served, in <=256 KiB pieces) nothing past that opening ever arrives.
            //
            // Measured on fresh URLs when this was a HEAD, it agreed with what mpv got every time:
            // 200/206 for dQw4w9WgXcQ, 403/403 for XqZsoesa55w and D07O_cbJ_Rw. So the check costs
            // one round trip and turns a guaranteed failed load, an error toast, a retry and a
            // round of cipher/PoToken self-heal churn into a silent fall-through at resolve time.
            //
            // It also stays correct if a valid PoToken lifts the cap on those videos: then the
            // probe passes and WEB_REMIX is used. Nothing here has to know which way that goes.
            //
            // The probe sends exactly the headers `build` will hand mpv (same UA, cookie only
            // where mpv gets one), because a probe that carries something the real GET does not
            // is not a prediction of anything. Issue #71.
            let headers =
                stream_headers(client.map(|c| c.user_agent.clone()), self.it.cookie(), is_upload);
            // ── stream: firstaudio ── fetch the stream's opening bytes alongside the validation
            // (both are one googlevideo round trip), so the proxy can serve mpv's open from memory.
            let valid = match probed.take().filter(|(u, _)| *u == url) {
                Some((_, ok)) => ok, // probed (and warmed) beside the WEB_REMIX call
                None => {
                    if crate::audioproxy::wants_head() && !is_upload {
                        crate::audioproxy::warm(&url, &headers);
                    }
                    self.validate_stream(&url, &headers, content_length(format)).await
                }
            };
            // Signed in, YouTube may want the token made for the account instead of the song: yt-dlp
            // makes it so unless the page asks for the song's. Untested here for want of an
            // account to test with; it costs a signed-in listener a request, and only once refused.
            let mut valid = valid;
            if let (true, true, Some(vd)) = (needs_n && valid.is_err(), logged_in, visitor.as_deref()) {
                for account in self.it.data_sync_id().iter().flat_map(|id| [format!("{id}||"), id.clone()]) {
                    let bare = url.split("&pot=").next().unwrap_or(&url).to_owned();
                    let Some(pot) = self.potoken.get_streaming_po_token(&account, vd).await else { break };
                    let again = with_pot(&bare, &pot);
                    if self.validate_stream(&again, &headers, content_length(format)).await.is_ok() {
                        tracing::info!(video_id, client = %key, "stream plays with the account's token");
                        (url, valid) = (again, Ok(()));
                        break;
                    }
                }
            }
            #[cfg(debug_assertions)]
            let valid = if refused_for_test("SPOTLESS_REFUSE", video_id)
                || (needs_n || anonymous.is_some()) && refused_for_test("SPOTLESS_CUT", video_id)
            {
                Err("HTTP 403".to_owned())
            } else {
                valid
            };
            if let Err(why) = &valid {
                notes.push(format!("{key}: stream probe {why}"));
                // The song before this one needed its playlist: so will this one.
                if anonymous.is_some() && why == "HTTP 403" && !needs_n {
                    let lately = |t: Instant| t.elapsed() < PLAYLIST_FOR;
                    if self.playlist_played.lock().is_ok_and(|t| t.is_some_and(lately)) {
                        if let Some(d) = self
                            .past_the_cut(video_id, quality, &key, &resp, format, audio_config_loudness, &main_resp)
                            .await
                        {
                            return Ok(d);
                        }
                    } else if second_chances == 0 && cut.is_none() {
                        cut = Some((key.clone(), resp.clone(), format.clone()));
                    }
                    // Album tracks were refused a moment ago, whoever asked, while other uploads
                    // played: don't go through all of it again for this one.
                    if !standing_in && details.as_ref().is_some_and(|d| self.album_tracks_refused(d)) {
                        cut.get_or_insert_with(|| (key.clone(), resp.clone(), format.clone()));
                        break;
                    }
                }
                // Links cut short (403 past the opening) go with who asked for them, like a bot
                // check: the same client hands somebody else whole ones (seen 2026-12-28: VISIONOS
                // 403 with one visitorData, 206 with the next, same song and address).
                if let Some(sent_as) = anonymous.filter(|_| why == "HTTP 403" && second_chances > 0) {
                    // About the visitorData: every one of 13 that got them over one address got
                    // them over the other too. The address is only the last thing left to change.
                    if self.change_asker(&sent_as, false).await || self.change_asker(&sent_as, true).await {
                        second_chances -= 1;
                        visit.push_front(idx);
                        continue;
                    }
                    if !needs_n && cut.is_none() {
                        cut = Some((key.clone(), resp.clone(), format.clone()));
                    }
                }
            }
            if valid.is_ok() {
                crate::firstaudio::mark("resolve:validated"); // stream: firstaudio
                let ping = main_ping.clone().or_else(|| playback_ping(&resp, &key));
                return Ok(self.build(
                    video_id,
                    Some(format),
                    url,
                    expires,
                    &key,
                    audio_config_loudness,
                    &main_resp,
                    ping,
                    headers,
                ));
            }

            // An upload's failed probe is a demotion, never a rejection. Metrolist stopped
            // validating privately-owned tracks outright (PR #3517) because a HEAD against one
            // does not reliably predict its GET, and this app then went further and returned the
            // very first URL unvalidated. That made WEB_REMIX the only client an upload ever
            // used: TVHTML5 and WEB_CREATOR sat behind an unconditional `return` and could never
            // run, so an account whose WEB_REMIX URLs 403 (no accepted PoToken on that machine, a
            // stale cipher) had no second chance and no way to recover. Issue #71.
            //
            // So: keep the first URL as a last resort, let the rest of the chain have its turn,
            // and hand the unvalidated one back only if nothing better turns up. Worst case this
            // is what the old code did, one or two round trips later.
            if is_upload {
                if upload_fallback.is_none() {
                    tracing::info!(video_id, client = %key, "upload stream failed validation, trying the next login client");
                    let ping = main_ping.clone().or_else(|| playback_ping(&resp, &key));
                    upload_fallback =
                        Some(Candidate { format: format.clone(), url, expires, client: key, ping });
                }
                continue;
            }

            if needs_n {
                self.self_heal();
            }
        }

        // 6. HIGH wanted but only a non-HIGH found → use the remembered best.
        if let Some(c) = best {
            let headers = self.headers_for(&c.client, is_upload);
            return Ok(self.build(
                video_id,
                Some(&c.format),
                c.url,
                c.expires,
                &c.client,
                audio_config_loudness,
                &main_resp,
                c.ping,
                headers,
            ));
        }

        // 6b. An upload nothing validated: hand back the first URL a login client produced
        // rather than skip the track. See the demotion note in the loop.
        if let Some(c) = upload_fallback {
            tracing::warn!(video_id, client = %c.client, "no upload stream passed validation, using the first anyway");
            // Every login client's URL was refused, which is the one upload failure that does say
            // something about the session rather than about the track. Heal off the hot path so a
            // machine stuck on a rejected PoToken or a stale cipher can get itself out; without
            // this an upload-only failure had no route back at all.
            self.self_heal();
            let headers = self.headers_for(&c.client, is_upload);
            return Ok(self.build(
                video_id,
                Some(&c.format),
                c.url,
                c.expires,
                &c.client,
                audio_config_loudness,
                &main_resp,
                c.ping,
                headers,
            ));
        }

        // 7. Net: rustypipe whole-videoId resolution (last-ditch). context/06, seam #11.
        // rustypipe is anonymous, so it can never see a privately-owned track: skip the round trip
        // and say what actually went wrong instead of "unavailable". Issue #71.
        if is_upload {
            tracing::warn!(video_id, "no authenticated client could stream this upload");
            return Err(ResolveError::UploadUnavailable(video_id.to_owned()));
        }
        // 6c. Every file was refused, but the HLS playlist of the same answer may play.
        if let Some((key, resp, format)) = &cut {
            let playlist = self.past_the_cut(
                video_id, quality, key, resp, format, audio_config_loudness, &main_resp,
            );
            if let Some(d) = playlist.await {
                if let Ok(mut t) = self.playlist_played.lock() {
                    *t = Some(Instant::now());
                }
                return Ok(d);
            }
            notes.push(format!("{key}: its playlist is refused too"));
        }
        if standing_in {
            tracing::info!(video_id, attempts = %notes.join("; "), "no stand-in");
            return Err(nothing_played(video_id, logged_in, login_wanted, reached, verdict));
        }
        if let Some(d) = details {
            let ping = main_ping.clone().or_else(|| cut.as_ref().and_then(|(k, r, _)| playback_ping(r, k)));
            self.was_refused(video_id, d, ping);
        }
        tracing::info!(video_id, "all InnerTube clients exhausted → rustypipe fallback");
        // The one WARN a failed resolve logs, with every attempt's answer in it.
        let fail = |notes: &[String], e: ResolveError| {
            tracing::warn!(
                video_id,
                error = ?e,
                logged_in,
                visitor = visitor.is_some(),
                attempts = %notes.join("; "),
                "no playable stream"
            );
            e
        };
        #[cfg(debug_assertions)]
        if refused_for_test("SPOTLESS_REFUSE", video_id) {
            return Err(fail(&notes, nothing_played(video_id, logged_in, login_wanted, true, true)));
        }
        match rustypipe_fallback::resolve(video_id, prefer_high).await {
            Ok(c) if self.validate_stream(&c.url, &HashMap::new(), Some(c.size)).await.is_err() => {
                notes.push("rustypipe: URL serves only its first MiB".to_owned());
                // rustypipe answered, so the network is up and this failure is about the URL.
                Err(fail(&notes, nothing_played(video_id, logged_in, login_wanted, true, verdict)))
            }
            Ok(c) => Ok(PlaybackData {
                video_id: video_id.to_owned(),
                stream_url: c.url,
                itag: c.itag as i64,
                headers: std::collections::HashMap::new(),
                expires_in_seconds: c.expires_in_seconds as i64,
                loudness_db: c.loudness_db.map(|f| f as f64),
                playback_ping: None,
                title: c.title,
                artists: None,
                duration: c.duration_secs.map(|s| s.to_string()),
                thumbnail: None,
                // rustypipe answers without a `musicVideoType`, so the queue row's flag stands.
                is_video: None,
                is_episode: None,
                live: false,
                stream_client: "rustypipe".to_owned(),
            }),
            Err(e) => {
                notes.push(format!("rustypipe: {e}"));
                // rustypipe is the last thing that spoke to YouTube, so its verdict counts as an
                // answer even when every InnerTube client was skipped or errored (a disabled
                // MAIN/VISIONOS pair, or TVHTML5_SIMPLY passed over for want of a PoToken). Without
                // this, a genuinely dead video reads as an outage and the queue sits on it.
                // Its panic on a page with no visitor data (#564) is `RustyPipe`, not an answer:
                // that page is a consent or bot interstitial, never a verdict on the video.
                let reached = reached || e.answered();
                let login_wanted = login_wanted || rustypipe_wants_login(&e);
                let verdict = verdict || rustypipe_verdict(&e);
                Err(fail(&notes, nothing_played(video_id, logged_in, login_wanted, reached, verdict)))
            }
        }
    }

    /// `resp`'s file stops early: googlevideo serves its first mebibyte and answers 403 past it,
    /// and asking as somebody else ([`Self::change_asker`]) did not help or is rationed. The HLS
    /// playlist of the same answer is not cut off (whole for 18 of 18 on 2026-12-28), so play the
    /// song from that. Last, because mpv fetches a playlist itself: no head start, no gapless next.
    #[allow(clippy::too_many_arguments)]
    async fn past_the_cut(
        &self,
        video_id: &str,
        quality: AudioQuality,
        key: &str,
        resp: &PlayerResponse,
        format: &Format,
        loudness: Option<f64>,
        main_resp: &Option<PlayerResponse>,
    ) -> Option<PlaybackData> {
        #[cfg(debug_assertions)]
        if refused_for_test("SPOTLESS_REFUSE", video_id) {
            return None;
        }
        let client = self.clients.get(key)?;
        let headers = stream_headers(Some(client.user_agent.clone()), None, false);
        // mpv fetches the pieces itself, over IPv6 where there is any, and those of a playlist
        // asked for over IPv4 answer 403 there: ask for one that isn't, as for a broadcast.
        let again = match self.it.sent_as_ipv4() {
            true => {
                let any = self.it.over_any_address();
                Some(any.player(client, video_id, None, None, None).await.ok()?)
            }
            false => None,
        };
        let resp = again.as_ref().unwrap_or(resp);
        if !resp.playability_status.is_ok() {
            return None;
        }
        let streaming = resp.streaming_data.as_ref()?;
        let master = self.fetch_manifest(streaming.hls_manifest_url.as_deref()?, &headers).await?;
        let url = pick_hls_audio(&master, quality)?;
        // The end of the song again, as for a file.
        let playlist = self.fetch_manifest(url, &headers).await?;
        let end = crate::http::client_for(url)
            .get(last_hls_segment(&playlist)?)
            .header("User-Agent", &client.user_agent)
            .timeout(Duration::from_secs(10))
            .send()
            .await;
        if !end.is_ok_and(|r| r.status().is_success()) {
            return None;
        }
        tracing::info!(video_id, "file cut off, playing its HLS playlist");
        // The same sound as the AAC file, so that is what this reports as playing.
        let aac = streaming.adaptive_formats.iter().find(|f| f.itag == 140).unwrap_or(format);
        let ping = main_resp
            .as_ref()
            .and_then(|r| playback_ping(r, MAIN_CLIENT))
            .or_else(|| playback_ping(resp, key));
        Some(self.build(
            video_id,
            Some(aac),
            url.to_owned(),
            streaming.expires_in_seconds?,
            key,
            loudness,
            main_resp,
            ping,
            headers,
        ))
    }

    /// YouTube refused an anonymous request sent as `sent_as`. It judges the address and the
    /// visitorData apart, so change one of the two (`address`: unless it can't be the reason).
    /// `true`: anonymous requests go out as somebody else now, ask again.
    async fn change_asker(&self, sent_as: &SentAs, address: bool) -> bool {
        // One at a time: of songs refused together the first changes it, the others ask again.
        let mut refreshes = self.visitor_refreshes.lock().await;
        let (ipv4, visitor) = sent_as;
        let now_visitor = self.it.anon_visitor_data().or_else(|| self.it.visitor_data());
        if now_visitor != *visitor || (address && !ipv4 && self.it.address_refused(false)) {
            return true;
        }
        // IPv4 is what a refused IPv6 address was left for: back there only as the last thing.
        self.refresh_anon_visitor(&mut refreshes).await || (address && self.it.address_refused(*ipv4))
    }

    /// Fetch the anonymous clients a fresh anonymous visitorData (one `sw.js_data` GET, rationed:
    /// [`VISITOR_REFRESH_EVERY`]). `true` when the caller should ask again with it.
    async fn refresh_anon_visitor(&self, refreshes: &mut Vec<Instant>) -> bool {
        refreshes.retain(|t| t.elapsed() < VISITOR_REFRESH_EVERY);
        if refreshes.len() >= VISITOR_REFRESHES {
            return false;
        }
        match self.it.fetch_visitor_data().await {
            Ok(vd) => {
                refreshes.push(Instant::now());
                tracing::warn!("anonymous client refused: retrying with a fresh visitorData");
                self.it.set_anon_visitor_data(Some(vd));
                true
            }
            Err(e) => {
                tracing::warn!(error = %e, "anonymous client refused; no fresh visitorData");
                false
            }
        }
    }

    /// A video-only stream URL for `video_id`, for the player view's music-video mode (plan 031).
    ///
    /// Deliberately not part of [`resolve`](Self::resolve): this runs only while someone is looking
    /// at the player view with video on, and it must never be able to make audio slower or less
    /// reliable. A `None` here just means the view keeps the artwork.
    ///
    /// WEB_REMIX first. It carries the session's PoToken, visitor data and login, so it passes the
    /// bot check that turns VISIONOS away from a flagged IP: on 2026-09-30 VISIONOS answered "Sign
    /// in to confirm you're not a bot" for every video while WEB_REMIX kept resolving the audio of
    /// the same ids. VISIONOS is the fallback, and goes first for a track whose picture already
    /// failed ([`mark_video_failed`](Self::mark_video_failed)).
    pub async fn resolve_video(
        &self,
        video_id: &str,
        max_height: i32,
        disabled: &HashSet<String>,
    ) -> Option<String> {
        let failed =
            self.video_failed.lock().is_ok_and(|m| blacklist_blocks(&m, video_id, Instant::now()));
        let order = if failed { ["VISIONOS", MAIN_CLIENT] } else { [MAIN_CLIENT, "VISIONOS"] };
        for key in order {
            // The "stream clients" setting covers this path too. It used to be read only by
            // `resolve`, so a user who turned a client off still got it here, which is both a
            // setting that does not do what it says and a client they had a reason to refuse.
            if disabled.contains(key) {
                continue;
            }
            let url = if key == MAIN_CLIENT {
                self.web_remix_video(video_id, max_height).await
            } else {
                self.direct_video(key, video_id, max_height).await
            };
            if let Some(url) = url {
                tracing::debug!(video_id, client = key, "video: resolved");
                return Some(url);
            }
        }
        tracing::debug!(video_id, "video: no usable format");
        None
    }

    /// Keep a music video's WEB_REMIX reply for [`resolve_video`](Self::resolve_video).
    fn keep_video_reply(&self, video_id: &str, resp: &PlayerResponse) {
        let is_video = resp.video_details.as_ref().and_then(|v| v.is_music_video());
        let Some(sd) = resp.streaming_data.as_ref().filter(|_| is_video == Some(true)) else {
            return;
        };
        let Some(secs) = sd.expires_in_seconds.and_then(|s| u64::try_from(s).ok()) else { return };
        let Ok(mut kept) = self.video_replies.lock() else { return };
        if kept.len() >= 8 {
            kept.clear();
        }
        kept.insert(video_id.to_owned(), (Instant::now() + Duration::from_secs(secs), sd.clone()));
    }

    /// The picture from WEB_REMIX: the reply `resolve` kept when there is one, else a `/player` of
    /// its own. Its URL gets everything the audio's gets (decipher, `n`, `&pot=`) and the same tail
    /// probe, because googlevideo caps some WEB_REMIX URLs at their first ~768 KiB
    /// (`validate_stream`). The probe sends no headers since neither proxy does, and googlevideo
    /// was measured to serve these URLs without a User-Agent or cookie.
    async fn web_remix_video(&self, video_id: &str, max_height: i32) -> Option<String> {
        let client = self.clients.get(MAIN_CLIENT)?;
        let visitor = self.it.visitor_data();
        let kept = self.video_replies.lock().ok().and_then(|mut m| m.remove(video_id));
        let sd = match kept.filter(|(until, _)| *until > Instant::now()) {
            Some((_, sd)) => sd,
            None => {
                let sts = self.cipher.signature_timestamp().await;
                let pot = match &visitor {
                    Some(vd) => self.potoken.get_session_po_token(vd).await,
                    None => None,
                };
                let resp =
                    self.it.player(client, video_id, None, sts, pot.as_deref()).await.ok()?;
                if !resp.playability_status.is_ok() {
                    crate::import::note_playability(resp.playability_status.reason.as_deref());
                    tracing::debug!(video_id, status = %resp.playability_status.status, "video: WEB_REMIX not OK");
                    return None;
                }
                resp.streaming_data?
            }
        };
        let format = find_video_format(&sd, max_height)?;
        let url = self.find_url(format, video_id).await?;
        let url = self.sign(url, Some(client), video_id, visitor.as_deref()).await;
        if self.validate_stream(&url, &HashMap::new(), content_length(format)).await.is_err() {
            tracing::debug!(video_id, itag = format.itag, "video: WEB_REMIX URL refused");
            return None;
        }
        Some(url)
    }

    /// The picture from a direct-URL client (VISIONOS): nothing to decipher or sign.
    ///
    /// Not ANDROID_VR: its video URLs are capped at the first mebibyte like its audio ones (issue
    /// #292), so it could only ever hand the view a stream that dies mid-clip.
    async fn direct_video(&self, key: &str, video_id: &str, max_height: i32) -> Option<String> {
        let client = self.clients.get(key)?;
        let resp = match self.it.player(client, video_id, None, None, None).await {
            Ok(r) => r,
            Err(e) => {
                tracing::debug!(video_id, client = key, error = %e, "video: /player failed");
                return None;
            }
        };
        if !resp.playability_status.is_ok() {
            crate::import::note_playability(resp.playability_status.reason.as_deref());
            tracing::debug!(
                video_id,
                client = key,
                reason = resp.playability_status.reason.as_deref().unwrap_or(""),
                "video: not OK"
            );
            return None;
        }
        let sd = resp.streaming_data.as_ref()?;
        find_video_format(sd, max_height).and_then(|f| f.direct_url()).map(str::to_owned)
    }

    /// `n`-transform, then `&pot=` for a PoToken client (context/05, 06), minted for `pot_for`: the
    /// videoId, or an anonymous client's visitorData. A step that fails leaves the URL as it was, so
    /// playback still tries it.
    async fn sign(
        &self,
        url: String,
        client: Option<&YouTubeClient>,
        pot_for: &str,
        visitor: Option<&str>,
    ) -> String {
        let mut url = self.cipher.transform_n_param_in_url(&url).await;
        if client.is_some_and(|c| c.use_web_po_tokens) {
            if let Some(vd) = visitor {
                if let Some(pot) = self.potoken.get_streaming_po_token(pot_for, vd).await {
                    url = with_pot(&url, &pot);
                }
            }
        }
        url
    }

    /// A format's playable URL: direct, else deciphered from its `signatureCipher`. context/05.
    async fn find_url(&self, format: &Format, video_id: &str) -> Option<String> {
        if let Some(u) = format.direct_url() {
            return Some(u.to_owned());
        }
        let cipher = format.cipher_string()?;
        self.cipher.deobfuscate_stream_url(cipher, video_id).await
    }

    /// Will googlevideo serve this URL, all the way to the end? (context/06 §validateStatus.)
    ///
    /// Probe shape, not just probe headers. mpv never opens a googlevideo URL directly any more:
    /// `state::mpv_stream_url` hands it a loopback URL and `audioproxy` fetches bounded ranges
    /// upstream, so a bounded range is the request this has to predict.
    ///
    /// And the range is the last 256 bytes, because that is the one question that separates a
    /// capped URL from a healthy one. Since 2026 googlevideo answers only the first mebibyte of
    /// some URLs (rustypipe's, ANDROID_VR's): measured 2026-09-22, a range ending inside that
    /// window returns 206 and every range ending past it returns 403, on every video tried and at
    /// any chunk size. HEAD and an opening range both pass, and mpv was handed a stream that
    /// delivered no bytes and blamed the audio format (issue #292). The unranged HEAD this replaced
    /// also caught capped direct-client URLs, but only as an accident of what the CDN refused that
    /// month (KNOWN-ISSUES KI-11/KI-12).
    ///
    /// `headers` is what `build` will hand mpv, so the probe carries exactly what the real fetch
    /// will (issue #71). Falls back to a HEAD when there is no length to aim at: an RSS-feed
    /// podcast's enclosure is not on googlevideo, reports `contentLength: "0"`, and may not honour
    /// ranges at all (#294). Success = 2xx; the error is the status (or the transport error) for
    /// the failure log.
    async fn validate_stream(
        &self,
        url: &str,
        headers: &HashMap<String, String>,
        content_length: Option<u64>,
    ) -> Result<(), String> {
        let req = match content_length.filter(|n| *n > 0).filter(|_| is_youtube_stream(url)) {
            Some(len) => crate::http::client_for(url)
                .get(url)
                .header("Range", format!("bytes={}-{}", len.saturating_sub(256), len - 1))
                .header("Accept-Encoding", "identity"),
            None => crate::http::client_for(url).head(url),
        };
        // The 10s budget is a property of this one probe, not of the app's HTTP.
        let mut req = req.timeout(Duration::from_secs(10));
        for (k, v) in headers {
            req = req.header(k, v);
        }
        match req.send().await {
            Ok(r) if r.status().is_success() => Ok(()),
            Ok(r) => Err(format!("HTTP {}", r.status().as_u16())),
            Err(e) if e.is_timeout() => Err("timed out".to_owned()),
            Err(e) => Err(format!("failed: {e}")),
        }
    }

    /// A live playlist is text with no length, so the ranged probe above has nothing to ask for:
    /// a plain GET within the same budget says whether the manifest host honours this client, and
    /// its body is what the rendition is picked from. `None` on any error.
    async fn fetch_manifest(&self, url: &str, headers: &HashMap<String, String>) -> Option<String> {
        let mut req = crate::http::client_for(url).get(url).timeout(Duration::from_secs(10));
        for (k, v) in headers {
            req = req.header(k, v);
        }
        let r = req.send().await.ok().filter(|r| r.status().is_success())?;
        r.text().await.ok()
    }

    /// A cipher client's stream was refused, so its config may be stale. Heal off the hot path so
    /// it never blocks falling through (context/06 §7). If the heal changes the config table,
    /// clear the WEB_REMIX failure memory (context/06 §2).
    fn self_heal(&self) {
        if !claim_heal() {
            tracing::debug!("self-heal ran recently, not repeating it");
            return;
        }
        let cipher = self.cipher.clone();
        let potoken = self.potoken.clone();
        let failed = self.web_remix_failed.clone();
        crate::rt::spawn(async move {
            // The session PoToken now outlives the process, so a rejected web stream is the only
            // signal left that Google stopped honouring it early. Drop it here rather than replay
            // it for the rest of its nominal 12 hours.
            potoken.invalidate_session_token().await;
            if cipher.on_stream_rejected().await {
                failed.lock().await.clear();
            }
        });
    }

    /// [`stream_headers`] for a client registry key. `pub(crate)` because a cache hit skips the
    /// resolve and has to rebuild the same headers from the client it recorded.
    pub fn headers_for(&self, client: &str, is_upload: bool) -> HashMap<String, String> {
        stream_headers(
            self.clients.get(client).map(|c| c.user_agent.clone()),
            self.it.cookie(),
            is_upload,
        )
    }

    #[allow(clippy::too_many_arguments)]
    fn build(
        &self,
        video_id: &str,
        format: Option<&Format>,
        url: String,
        expires: i64,
        client: &str,
        loudness: Option<f64>,
        main_resp: &Option<PlayerResponse>,
        ping: Option<PlaybackPing>,
        headers: HashMap<String, String>,
    ) -> PlaybackData {
        let vd = main_resp.as_ref().and_then(|r| r.video_details.as_ref());
        let video_type = vd.and_then(|v| v.music_video_type.as_deref());
        let live = format.is_none();
        let itag = format.map_or(0, |f| f.itag as i64);
        tracing::info!(video_id, client, itag, live, video_type, "resolved stream");
        PlaybackData {
            video_id: video_id.to_owned(),
            stream_url: url,
            itag,
            headers,
            expires_in_seconds: expires,
            loudness_db: format.and_then(|f| f.loudness_db).or(loudness),
            playback_ping: ping,
            title: vd.and_then(|v| v.title.clone()),
            artists: vd.and_then(|v| v.author.clone()),
            duration: if live { None } else { vd.and_then(|v| v.length_seconds.clone()) },
            thumbnail: main_resp.as_ref().and_then(best_thumbnail),
            is_video: vd.and_then(|v| v.is_music_video()),
            is_episode: vd.and_then(|v| v.is_podcast_episode()),
            live,
            stream_client: client.to_owned(),
        }
    }
}

/// `SPOTLESS_REFUSE=id,id` in a debug build: YouTube cuts every link of these songs short, the way
/// it does for some listeners and never on the machine that has to look into it, and refuses their
/// playlists as well. `SPOTLESS_CUT`: only the files.
#[cfg(debug_assertions)]
fn refused_for_test(which: &str, video_id: &str) -> bool {
    std::env::var(which).is_ok_and(|ids| ids.split(',').any(|id| id == video_id))
}

/// A format's byte length, when it reported one. `"0"` (an RSS-feed enclosure, #294) reads as
/// absent, because a zero-length file has no tail to probe.
fn content_length(f: &Format) -> Option<u64> {
    f.content_length.as_deref()?.parse::<u64>().ok().filter(|n| *n > 0)
}

/// True for a URL served by YouTube's own stream CDN. Everything else (an RSS-feed podcast's
/// enclosure, #294) gets no n-transform, no PoToken and no chunking proxy.
///
/// **Two hosts, not one.** Ordinary tracks come back on `*.googlevideo.com`, but one of the user's
/// own uploads is served from `*.c.youtube.com` (measured on a 0.8.2 report, issue #308). Matching
/// only the first host meant an upload's URL was handed to mpv unsigned: no `n`-transform and no
/// `&pot=`, which googlevideo answers with 403, and mpv opened it directly because the chunking
/// proxy skipped it too. Uploads have no anonymous client behind them, so that was every upload.
pub fn is_youtube_stream(url: &str) -> bool {
    reqwest::Url::parse(url)
        .ok()
        .and_then(|u| {
            u.host_str().map(|h| h.ends_with(".googlevideo.com") || h.ends_with(".c.youtube.com"))
        })
        .unwrap_or(false)
}

/// `pot` where googlevideo reads it: a query parameter on a file URL, a path segment on a live HLS
/// playlist, ahead of its `/playlist/index.m3u8` tail. That is where yt-dlp puts it, and the
/// segment URLs in the playlist it gets back carry it on their own (#424).
fn with_pot(url: &str, pot: &str) -> String {
    if url.contains("/api/manifest/") {
        let at = ["/playlist/index.m3u8", "/file/index.m3u8", "?"]
            .iter()
            .find_map(|tail| url.find(tail))
            .unwrap_or(url.len());
        return format!("{}/pot/{pot}{}", url[..at].trim_end_matches('/'), &url[at..]);
    }
    let sep = if url.contains('?') { '&' } else { '?' };
    format!("{url}{sep}pot={}", urlencoding::encode(pot))
}

/// The headers mpv (and the validating HEAD) must send for one stream.
///
/// A privately-owned track's stream URL (`c.youtube.com`, #308) is only served to the session
/// that owns it, so an upload's GET has to carry the cookie. Uploads only: this is the hot path
/// and there is no evidence an ordinary stream wants one. Issue #71.
///
/// mpv's header properties are global (crates/player: `http-header-fields`), so a track appended
/// for gapless playback inherits whatever the current one set. Same host either way, so it is
/// harmless, but it means the cookie can outlive the upload that needed it.
fn stream_headers(
    ua: Option<String>,
    cookie: Option<String>,
    is_upload: bool,
) -> HashMap<String, String> {
    let mut headers = HashMap::new();
    if let Some(ua) = ua {
        headers.insert("User-Agent".to_owned(), ua);
    }
    if is_upload {
        if let Some(cookie) = cookie {
            headers.insert("Cookie".to_owned(), cookie);
        }
    }
    headers
}

/// The error for a track nothing could stream. Signing in is a real fix when YouTube asked for an
/// account and there is no session, and useless noise otherwise (issue #292).
/// When no response came back at all (`reached` false), we never learned anything about this video.
/// `verdict`: some client said something about this video itself (see [`is_verdict`]); without
/// one, YouTube refused us, not the track, and the answer is [`ResolveError::Refused`].
fn nothing_played(
    video_id: &str,
    logged_in: bool,
    login_wanted: bool,
    reached: bool,
    verdict: bool,
) -> ResolveError {
    if !reached {
        return ResolveError::Unreachable(video_id.to_owned());
    }
    if login_wanted && !logged_in {
        ResolveError::SignInRequired(video_id.to_owned())
    } else if verdict {
        ResolveError::AllClientsFailed(video_id.to_owned())
    } else {
        ResolveError::Refused(video_id.to_owned())
    }
}

/// rustypipe's own playability answer about the video, bot checks excepted.
fn rustypipe_verdict(e: &rustypipe_fallback::FallbackError) -> bool {
    use rustypipe_fallback::FallbackError as F;
    match e {
        F::AgeRestricted => true,
        F::Unavailable(msg) => !crate::import::is_bot_check(msg),
        F::NoAudio | F::RustyPipe(_) => false,
    }
}

/// Did rustypipe hit YouTube's bot check (which asks the user to sign in)?
fn rustypipe_wants_login(e: &rustypipe_fallback::FallbackError) -> bool {
    matches!(
        e,
        rustypipe_fallback::FallbackError::Unavailable(msg) if crate::import::is_bot_check(msg)
    )
}

fn is_high(f: &Format) -> bool {
    f.audio_quality.as_deref() == Some("AUDIO_QUALITY_HIGH")
}

/// Better-than comparison for the HIGH two-pass (context/06 §isBetter): quality rank, then audio
/// channels, then codec (opus > mp4a), then bitrate.
fn better(a: &Format, b: Option<&Format>) -> bool {
    let Some(b) = b else { return true };
    let rank = |f: &Format| match f.audio_quality.as_deref() {
        Some("AUDIO_QUALITY_HIGH") => 3,
        Some("AUDIO_QUALITY_MEDIUM") => 2,
        Some("AUDIO_QUALITY_LOW") => 1,
        _ => 0u8,
    };
    let codec = |f: &Format| {
        if f.mime_type.contains("opus") {
            2
        } else if f.mime_type.contains("mp4a") {
            1
        } else {
            0u8
        }
    };
    (rank(a), a.audio_channels.unwrap_or(2), codec(a), a.bitrate)
        > (rank(b), b.audio_channels.unwrap_or(2), codec(b), b.bitrate)
}

fn main_loudness(resp: &PlayerResponse) -> Option<f64> {
    resp.player_config.as_ref().and_then(|c| c.audio_config.as_ref()).and_then(|a| a.loudness_db)
}

fn playback_ping(resp: &PlayerResponse, client: &str) -> Option<PlaybackPing> {
    let url = resp
        .playback_tracking
        .as_ref()
        .and_then(|t| t.videostats_playback_url.as_ref())
        .and_then(|b| b.base_url.clone())?;
    Some(PlaybackPing { url, client: client.to_owned() })
}

fn best_thumbnail(resp: &PlayerResponse) -> Option<String> {
    resp.video_details
        .as_ref()
        .and_then(|v| v.thumbnail.as_ref())
        .and_then(|t| t.thumbnails.last())
        .map(|t| t.url.clone())
}

#[cfg(test)]
mod tests {
    use super::{
        blacklist_blocks, blacklist_insert, claim_heal, content_length, is_youtube_stream,
        nothing_played, stream_headers, with_pot, ResolveError, WEB_REMIX_BLACKLIST_TTL,
    };
    use std::collections::HashMap;
    use std::time::{Duration, Instant};

    // An RSS-feed podcast streams from the feed's own host (#294), which gets no PoToken. One of
    // the user's own uploads streams from `c.youtube.com` (#308), which needs everything a
    // googlevideo URL needs: miss it and the URL reaches mpv unsigned and 403s.
    #[test]
    fn both_of_youtubes_stream_hosts_count_and_nothing_else_does() {
        assert!(is_youtube_stream("https://rr5---sn-abc.googlevideo.com/videoplayback?n=x"));
        assert!(is_youtube_stream("https://rr2---sn-2onja5-5i.c.youtube.com/videoplayback?n=x"));
        assert!(!is_youtube_stream("https://www.podtrac.com/pts/redirect.mp3/x.mp3"));
        assert!(!is_youtube_stream("https://evil.com/googlevideo.com/videoplayback"));
        assert!(!is_youtube_stream("https://evil.com/rr2---sn-x.c.youtube.com/videoplayback"));
        assert!(!is_youtube_stream("https://www.youtube.com/watch?v=x"));
        assert!(!is_youtube_stream("/home/me/song.flac"));
    }

    #[test]
    fn the_web_remix_bar_expires_and_stays_bounded() {
        let now = Instant::now();
        let mut map = HashMap::new();

        blacklist_insert(&mut map, "fresh", now);
        assert!(blacklist_blocks(&map, "fresh", now), "a fresh failure bars WEB_REMIX");
        assert!(!blacklist_blocks(&map, "never-failed", now));

        // Past the TTL the entry reads as absent, so the track gets its best client back.
        let later = now + WEB_REMIX_BLACKLIST_TTL + Duration::from_secs(1);
        assert!(!blacklist_blocks(&map, "fresh", later));

        // And inserting at that point drops it, so the map cannot grow across a long session.
        blacklist_insert(&mut map, "other", later);
        assert_eq!(map.len(), 1);
        assert!(map.contains_key("other"));
    }

    /// The HEAD probe and mpv share this, so what it returns has to be identical for both callers
    /// (that mismatch is issue #71): the cookie rides along for an upload and for nothing else.
    #[test]
    fn the_pot_goes_in_a_playlist_path_and_a_file_query() {
        let m = "https://manifest.googlevideo.com/api/manifest/hls_variant/ei/E/n/X/playlist/index.m3u8";
        assert_eq!(
            with_pot(m, "T-k_n"),
            "https://manifest.googlevideo.com/api/manifest/hls_variant/ei/E/n/X/pot/T-k_n/playlist/index.m3u8"
        );
        assert_eq!(
            with_pot("https://manifest.googlevideo.com/api/manifest/hls_variant/ei/E/", "T"),
            "https://manifest.googlevideo.com/api/manifest/hls_variant/ei/E/pot/T"
        );
        assert_eq!(
            with_pot("https://r1.googlevideo.com/videoplayback?a=1", "T="),
            "https://r1.googlevideo.com/videoplayback?a=1&pot=T%3D"
        );
    }

    #[test]
    fn only_an_upload_carries_the_cookie() {
        let ua = || Some("UA/1".to_owned());
        let cookie = || Some("SAPISID=secret".to_owned());

        let up = stream_headers(ua(), cookie(), true);
        assert_eq!(up.get("User-Agent").map(String::as_str), Some("UA/1"));
        assert_eq!(up.get("Cookie").map(String::as_str), Some("SAPISID=secret"));

        let ordinary = stream_headers(ua(), cookie(), false);
        assert_eq!(ordinary.get("User-Agent").map(String::as_str), Some("UA/1"));
        assert!(!ordinary.contains_key("Cookie"), "an ordinary stream must not send the cookie");

        // Signed out: an upload cannot play at all, but it must not produce a bogus header.
        assert!(!stream_headers(ua(), None, true).contains_key("Cookie"));
    }

    /// Silence outranks a half-heard verdict: with nothing reached, even a `LOGIN_REQUIRED` seen
    /// earlier must not turn an outage into "sign in".
    #[test]
    fn nothing_played_prefers_unreachable_over_a_verdict() {
        for (logged_in, login_wanted) in
            [(false, true), (false, false), (true, true), (true, false)]
        {
            assert!(
                matches!(
                    nothing_played("v", logged_in, login_wanted, false, true),
                    ResolveError::Unreachable(_)
                ),
                "an outage must never read as a verdict on the track"
            );
        }
    }

    /// The regression guard for issue #292's fix, once YouTube did answer about the video.
    #[test]
    fn nothing_played_keeps_its_old_answers_when_youtube_answered() {
        assert!(matches!(
            nothing_played("v", false, true, true, true),
            ResolveError::SignInRequired(_)
        ));
        for (logged_in, login_wanted) in [(false, false), (true, true), (true, false)] {
            assert!(matches!(
                nothing_played("v", logged_in, login_wanted, true, true),
                ResolveError::AllClientsFailed(_)
            ));
        }
    }

    /// The iPhone's skip storm: every client answered, none about the video (VISIONOS bot-checked,
    /// WEB_REMIX tokenless, rustypipe's visitor-data panic). That is a refusal, not "unavailable".
    #[test]
    fn an_answer_with_no_verdict_on_the_video_is_a_refusal() {
        for logged_in in [true, false] {
            let e = nothing_played("v", logged_in, false, true, false);
            assert!(matches!(e, ResolveError::Refused(_)), "{e:?}");
            assert!(e.affects_every_track() && e.is_transient());
            assert_eq!(e.to_string(), super::REFUSED_MESSAGE);
        }
    }

    #[test]
    fn only_a_per_video_answer_is_a_verdict() {
        let p = |status: &str, reason: &str| innertube::models::player::PlayabilityStatus {
            status: status.into(),
            reason: Some(reason.into()),
        };
        assert!(super::is_verdict(&p("ERROR", "Video unavailable")));
        assert!(super::is_verdict(&p("UNPLAYABLE", "This video is not available in your country")));
        assert!(super::is_verdict(&p("LOGIN_REQUIRED", "Sign in to confirm your age")));
        assert!(!super::is_verdict(&p("UNPLAYABLE", "Sign in to confirm you\u{2019}re not a bot")));
        assert!(!super::is_verdict(&p("UNPLAYABLE", "Log in om te bevestigen dat je geen bot bent")));
        assert!(!super::is_verdict(&p("OK", "")));

        use super::rustypipe_fallback::FallbackError as F;
        assert!(super::rustypipe_verdict(&F::Unavailable("Video unavailable".into())));
        assert!(super::rustypipe_verdict(&F::AgeRestricted));
        assert!(!super::rustypipe_verdict(&F::Unavailable("Sign in to confirm you're not a bot".into())));
        assert!(!super::rustypipe_verdict(&F::RustyPipe(
            "panicked: Could not find visitor data on html page".into()
        )));
    }

    #[test]
    fn only_the_systemic_errors_affect_every_track() {
        let v = || "v".to_owned();
        assert!(
            ResolveError::Unreachable(v()).affects_every_track(),
            "an outage would walk the queue and delete rows"
        );
        assert!(
            ResolveError::SignInRequired(v()).affects_every_track(),
            "every anonymous track fails the same way until the user signs in"
        );
        assert!(
            !ResolveError::AllClientsFailed(v()).affects_every_track(),
            "an unavailable video must still be skipped, or the queue stalls on it"
        );
        assert!(
            !ResolveError::UploadUnavailable(v()).affects_every_track(),
            "a mixed queue must skip past a failed upload to the ordinary tracks"
        );
        assert!(
            !ResolveError::LocalMissing(v()).affects_every_track(),
            "a deleted local file must keep leaving the queue"
        );
    }

    #[test]
    fn content_length_reads_only_a_real_length() {
        let fmt = |len: &str| -> super::Format {
            let mut v = serde_json::json!({ "itag": 251, "mimeType": "audio/webm" });
            if !len.is_empty() {
                v["contentLength"] = len.into();
            }
            serde_json::from_value(v).unwrap()
        };
        assert_eq!(content_length(&fmt("4194304")), Some(4194304));
        assert_eq!(
            content_length(&fmt("0")),
            None,
            "a zero-length enclosure has no tail to probe, so it must fall back to the HEAD"
        );
        assert_eq!(content_length(&fmt("")), None);
        assert_eq!(content_length(&fmt("not a number")), None);
    }

    #[test]
    fn claim_heal_allows_one_and_then_holds_the_door() {
        assert!(claim_heal());
        assert!(
            !claim_heal(),
            "a burst of identical probe failures must cost one heal, not one heal per track"
        );
    }
}

#[cfg(test)]
mod refused_rules;

#[cfg(test)]
mod cut_off_tests;
