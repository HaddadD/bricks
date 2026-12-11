#!/bin/zsh
# Builds and uploads BRICKS! for Google Play, and builds the APK for GitHub releases.
#
#   android/tools/play.sh bundle              signed .aab of the play flavor, for a manual upload
#   android/tools/play.sh listing             push store text and graphics (src/main/play)
#   android/tools/play.sh publish             upload the .aab (with its release notes) to Closed testing,
#                                             as a draft; the listing text and graphics go with `listing`
#   android/tools/play.sh publish --roll-out  ...and send it to testers straight away
#   android/tools/play.sh promote             move the latest Closed testing release to Production, as a draft
#   android/tools/play.sh promote --roll-out  ...and release it to everyone straight away
#   android/tools/play.sh github              signed APK of the github flavor, BRICKS-<version>.apk, to
#                                             attach by hand to a GitHub release tagged android-<version>
#
# Only the play flavor goes to Google Play; the github flavor (which may install updates)
# never does. Secrets stay outside the repo:
#   upload key        ~/.keys/bricks-upload.jks, password in the Keychain ("bricks-android-upload")
#   service account   ${BRICKS_PLAY_KEY_PATH:-~/.keys/play-bricks.json}
# (CI sets BRICKS_UPLOAD_STORE, BRICKS_UPLOAD_PASSWORD and ANDROID_PUBLISHER_CREDENTIALS.)
# Extra Gradle arguments go in BRICKS_GRADLE_ARGS, e.g. "-Pbricks.versionCode=312".
set -euo pipefail

script="${0:A}"
cd "${0:A:h}/.."
export JAVA_HOME="${JAVA_HOME:-$(brew --prefix openjdk@17)/libexec/openjdk.jdk/Contents/Home}"

# In CI (.github/workflows) all three come from the environment instead.
export BRICKS_UPLOAD_STORE="${BRICKS_UPLOAD_STORE:-$HOME/.keys/bricks-upload.jks}"
[[ -f $BRICKS_UPLOAD_STORE ]] || { echo "No upload key at $BRICKS_UPLOAD_STORE" >&2; exit 1; }
export BRICKS_UPLOAD_PASSWORD="${BRICKS_UPLOAD_PASSWORD:-$(security find-generic-password -s bricks-android-upload -w)}"

need_credentials() {
  [[ -n ${ANDROID_PUBLISHER_CREDENTIALS:-} ]] && return
  local key="${BRICKS_PLAY_KEY_PATH:-$HOME/.keys/play-bricks.json}"
  [[ -f $key ]] || { echo "No service account key at $key (see android/README.md, Google Play)" >&2; exit 1; }
  export ANDROID_PUBLISHER_CREDENTIALS="$(<"$key")"
}

case "${1:-}" in
  bundle)
    ./gradlew --quiet ${=BRICKS_GRADLE_ARGS:-} bundlePlayRelease
    echo "Signed bundle: $PWD/app/build/outputs/bundle/playRelease/app-play-release.aab"
    ;;
  listing)
    need_credentials
    ./gradlew --quiet ${=BRICKS_GRADLE_ARGS:-} publishPlayReleaseListing
    ;;
  publish)
    need_credentials
    if [[ ${2:-} == --roll-out ]]; then
      ./gradlew --quiet ${=BRICKS_GRADLE_ARGS:-} publishPlayReleaseBundle --release-status completed
    else
      ./gradlew --quiet ${=BRICKS_GRADLE_ARGS:-} publishPlayReleaseBundle
    fi
    ;;
  promote)
    need_credentials
    if [[ ${2:-} == --roll-out ]]; then
      ./gradlew --quiet ${=BRICKS_GRADLE_ARGS:-} promotePlayReleaseArtifact --from-track alpha --promote-track production --release-status completed
    else
      ./gradlew --quiet ${=BRICKS_GRADLE_ARGS:-} promotePlayReleaseArtifact --from-track alpha --promote-track production
    fi
    ;;
  github)
    ./gradlew --quiet ${=BRICKS_GRADLE_ARGS:-} assembleGithubRelease
    version="$(sed -n 's/^ *versionName = "\(.*\)"$/\1/p' app/build.gradle.kts)"
    apk="$PWD/app/build/outputs/apk/github/release/BRICKS-$version.apk"
    cp app/build/outputs/apk/github/release/app-github-release.apk "$apk"
    echo "Signed APK for the GitHub release android-$version: $apk"
    ;;
  *)
    sed -n '2,20p' "$script" | sed 's/^# \{0,1\}//'
    exit 1
    ;;
esac
