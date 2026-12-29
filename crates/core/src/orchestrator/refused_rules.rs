//! Rules for what Spotless does when YouTube refuses: which answers mean "sign in", which error
//! the listener gets, which clients are asked, what the message says, and where cookies go.
//! The `e2e_` tests run the whole `resolve` against a local stand-in for YouTube with every other
//! address sent to a local proxy that refuses it, so nothing leaves the machine. They set the
//! process's proxy variables, so they are ignored by default:
//! `cargo test -p encore-core --lib refused_rules::e2e_ -- --ignored`

use super::*;
use innertube::models::player::PlayabilityStatus;
use innertube::Session;
use serde_json::{json, Value};
use std::io::{BufRead, BufReader, Read, Write};
use std::net::TcpListener;
use std::sync::OnceLock;

struct Rng(u64);
impl Rng {
    fn new() -> Self {
        Rng(20261223)
    }
    fn next(&mut self, n: usize) -> usize {
        self.0 = self.0.wrapping_mul(6364136223846793005).wrapping_add(1442695040888963407);
        ((self.0 >> 33) as usize) % n
    }
    fn pick<'a>(&mut self, xs: &[&'a str]) -> &'a str {
        xs[self.next(xs.len())]
    }
}

/// Words the app knows as a bot check, in the casings YouTube could send.
const BOT_WORDS: [&str; 13] = [
    "bot", "Bot", "BOT", "bots", "Bots", "robot", "Robot", "ROBOT", "robô", "ROBÔ", "робот", "Робот",
    "РОБОТ",
];
/// Words that only look like one.
const OTHER_WORDS: [&str; 18] = [
    "bottom", "both", "about", "sabot", "robotics", "bottle", "botany", "robust", "Sign", "in",
    "to", "confirm", "your", "age", "video", "unavailable", "country", "работа",
];

/// A generated reason and whether it holds a bot-check word.
fn reason(rng: &mut Rng) -> (String, bool) {
    let mut words: Vec<&str> = (0..rng.next(8)).map(|_| rng.pick(&OTHER_WORDS)).collect();
    let bot = rng.next(2) == 0;
    if bot {
        let at = rng.next(words.len() + 1);
        words.insert(at, rng.pick(&BOT_WORDS));
    }
    let mut text = String::new();
    for w in words {
        text.push_str(w);
        text.push_str(rng.pick(&[" ", ", ", ". ", "! ", " - ", "’ ", "\u{a0}", "? "]));
    }
    (text, bot)
}

const REAL_BOT_CHECKS: [&str; 5] = [
    "Sign in to confirm you’re not a bot",
    "Inicia sesión para confirmar que no eres un bot",
    "Connectez-vous pour confirmer que vous n'êtes pas un robot",
    "Faça login para confirmar que você não é um robô",
    "Войдите в аккаунт и подтвердите, что вы не робот",
];

fn status(status: &str, reason: Option<&str>) -> PlayabilityStatus {
    serde_json::from_value(json!({ "status": status, "reason": reason })).unwrap()
}

const STATUSES: [&str; 10] = [
    "OK",
    "LOGIN_REQUIRED",
    "UNPLAYABLE",
    "ERROR",
    "AGE_CHECK_REQUIRED",
    "AGE_VERIFICATION_REQUIRED",
    "CONTENT_CHECK_REQUIRED",
    "LIVE_STREAM_OFFLINE",
    "login_required",
    "",
];

#[test]
fn c1_an_answer_asks_for_an_account_exactly_on_login_required_or_a_bot_check() {
    let mut rng = Rng::new();
    for _ in 0..20_000 {
        let s = rng.pick(&STATUSES);
        let (text, bot) = reason(&mut rng);
        let given = (rng.next(8) != 0).then_some(text.as_str());
        let want = s == "LOGIN_REQUIRED" || (s != "OK" && given.is_some() && bot);
        assert_eq!(asks_for_login(&status(s, given)), want, "{s} {given:?}");
    }
    for r in REAL_BOT_CHECKS {
        assert!(asks_for_login(&status("UNPLAYABLE", Some(r))), "{r}");
        assert!(!asks_for_login(&status("OK", Some(r))), "OK {r}");
    }
}

#[test]
fn c1_the_backup_resolvers_unavailable_text_follows_the_same_rule() {
    use rustypipe_fallback::FallbackError as F;
    let mut rng = Rng::new();
    for _ in 0..20_000 {
        let (text, bot) = reason(&mut rng);
        assert_eq!(rustypipe_wants_login(&F::Unavailable(text.clone())), bot, "{text:?}");
        assert!(!rustypipe_wants_login(&F::RustyPipe(text.clone())), "not an answer: {text:?}");
    }
    for r in REAL_BOT_CHECKS {
        assert!(rustypipe_wants_login(&F::Unavailable(r.to_owned())), "{r}");
    }
    assert!(!rustypipe_wants_login(&F::AgeRestricted));
    assert!(!rustypipe_wants_login(&F::NoAudio));
}

