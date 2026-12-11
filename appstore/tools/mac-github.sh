#!/bin/zsh
# Builds BRICKS! for Mac outside the App Store, for GitHub releases.
#
#   appstore/tools/mac-github.sh             archive with Sparkle, sign with Developer ID, notarize
#   appstore/tools/mac-github.sh --publish   ...then release it as mac-<version> on GitHub and add
#                                            it to the update feed, www.wilsonlam.ca/bricks/appcast.xml
#
# It builds the version and build number already in the project (testflight.sh sets them),
# so the GitHub copy of a commit matches its TestFlight build. CI, which doesn't commit
# build numbers, passes the TestFlight build's number in BRICKS_BUILD instead. The GitHub
# copy is built with DIRECT: it updates itself with Sparkle instead of checking the Mac App
# Store.
#
# Needs, all outside the repo:
#   a Developer ID Application certificate in the login keychain
#   the Developer ID profile named in appstore/export/mac-github.plist, installed
#   Sparkle's update-signing key in the login keychain (account "bricks"; Sparkle's generate_keys),
#     or in SPARKLE_PRIVATE_KEY (CI)
#   the App Store Connect API key asc uses, for notarization (~/.keys/AuthKey_<key id>.p8)
#   for --publish: gh signed in, and the website repo at ../wilsonlam.ca (or BRICKS_SITE)
set -euo pipefail

cd "${0:A:h}/../.."
ROOT=$PWD
XCODE=${BRICKS_XCODE:-/Applications/Xcode-27.1.0.app}
export DEVELOPER_DIR="$XCODE/Contents/Developer"
TEAM_ID=76C669ZZ43
REPO=HaddadD/bricks
FEED=https://www.wilsonlam.ca/bricks/appcast.xml
ED_PUBLIC_KEY=LBX6AOZsGTnbplcgskOAOXTqXw6RSG4uJcROUa9hQL8=
SPARKLE_VERSION=2.10.1
SPARKLE_SHA256=1a856d2a9edb8e628de88121d7be04cf0e2167f8641650b78fca00b14244cf27
SITE=${BRICKS_SITE:-$ROOT/../wilsonlam.ca}
PBX=BRICKS.xcodeproj/project.pbxproj

PUBLISH=0
case "${1:-}" in
  --publish) PUBLISH=1 ;;
  "") ;;
  *) sed -n '2,17p' "$0" | sed 's/^# \{0,1\}//'; exit 1 ;;
esac

say() { print -P "%B==> $*%b"; }
die() { echo "error: $*" >&2; exit 1; }

# --- Checks ------------------------------------------------------------------------

[ -d "$XCODE" ] || die "no $XCODE (set BRICKS_XCODE)"
git diff --quiet HEAD -- . || die "tracked files have uncommitted changes; commit first so the build matches a commit"

values() { grep -E "^[[:space:]]*$1 = " "$PBX" | sed -E "s/.*= \"?([^\";]*)\"?;/\1/" | sort -u; }
VERSION=$(values MARKETING_VERSION)
BUILD=$(values CURRENT_PROJECT_VERSION)
[ "$(echo "$VERSION" | wc -l)" -eq 1 ] || die "targets disagree on MARKETING_VERSION"
[ "$(echo "$BUILD" | wc -l)" -eq 1 ] || die "targets disagree on CURRENT_PROJECT_VERSION"
BUILD=${BRICKS_BUILD:-$BUILD}

IDENTITY=$(security find-identity -v -p codesigning | awk '/"Developer ID Application:/ {print $2; exit}')
[ -n "$IDENTITY" ] || die "no Developer ID Application certificate in the keychain (docs/PUBLISHING.md, Mac outside the App Store)"
PROFILE=$(python3 -c 'import plistlib,sys; print(plistlib.load(open(sys.argv[1],"rb"))["provisioningProfiles"]["ca.wilsonlam.bricks"])' \
  appstore/export/mac-github.plist)
