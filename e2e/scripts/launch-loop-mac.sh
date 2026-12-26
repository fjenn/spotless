#!/bin/bash
# Launches each app again and again as a first-run user and uses the search box, to count crashes of
# the app or of its web page (WKWebView's own process). It WIPES Spotless's data each time, so it
# only runs on a CI machine. Usage: launch-loop-mac.sh ROUNDS NAME=Some.app [NAME=Other.app ...]
set -u
[ "${GITHUB_ACTIONS:-}" = true ] || { echo "CI only: this deletes Spotless's data"; exit 2; }
export SPOTLESS_NO_MOVE=1
ROUNDS=$1; shift
ID=app.spotless.desktop
REPORTS="$HOME/Library/Logs/DiagnosticReports"; mkdir -p "$REPORTS"
OUT="${RUNNER_TEMP:-/tmp}/mac"; mkdir -p "$OUT"
web() { pgrep -f 'com.apple.WebKit.WebContent' | sort | tr '\n' ' '; }
shot() { screencapture -x -t jpg "$OUT/s.jpg" && sips -Z 900 "$OUT/s.jpg" >/dev/null 2>&1 && echo "SHOT $1 $(base64 -i "$OUT/s.jpg" | tr -d '\n')"; }
keys() { osascript -e "tell application \"System Events\" to $1" 2>&1; }
sw_vers -productVersion; uname -m
rm -f "$REPORTS"/*
for a in "$@"; do eval "bad_${a%%=*}=0"; done
# Round 0 aborts the page process on purpose: a loop that misses that would prove nothing.
for r in $(seq 0 "$ROUNDS"); do
  for a in "$@"; do
    name=${a%%=*}; app=${a#*=}
    bin="$app/Contents/MacOS/$(plutil -extract CFBundleExecutable raw "$app/Contents/Info.plist")"
    for d in "Application Support" Caches WebKit HTTPStorages Logs Preferences; do rm -rf "$HOME/Library/$d/$ID" "$HOME/Library/$d/$ID.plist"; done
    "$bin" >"$OUT/out.txt" 2>&1 & pid=$!
    sleep 9; before=$(web)
    [ "$r" = 0 ] && for p in $before; do kill -ABRT "$p"; done
    keys "set frontmost of (first process whose unix id is $pid) to true" >"$OUT/keys.txt"
    keys 'key code 53' >>"$OUT/keys.txt"; sleep 1; keys 'key code 53' >>"$OUT/keys.txt"; sleep 1
    keys 'keystroke "k" using command down' >>"$OUT/keys.txt"; sleep 1
    keys 'keystroke "daft punk"' >>"$OUT/keys.txt"; sleep 2; keys 'key code 36' >>"$OUT/keys.txt"; sleep 5
    after=$(web); why=
    kill -0 $pid 2>/dev/null || why="app gone"
    [ -n "$before" ] || why="$why no web page process"
    # every page process there was before the search still lives
    for p in $before; do case " $after" in *" $p "*) ;; *) why="$why page process $p gone";; esac; done
    n=$(ls "$REPORTS" | grep -ciE 'spotless|limusic|webkit')
    [ "$n" -gt 0 ] && why="$why crash report"
    if [ "$r" = 1 ]; then echo "keys: $(cat "$OUT/keys.txt")"; shot "$name-$r"; fi
    if [ "$r" = 0 ]; then
      [ -n "$why" ] || { echo "RESULT $name: the self-check failed, an aborted page went unnoticed"; exit 1; }
      echo "self-check $name noticed:$why"; rm -f "$REPORTS"/*; why=
    fi
    if [ -n "$why" ]; then
      eval "bad_$name=\$((bad_$name+1))"; echo "round $r $name BAD:$why"; shot "$name-bad-$r"; tail -5 "$OUT/out.txt"
      for f in "$REPORTS"/*; do [ -f "$f" ] && echo "report $f" && head -c 6000 "$f"; done; rm -f "$REPORTS"/*
    fi
    kill $pid 2>/dev/null; sleep 1; kill -9 $pid 2>/dev/null; wait $pid 2>/dev/null
  done
done
sum=0; for a in "$@"; do n=${a%%=*}; eval "b=\$bad_$n"; echo "RESULT $n: $b bad of $ROUNDS launches"; sum=$((sum+b)); done
[ "$sum" = 0 ]
