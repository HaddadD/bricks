#!/bin/bash
# Admin commands for the BRICKS! leaderboard. Reads the admin token from the macOS
# Keychain (service bricks-leaderboard-admin, account admin), so it never appears on the
# command line or in shell history.
#
#   tools/admin.sh players [query] [limit]   recent players (query matches nickname or ID)
#   tools/admin.sh scores [playerId] [limit] recent submissions
#   tools/admin.sh hide <playerId>           hide a player from every board
#   tools/admin.sh unhide <playerId>
#   tools/admin.sh rename <playerId> [name]  force a name; no name gives "Player 1234"
#   tools/admin.sh delete <playerId>         delete the player and all their data
#   tools/admin.sh blocklist                 list the words added on top of the built-in list
#   tools/admin.sh block <word> [contains|token] [keep]
#                                            add a word (renames players it catches,
#                                            unless "keep" is given)
#   tools/admin.sh unblock <word>
#   tools/admin.sh board [alltime|weekly] [all|only]   public board, for a quick look
#
# BRICKS_LEADERBOARD_URL overrides the base URL.

set -euo pipefail

BASE="${BRICKS_LEADERBOARD_URL:-https://bricks-leaderboard.SUBDOMAIN.workers.dev}"
if [[ "$BASE" == *SUBDOMAIN* ]]; then
  echo "Set BRICKS_LEADERBOARD_URL (e.g. https://bricks-leaderboard.<subdomain>.workers.dev)." >&2
  exit 2
fi

token() {
  security find-generic-password -s bricks-leaderboard-admin -a admin -w 2>/dev/null || {
    echo "No admin token in the Keychain (service bricks-leaderboard-admin, account admin)." >&2
    exit 1
  }
}

# Encodes one URL path segment or query value.
enc() { python3 -c 'import sys, urllib.parse; print(urllib.parse.quote(sys.argv[1], safe=""))' "$1"; }

# Builds a JSON object from key/value pairs: json k1 v1 k2 v2 ...
json() { python3 -c 'import sys, json; a = sys.argv[1:]; print(json.dumps(dict(zip(a[::2], a[1::2])), ensure_ascii=False))' "$@"; }

api() {
  local method="$1" path="$2" body="${3:-}"
  local args=(-sS -X "$method" -H "Authorization: Bearer $(token)" -H "Accept: application/json")
  if [[ -n "$body" ]]; then args+=(-H "Content-Type: application/json" --data-binary "$body"); fi
  curl "${args[@]}" "$BASE$path" | python3 -m json.tool --no-ensure-ascii
}

cmd="${1:-help}"
shift || true
case "$cmd" in
  players)   api GET "/v1/admin/players?limit=${2:-50}${1:+&q=$(enc "$1")}" ;;
  scores)    api GET "/v1/admin/scores?limit=${2:-50}${1:+&player=$(enc "$1")}" ;;
  hide)      api POST "/v1/admin/players/$(enc "$1")/hide" ;;
  unhide)    api POST "/v1/admin/players/$(enc "$1")/unhide" ;;
  rename)
    if [[ -n "${2:-}" ]]; then api POST "/v1/admin/players/$(enc "$1")/rename" "$(json nickname "$2")"
    else api POST "/v1/admin/players/$(enc "$1")/rename"; fi ;;
  delete)    api DELETE "/v1/admin/players/$(enc "$1")" ;;
  blocklist) api GET "/v1/admin/blocklist" ;;
  block)
    body=$(python3 -c 'import sys, json; print(json.dumps({"word": sys.argv[1], "mode": sys.argv[2], "renameExisting": sys.argv[3] != "keep"}, ensure_ascii=False))' "$1" "${2:-contains}" "${3:-}")
    api POST "/v1/admin/blocklist" "$body" ;;
  unblock)   api DELETE "/v1/admin/blocklist/$(enc "$1")" ;;
  board)     curl -sS "$BASE/v1/boards/${1:-alltime}?verified=${2:-all}" | python3 -m json.tool --no-ensure-ascii ;;
  *)         sed -n '2,20p' "$0"; exit 1 ;;
esac