installed=(~/Library/MobileDevice/Provisioning\ Profiles/"$PROFILE".*(N) ~/Library/Developer/Xcode/UserData/Provisioning\ Profiles/"$PROFILE".*(N))
(( ${#installed} )) || die "Developer ID profile $PROFILE isn't installed (asc profiles local install --path ~/.keys/signing/BRICKS_mac_github.provisionprofile)"

if [ -n "${ASC_KEY_ID:-}" ] && [ -n "${ASC_ISSUER_ID:-}" ] && [ -n "${ASC_PRIVATE_KEY_PATH:-}" ]; then
  ASC_KEY_PATH=$ASC_PRIVATE_KEY_PATH   # CI: the key comes from the environment
else
  ASC_KEY_ID=$(asc auth status 2>/dev/null | python3 -c '
import json, sys
print(next(c["keyId"] for c in json.load(sys.stdin)["credentials"] if c.get("isDefault")))') \
    || die "no default asc profile (asc auth status)"
  ASC_ISSUER_ID=$(asc auth issuer-id 2>/dev/null) || die "asc auth issuer-id failed"
  ASC_KEY_PATH=${BRICKS_ASC_KEY_PATH:-$HOME/.keys/AuthKey_$ASC_KEY_ID.p8}
fi
[ -f "$ASC_KEY_PATH" ] || die "the API key's .p8 isn't at ~/.keys/AuthKey_<key id>.p8 (or set BRICKS_ASC_KEY_PATH)"
NOTARY=(--key "$ASC_KEY_PATH" --key-id "$ASC_KEY_ID" --issuer "$ASC_ISSUER_ID")

if [ $PUBLISH = 1 ]; then
  [ -d "$SITE/bricks" ] || die "no website repo at $SITE (set BRICKS_SITE)"
  git branch -r --contains HEAD | grep -q "origin/" || die "push this commit to origin first; the GitHub release points at it"
fi

# --- Sparkle -----------------------------------------------------------------------

SP=$ROOT/build/sparkle-$SPARKLE_VERSION
if [ ! -d "$SP/Sparkle.framework" ]; then
  say "Downloading Sparkle $SPARKLE_VERSION"
  mkdir -p "$SP"
  curl -fsSL -o "$SP/Sparkle-$SPARKLE_VERSION.tar.xz" \
    "https://github.com/sparkle-project/Sparkle/releases/download/$SPARKLE_VERSION/Sparkle-$SPARKLE_VERSION.tar.xz"
  echo "$SPARKLE_SHA256  $SP/Sparkle-$SPARKLE_VERSION.tar.xz" | shasum -a 256 -c - >/dev/null || die "Sparkle download doesn't match its checksum"
  tar -xf "$SP/Sparkle-$SPARKLE_VERSION.tar.xz" -C "$SP"
fi
if [ -n "${SPARKLE_PRIVATE_KEY:-}" ]; then   # CI: the key comes from a secret, into the keychain
  key_file=$(mktemp); printf '%s\n' "$SPARKLE_PRIVATE_KEY" > "$key_file"
  "$SP/bin/generate_keys" --account bricks -f "$key_file" >/dev/null; rm -f "$key_file"
fi
"$SP/bin/generate_keys" --account bricks -p >/dev/null 2>&1 \
  || die "no Sparkle signing key in the keychain (build/sparkle-$SPARKLE_VERSION/bin/generate_keys --account bricks)"

# --- Archive -----------------------------------------------------------------------

RUN=$ROOT/build/github-mac/$VERSION-$BUILD
rm -rf "$RUN"; mkdir -p "$RUN"
say "Archiving BRICKS! $VERSION ($BUILD) for Mac with Sparkle (log: $RUN/archive.log)"
xcodebuild -project BRICKS.xcodeproj -scheme BRICKS -configuration Release \
  -destination generic/platform=macOS -archivePath "$RUN/BRICKS.xcarchive" -derivedDataPath "$ROOT/build/dd-mac-github" \
  archive CODE_SIGN_STYLE=Manual CODE_SIGN_IDENTITY="Developer ID Application" DEVELOPMENT_TEAM=$TEAM_ID \
  PROVISIONING_PROFILE_SPECIFIER="$PROFILE" CURRENT_PROJECT_VERSION="$BUILD" CODE_SIGN_ENTITLEMENTS=appstore/export/mac-github.entitlements \
  SWIFT_ACTIVE_COMPILATION_CONDITIONS='$(inherited) DIRECT' FRAMEWORK_SEARCH_PATHS="\"$SP\"" \
  > "$RUN/archive.log" 2>&1 || { grep -E "error:" "$RUN/archive.log" | sort -u | head -10 >&2; die "archive failed"; }

APP="$RUN/BRICKS.app"
ditto "$RUN/BRICKS.xcarchive/Products/Applications/BRICKS.app" "$APP"
got="$(plutil -extract CFBundleShortVersionString raw "$APP/Contents/Info.plist") ($(plutil -extract CFBundleVersion raw "$APP/Contents/Info.plist"))"
[ "$got" = "$VERSION ($BUILD)" ] || die "archive is $got, expected $VERSION ($BUILD)"

# --- Sparkle in, then sign from the inside out --------------------------------------
# Sparkle's own instructions for a sandboxed app: its installer runs as an XPC service the
# app may look up, and nothing is signed with --deep.

say "Adding Sparkle and signing with Developer ID"
PL="$APP/Contents/Info.plist"
plutil -replace SUFeedURL -string "$FEED" "$PL"
plutil -replace SUPublicEDKey -string "$ED_PUBLIC_KEY" "$PL"
plutil -replace SUEnableInstallerLauncherService -bool YES "$PL"
plutil -replace SUEnableAutomaticChecks -bool YES "$PL"
mkdir -p "$APP/Contents/Frameworks"
ditto "$SP/Sparkle.framework" "$APP/Contents/Frameworks/Sparkle.framework"

codesign -d --entitlements - --xml "$APP" > "$RUN/entitlements.plist" 2>/dev/null
python3 - "$RUN/entitlements.plist" <<'EOF'
import plistlib, sys
p = sys.argv[1]
e = plistlib.load(open(p, "rb"))
e["com.apple.security.temporary-exception.mach-lookup.global-name"] = [
    "ca.wilsonlam.bricks-spks", "ca.wilsonlam.bricks-spki"]
plistlib.dump(e, open(p, "wb"))
EOF

F="$APP/Contents/Frameworks/Sparkle.framework"
sign() { codesign --force --sign "$IDENTITY" --options runtime --timestamp "$@" > /dev/null 2>&1; }
sign "$F/Versions/B/XPCServices/Installer.xpc"
sign --preserve-metadata=entitlements "$F/Versions/B/XPCServices/Downloader.xpc"
sign "$F/Versions/B/Autoupdate"
sign "$F/Versions/B/Updater.app"
sign "$F"
sign --entitlements "$RUN/entitlements.plist" "$APP"
codesign --verify --deep --strict "$APP" || die "signature doesn't verify"

# --- Notarize ----------------------------------------------------------------------

say "Notarizing (usually a few minutes)"
ditto -c -k --keepParent "$APP" "$RUN/notarize.zip"
xcrun notarytool submit "$RUN/notarize.zip" "${NOTARY[@]}" --wait --output-format json > "$RUN/notary.json" \
  || true
nstatus=$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1])).get("status",""))' "$RUN/notary.json" 2>/dev/null || true)
if [ "$nstatus" != Accepted ]; then
  id=$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1])).get("id",""))' "$RUN/notary.json" 2>/dev/null || true)
  [ -n "$id" ] && xcrun notarytool log "$id" "${NOTARY[@]}" "$RUN/notary-log.json" >/dev/null 2>&1
  die "notarization: ${nstatus:-failed} (see $RUN/notary.json${id:+ and $RUN/notary-log.json})"
