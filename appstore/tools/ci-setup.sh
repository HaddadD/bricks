#!/bin/zsh
# One-time setup of the pipeline on GitHub (docs/RELEASE-PLAYBOOK.md, Pipeline). Run it on
# Wilson's Mac, as an admin of HaddadD/bricks; it's safe to run again. It:
#   1. creates the dev branch (from FROM, default origin/main) and tags the last TestFlight build
#   2. creates the environments testflight (dev only), app-store (main only) and play (dev, main)
#   3. puts the API key and the Android keys in them as secrets, from this Mac
#   4. makes this Mac the runner for the Apple builds (label bricks-mac, a login item that
#      runs while Wilson is logged in), since GitHub's Macs have no Xcode 27 yet
#   5. sets the repository variables, the branch rules for main and dev, and requires
#      approval before a pull request from outside runs any workflow
#
#   appstore/tools/ci-setup.sh            all of it
#   appstore/tools/ci-setup.sh --hosted   for GitHub's own Macs instead of this one: no runner,
#                                         but the signing identities, Sparkle key, a website
#                                         deploy key and a Cloudflare token become secrets too
#   FROM=origin/worldwide-identity SEED=19 appstore/tools/ci-setup.sh
#                                         dev starts there; ci/apple-19 marks it as build 19
#
# With --hosted, macOS asks to allow each private key's export (click Allow). Nothing is
# written to the repo or printed.
set -euo pipefail
cd "${0:A:h}/../.."
REPO=HaddadD/bricks
SITE_REPO=SuspectOnTheLam/wilsonlam.ca
TEAM_ID=76C669ZZ43
SPARKLE=build/sparkle-2.10.1/bin/generate_keys
RUNNER_DIR=$HOME/actions-runner-bricks
TMP=$(mktemp -d); trap 'rm -rf "$TMP"' EXIT
HOSTED=0
[ "${1:-}" = --hosted ] && HOSTED=1

say() { print -P "%B==> $*%b"; }
die() { echo "error: $*" >&2; exit 1; }

[ "$(gh repo view $REPO --json viewerPermission -q .viewerPermission)" = ADMIN ] \
  || die "you need admin on $REPO (Daniel: Settings › Collaborators › Role: Admin)"

# --- 1. dev ---------------------------------------------------------------------------

git fetch -q origin
if git ls-remote --exit-code --heads origin dev > /dev/null; then
  say "dev exists"
else
  from=${FROM:-origin/main}
  say "Creating dev from $from ($(git rev-parse --short $from))"
  git push -q origin "$(git rev-parse $from):refs/heads/dev"
  git push -q fork "$(git rev-parse $from):refs/heads/dev" 2>/dev/null || true
fi
if [ -n "${SEED:-}" ]; then
  git ls-remote --exit-code --tags origin "ci/apple-$SEED" > /dev/null \
    || { git tag -f "ci/apple-$SEED" "${FROM:-origin/main}" && git push -q origin "ci/apple-$SEED"; }
  echo "    ci/apple-$SEED marks $(git rev-parse --short ${FROM:-origin/main}) as TestFlight build $SEED"
fi

# --- 2. environments ------------------------------------------------------------------

env_for() { # name branch...
  local name=$1; shift
  gh api -X PUT "repos/$REPO/environments/$name" --input - > /dev/null <<EOF
{"deployment_branch_policy": {"protected_branches": false, "custom_branch_policies": true}}
EOF
  local have=$(gh api "repos/$REPO/environments/$name/deployment-branch-policies" -q '.branch_policies[].name')
  for b in "$@"; do
    echo "$have" | grep -qx "$b" || gh api -X POST "repos/$REPO/environments/$name/deployment-branch-policies" \
      -f name="$b" -f type=branch > /dev/null
  done
  echo "    $name: $*"
}
say "Environments"
env_for testflight dev
env_for app-store main
env_for play dev main

secret() { # env name  (value on stdin)
  gh secret set "$2" --env "$1" --repo $REPO > /dev/null
}

# --- 3. secrets -----------------------------------------------------------------------

