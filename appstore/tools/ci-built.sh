#!/bin/bash
# Which CI build is this commit's app? Prints the number of the newest build the dev
# pipeline made (git tags ci/apple-<build> and ci/android-<versionCode>, on commits
# reachable from HEAD) if the app's files are the same as at HEAD; prints nothing if the
# app has changed since, or was never built. Used by .github/workflows.
#
#   appstore/tools/ci-built.sh apple      iPhone/iPad/Watch, Mac, Apple TV and Vision Pro
#   appstore/tools/ci-built.sh android
set -euo pipefail
cd "$(dirname "$0")/../.."
case ${1:-} in
  apple) paths=(BRICKS BRICKSWidget BRICKS.xcodeproj) ;;
  android) paths=(android ':(exclude)android/*.md') ;;
  *) sed -n '2,9p' "$0" | sed 's/^# \{0,1\}//'; exit 2 ;;
esac
tag=$(git tag --merged HEAD --list "ci/$1-*" --sort=-v:refname | head -1)
[ -n "$tag" ] || exit 0
# The build number CI sets is never committed, so the tagged tree is the built tree.
git diff --quiet "$tag" HEAD -- "${paths[@]}" && echo "${tag#ci/$1-}"
exit 0
