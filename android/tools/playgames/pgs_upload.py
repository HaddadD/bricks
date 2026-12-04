import time
from pgs_api import s
def upload_icon(resource_id, image_type, png, tries=6):
    url = f"https://gamesconfiguration.googleapis.com/upload/games/v1configuration/images/{resource_id}/imageType/{image_type}"
    for i in range(tries):
        r = s.post(url, params={"uploadType": "media"}, data=png, headers={"Content-Type": "image/png"})
        if r.ok: return True
        if r.status_code < 500: print("  upload", r.status_code, r.text[:300]); return False
        time.sleep(2 ** i)
    print("  upload gave up:", r.status_code, r.text[:200]); return False