#[test]
fn c2_who_gets_sign_in_required_and_unreachable() {
    let mut rng = Rng::new();
    for bits in 0..16u8 {
        let [logged_in, wanted, reached, verdict] = [0, 1, 2, 3].map(|i| bits & (1 << i) != 0);
        let id = format!("id{}", rng.next(1_000_000));
        let got = nothing_played(&id, logged_in, wanted, reached, verdict);
        let case = format!("in={logged_in} wanted={wanted} reached={reached} verdict={verdict}");
        let sign_in = matches!(got, ResolveError::SignInRequired(_));
        if !reached {
            assert!(matches!(got, ResolveError::Unreachable(_)), "{case}: {got:?}");
        } else if !logged_in && wanted {
            assert!(sign_in, "{case}: {got:?}");
        } else {
            assert!(!sign_in, "{case}: {got:?}");
            assert!(!matches!(got, ResolveError::Unreachable(_)), "{case}: {got:?}");
        }
        if logged_in {
            assert!(!sign_in, "{case}");
        }
    }
}

#[test]
fn c3_tvhtml5_is_last_and_only_for_a_signed_in_non_upload() {
    for logged_in in [false, true] {
        for upload in [false, true] {
            let got = fallback_order(upload, logged_in);
            let mut unique = got.clone();
            unique.sort_unstable();
            unique.dedup();
            assert_eq!(unique.len(), got.len(), "a client twice: {got:?}");
            if upload {
                assert_eq!(got, ["TVHTML5", "WEB_CREATOR"], "logged_in={logged_in}");
                continue;
            }
            let mut want = vec!["VISIONOS", "IOS_PRODUCER", "TVHTML5_SIMPLY"];
            if logged_in {
                want.push("TVHTML5");
            }
            assert_eq!(got, want, "logged_in={logged_in}");
        }
    }
}

#[test]
fn c4_the_two_messages_are_short_and_claim_no_bot_check_or_block() {
    let mut rng = Rng::new();
    for _ in 0..200 {
        let id = format!("Zq{}_{}", rng.next(1_000_000), rng.next(1000));
        for text in [
            ResolveError::SignInRequired(id.clone()).to_string(),
            ResolveError::Refused(id.clone()).to_string(),
            REFUSED_MESSAGE.to_owned(),
        ] {
            assert!(text.chars().count() <= 140, "{} chars: {text}", text.chars().count());
            assert!(!text.contains(&id), "{text}");
            let lower = text.to_lowercase();
            assert!(!crate::import::is_bot_check(&lower), "{text}");
            for claim in ["block", "captcha", "banned", "flagged", "not a robot"] {
                assert!(!lower.contains(claim), "{claim}: {text}");
            }
        }
    }
}

#[test]
fn c6_only_an_upload_stream_is_handed_the_cookie() {
    let cookie = Some("SAPISID=secret".to_owned());
    let headers = stream_headers(Some("ua".into()), cookie, false);
    assert!(!headers.keys().any(|k| k.eq_ignore_ascii_case("cookie")), "{headers:?}");
    for url in [innertube::transport::BASE_URL, innertube::transport::ORIGIN] {
        assert!(url.starts_with("https://music.youtube.com"), "{url}");
    }
}

// ── The whole resolve, against a local stand-in ─────────────────────────────────────────────

/// The live tests' JavaScript engine. Only Apple systems bring one; elsewhere the cipher is off.
fn live_js() -> Option<Arc<dyn crate::js::JsEngine>> {
    #[cfg(target_vendor = "apple")]
    return Some(Arc::new(crate::js::InProcEngine::jsc()));
    #[cfg(not(target_vendor = "apple"))]
    None
}

