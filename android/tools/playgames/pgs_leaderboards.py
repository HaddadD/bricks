"""Creates BRICKS!'s four Play Games leaderboards (idempotent by token) with icons and translations."""
import json, sys, os, io
sys.path.insert(0, os.path.dirname(__file__))
from pgs_api import s, APP, BASE
from PIL import Image
REPO = sys.argv[1]; CATALOG = sys.argv[2]
c = json.load(open(CATALOG))
hans = json.load(open(f"{REPO}/metadata/gamecenter/zh-Hans.json"))["leaderboards"]
hant = json.load(open(f"{REPO}/metadata/gamecenter/zh-Hant.json"))["leaderboards"]
WANT = ["lb.high_score", "lb.game_lines", "lb.best_move", "lb.lifetime_lines"]
def bundle(en, zh_cn, zh_tw):
    t = [{"kind": "gamesConfiguration#localizedString", "locale": "en-US", "value": en}]
    if zh_cn: t.append({"kind": "gamesConfiguration#localizedString", "locale": "zh-CN", "value": zh_cn})
    if zh_tw:
        for loc in ("zh-TW", "zh-HK"):
            t.append({"kind": "gamesConfiguration#localizedString", "locale": loc, "value": zh_tw})
    return {"kind": "gamesConfiguration#localizedStringBundle", "translations": t}
existing = {next(t["value"] for t in l["draft"]["name"]["translations"] if t["locale"] == "en-US"): l
            for l in s.get(f"{BASE}/applications/{APP}/leaderboards").json().get("items", [])}
# The API replaces the token we send with its own, so existing boards are matched by English name.
out = {}
for rank, l in enumerate([x for x in c["leaderboards"] if x["vendorId"].split("bricks.")[1] in WANT], 1):
    key = l["vendorId"].split("bricks.")[1]; token = key.replace(".", "_")
    h, t = hans[l["vendorId"]], hant[l["vendorId"]]
    body = {
        "token": token, "scoreOrder": "LARGER_IS_BETTER",
        "draft": {
            "name": bundle(l["name"], h["name"], t["name"]),
            "sortRank": rank,
            "scoreFormat": {"numberFormatType": "NUMERIC", "numDecimalPlaces": 0,
                "suffix": {"one": bundle(l["one"], h["one"], t["one"]), "other": bundle(l["many"], h["many"], t["many"])}},
        },
    }
    if l["name"] in existing:
        r = s.put(f"{BASE}/leaderboards/{existing[l['name']]['id']}", json=body); action = "updated"
    else:
        r = s.post(f"{BASE}/applications/{APP}/leaderboards", json=body); action = "created"
    if not r.ok: print(r.status_code, r.text[:1500]); sys.exit(1)
    lb = r.json()
    img = Image.open(f"{REPO}/{l['image']}").convert("RGBA").resize((512, 512), Image.LANCZOS)
    buf = io.BytesIO(); img.save(buf, "PNG")
    from pgs_upload import upload_icon
    ok = upload_icon(lb["id"], "LEADERBOARD_ICON", buf.getvalue())
    out[{"lb.high_score": "leaderboard_high_score", "lb.game_lines": "leaderboard_most_lines_in_a_game", "lb.best_move": "leaderboard_biggest_move", "lb.lifetime_lines": "leaderboard_lifetime_lines"}[key]] = lb["id"]
    print(action, token, lb["id"], "icon", "ok" if ok else "FAILED")
print(json.dumps(out, indent=1))
