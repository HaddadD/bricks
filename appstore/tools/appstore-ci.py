#!/usr/bin/env python3
"""The App Store half of the pipeline (.github/workflows): what docs/RELEASE-PLAYBOOK.md
section 3 does by hand, for the version in the project and a build already on TestFlight.

  appstore-ci.py check                 the release text for the project's version is complete
                                       (run on every pull request into main; changes nothing)
  appstore-ci.py submit BUILD          push the text, create or reuse the versions, attach BUILD
                                       and submit iPhone/iPad, Mac and Vision Pro for App Review
  appstore-ci.py release [--dry-run]   once every platform is approved, release them, iOS last

Apple TV is left out (its 1.6 was rejected under 4.3(a); see the playbook). Needs asc
signed in (in CI: ASC_KEY_ID, ASC_ISSUER_ID, ASC_PRIVATE_KEY_PATH).
"""
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import time

APP = "6828698183"
ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
PLATFORMS = ["MAC_OS", "VISION_OS", "IOS"]          # release order: iOS last
FOLDER = {"IOS": None, "MAC_OS": "mac", "VISION_OS": "vision"}
NOTES = {"IOS": "ios", "MAC_OS": "mac", "VISION_OS": "vision"}
LOCALES = ["en-US", "zh-Hans", "zh-Hant"]

EDITABLE = {"PREPARE_FOR_SUBMISSION", "READY_FOR_REVIEW", "DEVELOPER_REJECTED", "REJECTED",
            "UNRESOLVED_ISSUES", "METADATA_REJECTED", "INVALID_BINARY"}
IN_REVIEW = {"WAITING_FOR_REVIEW", "IN_REVIEW"}
APPROVED = {"PENDING_DEVELOPER_RELEASE"}
LIVE = {"READY_FOR_DISTRIBUTION", "PROCESSING_FOR_DISTRIBUTION", "READY_FOR_SALE"}


def say(msg):
    print(f"==> {msg}", flush=True)


def fail(msg):
    print(f"::error::{msg}", flush=True)
    sys.exit(1)


def asc(*args, quiet=False):
    """Runs asc and returns its JSON. Output can hold contact details, so it isn't echoed."""
    cmd = ["asc", *args]
    if "--output" not in args:
        cmd += ["--output", "json"]
    r = subprocess.run(cmd, capture_output=True, text=True)
    if r.returncode != 0:
        if quiet:
            return None
        err = (r.stderr or r.stdout).strip().splitlines()
        fail(f"asc {' '.join(args[:2])} failed: {' / '.join(err[-3:])}")
    try:
        return json.loads(r.stdout) if r.stdout.strip() else {}
    except json.JSONDecodeError:
        return {"text": r.stdout}


def project_version():
    pbx = open(os.path.join(ROOT, "BRICKS.xcodeproj/project.pbxproj")).read()
    found = set(re.findall(r"MARKETING_VERSION = \"?([0-9.]+)\"?;", pbx))
    if len(found) != 1:
        fail(f"targets disagree on MARKETING_VERSION: {sorted(found)}")
    return found.pop()


def text_dir(platform, version):
    sub = FOLDER[platform]
    return os.path.join(ROOT, "metadata", "version" if sub is None else f"platforms/{sub}", version)


def versions(version):
    data = asc("versions", "list", "--app", APP, "--version", version, "--paginate")["data"]
    return {v["attributes"]["platform"]: v for v in data if v["attributes"]["platform"] in PLATFORMS}


def state(v):
    a = v["attributes"]
    return a.get("appVersionState") or a.get("appStoreState")


def vkey(s):
    return tuple(int(x) for x in s.split("."))


# --- check -------------------------------------------------------------------------