say "App Store Connect API key"
KEY_ID=$(asc auth status | python3 -c 'import json,sys; print(next(c["keyId"] for c in json.load(sys.stdin)["credentials"] if c.get("isDefault")))')
ISSUER=$(asc auth issuer-id)
P8=$HOME/.keys/AuthKey_$KEY_ID.p8
[ -f "$P8" ] || die "no $P8"
envs=(app-store); [ $HOSTED = 1 ] && envs+=(testflight)   # this Mac's builds use its own login
for e in $envs; do
  print -rn -- "$KEY_ID" | secret $e ASC_KEY_ID
  print -rn -- "$ISSUER" | secret $e ASC_ISSUER_ID
  secret $e ASC_PRIVATE_KEY < "$P8"
done

if [ $HOSTED = 1 ]; then
say "Signing identities (allow each export)"
PASS=$(openssl rand -hex 24)
# One .p12 can hold several identities, but openssl only packs one key at a time, so
# each identity is exported from the login keychain and packed on its own, then joined
# into one secret, one base64 .p12 per line.
security export -k login.keychain-db -t identities -f pkcs12 -P "$PASS" -o "$TMP/all.p12" > /dev/null
/usr/bin/openssl pkcs12 -in "$TMP/all.p12" -passin "pass:$PASS" -nodes -out "$TMP/all.pem" 2> /dev/null
python3 - "$TMP" "$TEAM_ID" <<'PY'
import re, sys
tmp, team = sys.argv[1], sys.argv[2]
pem = open(f"{tmp}/all.pem").read()
blocks = re.findall(r"(Bag Attributes.*?-----END [A-Z ]+-----)", pem, re.S)
keys, certs = {}, {}
for b in blocks:
    kid = re.search(r"localKeyID: ([0-9A-F ]+)", b)
    if not kid:
        continue
    kid = kid.group(1).strip()
    if "PRIVATE KEY-----" in b:
        keys[kid] = b
    else:
        name = re.search(r"friendlyName: (.*)", b)
        certs[kid] = (name.group(1).strip() if name else "", b)
wanted = ["Apple Distribution", "Developer ID Application", "Mac Installer Distribution",
          "3rd Party Mac Developer Installer", "Developer ID Installer"]
n = 0
for kid, (name, cert) in certs.items():
    if f"({team})" in name and any(name.startswith(w + ":") for w in wanted) and kid in keys:
        n += 1
        open(f"{tmp}/id{n}.pem", "w").write(keys[kid] + "\n" + cert + "\n")
        print(f"    {name.split(':')[0]}")
open(f"{tmp}/count", "w").write(str(n))
PY
: > "$TMP/p12s"
for i in $(seq 1 "$(cat $TMP/count)"); do
  /usr/bin/openssl pkcs12 -export -in "$TMP/id$i.pem" -passout "pass:$PASS" -out "$TMP/id$i.p12" 2> /dev/null
  base64 -i "$TMP/id$i.p12" | tr -d '\n' >> "$TMP/p12s"; echo >> "$TMP/p12s"
done
for e in testflight app-store; do
  secret $e SIGNING_P12 < "$TMP/p12s"
  print -rn -- "$PASS" | secret $e SIGNING_P12_PASSWORD
done

say "Sparkle update-signing key"
[ -x "$SPARKLE" ] || die "no $SPARKLE (run appstore/tools/mac-github.sh once to download Sparkle)"
"$SPARKLE" --account bricks -x "$TMP/sparkle" > /dev/null
secret app-store SPARKLE_PRIVATE_KEY < "$TMP/sparkle"

say "Website deploy key ($SITE_REPO, write) for the update feed"
ssh-keygen -q -t ed25519 -N "" -C "bricks-ci" -f "$TMP/site"
old=$(gh api "repos/$SITE_REPO/keys" -q '.[] | select(.title=="BRICKS! CI") | .id')
[ -n "$old" ] && gh api -X DELETE "repos/$SITE_REPO/keys/$old"
gh repo deploy-key add "$TMP/site.pub" --repo $SITE_REPO --title "BRICKS! CI" --allow-write > /dev/null
secret app-store SITE_DEPLOY_KEY < "$TMP/site"

say "Cloudflare (the website is a Worker)"
echo "    Make a token at https://dash.cloudflare.com/profile/api-tokens with the template"
echo "    \"Edit Cloudflare Workers\", limited to your account."
read -rs "token?    Paste the token (hidden): "; echo
[ -n "$token" ] && print -rn -- "$token" | secret app-store CLOUDFLARE_API_TOKEN
read -r "account?    Cloudflare account ID (dashboard › Workers & Pages, right column): "
[ -n "$account" ] && print -rn -- "$account" | secret app-store CLOUDFLARE_ACCOUNT_ID

