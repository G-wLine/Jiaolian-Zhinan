"""Upload approved prepared or signed APKs as short-lived CNB commit assets."""
import importlib.util
import json
import os
import re
from pathlib import Path
import sys
import urllib.request
from urllib.parse import urlparse, urljoin

file = Path(sys.argv[1])
prefix = r"Jiaolian-[0-9]+[.][0-9]+[.][0-9]+-[1-9][0-9]*"
event = os.environ.get("CNB_EVENT", "")
sn = os.environ.get("CNB_BUILD_ID", "")
if (os.environ.get("CNB_REPO_SLUG") != "G-wLine/Jiaolian-Zhinan"
        or os.environ.get("CNB_BRANCH") != "Android"
        or os.environ.get("CNB_BUILD_USER") != "G-wLine"
        or not re.fullmatch(r"[0-9a-f]{40}", os.environ.get("CNB_COMMIT", ""))):
    raise SystemExit("Commit asset upload requires the approved Android repository and owner")
release_spec = importlib.util.spec_from_file_location("dual_release", Path(__file__).with_name("dual-release.py"))
release = importlib.util.module_from_spec(release_spec)
release_spec.loader.exec_module(release)
try:
    if event in (release.PREPARE_EVENT, release.CHAIN_PREPARE):
        release.verify_prepare_context()
        valid = re.fullmatch(prefix + "-prepared-" + re.escape(sn) + r"[.]apk", file.name)
    elif event == "api_trigger_release_sign_dual":
        release.verify_signing_context()
        valid = re.fullmatch(prefix + r"[.]apk", file.name)
    else:
        valid = False
except release.Stop as exc:
    sys.exit(str(exc))
if not valid or not file.is_file() or not 500000 <= file.stat().st_size <= 48 * 1024 * 1024:
    raise SystemExit("Unexpected APK name, size or upload context")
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
