//! Is there a network, and is it metered? macOS and iOS answer both through Network.framework's
//! `NWPathMonitor` (status, `isExpensive` = cellular / iPhone hotspot, `isConstrained` = Low Data
//! Mode). It pushes changes, so going offline greys the library at once and coming back resumes
//! the queue without polling. Elsewhere (and when the monitor can't start) we assume online and
//! let failed fetches, which are probed with `http::network_reachable`, say otherwise.

/// `cb(online, metered)` on every path change, from a dispatch queue thread.
pub fn start(cb: impl Fn(bool, bool) + Send + Sync + 'static) -> bool {
    #[cfg(any(target_os = "macos", target_os = "ios"))]
    {
        mac::start(cb);
        true
    }
    #[cfg(not(any(target_os = "macos", target_os = "ios")))]
    {
        let _ = cb;
        false
    }
}

/// A network Android has not validated: its own check has not reached Google. That is a working
/// network whose check is slow or blocked (a carrier, an ad blocker) or a Wi-Fi whose internet line
/// is down, and Android's flags cannot tell the two apart. The caller says "online" first; this
/// asks the internet itself, says "offline" (`tell(false)`) after two misses, and "online" once it
/// answers, which ends it. So does `current()` turning false: the network changed.
pub async fn watch_unvalidated<F: std::future::Future<Output = bool>>(
    current: impl Fn() -> bool,
    tell: impl Fn(bool),
    reachable: impl Fn() -> F,
) {
    let mut misses = 0u32;
    loop {
        let up = reachable().await;
        if !current() {
            return;
        }
        if up {
            if misses >= 2 {
                tell(true);
            }
            return;
        }
        misses += 1;
        if misses == 2 {
            tell(false);
        }
        let wait = match misses {
            1 => 1,
            2..=6 => 5,
            _ => 20,
        };
        tokio::time::sleep(std::time::Duration::from_secs(wait)).await;
        if !current() {
            return;
        }
    }
}

#[cfg(test)]
mod tests {
    use std::cell::{Cell, RefCell};

    use super::watch_unvalidated;

    /// What the app is told when the probes answer `script` (its last answer repeats) and the
    /// network is replaced after `changes_after` probes.
    async fn told(script: &[bool], changes_after: usize) -> Vec<bool> {
        let (n, out) = (Cell::new(0usize), RefCell::new(Vec::new()));
        watch_unvalidated(
            || n.get() < changes_after,
            |up| out.borrow_mut().push(up),
            || {
                let i = n.get();
                n.set(i + 1);
                let up = script[i.min(script.len() - 1)];
                async move { up }
            },
        )
        .await;
        out.into_inner()
    }

    #[tokio::test(start_paused = true)]
    async fn an_unvalidated_network_is_offline_only_when_the_internet_does_not_answer() {
        assert!(told(&[true], 99).await.is_empty(), "it works: nothing to correct");
        assert!(told(&[false, true], 99).await.is_empty(), "one miss is no outage");
        assert_eq!(told(&[false], 9).await, [false], "a dead line: offline, said once");
        assert_eq!(told(&[false, false, false, true], 99).await, [false, true], "and back");
        assert!(told(&[false], 2).await.is_empty(), "the network changed: its own report counts");
    }
}

#[cfg(any(target_os = "macos", target_os = "ios"))]
mod mac {
    use std::ffi::c_void;

    use block2::RcBlock;

    #[link(name = "Network", kind = "framework")]
    extern "C" {
        fn nw_path_monitor_create() -> *mut c_void;
        fn nw_path_monitor_set_queue(monitor: *mut c_void, queue: *mut c_void);
        fn nw_path_monitor_set_update_handler(
            monitor: *mut c_void,
            handler: &block2::Block<dyn Fn(*mut c_void)>,
        );
        fn nw_path_monitor_start(monitor: *mut c_void);
        fn nw_path_get_status(path: *mut c_void) -> i32;
        fn nw_path_is_expensive(path: *mut c_void) -> bool;
        fn nw_path_is_constrained(path: *mut c_void) -> bool;
    }
    extern "C" {
        fn dispatch_get_global_queue(identifier: isize, flags: usize) -> *mut c_void;
    }

    /// `nw_path_status_satisfied`.
    const SATISFIED: i32 = 1;

    pub fn start(cb: impl Fn(bool, bool) + Send + Sync + 'static) {
        // SAFETY: plain C calls into Network.framework. The monitor and the handler block are
        // leaked on purpose: they live as long as the app, and the monitor copies the block.
        unsafe {
            let monitor = nw_path_monitor_create();
            if monitor.is_null() {
                return;
            }
            let block = RcBlock::new(move |path: *mut c_void| {
                if path.is_null() {
                    return;
                }
                let online = nw_path_get_status(path) == SATISFIED;
                let metered = nw_path_is_expensive(path) || nw_path_is_constrained(path);
                cb(online, metered);
            });
            nw_path_monitor_set_update_handler(monitor, &block);
            nw_path_monitor_set_queue(monitor, dispatch_get_global_queue(0, 0));
            nw_path_monitor_start(monitor);
            std::mem::forget(block);
        }
    }
}
