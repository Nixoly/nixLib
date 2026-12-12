#!/usr/bin/env bash
set -u
mode="${1:-on}"
players="${2:-100}"
root="$(cd "$(dirname "$0")" && pwd)"
server="$root/run/server"
rm -f "$server/plugins/NixPerf/result-$mode.txt" "$server/logs/latest.log"
cd "$server"
java -Xms4G -Xmx4G ${JAVA_OPTS:-} -Dnixperf.workload="$mode" -Dnixperf.players="$players" -Dnixperf.warmup="${WARMUP:-60}" -Dnixperf.sample="${SAMPLE:-120}" \
    -jar paper-1.21.11-132.jar --nogui > "$root/run/server-$mode.out" 2>&1 < /dev/null &
pid=$!
for i in $(seq 1 240); do
    if grep -q 'Done (' "$server/logs/latest.log" 2>/dev/null; then
        break
    fi
    sleep 1
done
echo "server up after ${i}s"
cd "$root/.."
./gradlew :perf:bots --no-daemon -q -Pbots.count="$players" -Pbots.seconds=260 > "$root/run/bots-$mode.out" 2>&1 &
bots=$!
wait "$pid"
kill "$bots" 2>/dev/null
wait "$bots" 2>/dev/null
cat "$server/plugins/NixPerf/result-$mode.txt" 2>/dev/null || echo "no result for $mode"