/// Every address that is not 127.0.0.1 goes to a proxy that writes it down and refuses it.
pub(super) fn offline() -> &'static std::sync::Mutex<Vec<String>> {
    static PROXY: OnceLock<std::sync::Mutex<Vec<String>>> = OnceLock::new();
    static STARTED: OnceLock<()> = OnceLock::new();
    let log = PROXY.get_or_init(Default::default);
    STARTED.get_or_init(|| {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let url = format!("http://{}", listener.local_addr().unwrap());
        for k in ["HTTPS_PROXY", "HTTP_PROXY", "ALL_PROXY", "https_proxy", "http_proxy", "all_proxy"]
        {
            std::env::set_var(k, &url);
        }
        std::env::set_var("NO_PROXY", "127.0.0.1,localhost");
        std::env::set_var("no_proxy", "127.0.0.1,localhost");
        std::thread::spawn(move || {
            for stream in listener.incoming() {
                let Ok(mut stream) = stream else { continue };
                let mut reader = BufReader::new(stream.try_clone().unwrap());
                let mut all = String::new();
                loop {
                    let mut line = String::new();
                    if reader.read_line(&mut line).unwrap_or(0) == 0 || line.trim().is_empty() {
                        break;
                    }
                    all.push_str(&line);
                }
                log.lock().unwrap().push(all);
                let _ = write!(stream, "HTTP/1.1 502 X\r\ncontent-length: 0\r\nconnection: close\r\n\r\n");
            }
        });
    });
    log
}

#[derive(Clone)]
struct Seen {
    line: String,
    client: String,
    cookie: Option<String>,
}

/// `answer(clientName)` is the `/player` reply; `None` hangs up without one. An `error.code` in it
/// is the reply's HTTP status, and `VISITOR` stands for the visitorData that asked: a link with
/// `/cut/visitor` in it, the first visitorData's, answers 403. `sw.js_data` has a fresh one.
fn stand_in(
    answer: impl Fn(&str, &str) -> Option<Value> + Send + 'static,
) -> (String, Arc<std::sync::Mutex<Vec<Seen>>>) {
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let origin = format!("http://{}", listener.local_addr().unwrap());
    let seen: Arc<std::sync::Mutex<Vec<Seen>>> = Default::default();
    let (log, here) = (seen.clone(), origin.clone());
    std::thread::spawn(move || {
        let mut fresh = 0;
        for stream in listener.incoming() {
            let Ok(mut stream) = stream else { continue };
            let mut reader = BufReader::new(stream.try_clone().unwrap());
            let mut line = String::new();
            let _ = reader.read_line(&mut line);
            let (mut len, mut cookie) = (0, None);
            loop {
                let mut h = String::new();
                if reader.read_line(&mut h).unwrap_or(0) == 0 || h.trim().is_empty() {
                    break;
                }
                if let Some((k, v)) = h.split_once(':') {
                    if k.eq_ignore_ascii_case("content-length") {
                        len = v.trim().parse().unwrap_or(0);
                    }
                    if k.eq_ignore_ascii_case("cookie") {
                        cookie = Some(v.trim().to_owned());
                    }
                }
            }
            let mut body = vec![0; len];
            let _ = reader.read_exact(&mut body);
            let body: Value = serde_json::from_slice(&body).unwrap_or(Value::Null);
            let client = body["context"]["client"]["clientName"].as_str().unwrap_or("").to_owned();
            let visitor = body["context"]["client"]["visitorData"].as_str().unwrap_or("").to_owned();
            log.lock().unwrap().push(Seen { line: line.clone(), client: client.clone(), cookie });
            let reply = if line.contains("/player") {
                answer(&client, &here)
            } else if line.contains("/sw.js_data") {
                fresh += 1;
                Some(json!([["x", null, [format!("Cgtfresh{fresh}")]]]))
            } else {
                Some(json!({}))
            };
            let Some(reply) = reply else { continue };
            let status = if line.contains("/cut/visitor ") { 403 } else { reply["error"]["code"].as_i64().unwrap_or(200) };
            let reply = reply.to_string().replace("VISITOR", &visitor);
            let _ = write!(
                stream,
                "HTTP/1.1 {status} X\r\ncontent-type: application/json\r\ncontent-length: {}\r\nconnection: close\r\n\r\n{reply}",
                reply.len()
            );
        }
    });
    (format!("{origin}/youtubei/v1/"), seen)
}

fn refusal(status: &str, reason: &str) -> Option<Value> {
    Some(json!({ "playabilityStatus": { "status": status, "reason": reason } }))
}

const COOKIE: &str = "SAPISID=fake-sapisid; SID=fake-sid";

fn resolve_against(
    signed_in: bool,
    answer: impl Fn(&str, &str) -> Option<Value> + Send + 'static,
) -> (Result<PlaybackData, ResolveError>, Vec<Seen>) {
    let (mut got, seen) = resolve_at_once(signed_in, 1, answer);
    (got.remove(0), seen)
}

