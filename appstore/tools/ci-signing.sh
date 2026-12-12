#!/bin/bash
# Sets up one of GitHub's own Macs to sign and upload BRICKS!, from the repository's
# secrets. Not needed on Wilson's Mac (the self-hosted runner), where the keys already are
# (docs/PUBLISHING.md#signing). Nothing it writes is in the repo or the log.
#
#   appstore/tools/ci-signing.sh            API key, certificates and every pinned profile
#   appstore/tools/ci-signing.sh api-key    just the API key (for asc on a Linux runner)
#
# Reads from the environment (the workflow passes the secrets in):
#   ASC_KEY_ID, ASC_ISSUER_ID, ASC_PRIVATE_KEY   the App Store Connect API key (.p8 text)
#   SIGNING_P12, SIGNING_P12_PASSWORD           the Apple Distribution, Mac Installer
#                                               Distribution and Developer ID Application
#                                               identities: one base64 .p12 per line
#                                               (appstore/tools/ci-setup.sh makes it)
# Writes the ASC_* variables (and BRICKS_ASC_KEY_PATH) to $GITHUB_ENV for later steps.
set -euo pipefail

die() { echo "::error::$*" >&2; exit 1; }
cd "$(dirname "$0")/../.."
TMP=${RUNNER_TEMP:?run this in GitHub Actions}
APP_ID=6828698183

: "${ASC_KEY_ID:?ASC_KEY_ID secret missing}" "${ASC_ISSUER_ID:?ASC_ISSUER_ID secret missing}"
: "${ASC_PRIVATE_KEY:?ASC_PRIVATE_KEY secret missing}"

# --- API key -----------------------------------------------------------------------

KEY_PATH="$TMP/AuthKey_$ASC_KEY_ID.p8"
printf '%s\n' "$ASC_PRIVATE_KEY" > "$KEY_PATH"
chmod 600 "$KEY_PATH"
{
  echo "ASC_KEY_ID=$ASC_KEY_ID"
  echo "ASC_ISSUER_ID=$ASC_ISSUER_ID"
  echo "ASC_PRIVATE_KEY_PATH=$KEY_PATH"
  echo "BRICKS_ASC_KEY_PATH=$KEY_PATH"
  echo "ASC_BYPASS_KEYCHAIN=1"
} >> "$GITHUB_ENV"
export ASC_PRIVATE_KEY_PATH=$KEY_PATH ASC_BYPASS_KEYCHAIN=1
asc versions list --app $APP_ID --limit 1 --output json > /dev/null || die "the API key doesn't work with App Store Connect"
echo "API key ready"
[ "${1:-}" = api-key ] && exit 0

# --- Certificates ------------------------------------------------------------------

: "${SIGNING_P12:?SIGNING_P12 secret missing}" "${SIGNING_P12_PASSWORD:?SIGNING_P12_PASSWORD secret missing}"
KEYCHAIN="$TMP/bricks.keychain-db"
KEYCHAIN_PASSWORD=$(openssl rand -hex 24)
security create-keychain -p "$KEYCHAIN_PASSWORD" "$KEYCHAIN"
security set-keychain-settings -lut 21600 "$KEYCHAIN"
security unlock-keychain -p "$KEYCHAIN_PASSWORD" "$KEYCHAIN"
# One base64 .p12 per line, one identity each (ci-setup.sh packs them that way).
while IFS= read -r line; do
  [ -n "$line" ] || continue
  echo "$line" | base64 --decode > "$TMP/signing.p12"
  security import "$TMP/signing.p12" -k "$KEYCHAIN" -P "$SIGNING_P12_PASSWORD" -A -f pkcs12 > /dev/null
done <<< "$SIGNING_P12"
rm -f "$TMP/signing.p12"
security set-key-partition-list -S apple-tool:,apple:,codesign: -s -k "$KEYCHAIN_PASSWORD" "$KEYCHAIN" > /dev/null
# First in the search list and the default, so xcodebuild, codesign, productbuild and
# Sparkle's tools all find it.
security list-keychains -d user -s "$KEYCHAIN" $(security list-keychains -d user | tr -d '"')
security default-keychain -d user -s "$KEYCHAIN"
ids=$(security find-identity -v "$KEYCHAIN")
for want in "Apple Distribution" "Developer ID Application"; do
  echo "$ids" | grep -q "\"$want:" || die "the .p12 has no $want identity"
done
# Installer identities don't count as code signing, so look for the certificate.
security find-certificate -a -c "Mac Installer Distribution" "$KEYCHAIN" > /dev/null 2>&1 \
  || security find-certificate -a -c "3rd Party Mac Developer Installer" "$KEYCHAIN" > /dev/null 2>&1 \
  || die "no Mac Installer Distribution identity in SIGNING_P12"
echo "certificates in a temporary keychain"

# --- Profiles ----------------------------------------------------------------------
# Every profile appstore/export/*.plist pins, fetched by UUID, so a remade profile only
# needs its new UUID committed.

asc profiles list --limit 200 --paginate --fields name,uuid,profileContent,profileState --output json \
  > "$TMP/profiles.json"
python3 - "$TMP/profiles.json" appstore/export/*.plist <<'PY'
import base64, json, os, plistlib, sys
profiles = {p["attributes"]["uuid"]: p["attributes"] for p in json.load(open(sys.argv[1]))["data"]}
home = os.path.expanduser("~")
dirs = [f"{home}/Library/MobileDevice/Provisioning Profiles",
        f"{home}/Library/Developer/Xcode/UserData/Provisioning Profiles"]
for d in dirs:
    os.makedirs(d, exist_ok=True)
missing = []
for plist in sys.argv[2:]:
    for bundle, uuid in plistlib.load(open(plist, "rb")).get("provisioningProfiles", {}).items():
        p = profiles.get(uuid)
        if not p:
            missing.append(f"{os.path.basename(plist)}: {bundle} {uuid}")
            continue
        ext = ".provisionprofile" if "mac" in os.path.basename(plist) else ".mobileprovision"
        for d in dirs:
            open(f"{d}/{uuid}{ext}", "wb").write(base64.b64decode(p["profileContent"]))
        print(f"profile {p['name']} ({p['profileState']})")
if missing:
    sys.exit("::error::profiles not on App Store Connect: " + "; ".join(missing))
PY
rm -f "$TMP/profiles.json"
