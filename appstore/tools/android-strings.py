#!/usr/bin/env python3
"""Generates the Android app's string resources from the iOS string catalog, so the two
apps share one set of translations. Run it from the top of the repo:

    appstore/tools/android-strings.py

`BRICKS/Localizable.xcstrings` is the single source of truth. This writes

    android/app/src/main/res/values/strings.xml            English (the catalog's keys)
    android/app/src/main/res/values-<qualifier>/strings.xml one per translated locale
    android/app/src/main/res/xml/locales_config.xml        the per-app language list

and is safe to run again: every file is rewritten from scratch, in key order, so a rerun
with an unchanged catalog changes nothing. Commit what it writes.

What it does to each string:

  names       Each key becomes a resource name derived from its English text: lower
              case, runs of anything but a letter or digit folded to `_`, and format
              specifiers spelled as `x`. "best %lld" is `best_x`, "Tap the tick to set
              it off" is `tap_the_tick_to_set_it_off`. Long keys are cut at 48
              characters, and a cut or clashing name (or a Java keyword, like "Double")
              gets a hash of the full key on the end, so a name only changes if its
              English text does.
  specifiers  Swift's `%lld` / `%ld` / `%d` become `%d` and `%@` becomes `%s`. A string
              with two or more specifiers is written with positions (`%1$s, %2$d left`)
              in every language, which is what Android's lint asks for and what lets a
              translation reorder them.
  escaping    Backslashes, apostrophes and double quotes are backslash-escaped, a leading
              `@` or `?` is escaped so it isn't read as a resource reference, newlines
              become `\\n`, and `&`, `<` and `>` are XML-escaped.
  qualifiers  zh-Hans and zh-Hant use BCP 47 qualifiers (`values-b+zh+Hans`), pt-BR is
              `values-pt-rBR`, Hebrew is `values-iw` and Indonesian `values-in` (the codes
              Android's resource system has always matched), and Portuguese without a
              region falls back to pt-PT, as it does on iOS.

Keys marked "shouldTranslate": false in the catalog (the app's name, a bare number)
are written to values/ only, as translatable="false".
"""
import hashlib
import json
import re
import sys
from pathlib import Path
from xml.sax.saxutils import escape as xml_escape

CATALOG = Path("BRICKS/Localizable.xcstrings")
RES = Path("android/app/src/main/res")

# Catalog locale -> Android resource qualifier(s). Anything not listed is used as is.
QUALIFIERS = {
    "zh-Hans": ["b+zh+Hans"],
    "zh-Hant": ["b+zh+Hant"],
    "pt-BR": ["pt-rBR"],
    # European Portuguese is also the fallback for pt with any other region.
    "pt-PT": ["pt-rPT", "pt"],
    "he": ["iw"],
    "id": ["in"],
}

# Catalog locale -> the BCP 47 tag the per-app language picker should offer.
LOCALE_TAGS = {"he": "he", "id": "id"}

SPECIFIER = re.compile(r"%(?:(\d+)\$)?(lld|ld|d|@)")
MAX_NAME = 48

# Resource names become Java fields, so a Java keyword can't be one ("Double" -> double).
JAVA_KEYWORDS = set("""abstract assert boolean break byte case catch char class const continue
default do double else enum extends final finally float for goto if implements import
instanceof int interface long native new package private protected public return short
static strictfp super switch synchronized this throw throws transient try void volatile
while true false null""".split())


def resource_name(key: str) -> str:
    """The resource name for a key, before clash handling."""
    text = SPECIFIER.sub("x", key).lower()
    text = re.sub(r"[^a-z0-9]+", "_", text).strip("_")
    if not text or text[0].isdigit():
        text = "s_" + text
    return text.rstrip("_")


def key_hash(key: str) -> str:
    return hashlib.sha1(key.encode("utf-8")).hexdigest()[:6]


def assign_names(keys):
    """Stable, unique names for every key. A name that had to be cut short or that
    two keys share gets the key's hash appended, so it never depends on which other
    keys happen to be in the catalog."""
    base = {k: resource_name(k) for k in keys}
    counts = {}
    for k in keys:
        counts[base[k][:MAX_NAME]] = counts.get(base[k][:MAX_NAME], 0) + 1
    names = {}
    for k in keys:
        name = base[k]
        if len(name) > MAX_NAME or counts[name[:MAX_NAME]] > 1 or name == "s" or name in JAVA_KEYWORDS:
            name = name[:MAX_NAME].rstrip("_") + "_" + key_hash(k)
        names[k] = name
    assert len(set(names.values())) == len(names), "resource names clash"
    return names