/// `songs` different songs, resolved at the same time by one orchestrator.
fn resolve_at_once(
    signed_in: bool,
    songs: usize,
    answer: impl Fn(&str, &str) -> Option<Value> + Send + 'static,
) -> (Vec<Result<PlaybackData, ResolveError>>, Vec<Seen>) {
    let proxy = offline();
    let (base, seen) = stand_in(answer);
    static N: std::sync::atomic::AtomicUsize = std::sync::atomic::AtomicUsize::new(0);
    let n = N.fetch_add(1, std::sync::atomic::Ordering::SeqCst);
    let dir = std::env::temp_dir().join(format!("spotless-refused-{}-{n}", std::process::id()));
    std::fs::create_dir_all(&dir).unwrap();
    let session = Session {
        cookie: signed_in.then(|| COOKIE.to_owned()),
        visitor_data: Some("visitor".into()),
        ..Session::default()
    };
    let got = tokio::runtime::Builder::new_multi_thread().enable_all().build().unwrap().block_on(async {
        let it = InnerTube::new(session, None).unwrap();
        it.set_base_url(&base);
        let config = Arc::new(crate::cipher::PlayerConfigStore::new(&dir));
        let cipher = Arc::new(CipherDeobfuscator::new(None, &dir, config));
        let db = Arc::new(crate::db::Db::open(&dir.join("t.sqlite")).unwrap());
        let orch = Orchestrator::new(it, Clients::bundled(), cipher, Arc::new(PoTokenGenerator::new(db)));
        let none = HashSet::new();
        let ids: Vec<String> = (0..songs).map(|i| format!("vid123abcX{i}")).collect();
        futures_util::future::join_all(ids.iter().map(|id| orch.resolve(id, false, AudioQuality::Auto, &none))).await
    });
    let _ = std::fs::remove_dir_all(&dir);
    for request in proxy.lock().unwrap().iter() {
        assert!(!request.contains("fake-sapisid"), "cookie left for another address: {request}");
    }
    let seen = seen.lock().unwrap().clone();
    (got, seen)
}

fn clients(seen: &[Seen]) -> Vec<String> {
    seen.iter().filter(|s| s.line.contains("/player")).map(|s| s.client.clone()).collect()
}

#[test]
#[ignore]
fn e2e_c2_c3_signed_out_login_required_asks_to_sign_in_and_never_asks_tvhtml5() {
    let (got, seen) = resolve_against(false, |_, _| refusal("LOGIN_REQUIRED", "Please sign in"));
    assert!(matches!(got, Err(ResolveError::SignInRequired(_))), "{:?}", got.err());
    assert!(!clients(&seen).contains(&"TVHTML5".to_owned()), "{:?}", clients(&seen));
    assert!(seen.iter().all(|s| s.cookie.is_none()));
}

#[test]
#[ignore]
fn e2e_c1_c2_a_bot_check_from_the_main_client_alone_asks_to_sign_in() {
    for reason in REAL_BOT_CHECKS {
        let (got, _) = resolve_against(false, move |client, _| {
            if client == "WEB_REMIX" {
                refusal("UNPLAYABLE", reason)
            } else {
                refusal("ERROR", "Video unavailable")
            }
        });
        assert!(matches!(got, Err(ResolveError::SignInRequired(_))), "{reason}: {:?}", got.err());
    }
}

#[test]
#[ignore]
fn e2e_c1_c2_a_bot_check_from_a_fallback_client_alone_asks_to_sign_in() {
    let (got, _) = resolve_against(false, |client, _| {
        if client == "VISIONOS" {
            refusal("UNPLAYABLE", "Sign in to confirm you’re not a bot")
        } else {
            refusal("ERROR", "Video unavailable")
        }
    });
    assert!(matches!(got, Err(ResolveError::SignInRequired(_))), "{:?}", got.err());
}

#[test]
#[ignore]
fn e2e_c2_a_dead_video_does_not_ask_to_sign_in() {
    let (got, _) = resolve_against(false, |_, _| refusal("ERROR", "Video unavailable"));
    assert!(matches!(got, Err(ResolveError::AllClientsFailed(_))), "{:?}", got.err());
}

#[test]
#[ignore]
fn e2e_c2_c3_c6_signed_in_asks_tvhtml5_last_with_the_cookie_and_never_says_sign_in() {
    let (got, seen) = resolve_against(true, |_, _| {
        refusal("LOGIN_REQUIRED", "Sign in to confirm you’re not a bot")
    });
    let err = got.err().expect("nothing plays");
    assert!(!matches!(err, ResolveError::SignInRequired(_)), "{err:?}");
    assert_eq!(clients(&seen).last().map(String::as_str), Some("TVHTML5"), "{:?}", clients(&seen));
    assert_eq!(clients(&seen).iter().filter(|c| *c == "TVHTML5").count(), 1);
    let tv = seen.iter().find(|s| s.client == "TVHTML5").unwrap();
    assert_eq!(tv.cookie.as_deref(), Some(COOKIE));
}