def check():
    version = project_version()
    problems = []
    for p in PLATFORMS:
        d = text_dir(p, version)
        for loc in LOCALES:
            f = os.path.join(d, f"{loc}.json")
            if not os.path.exists(f):
                problems.append(f"{os.path.relpath(f, ROOT)} is missing")
                continue
            try:
                j = json.load(open(f))
            except json.JSONDecodeError as e:
                problems.append(f"{os.path.relpath(f, ROOT)} isn't valid JSON ({e})")
                continue
            if not j.get("whatsNew", "").strip():
                problems.append(f"{os.path.relpath(f, ROOT)} has no whatsNew")
            elif len(j["whatsNew"]) > 4000:
                problems.append(f"{os.path.relpath(f, ROOT)}: whatsNew is over 4000 characters")
        n = os.path.join(ROOT, "metadata", "review-notes", f"{NOTES[p]}.txt")
        if not os.path.exists(n):
            problems.append(f"{os.path.relpath(n, ROOT)} is missing")
        elif len(open(n).read().strip()) > 4000:
            problems.append(f"{os.path.relpath(n, ROOT)} is over 4000 characters (App Review's limit)")
    if problems:
        print("Merging into main submits " + version + " to the App Store, so its text must be ready:")
        for x in problems:
            print(f"::error::{x}")
        print("Copy last release's folders (docs/RELEASE-PLAYBOOK.md, App Store release) and add whatsNew.")
        sys.exit(1)
    say(f"{version}: What's New and review notes are ready for {', '.join(PLATFORMS)}")


# --- submit ------------------------------------------------------------------------

def editable_app_info():
    infos = asc("apps", "info", "list", "--app", APP)["data"]
    if len(infos) < 2:
        return None
    live = {"READY_FOR_DISTRIBUTION", "READY_FOR_SALE"}
    editable = [i["id"] for i in infos if (i["attributes"].get("state") or i["attributes"].get("appStoreState")) not in live]
    return editable[0] if editable else None


def previous_live(platform, version):
    data = asc("versions", "list", "--app", APP, "--platform", platform, "--paginate")["data"]
    older = [v for v in data if vkey(v["attributes"]["versionString"]) < vkey(version)
             and (state(v) in LIVE or v["attributes"].get("appStoreState") in {"READY_FOR_SALE", "REPLACED_WITH_NEW_VERSION"})]
    older.sort(key=lambda v: vkey(v["attributes"]["versionString"]))
    return older[-1] if older else None


def build_id(platform, version, build):
    data = asc("builds", "list", "--app", APP, "--platform", platform, "--version", version,
               "--build-number", str(build), "--processing-state", "VALID")["data"]
    if not data:
        fail(f"{platform}: build {build} of {version} isn't on App Store Connect as VALID "
             "(did the dev pipeline upload it?)")
    return data[0]["id"]


def attached_build(version_id):
    rel = asc("versions", "list", "--app", APP, "--include", "build", "--paginate")
    for v in rel["data"]:
        if v["id"] == version_id:
            b = (v.get("relationships", {}).get("build") or {}).get("data")
            return b["id"] if b else None
    return None


def cancel_review(platform, version):
    subs = asc("review", "submissions-list", "--app", APP, "--platform", platform,
               "--state", "WAITING_FOR_REVIEW,IN_REVIEW,UNRESOLVED_ISSUES,READY_FOR_REVIEW")["data"]
    for s in subs:
        say(f"{platform}: withdrawing the review submission of an older build ({s['attributes']['state']})")
        asc("review", "submissions-update", "--id", s["id"], "--canceled=true", "--confirm")
    for _ in range(60):
        v = versions(version).get(platform)
        if v and state(v) in EDITABLE:
            return v
        time.sleep(15)
    fail(f"{platform}: {version} didn't come back from review after withdrawing it")


def push_text(platform, version, app_info):
    extra = ["--app-info", app_info] if app_info else []
    if platform == "IOS":
        d = os.path.join(ROOT, "metadata")
    else:   # asc metadata wants one version/ folder, so stage the platform's text that way
        d = tempfile.mkdtemp()
        os.makedirs(os.path.join(d, "version", version))
        for loc in LOCALES:
            shutil.copy(os.path.join(text_dir(platform, version), f"{loc}.json"),
                        os.path.join(d, "version", version))
    asc("metadata", "push", "--app", APP, "--version", version, "--platform", platform, "--dir", d, *extra)
    print(f"    text pushed ({', '.join(LOCALES)})")


