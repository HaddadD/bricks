#!/bin/bash
# Smoke-tests a deployed leaderboard without leaving anything behind: reads the boards,
# and checks that sign-ins and scores without a real Game Center / Play Games account are
# turned away. (Posting a real score needs a signed-in device: use a TestFlight build.)
#
#   tools/smoke.sh https://bricks-leaderboard.<subdomain>.workers.dev

set -euo pipefail
BASE="${1:?usage: tools/smoke.sh <base URL>}"
BASE="${BASE%/}"

say() { printf '\n== %s\n' "$*"; }
req() { curl -sS -w ' [HTTP %{http_code}]\n' "$@"; }
post() { req -X POST -H 'Content-Type: application/json' --data "$2" "$BASE$1"; }

say "GET /v1/boards/alltime"
req "$BASE/v1/boards/alltime"
say "GET /v1/boards/weekly?limit=5"
req "$BASE/v1/boards/weekly?limit=5&smoke=$(date +%s)"

say "Sign-in without an account (expect 400)"
post /v1/players '{"platform":"ios","nickname":"TEST smoke"}'
say "Game Center sign-in with a forged signature (expect 401)"
post /v1/players "{\"platform\":\"ios\",\"nickname\":\"TEST\",\"identity\":{\"kind\":\"gamecenter\",\"teamPlayerId\":\"T:_smoke\",\"bundleId\":\"ca.wilsonlam.bricks\",\"publicKeyUrl\":\"https://static.gc.apple.com/public-key/gc-prod-10.cer\",\"signature\":\"AAAA\",\"salt\":\"AAAA\",\"timestamp\":$(date +%s)000}}"
say "Play Games sign-in with a made-up code (expect 401, or 503 before the Google client is set)"
post /v1/players '{"platform":"android","identity":{"kind":"playgames","authCode":"4/0smoke-not-a-code"}}'
say "Score for an unknown player (expect 404)"
post /v1/scores "{\"playerId\":\"AAAAAAAAAAAAAAAAAAAAAA\",\"platform\":\"ios\",\"appVersion\":\"smoke\",\"score\":10,\"lines\":0,\"moves\":5,\"durationSeconds\":30,\"gameId\":\"smoke-$(date +%s)\",\"endedAt\":$(( $(date +%s) - 5 ))}"