#[test]
#[ignore]
fn e2e_c3_c6_a_song_tvhtml5_serves_plays_and_its_stream_gets_no_cookie() {
    let (got, seen) = resolve_against(true, |client, origin| {
        if client != "TVHTML5" {
            return refusal("LOGIN_REQUIRED", "Sign in to confirm you’re not a bot");
        }
        Some(json!({
            "playabilityStatus": { "status": "OK" },
            "streamingData": { "expiresInSeconds": "21540", "adaptiveFormats": [{
                "itag": 251, "url": format!("{origin}/stream"), "bitrate": 130000,
                "mimeType": "audio/webm; codecs=\"opus\"", "audioQuality": "AUDIO_QUALITY_MEDIUM",
                "contentLength": "1000"
            }] }
        }))
    });
    let data = got.unwrap_or_else(|e| panic!("TVHTML5 should play it: {e:?}"));
    assert_eq!(data.stream_client, "TVHTML5");
    assert!(!data.headers.keys().any(|k| k.eq_ignore_ascii_case("cookie")), "{:?}", data.headers);
    let probes: Vec<_> = seen.iter().filter(|s| s.line.contains("/stream")).collect();
    assert!(!probes.is_empty(), "the stream was checked");
    assert!(probes.iter().all(|s| s.cookie.is_none()), "the stream check carried the cookie");
}

#[test]
#[ignore]
fn e2e_c2_no_answer_at_all_is_unreachable_signed_in_or_out() {
    for signed_in in [false, true] {
        let (got, _) = resolve_against(signed_in, |_, _| None);
        assert!(matches!(got, Err(ResolveError::Unreachable(_))), "{signed_in}: {:?}", got.err());
    }
}

/// Audio at `path` of the stand-in.
fn plays(origin: &str, path: &str) -> Option<Value> {
    Some(json!({
        "playabilityStatus": { "status": "OK" },
        "streamingData": { "expiresInSeconds": "21540", "adaptiveFormats": [{
            "itag": 251, "url": format!("{origin}{path}"), "bitrate": 130000,
            "mimeType": "audio/webm; codecs=\"opus\"", "audioQuality": "AUDIO_QUALITY_MEDIUM",
            "contentLength": "1000"
        }] }
    }))
}

fn fresh_visitors(seen: &[Seen]) -> usize {
    seen.iter().filter(|s| s.line.contains("/sw.js_data")).count()
}

/// Links that answer 403 go with the visitorData that asked: the same client is asked again with a
/// fresh one, before any other client.
#[test]
#[ignore]
fn e2e_links_cut_short_play_with_a_fresh_visitor() {
    let (got, seen) = resolve_against(false, |client, origin| match client {
        "VISIONOS" => plays(origin, "/cut/VISITOR"),
        _ => refusal("UNPLAYABLE", "The page needs to be reloaded."),
    });
    let data = got.unwrap_or_else(|e| panic!("should play: {e:?}"));
    assert_eq!(data.stream_client, "VISIONOS");
    assert!(data.stream_url.ends_with("/cut/Cgtfresh1"), "{}", data.stream_url);
    assert_eq!(fresh_visitors(&seen), 1);
    assert_eq!(clients(&seen), ["WEB_REMIX", "VISIONOS", "VISIONOS"]);
}

/// The HTTP 400 some visitorData get for every song (no bot check, no playability at all).
#[test]
#[ignore]
fn e2e_a_visitor_answered_http_400_is_replaced() {
    let asked = std::sync::atomic::AtomicUsize::new(0);
    let (got, seen) = resolve_against(false, move |client, origin| match client {
        "VISIONOS" if asked.fetch_add(1, std::sync::atomic::Ordering::SeqCst) == 0 => {
            Some(json!({ "error": { "code": 400, "status": "FAILED_PRECONDITION" } }))
        }
        "VISIONOS" => plays(origin, "/stream"),
        _ => refusal("UNPLAYABLE", "The page needs to be reloaded."),
    });
    assert_eq!(got.unwrap_or_else(|e| panic!("should play: {e:?}")).stream_client, "VISIONOS");
    assert_eq!(fresh_visitors(&seen), 1);
}

