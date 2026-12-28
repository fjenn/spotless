//! The app's one outbound HTTP client.
//!
//! There used to be six of these inside `src-tauri` (orchestrator, PoToken, cipher fetcher, cipher
//! config, lyrics, and Last.fm twice), each built from its own `Client::builder()`. `reqwest` pools
//! connections and holds its TLS config per client, so that was six rustls configs, six connection
//! pools and six sets of idle sockets to the same handful of Google hosts.
//!
//! Everything the separate clients were configured for (a User-Agent, a timeout) is per-request
//! state, so it moved to the call sites. The User-Agent is deliberately NOT a default here: what
//! YouTube serves for `player.js` depends on it, so it should be visible at the fetch rather than
//! inherited from somewhere else and quietly lost in a later edit.
//!
//! `crates/innertube` keeps its own client on purpose. It is the other side of the transport
//! boundary (context/11) and it configures a proxy per session, which is client-level state.

use std::sync::OnceLock;

/// Desktop Chrome. YouTube serves the web `player.js` and the BotGuard endpoints against this, so
/// the cipher fetcher and the PoToken minter both send it.
pub const WEB_UA: &str = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

static PROXY: OnceLock<String> = OnceLock::new();

/// Point this client at the user's proxy. Called once during setup, before anything fetches:
/// [`client`] reads it when it builds, so a later call changes nothing (the setting already
/// says "restart to apply").
///
/// The `proxy` setting used to reach `crates/innertube` alone, which left player.js, the BotGuard
/// endpoints, lyrics and the music-video proxy going direct (#241).
pub fn set_proxy(proxy: Option<&str>) {
    if let Some(p) = proxy.map(str::trim).filter(|p| !p.is_empty()) {
        let _ = PROXY.set(p.to_owned());
    }
}

/// Whether [`client`] was pointed at a user proxy. mpv gets the same setting as its `http-proxy`
/// (#241), and ffmpeg would send a loopback URL through it, so the audio proxy has to stand down
/// when this is set. See `state::mpv_stream_url`.
pub fn has_proxy() -> bool {
    PROXY.get().is_some()
}

/// The user's proxy, as set by [`set_proxy`].
pub fn proxy() -> Option<&'static str> {
    PROXY.get().map(String::as_str)
}

pub fn client() -> &'static reqwest::Client {
    static HTTP: OnceLock<reqwest::Client> = OnceLock::new();
    HTTP.get_or_init(|| builder().build().unwrap_or_default())
}

fn builder() -> reqwest::ClientBuilder {
    // No default User-Agent and no default timeout: both are set per request, by the callers
    // that actually need them.
    let mut b = reqwest::Client::builder();
    if let Some(p) = PROXY.get() {
        match reqwest::Proxy::all(p.as_str()) {
            Ok(proxy) => b = b.proxy(proxy),
            // Scheme only: the URI can carry credentials in its userinfo, and this lands in
            // limusic.log, which is what users attach to bug reports.
            Err(e) => {
                let scheme = p.split_once("://").map_or("(none)", |(s, _)| s);
                tracing::warn!(scheme, "unusable proxy setting, going direct: {e}")
            }
        }
    }
    b
}

/// [`client`] for a stream link. YouTube ties one to the address that asked for it: a link made
/// over IPv4 answers 403 over IPv6, which is what a connection picks where there are both. One
/// made over IPv6 is served to either (measured 2026-12-28, `innertube::road`).
pub fn client_for(url: &str) -> &'static reqwest::Client {
    static IPV4: OnceLock<reqwest::Client> = OnceLock::new();
    if !made_over_ipv4(url) {
        return client();
    }
    IPV4.get_or_init(|| innertube::road::ipv4_only(builder()).build().unwrap_or_default())
}

/// A stream link names its asker as `ip=1.2.3.4`, a live playlist as `/ip/1.2.3.4/`.
pub(crate) fn made_over_ipv4(url: &str) -> bool {
    let is_v4 = |s: &str| s.split(['&', '/', '?']).next().is_some_and(|ip| ip.parse::<std::net::Ipv4Addr>().is_ok());
    crate::orchestrator::is_youtube_stream(url)
        && ["?ip=", "&ip=", "/ip/"].iter().any(|k| url.split_once(k).is_some_and(|(_, v)| is_v4(v)))
}

/// Whether YouTube Music answers at all. Any status counts, only getting no reply means the
/// network is down.
pub async fn network_reachable() -> bool {
    client()
        .head("https://music.youtube.com/")
        .timeout(std::time::Duration::from_secs(5))
        .send()
        .await
        .is_ok()
}

/// Whether the internet answers at all: YouTube Music, or, where only YouTube is blocked, the site
/// the updates come from.
pub async fn internet_reachable() -> bool {
    network_reachable().await
        || client()
            .head("https://github.com/")
            .timeout(std::time::Duration::from_secs(5))
            .send()
            .await
            .is_ok()
}

/// Waits about a minute for [`network_reachable`], probing again on a backoff. Returns false if
/// the network never came up.
pub async fn wait_for_network() -> bool {
    for delay in [0, 2, 4, 8, 15, 30] {
        tokio::time::sleep(std::time::Duration::from_secs(delay)).await;
        if network_reachable().await {
            return true;
        }
    }
    false
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_link_is_fetched_over_the_address_it_was_made_for() {
        let at = |rest: &str| made_over_ipv4(&format!("https://rr1---sn-x.googlevideo.com/{rest}"));
        assert!(at("videoplayback?expire=1&ip=186.52.1.2&id=o-A"));
        assert!(at("videoplayback?ip=186.52.1.2"));
        assert!(at("videoplayback/expire/1/ip/186.52.1.2/id/x/playlist/index.m3u8"));
        assert!(!at("videoplayback?expire=1&ip=2800%3Aa4%3Ac0e0%3A%3A1&id=o-A"));
        assert!(!at("videoplayback?expire=1&ipbits=0&zip=1.2.3.4"));
        assert!(!made_over_ipv4("https://example.com/feed.mp3?ip=1.2.3.4"), "a podcast's own host");
        assert!(std::ptr::eq(client(), client_for("https://example.com/a?ip=1.2.3.4")));
        assert!(!std::ptr::eq(client(), client_for("https://rr1.googlevideo.com/videoplayback?ip=1.2.3.4")));
    }
}