def review_notes(platform, version_id, previous):
    notes = open(os.path.join(ROOT, "metadata", "review-notes", f"{NOTES[platform]}.txt")).read().strip()
    detail = asc("review", "details-for-version", "--version-id", version_id, quiet=True)
    if detail and detail.get("data"):
        asc("review", "details-update", "--id", detail["data"]["id"], "--notes", notes)
    else:   # copy the contact from the last release, never from this repo
        prev = previous and asc("review", "details-for-version", "--version-id", previous["id"], quiet=True)
        if not prev or not prev.get("data"):
            fail(f"{platform}: no review contact to copy; add App Review Information to this version by hand")
        a = prev["data"]["attributes"]
        asc("review", "details-create", "--version-id", version_id, "--notes", notes,
            "--contact-first-name", a.get("contactFirstName") or "", "--contact-last-name", a.get("contactLastName") or "",
            "--contact-email", a.get("contactEmail") or "", "--contact-phone", a.get("contactPhone") or "")
    print("    review notes up to date")


def submit(build):
    version = project_version()
    check()
    app_info = editable_app_info()
    have = versions(version)
    submitted = []
    for p in PLATFORMS:
        say(f"{p}: {version} ({build})")
        bid = build_id(p, version, build)
        previous = previous_live(p, version)
        v = have.get(p)
        if v is None:
            prev_a = previous["attributes"] if previous else {}
            args = ["versions", "create", "--app", APP, "--platform", p, "--version", version,
                    "--release-type", "MANUAL", "--if-exists", "skip"]
            if previous:
                args += ["--copy-metadata-from", prev_a["versionString"], "--exclude-fields", "whatsNew"]
            if prev_a.get("copyright"):
                args += ["--copyright", prev_a["copyright"]]
            asc(*args)
            v = versions(version)[p]
            print(f"    created {version} (copied from {prev_a.get('versionString', 'nothing')}), manual release")
        s = state(v)
        if s in IN_REVIEW:
            if attached_build(v["id"]) == bid:
                print(f"    already in review with build {build}")
                submitted.append(p)
                continue
            v = cancel_review(p, version)
        elif s not in EDITABLE:
            fail(f"{p}: {version} is {s}, so it can't take a new build. Raise MARKETING_VERSION on dev "
                 "(minor for features, patch for fixes) and merge again.")
        push_text(p, version, app_info)
        review_notes(p, v["id"], previous)
        asc("review", "submit", "--app", APP, "--version", version, "--platform", p,
            "--build-id", bid, "--confirm")
        print("    submitted for App Review")
        submitted.append(p)
    say(f"{version} ({build}) is in App Review on {', '.join(submitted)}. "
        "The release workflow releases them together once all are approved, iOS last.")


# --- release -----------------------------------------------------------------------

def release(dry=False):
    version = project_version()
    have = versions(version)
    states = {p: (state(have[p]) if p in have else "NOT_CREATED") for p in PLATFORMS}
    print("    " + ", ".join(f"{p} {s}" for p, s in states.items()))
    if all(s in LIVE for s in states.values()):
        say(f"{version} is live everywhere")
        return
    if not all(s in APPROVED | LIVE for s in states.values()):
        waiting = [p for p, s in states.items() if s not in APPROVED | LIVE]
        say(f"Holding {version}: waiting on {', '.join(waiting)}")
        if any(states[p] in {"REJECTED", "UNRESOLVED_ISSUES", "METADATA_REJECTED", "INVALID_BINARY"} for p in waiting):
            print(f"::warning::{version} was rejected on "
                  f"{', '.join(p for p in waiting if states[p] not in IN_REVIEW)}; "
                  "read it with `asc web review show --app 6828698183`")
        return
    for p in PLATFORMS:               # Mac and Vision Pro first, iOS last (playbook rule 4)
        if states[p] in APPROVED and dry:
            say(f"{p}: would release {version}")
        elif states[p] in APPROVED:
            asc("versions", "release", "--version-id", have[p]["id"], "--confirm")
            say(f"{p}: released {version}")


if __name__ == "__main__":
    cmd = sys.argv[1] if len(sys.argv) > 1 else ""
    if cmd == "check":
        check()
    elif cmd == "submit" and len(sys.argv) == 3 and sys.argv[2].isdigit():
        submit(int(sys.argv[2]))
    elif cmd == "release":
        release(dry="--dry-run" in sys.argv)
    else:
        print(__doc__)
        sys.exit(2)
