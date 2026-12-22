"""Publish only the signed release APK as a CNB commit asset."""
import json
import os
from pathlib import Path
import sys
import urllib.request
from urllib.parse import urlparse, urljoin

file = Path(sys.argv[1])
assert file.name == "Jiaolian-1.0.39-148.apk"
host = "https://api.cnb.cool"
base = "/G-wLine/Jiaolian-Zhinan/-/git/commit-assets/" + os.environ["CNB_COMMIT"] + "/"
headers = {"Authorization": "Bearer " + os.environ["CNB_TOKEN"],
           "Content-Type": "application/json", "Accept": "application/json"}

def upload():
    payload = json.dumps({"asset_name": file.name, "size": file.stat().st_size, "ttl": 7}).encode()
    request = urllib.request.Request(host + base + "asset-upload-url", data=payload, headers=headers)
    with urllib.request.urlopen(request, timeout=40) as response:
        urls = json.load(response)
    verify = urljoin(host, urls["verify_url"])
    if not verify.lower().startswith((host + base + "asset-upload-confirmation/").lower()):
        raise ValueError("unexpected confirmation endpoint")
    if urlparse(urls["upload_url"]).scheme != "https":
        raise ValueError("unexpected upload scheme")
    put = urllib.request.Request(urls["upload_url"], method="PUT", data=file.read_bytes(),
                                 headers={"Content-Type": "application/vnd.android.package-archive"})
    with urllib.request.urlopen(put, timeout=180) as response:
        assert response.status in (200, 201, 204)
    with urllib.request.urlopen(urllib.request.Request(verify, data=b"{}", headers=headers), timeout=40) as response:
        assert response.status in (200, 201, 204)

try:
    upload()
except Exception as error:
    sys.exit("CNB asset upload failed: %s (%s)" % (type(error).__name__, getattr(error, "code", "-")))
