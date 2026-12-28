//! Which of this device's two addresses YouTube sees: IPv6 (what every connection picks when there
//! is one) or IPv4.
//!
//! YouTube judges the two apart. Measured 2026-12-28 on one home connection, same visitorData,
//! turn by turn: over IPv6 VISIONOS, IOS_PRODUCER, WEB_REMIX with a PoToken and yt-dlp all got
//! "Sign in to confirm you're not a bot" for most songs, over IPv4 every one of them played. So a
//! refused request goes out again over IPv4, and the ones after it stay there.
//!
//! A stream link belongs to the address that asked for it: one made over IPv4 answers 403 over
//! IPv6 (the other way round it plays). Whoever fetches it uses [`ipv4_only`] too.

use std::net::{IpAddr, Ipv6Addr, SocketAddr};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use reqwest::dns::{Addrs, Name, Resolve, Resolving};

/// Not more than one change of address in this long: with both refused, going to and fro only adds
/// requests.
const SWITCH_EVERY: Duration = Duration::from_secs(60);

#[derive(Debug, Default)]
struct State {
    ipv4: bool,
    /// An answer came over IPv6, so IPv4 is a second address (else it is the only one).
    two: bool,
    /// Something answered since the last change.
    answered: bool,
    changed: Option<Instant>,
}

impl State {
    fn change(&mut self) {
        self.ipv4 = !self.ipv4;
        self.answered = false;
        self.changed = Some(Instant::now());
    }
}

#[derive(Debug, Default)]
pub(crate) struct Road(Mutex<State>);

impl Road {
    pub(crate) fn ipv4(&self) -> bool {
        self.0.lock().unwrap().ipv4
    }

    /// An answer came from `from`, to a request sent over IPv4 only or not.
    pub(crate) fn answered(&self, ipv4: bool, from: Option<SocketAddr>) {
        let mut s = self.0.lock().unwrap();
        s.two |= !ipv4 && from.is_some_and(|a| a.is_ipv6());
        s.answered |= s.ipv4 == ipv4;
    }

    /// YouTube refused a request sent over IPv4 only or not. `true` when the next one leaves by
    /// the other address, whoever changed it.
    pub(crate) fn refused(&self, ipv4: bool) -> bool {
        let mut s = self.0.lock().unwrap();
        if s.ipv4 != ipv4 {
            return true;
        }
        if !s.two || s.changed.is_some_and(|t| t.elapsed() < SWITCH_EVERY) {
            return false;
        }
        s.change();
        true
    }

    /// No answer at all. IPv4 that never answered isn't there (an IPv6-only network): back at once.
    pub(crate) fn silent(&self, ipv4: bool) {
        let mut s = self.0.lock().unwrap();
        if ipv4 && s.ipv4 && !s.answered {
            s.change();
        }
    }
}

/// Make a client that connects over IPv4 only.
pub fn ipv4_only(b: reqwest::ClientBuilder) -> reqwest::ClientBuilder {
    b.dns_resolver(Arc::new(Ipv4Only))
}

struct Ipv4Only;

impl Resolve for Ipv4Only {
    fn resolve(&self, name: Name) -> Resolving {
        Box::pin(async move {
            let found: Vec<SocketAddr> =
                tokio::net::lookup_host((name.as_str(), 0)).await?.collect();
            // Without IPv4 of its own (many phone networks) the network may turn it into IPv6.
            let nat64: Vec<IpAddr> = match has_ipv4() {
                true => Vec::new(),
                false => tokio::net::lookup_host(("ipv4only.arpa", 0))
                    .await
                    .map(|a| a.map(|a| a.ip()).collect())
                    .unwrap_or_default(),
            };
            Ok(Box::new(over_ipv4(found, &nat64).into_iter()) as Addrs)
        })
    }
}

/// Is there a way out over IPv4? Connecting a UDP socket sends nothing, it only looks up the route.
fn has_ipv4() -> bool {
    std::net::UdpSocket::bind("0.0.0.0:0").and_then(|s| s.connect("8.8.8.8:53")).is_ok()
}

/// `found` without its IPv6 addresses, and the IPv4 ones as an IPv6-only phone network reaches
/// them: behind the prefix it put on `ipv4only.arpa` (RFC 7050; the /96 form, which is the one in
/// use). A name that has no IPv4 address keeps what it has.
fn over_ipv4(found: Vec<SocketAddr>, nat64: &[IpAddr]) -> Vec<SocketAddr> {
    let mut out: Vec<SocketAddr> = found.iter().copied().filter(SocketAddr::is_ipv4).collect();
    if out.is_empty() {
        return found;
    }
    let prefix = nat64.iter().find_map(|a| match a {
        IpAddr::V6(a) => Some(a.octets()),
        IpAddr::V4(_) => None,
    });
    if let Some(prefix) = prefix {
        for a in out.clone() {
            if let IpAddr::V4(v4) = a.ip() {
                let mut o = prefix;
                o[12..].copy_from_slice(&v4.octets());
                out.push(SocketAddr::new(Ipv6Addr::from(o).into(), a.port()));
            }
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    fn a(s: &str) -> SocketAddr {
        s.parse().unwrap()
    }

    #[test]
    fn a_refused_address_is_left_for_the_other_one_and_not_to_and_fro() {
        let r = Road::default();
        assert!(!r.refused(false), "no second address known: nothing to change to");
        r.answered(false, Some(a("[2001:db8::1]:443")));
        assert!(r.refused(false));
        assert!(r.ipv4());
        assert!(r.refused(false), "refused together with the first: asks again, changes nothing");
        assert!(r.ipv4());
        r.answered(true, Some(a("1.2.3.4:443")));
        assert!(!r.refused(true), "both refused within a minute: stay");
        r.silent(true);
        assert!(r.ipv4(), "it answered before: a slow answer is no reason to leave");
        r.0.lock().unwrap().changed = Instant::now().checked_sub(SWITCH_EVERY);
        assert!(r.refused(true), "later on the first address gets another chance");
        assert!(!r.ipv4());
    }

    #[test]
    fn ipv4_that_never_answers_is_left_at_once() {
        let r = Road::default();
        r.answered(false, Some(a("[2001:db8::1]:443")));
        assert!(r.refused(false));
        r.silent(true);
        assert!(!r.ipv4());
        assert!(!r.refused(false), "and not tried again right away");
    }

    #[test]
    fn a_network_with_one_address_never_changes() {
        let r = Road::default();
        r.answered(false, Some(a("1.2.3.4:443")));
        assert!(!r.refused(false));
        assert!(!r.ipv4());
    }

    #[test]
    fn ipv4_only_drops_ipv6_and_reaches_ipv4_through_nat64() {
        let both = vec![a("[2a00:1450::200e]:0"), a("142.250.1.2:0")];
        assert_eq!(over_ipv4(both.clone(), &[]), [a("142.250.1.2:0")]);
        let arpa = ["192.0.0.170".parse().unwrap(), "2607:7700:0:1::c000:aa".parse().unwrap()];
        assert_eq!(
            over_ipv4(both, &arpa),
            [a("142.250.1.2:0"), a("[2607:7700:0:1::8efa:102]:0")]
        );
        assert_eq!(over_ipv4(vec![a("[::1]:0")], &[]), [a("[::1]:0")], "nothing else to use");
    }
}
