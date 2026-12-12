#!/bin/bash
# Picks the Xcode App Store Connect accepts (XCODE_VERSION, default 27.1) on a CI Mac and
# hands it to later steps (BRICKS_XCODE, DEVELOPER_DIR), and makes sure asc is installed.
# On Wilson's Mac (the self-hosted runner) that's /Applications/Xcode-27.1.0.app; GitHub's
# own Macs name it /Applications/Xcode_27.1.app.
set -euo pipefail
v=${XCODE_VERSION:-27.1}
for x in "/Applications/Xcode-$v.0.app" "/Applications/Xcode-$v.app" "/Applications/Xcode_$v.app" "/Applications/Xcode_$v.0.app" ""; do
  [ -n "$x" ] && [ -d "$x" ] && break
done
if [ -z "$x" ]; then
  echo "::error::Xcode $v isn't on this Mac. Install it (xcodes install $v), or set the repository variables XCODE_VERSION / APPLE_RUNNER."
  ls -d /Applications/Xcode* >&2 || true
  exit 1
fi
echo "BRICKS_XCODE=$x" >> "$GITHUB_ENV"
echo "DEVELOPER_DIR=$x/Contents/Developer" >> "$GITHUB_ENV"
echo "Xcode: $x"
command -v asc > /dev/null || brew install asc