/// A tap, its hint and the lookahead refused together: one fresh visitorData serves all three.
#[test]
#[ignore]
fn e2e_songs_refused_together_share_one_fresh_visitor() {
    let (got, seen) = resolve_at_once(false, 3, |client, origin| match client {
        "VISIONOS" => plays(origin, "/cut/VISITOR"),
        _ => refusal("UNPLAYABLE", "The page needs to be reloaded."),
    });
    for g in got {
        assert_eq!(g.unwrap_or_else(|e| panic!("should play: {e:?}")).stream_client, "VISIONOS");
    }
    assert_eq!(fresh_visitors(&seen), 1);
}

/// Refused whoever asks: a bounded number of requests, then the next clients, then the message.
#[test]
#[ignore]
fn e2e_refused_whoever_asks_is_bounded() {
    let (got, seen) = resolve_against(false, |_, _| {
        refusal("UNPLAYABLE", "Sign in to confirm you’re not a bot")
    });
    assert!(matches!(got, Err(ResolveError::SignInRequired(_))), "{:?}", got.err());
    let asked = |c: &str| clients(&seen).iter().filter(|x| *x == c).count();
    assert_eq!((asked("VISIONOS"), asked("IOS_PRODUCER")), (1 + SECOND_CHANCES, 1), "{:?}", clients(&seen));
    assert_eq!(fresh_visitors(&seen), SECOND_CHANCES.min(VISITOR_REFRESHES));
}

/// The second client that needs neither PoToken nor cipher: what a phone has behind VISIONOS.
#[test]
#[ignore]
fn e2e_ios_producer_plays_what_visionos_will_not() {
    let (got, _) = resolve_against(false, |client, origin| match client {
        "IOS_PRODUCER" => plays(origin, "/stream"),
        _ => refusal("UNPLAYABLE", "The page needs to be reloaded."),
    });
    assert_eq!(got.unwrap_or_else(|e| panic!("should play: {e:?}")).stream_client, "IOS_PRODUCER");
}

/// Does googlevideo look at who a stream's PoToken was minted for? One song per client, its link
/// probed at the end with a token for the song, the session, somebody else, and none; and
/// TVHTML5_SIMPLY asked as another visitor than its token's. `FA_VISITOR` sets the visitorData.
///
/// `cargo test -p encore-core --lib live_token_binding -- --ignored --nocapture`
#[tokio::test(flavor = "multi_thread")]
#[ignore]
async fn live_token_binding() {
    let dir = std::env::temp_dir().join(format!("fa-binding-{}", std::process::id()));
    std::fs::create_dir_all(&dir).unwrap();
    let boot = InnerTube::new(Session::default(), None).unwrap();
    let vd = match std::env::var("FA_VISITOR") {
        Ok(v) => v,
        Err(_) => boot.fetch_visitor_data().await.unwrap(),
    };
    let other = boot.fetch_visitor_data().await.unwrap();
    let it = InnerTube::new(Session { visitor_data: Some(vd.clone()), ..Session::default() }, None).unwrap();
    let js = live_js();
    let cipher = Arc::new(CipherDeobfuscator::new(js, &dir, Arc::new(crate::cipher::PlayerConfigStore::new(&dir))));
    let db = Arc::new(crate::db::Db::open(&dir.join("b.sqlite")).unwrap());
    let o = Orchestrator::new(it, Clients::bundled(), cipher, Arc::new(PoTokenGenerator::new(db)));
    let sts = o.cipher.signature_timestamp().await;
    let pot = o.potoken.get_session_po_token(&vd).await;
    if let Some(p) = &pot {
        let raw = base64::Engine::decode(&base64::engine::general_purpose::URL_SAFE_NO_PAD, p.trim_end_matches('=')).unwrap();
        println!("session token: size {}", raw.len() - urlencoding::decode(&vd).unwrap().len() - 14);
    }
    for id in ["5oauNlfODxw", "lYBUbBu4W08"] {
        for (key, visitor) in [("WEB_REMIX", None), ("TVHTML5_SIMPLY", None), ("TVHTML5_SIMPLY", Some(&other))] {
            o.it.set_anon_visitor_data(visitor.cloned());
            let c = o.clients.get(key).unwrap();
            let who = if visitor.is_some() { "asked as another visitor" } else { "asked as itself" };
            let r = match o.it.player(c, id, None, sts, pot.as_deref()).await {
                Ok(r) if r.playability_status.is_ok() => r,
                Ok(r) => {
                    println!("{id} {key} {who}: {}", playability_note(key, &r.playability_status));
                    continue;
                }
                Err(e) => {
                    println!("{id} {key} {who}: {e}");
                    continue;
                }
            };
            let Some(f) = r.streaming_data.as_ref().and_then(|s| find_format(s, AudioQuality::High)) else {
                println!("{id} {key} {who}: no format");
                continue;
            };
            let Some(url) = o.find_url(f, id).await else {
                println!("{id} {key} {who}: no url");
                continue;
            };
            let ip = url.split(['?', '&']).find(|p| p.starts_with("ip=")).unwrap_or("").chars().take(9).collect::<String>();
            let before = url.clone();
            let url = o.cipher.transform_n_param_in_url(&url).await;
            println!("{id} {key} {who}: {ip} sts {sts:?} n solved {}", before != url);
            let headers = stream_headers(Some(c.user_agent.clone()), None, false);
            for (what, ident) in [("song", Some(id)), ("session", Some(&*vd)), ("other song", Some("dQw4w9WgXcQ")), ("other visitor", Some(&*other)), ("none", None)] {
                let u = match ident {
                    Some(i) => with_pot(&url, &o.potoken.get_streaming_po_token(i, &vd).await.unwrap_or_default()),
                    None => url.clone(),
                };
                println!("{id} {key} {who}, token for {what}: {:?}", o.validate_stream(&u, &headers, content_length(f)).await);
            }
        }
    }
    let _ = std::fs::remove_dir_all(&dir);
}