def convert_specifiers(text: str, positional: bool) -> str:
    """Swift specifiers to Java ones. Non-positional ones are numbered in the order they
    appear, which is what Swift does with them too."""
    counter = 0

    def repl(m):
        nonlocal counter
        index, kind = m.group(1), m.group(2)
        conv = "s" if kind == "@" else "d"
        if index is None:
            counter += 1
            index = str(counter)
        return f"%{index}${conv}" if positional else f"%{conv}"

    return SPECIFIER.sub(repl, text)


def escape_android(text: str) -> str:
    text = text.replace("\\", "\\\\")
    text = xml_escape(text)  # & < >
    text = text.replace("'", "\\'").replace('"', '\\"')
    text = text.replace("\n", "\\n").replace("\t", "\\t")
    if text.startswith(("@", "?")):
        text = "\\" + text
    # Android collapses runs of spaces and trims the ends of an unquoted value.
    if text != text.strip(" ") or "  " in text:
        text = text.replace(" ", "\\u0020")
    return text


def specifier_count(key: str) -> int:
    return len(SPECIFIER.findall(key))


def write_file(path: Path, rows):
    path.parent.mkdir(parents=True, exist_ok=True)
    lines = [
        '<?xml version="1.0" encoding="utf-8"?>',
        "<!-- Generated by appstore/tools/android-strings.py from BRICKS/Localizable.xcstrings."
        " Do not edit; edit the catalog and run the script again. -->",
        "<resources>",
    ]
    for name, value, translatable in rows:
        attrs = f'name="{name}"'
        if not translatable:
            attrs += ' translatable="false"'
        lines.append(f"    <string {attrs}>{value}</string>")
    lines.append("</resources>")
    path.write_text("\n".join(lines) + "\n", encoding="utf-8")


def main():
    if not CATALOG.exists():
        sys.exit("Run this from the top of the repo (BRICKS/Localizable.xcstrings not found).")
    catalog = json.loads(CATALOG.read_text(encoding="utf-8"))
    entries = catalog["strings"]
    # The empty key is a placeholder SwiftUI extracts; it has nothing to show.
    keys = sorted(k for k in entries if k.strip())
    names = assign_names(keys)

    locales = sorted({loc for k in keys for loc in entries[k].get("localizations", {})})

    english = []
    for k in keys:
        positional = specifier_count(k) >= 2
        translatable = entries[k].get("shouldTranslate", True)
        english.append((names[k], escape_android(convert_specifiers(k, positional)), translatable))
    write_file(RES / "values" / "strings.xml", english)

    # Clear out locale folders this script wrote before, in case a locale was dropped.
    for old in RES.glob("values-*/strings.xml"):
        if "android-strings.py" in old.read_text(encoding="utf-8"):
            old.unlink()

    written = 0
    for loc in locales:
        rows = []
        for k in keys:
            if not entries[k].get("shouldTranslate", True):
                continue
            unit = entries[k].get("localizations", {}).get(loc, {}).get("stringUnit")
            if not unit or unit.get("state") not in ("translated", "needs_review"):
                continue
            value = unit["value"]
            if specifier_count(value) != specifier_count(k):
                sys.exit(f"{loc}: {k!r} has different specifiers: {value!r}")
            positional = specifier_count(k) >= 2
            rows.append((names[k], escape_android(convert_specifiers(value, positional)), True))
        for qualifier in QUALIFIERS.get(loc, [loc]):
            write_file(RES / f"values-{qualifier}" / "strings.xml", rows)
            written += 1

    tags = ["en"] + [LOCALE_TAGS.get(loc, loc) for loc in locales]
    config = ['<?xml version="1.0" encoding="utf-8"?>',
              "<!-- Generated by appstore/tools/android-strings.py. Do not edit. -->",
              '<locale-config xmlns:android="http://schemas.android.com/apk/res/android">']
    config += [f'    <locale android:name="{t}"/>' for t in tags]
    config.append("</locale-config>")
    (RES / "xml").mkdir(parents=True, exist_ok=True)
    (RES / "xml" / "locales_config.xml").write_text("\n".join(config) + "\n", encoding="utf-8")

    print(f"{len(keys)} strings, {len(locales)} locales, {written} values-* folders")


if __name__ == "__main__":
    main()
