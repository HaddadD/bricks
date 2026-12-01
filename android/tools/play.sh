#!/bin/zsh
# Builds and uploads BRICKS! for Google Play.
#
#   android/tools/play.sh bundle              signed .aab for a manual upload (the very first one)
#   android/tools/play.sh listing             push store text and graphics (src/main/play)
#   android/tools/play.sh publish             upload the .aab and listing to Closed testing, as a draft
#   android/tools/play.sh publish --roll-out  ...and send it to testers straight away
#   android/tools/play.sh promote             move the latest Closed testing release to Production, as a draft
#
# Secrets stay outside the repo:
#   upload key        ~/.keys/bricks-upload.jks, password in the Keychain ("bricks-android-upload")
#   service account   ${BRICKS_PLAY_KEY_PATH:-~/.keys/play-bricks.json}
set -euo pipefail

cd "${0:A:h}/.."
export JAVA_HOME="${JAVA_HOME:-$(brew --prefix openjdk@17)/libexec/openjdk.jdk/Contents/Home}"

export BRICKS_UPLOAD_STORE="$HOME/.keys/bricks-upload.jks"
[[ -f $BRICKS_UPLOAD_STORE ]] || { echo "No upload key at $BRICKS_UPLOAD_STORE" >&2; exit 1; }
export BRICKS_UPLOAD_PASSWORD="$(security find-generic-password -s bricks-android-upload -w)"

need_credentials() {
  local key="${BRICKS_PLAY_KEY_PATH:-$HOME/.keys/play-bricks.json}"
  [[ -f $key ]] || { echo "No service account key at $key (see android/README.md, Google Play)" >&2; exit 1; }
  export ANDROID_PUBLISHER_CREDENTIALS="$(<"$key")"
}

case "${1:-}" in
  bundle)
    ./gradlew --quiet bundleRelease
    echo "Signed bundle: $PWD/app/build/outputs/bundle/release/app-release.aab"
    ;;
  listing)
    need_credentials
    ./gradlew --quiet publishListing
    ;;
  publish)
    need_credentials
    if [[ ${2:-} == --roll-out ]]; then
      ./gradlew --quiet publishBundle --release-status completed
    else
      ./gradlew --quiet publishBundle
    fi
    ;;
  promote)
    need_credentials
    ./gradlew --quiet promoteArtifact --from-track alpha --promote-track production
    ;;
  *)
    sed -n '2,12p' "$0" | sed 's/^# \{0,1\}//'
    exit 1
    ;;
esac
