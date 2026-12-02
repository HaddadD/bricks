"""Creates BRICKS!'s Play Games achievements from android/play-games/catalog.json (idempotent by English name)."""
import json, sys
from pgs_api import s, APP, BASE
REPO, CAT = sys.argv[1], sys.argv[2]
cat = json.load(open(CAT))["achievements"]
hans = json.load(open(f"{REPO}/metadata/gamecenter/zh-Hans.json"))["achievements"]
hant = json.load(open(f"{REPO}/metadata/gamecenter/zh-Hant.json"))["achievements"]
def bundle(en, cn, tw):
    t = [{"kind": "gamesConfiguration#localizedString", "locale": "en-US", "value": en},
         {"kind": "gamesConfiguration#localizedString", "locale": "zh-CN", "value": cn}]
    t += [{"kind": "gamesConfiguration#localizedString", "locale": l, "value": tw} for l in ("zh-TW", "zh-HK")]
    return {"kind": "gamesConfiguration#localizedStringBundle", "translations": t}
def en_name(a): return next(t["value"] for t in a["draft"]["name"]["translations"] if t["locale"] == "en-US")
existing = {}
page = None
while True:
    r = s.get(f"{BASE}/applications/{APP}/achievements", params={"pageToken": page} if page else {}).json()
    for a in r.get("items", []): existing[en_name(a)] = a
    page = r.get("nextPageToken")
    if not page: break
ids = {}
for rank, a in enumerate(cat, 1):
    v = a["vendorId"]; h, t = hans[v], hant[v]
    body = {"achievementType": "INCREMENTAL" if a["incremental"] else "STANDARD",
            "initialState": "HIDDEN" if a["hidden"] else "REVEALED",
            "draft": {"name": bundle(a["name"], h["name"], t["name"]),
                      "description": bundle(a["goal"], h["goal"], t["goal"]),
                      "pointValue": a["points"], "sortRank": rank}}
    if a["incremental"]: body["stepsToUnlock"] = a["steps"]
    if a["name"] in existing:
        r = s.put(f"{BASE}/achievements/{existing[a['name']]['id']}", json=body); act = "updated"
    else:
        r = s.post(f"{BASE}/applications/{APP}/achievements", json=body); act = "created"
    if not r.ok: print("FAIL", a["name"], r.status_code, r.text[:400]); sys.exit(1)
    ids[a["resourceName"]] = r.json()["id"]
    print(act, a["resourceName"], ids[a["resourceName"]])
print(json.dumps(ids, indent=1))
print(len(ids), "achievements")
