//! QuickJS through `rquickjs`: the portable engine (Android uses it; iOS has JavaScriptCore).
//! Pure C, builds for every Rust target (QuickJS is an interpreter by design, so no JIT is
//! needed). From the S3 spike (`ios/spike-js/src/quickjs.rs`).
//!
//! Each engine lives on a thread of its own. QuickJS guards against runaway recursion by
//! comparing the stack pointer with the one it saw when the runtime was created, so a runtime
//! made on one pool thread and called from another either reports "stack overflow" at once or
//! has no guard at all, depending on where the two stacks happen to sit. The cipher creates its
//! context on the blocking pool and then evaluates from whichever worker runs the task, which hit
//! exactly that on Android: the n-transform worked or not from one launch to the next. One thread
//! also gives player.js a stack of known size, bigger than a pool thread's 2 MiB.

use std::sync::mpsc;

use rquickjs::context::EvalOptions;
use rquickjs::{Coerced, Context, Runtime};

use super::inproc::SyncJs;

/// What QuickJS may use: player.js nests deeply, and the 256 KiB default trips "stack overflow"
/// on some players.
const JS_STACK: usize = 4 * 1024 * 1024;
/// The thread's real stack: the JS limit plus room for the interpreter's own frames above it.
const THREAD_STACK: usize = JS_STACK + 4 * 1024 * 1024;

type Job = (String, mpsc::Sender<Result<String, String>>);

/// A handle to one QuickJS runtime and context. Dropping it ends the thread and frees both.
pub struct Quick {
    jobs: mpsc::Sender<Job>,
}

impl Quick {
    pub fn new() -> Self {
        let (jobs, rx) = mpsc::channel::<Job>();
        let spawned = std::thread::Builder::new()
            .name("quickjs".into())
            .stack_size(THREAD_STACK)
            .spawn(move || run(rx));
        if let Err(e) = spawned {
            // No thread: every eval answers "engine gone" (the channel's receiver is dropped).
            tracing::error!(error = %e, "quickjs: could not start the engine thread");
        }
        Quick { jobs }
    }
}

impl Default for Quick {
    fn default() -> Self {
        Self::new()
    }
}

/// The engine thread: build the runtime here, then evaluate until the handle is dropped.
fn run(rx: mpsc::Receiver<Job>) {
    let built = Runtime::new().and_then(|rt| {
        rt.set_max_stack_size(JS_STACK);
        Context::full(&rt).map(|ctx| (rt, ctx))
    });
    let (_rt, ctx) = match built {
        Ok(x) => x,
        Err(e) => {
            for (_, answer) in rx {
                let _ = answer.send(Err(format!("quickjs: {e}")));
            }
            return;
        }
    };
    for (src, answer) in rx {
        let _ = answer.send(eval(&ctx, &src));
    }
}

fn eval(ctx: &Context, src: &str) -> Result<String, String> {
    // Sloppy mode, like a browser <script>: player.js opens with `var window=this;` inside a
    // plain function call, which is `undefined` under rquickjs's default strict eval.
    let mut opts = EvalOptions::default();
    opts.strict = false;
    ctx.with(|ctx| match ctx.eval_with_options::<Coerced<String>, _>(src, opts) {
        Ok(v) => Ok(v.0),
        Err(rquickjs::Error::Exception) => {
            let e = ctx.catch();
            let msg = e
                .as_exception()
                .map(|x| format!("{} {}", x.message().unwrap_or_default(), x.stack().unwrap_or_default()))
                .unwrap_or_else(|| format!("{e:?}"));
            Err(msg)
        }
        Err(e) => Err(e.to_string()),
    })
}

impl SyncJs for Quick {
    fn eval(&mut self, src: &str) -> Result<String, String> {
        let (answer, result) = mpsc::channel();
        self.jobs.send((src.to_owned(), answer)).map_err(|_| "quickjs: engine thread is gone".to_owned())?;
        result.recv().map_err(|_| "quickjs: engine thread died".to_owned())?
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn evaluates_from_any_thread_and_keeps_globals() {
        let mut q = Quick::new();
        assert_eq!(q.eval("var window=this; window.x=20; x+1").unwrap(), "21");
        // Another thread, as the cipher's later calls are: same globals, no false stack overflow.
        let mut q = std::thread::spawn(move || {
            assert_eq!(q.eval("(function f(n){return n?1+f(n-1):0})(5000)").unwrap(), "5000");
            q
        })
        .join()
        .unwrap();
        assert!(q.eval("throw new Error('boom')").unwrap_err().contains("boom"));
        // Runaway recursion is caught as a JS error, not a crash.
        assert!(q.eval("(function f(){return f()+1})()").is_err());
    }
}