fi
xcrun stapler staple "$APP" > /dev/null
spctl --assess --type execute "$APP" || die "Gatekeeper rejects the app"
echo "    notarized and stapled"

ZIP_NAME="BRICKS-$VERSION-mac.zip"
ZIP="$RUN/$ZIP_NAME"
ditto -c -k --sequesterRsrc --keepParent "$APP" "$ZIP"
SIGNATURE=$("$SP/bin/sign_update" --account bricks "$ZIP")   # sparkle:edSignature="…" length="…"
echo "    $ZIP"

[ $PUBLISH = 1 ] || { say "Built. Publish with: appstore/tools/mac-github.sh --publish"; exit 0; }

# --- GitHub release ----------------------------------------------------------------

whats_new=$(python3 - "$VERSION" <<'EOF'
import json, os, sys
v = sys.argv[1]
for p in (f"metadata/platforms/mac/{v}/en-US.json", f"metadata/version/{v}/en-US.json"):
    if os.path.exists(p):
        print(json.load(open(p)).get("whatsNew", "").strip()); break
EOF
)
TAG=mac-$VERSION
notes="BRICKS! for Mac, version $VERSION (build $BUILD). Needs macOS 13 or later.

${whats_new:+**What's new:** $whats_new

}**To install:** download \`$ZIP_NAME\`, open it, and drag BRICKS! into your Applications folder. It's signed and notarized by Apple.

This copy updates itself: when a new version is out, BRICKS! offers to install it. It doesn't get updates from the Mac App Store, which has its own copy."

say "GitHub release $TAG"
if gh release view "$TAG" --repo $REPO > /dev/null 2>&1; then
  gh release upload "$TAG" "$ZIP" --repo $REPO --clobber
  gh release edit "$TAG" --repo $REPO --notes "$notes" > /dev/null
else
  gh release create "$TAG" "$ZIP" --repo $REPO --target "$(git rev-parse HEAD)" \
    --title "BRICKS! for Mac $VERSION" --notes "$notes" > /dev/null
fi
URL="https://github.com/$REPO/releases/download/$TAG/$ZIP_NAME"
curl -fsIL -o /dev/null "$URL" || die "$URL isn't downloadable yet"
echo "    $URL"

# --- Update feed -------------------------------------------------------------------

say "Adding $VERSION ($BUILD) to $FEED"
python3 - "$SITE/bricks/appcast.xml" "$VERSION" "$BUILD" "$URL" "$SIGNATURE" "$whats_new" <<'EOF'
import email.utils, html, os, re, sys
path, version, build, url, signature, notes = sys.argv[1:]
head = """<?xml version="1.0" encoding="utf-8"?>
<rss version="2.0" xmlns:sparkle="http://www.andymatuschak.org/xml-namespaces/sparkle">
  <channel>
    <title>BRICKS! for Mac</title>
    <link>https://www.wilsonlam.ca/bricks/</link>
    <description>Updates to the copy of BRICKS! for Mac from GitHub releases.</description>
    <language>en</language>
"""
tail = "  </channel>\n</rss>\n"
items = []
if os.path.exists(path):
    items = re.findall(r"    <item>.*?</item>\n", open(path).read(), re.S)
# The release keeps one zip per version (replaced with --clobber), so an earlier build of
# this version would now point at the new zip with the old signature: drop it too.
items = [i for i in items if f"<sparkle:version>{build}</sparkle:version>" not in i
         and f"<sparkle:shortVersionString>{version}</sparkle:shortVersionString>" not in i]
item = f"""    <item>
      <title>Version {version}</title>
      <pubDate>{email.utils.formatdate(usegmt=True)}</pubDate>
      <sparkle:version>{build}</sparkle:version>
      <sparkle:shortVersionString>{version}</sparkle:shortVersionString>
      <sparkle:minimumSystemVersion>13.0</sparkle:minimumSystemVersion>
      <description><![CDATA[<p>{html.escape(notes)}</p>]]></description>
      <enclosure url="{url}" type="application/octet-stream" {signature}/>
    </item>
"""
open(path, "w").write(head + item + "".join(items) + tail)
EOF
git -C "$SITE" add bricks/appcast.xml
git -C "$SITE" commit -q -m "BRICKS! for Mac $VERSION ($BUILD) in the update feed"
git -C "$SITE" push -q
# The site is served by a Cloudflare Worker; a push alone doesn't publish it.
"$SITE/deploy.sh" > "$RUN/site-deploy.log" 2>&1 || die "website deploy failed (see $RUN/site-deploy.log)"
for i in {1..30}; do
  curl -fsS "$FEED?$RANDOM" 2>/dev/null | grep -q "<sparkle:version>$BUILD</sparkle:version>" && { echo "    live"; break; }
  [ $i = 30 ] && echo "    pushed; the feed isn't showing it yet (check $RUN/site-deploy.log)"
  sleep 10
done
say "Done: $URL"
