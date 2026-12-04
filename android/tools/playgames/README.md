# Play Games configuration scripts

They create and update BRICKS!'s Play Games achievements and leaderboards through the
Google Play Games Services Publishing API (`gamesconfiguration`). They use the service
account in `~/.keys/play-bricks.json`, which has Play Console access to BRICKS!. The Play
Games project is 1017526365047, linked to the Cloud project regal-eon-175508.

They need Python 3 with `google-auth`, `requests` and `Pillow`.

    python3 pgs_achievements.py <repo> android/play-games/catalog.json   # 44 achievements, en + zh-CN/zh-TW/zh-HK
    python3 pgs_leaderboards.py <repo> <Game Center catalog.json>        # 4 leaderboards

Both match existing items by English name and update them, so re-running is safe. Each
prints the ids that go in `app/src/main/res/values/games-ids.xml`.

The icon upload endpoint (`upload/games/v1configuration/images/...`) answered 503 to
every request on 2026-12-01, so icons were uploaded in Play Console instead.