/// Which integrity tokens make PoTokens googlevideo takes: `FA_ROUNDS` BotGuard runtimes, the size
/// each landed on, and whether a WEB_REMIX and a TVHTML5_SIMPLY song play to the end with it. For
/// re-measuring `botguard::ACCEPTED_MAX_IT`.
///
/// `cargo test -p encore-core --lib live_token_classes -- --ignored --nocapture`
#[tokio::test]
#[ignore]
async fn live_token_classes() {
    let dir = std::env::temp_dir().join(format!("fa-classes-{}", std::process::id()));
    std::fs::create_dir_all(&dir).unwrap();
    let boot = InnerTube::new(Session::default(), None).unwrap();
    let vd = boot.fetch_visitor_data().await.unwrap();
    let it = InnerTube::new(Session { visitor_data: Some(vd.clone()), ..Session::default() }, None).unwrap();
    let js = live_js();
    let cipher = Arc::new(CipherDeobfuscator::new(js, &dir, Arc::new(crate::cipher::PlayerConfigStore::new(&dir))));
    let db = Arc::new(crate::db::Db::open(&dir.join("c.sqlite")).unwrap());
    let o = Orchestrator::new(it, Clients::bundled(), cipher, Arc::new(PoTokenGenerator::new(db)));
    let sts = o.cipher.signature_timestamp().await;
    let rounds = std::env::var("FA_ROUNDS").ok().and_then(|n| n.parse().ok()).unwrap_or(8);
    let id = "5oauNlfODxw";
    for _ in 0..rounds {
        let mut bg = match rustypipe_botguard::Botguard::builder().user_agent(crate::http::WEB_UA).init().await {
            Ok(b) => b,
            Err(e) => {
                println!("bootstrap failed: {e}");
                continue;
            }
        };
        let session = bg.mint_token(&vd).await.unwrap();
        let probe = bg.mint_token("limusicprobe").await.unwrap();
        let song = bg.mint_token(id).await.unwrap();
        let raw = base64::Engine::decode(
            &base64::engine::general_purpose::URL_SAFE_NO_PAD,
            probe.trim_end_matches('='),
        )
        .unwrap();
        let mut line = format!("size {} ttl {}", raw.len() - 12 - 14, bg.lifetime());
        for key in ["WEB_REMIX", "TVHTML5_SIMPLY"] {
            let c = o.clients.get(key).unwrap();
            let r = o.it.player(c, id, None, sts, Some(&session)).await;
            let said = match r {
                Ok(r) if r.playability_status.is_ok() => {
                    let f = find_format(r.streaming_data.as_ref().unwrap(), AudioQuality::High).unwrap();
                    let url = o.cipher.transform_n_param_in_url(&o.find_url(f, id).await.unwrap()).await;
                    let h = stream_headers(Some(c.user_agent.clone()), None, false);
                    match o.validate_stream(&with_pot(&url, &song), &h, content_length(f)).await {
                        Ok(()) => "plays".to_owned(),
                        Err(e) => e,
                    }
                }
                Ok(r) => r.playability_status.status,
                Err(e) => e.to_string(),
            };
            line += &format!(" {key}: {said}");
        }
        println!("{line}");
    }
    let _ = std::fs::remove_dir_all(&dir);
}

