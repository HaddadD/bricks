#!/bin/bash
# Smoke-tests a deployed leaderboard: reads the boards, asks for a challenge, then
# registers a clearly-labelled test player, submits one unverified Mac game, checks it
# shows up, and deletes the player again (DELETE /v1/players/:id), leaving no trace.
#
#   tools/smoke.sh https://bricks-leaderboard.<subdomain>.workers.dev

set -euo pipefail
BASE="${1:?usage: tools/smoke.sh <base URL>}"
BASE="${BASE%/}"

say() { printf '\n== %s\n' "$*"; }
field() { python3 -c 'import sys, json; d = json.load(sys.stdin); print(eval("d" + sys.argv[1]))' "$1"; }
req() { curl -sS -w '\n' "$@"; }

say "GET /v1/boards/alltime"
req "$BASE/v1/boards/alltime"
say "GET /v1/boards/weekly?verified=only"
req "$BASE/v1/boards/weekly?verified=only"

say "POST /v1/attest/challenge"
req -X POST "$BASE/v1/attest/challenge"

say "Register a test player"
reg=$(req -X POST -H 'Content-Type: application/json' --data '{"nickname":"TEST smoke check"}' "$BASE/v1/players")
echo "$reg" | python3 -c 'import sys, json; d = json.load(sys.stdin); print({"nickname": d["nickname"], "playerId": "(redacted)"})'
id=$(echo "$reg" | field '["playerId"]')

now=$(date +%s)
game=$(python3 - "$id" "$now" <<'EOF'
import json, sys, uuid
pid, now = sys.argv[1], int(sys.argv[2])
print(json.dumps({"playerId": pid, "platform": "macos", "appVersion": "smoke-test", "score": 123,
                  "lines": 3, "moves": 40, "durationSeconds": 120,
                  "gameId": "smoke-" + str(uuid.uuid4()), "endedAt": now - 5}))
EOF
)
say "POST /v1/scores (unverified macOS)"
req -X POST -H 'Content-Type: application/json' --data "$game" "$BASE/v1/scores"

say "GET /v1/boards/weekly?limit=5 (fresh URL, so not cached)"
req "$BASE/v1/boards/weekly?limit=5&smoke=$now"

say "DELETE /v1/players/:id"
req -X DELETE -H 'Content-Type: application/json' \
  --data "{\"action\":\"delete\",\"playerId\":\"$id\",\"platform\":\"macos\",\"ts\":$(date +%s)}" \
  "$BASE/v1/players/$id"

say "GET /v1/boards/alltime (fresh URL) — should be empty again"
req "$BASE/v1/boards/alltime?smoke=$now-after"
