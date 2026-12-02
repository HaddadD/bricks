import sys, json, google.auth.transport.requests
from google.oauth2 import service_account
creds = service_account.Credentials.from_service_account_file(
    __import__("os").path.expanduser("~/.keys/play-bricks.json"),
    scopes=["https://www.googleapis.com/auth/androidpublisher"])
s = google.auth.transport.requests.AuthorizedSession(creds)
APP = "1017526365047"
BASE = "https://gamesconfiguration.googleapis.com/games/v1configuration"
if __name__ == "__main__":
    r = s.get(f"{BASE}/applications/{APP}/achievements")
    print(r.status_code, r.text[:600])
    r = s.get(f"{BASE}/applications/{APP}/leaderboards")
    print(r.status_code, r.text[:300])
