#!/usr/bin/env bash
# Local stand: phone page 18081, TV page 18082, playlists 18090, Xtream mock 3211, Stalker mock 3210, account server 18099.
set -u
root=$(cd "$(dirname "$0")/../.." && pwd)
work=${NAVI_WORK:-/tmp/navi}
cloud=${YAI_CLOUD_ROOT:-$root/../yai-cloud}
mkdir -p "$work/cls" "$work/pub"
# The proxy settings of the sandbox must not reach local addresses.
unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS
if [ -f "$work/pids" ]; then kill $(cat "$work/pids") 2>/dev/null; rm -f "$work/pids"; sleep 1; fi
javac -encoding UTF-8 -nowarn -d "$work/cls" $(find "$root/navi/android/backend/src/main" -name '*.java') "$root/navi/android/backend/src/test/java/app/yaiplayer/navi/backend/epg/PipeSql.java" "$root/navi/dev/DevServer.java" 2>/dev/null
rm -f "$work"/guide-*.db*
assets="$root/navi/android/app/src/main/assets"
run() { local name=$1; shift; setsid nohup "$@" > "$work/$name.log" 2>&1 < /dev/null & echo $! >> "$work/pids"; }
run phone java -cp "$work/cls" DevServer 18081 "$assets" 0 0 "$root/navi/dev/sqlite_pipe.py" "$work/guide-phone.db"
run tv java -cp "$work/cls" DevServer 18082 "$assets" "${TV_LAYOUT:-1280}" 960 "$root/navi/dev/sqlite_pipe.py" "$work/guide-tv.db"
run files python3 -m http.server 18090 --bind 127.0.0.1 --directory "$work/pub"
[ -f "$cloud/worker/dist/node.js" ] && run account env DB_PATH="$work/db.sqlite" PORT=18099 HOST=127.0.0.1 TENANT=yai node "$cloud/worker/dist/node.js"
cd "$root/desktop"
for mock in xtream-mock-server stalker-mock-server; do
    run "$mock" env NODE_ENV=development pnpm tsx --tsconfig tsconfig.base.json "apps/$mock/src/main.ts"
done
sleep 8
echo started