fi

say "Android upload key and Play service account"
base64 -i "$HOME/.keys/bricks-upload.jks" | tr -d '\n' | secret play BRICKS_UPLOAD_JKS
security find-generic-password -s bricks-android-upload -w | tr -d '\n' | secret play BRICKS_UPLOAD_PASSWORD
secret play PLAY_SERVICE_ACCOUNT_JSON < "$HOME/.keys/play-bricks.json"

# --- 4. the runner -----------------------------------------------------------------

if [ $HOSTED = 0 ]; then
  say "This Mac as the Apple runner ($RUNNER_DIR)"
  if [ -f "$RUNNER_DIR/.runner" ]; then
    echo "    already set up"
  else
    mkdir -p "$RUNNER_DIR"
    gh release download -R actions/runner --pattern 'actions-runner-osx-arm64-*.tar.gz' -D "$TMP" --clobber
    tar -xzf "$TMP"/actions-runner-osx-arm64-*.tar.gz -C "$RUNNER_DIR"
    token=$(gh api -X POST "repos/$REPO/actions/runners/registration-token" -q .token)
    (cd "$RUNNER_DIR" && ./config.sh --unattended --url "https://github.com/$REPO" --token "$token" \
      --name "$(scutil --get LocalHostName)-bricks" --labels bricks-mac --work _work --replace > /dev/null)
    (cd "$RUNNER_DIR" && ./svc.sh install > /dev/null && ./svc.sh start > /dev/null)
    echo "    installed; it starts with Wilson's login (remove: cd $RUNNER_DIR && ./svc.sh uninstall && ./config.sh remove)"
  fi
fi

say "Outside pull requests wait for approval before running anything"
gh api -X PUT "repos/$REPO/actions/permissions/fork-pr-contributor-approval" -f approval_policy=all_external_contributors > /dev/null

# --- 5. variables and branch rules ----------------------------------------------------

say "Variables"
gh variable set XCODE_VERSION --repo $REPO --body 27.1
if [ $HOSTED = 1 ]; then gh variable set APPLE_RUNNER --repo $REPO --body '"macos-27"'
else gh variable delete APPLE_RUNNER --repo $REPO 2>/dev/null || true; fi
gh variable list --repo $REPO | grep -q PLAY_PRODUCTION || gh variable set PLAY_PRODUCTION --repo $REPO --body false
echo "    XCODE_VERSION=27.1, PLAY_PRODUCTION=$(gh variable get PLAY_PRODUCTION --repo $REPO)"

ruleset() { # name branch merge-methods checks...
  local name=$1 branch=$2 methods=$3; shift 3
  local checks=$(printf '{"context":"%s"},' "$@"); checks="[${checks%,}]"
  local id=$(gh api "repos/$REPO/rulesets" -q ".[] | select(.name==\"$name\") | .id")
  local body=$(cat <<EOF
{"name": "$name", "target": "branch", "enforcement": "active", "bypass_actors": [],
 "conditions": {"ref_name": {"include": ["refs/heads/$branch"], "exclude": []}},
 "rules": [
   {"type": "deletion"}, {"type": "non_fast_forward"},
   {"type": "pull_request", "parameters": {"required_approving_review_count": 0,
     "dismiss_stale_reviews_on_push": false, "require_code_owner_review": false,
     "require_last_push_approval": false, "required_review_thread_resolution": false,
     "allowed_merge_methods": $methods}},
   {"type": "required_status_checks", "parameters": {"strict_required_status_checks_policy": false,
     "required_status_checks": $checks}}
 ]}
EOF
)
  if [ -n "$id" ]; then echo "$body" | gh api -X PUT "repos/$REPO/rulesets/$id" --input - > /dev/null
  else echo "$body" | gh api -X POST "repos/$REPO/rulesets" --input - > /dev/null; fi
  echo "    $name"
}
say "Branch rules"
# main keeps dev's commits (merge commits only), so the builds tagged on dev are found from main.
ruleset "main: only dev, by pull request" main '["merge"]' \
  "Comes from dev" "Release text ready" "Translations" "Leaderboard server" "Android" "Apple"
ruleset "dev: pull requests that pass" dev '["merge","squash","rebase"]' \
  "Translations" "Leaderboard server" "Android" "Apple"

say "Done. Next: merge the pipeline's pull request into dev; check Actions › dev → TestFlight."