/// Does a token maker that googlevideo turns away get better? Makes fresh ones until one is
/// refused, then asks again with that one, with a fresh one, and with it once more.
///
/// `cargo test -p encore-core --lib live_refused_minter -- --ignored --nocapture`
#[tokio::test(flavor = "multi_thread")]
#[ignore]
async fn live_refused_minter() {
    let dir = std::env::temp_dir().join(format!("fa-minter-{}", std::process::id()));
    std::fs::create_dir_all(&dir).unwrap();
    let vd = InnerTube::new(Session::default(), None).unwrap().fetch_visitor_data().await.unwrap();
    let it = InnerTube::new(Session { visitor_data: Some(vd.clone()), ..Session::default() }, None).unwrap();
    let js = live_js();
    let cipher = Arc::new(CipherDeobfuscator::new(js, &dir, Arc::new(crate::cipher::PlayerConfigStore::new(&dir))));
    let fresh = |n: usize| {
        let db = Arc::new(crate::db::Db::open(&dir.join(format!("m{n}.sqlite"))).unwrap());
        Orchestrator::new(it.clone(), Clients::bundled(), cipher.clone(), Arc::new(PoTokenGenerator::new(db)))
    };
    async fn plays(o: &Orchestrator, vd: &str, id: &str) -> String {
        let sts = o.cipher.signature_timestamp().await;
        let pot = o.potoken.get_session_po_token(vd).await;
        let c = o.clients.get(MAIN_CLIENT).unwrap();
        let r = match o.it.player(c, id, None, sts, pot.as_deref()).await {
            Ok(r) if r.playability_status.is_ok() => r,
            Ok(r) => return r.playability_status.status,
            Err(e) => return e.to_string(),
        };
        let f = find_format(r.streaming_data.as_ref().unwrap(), AudioQuality::High).unwrap();
        let url = o.sign(o.find_url(f, id).await.unwrap(), Some(c), id, Some(vd)).await;
        let h = stream_headers(Some(c.user_agent.clone()), None, false);
        o.validate_stream(&url, &h, content_length(f)).await.map_or_else(|e| e, |_| "plays".into())
    }
    let t = Instant::now();
    let mut n = 0;
    while t.elapsed() < Duration::from_secs(50) {
        n += 1;
        let o = fresh(n);
        let first = plays(&o, &vd, "5oauNlfODxw").await;
        if first == "plays" {
            continue;
        }
        println!("maker {n}: {first}");
        for wait in [2, 10, 20] {
            tokio::time::sleep(Duration::from_secs(wait)).await;
            println!("  {wait} s later: same maker {} / new session token, same maker {} / a new maker {}",
                plays(&o, &vd, "lYBUbBu4W08").await,
                { o.potoken.invalidate_session_token().await; plays(&o, &vd, "OvzJZTkWYoY").await },
                { n += 1; plays(&fresh(n), &vd, "lYBUbBu4W08").await });
        }
        break;
    }
    println!("makers tried: {n}");
    let _ = std::fs::remove_dir_all(&dir);
}

/// The web client that needs a PoToken still plays after a refusal changed the anonymous
/// visitorData: its links are signed for whoever asked. Every other client is off here.
///
/// `cargo test -p encore-core --lib live_token_client_plays_as_somebody_else -- --ignored --nocapture`
#[tokio::test(flavor = "multi_thread")]
#[ignore]
async fn live_token_client_plays_as_somebody_else() {
    let dir = std::env::temp_dir().join(format!("fa-else-{}", std::process::id()));
    std::fs::create_dir_all(&dir).unwrap();
    let boot = InnerTube::new(Session::default(), None).unwrap();
    let (vd, other) = (boot.fetch_visitor_data().await.unwrap(), boot.fetch_visitor_data().await.unwrap());
    let it = InnerTube::new(Session { visitor_data: Some(vd), ..Session::default() }, None).unwrap();
    it.set_anon_visitor_data(Some(other));
    let js = live_js();
    let config = Arc::new(crate::cipher::PlayerConfigStore::new(&dir));
    config.refresh_rate_limited().await;
    let cipher = Arc::new(CipherDeobfuscator::new(js, &dir, config));
    let db = Arc::new(crate::db::Db::open(&dir.join("e.sqlite")).unwrap());
    let o = Orchestrator::new(it, Clients::bundled(), cipher, Arc::new(PoTokenGenerator::new(db)));
    let off: HashSet<String> = [MAIN_CLIENT, "VISIONOS", "IOS_PRODUCER"].map(String::from).into();
    for id in ["5oauNlfODxw", "lYBUbBu4W08", "OvzJZTkWYoY"] {
        let got = o.resolve(id, false, AudioQuality::High, &off).await;
        println!("{id}: {:?}", got.as_ref().map(|d| &d.stream_client));
        assert_eq!(got.unwrap().stream_client, "TVHTML5_SIMPLY");
    }
    let _ = std::fs::remove_dir_all(&dir);
}
