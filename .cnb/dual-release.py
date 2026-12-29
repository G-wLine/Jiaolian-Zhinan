"""Company-signed Android release, published and verified only on CNB."""
import base64
from concurrent.futures import ThreadPoolExecutor
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request

spec = importlib.util.spec_from_file_location("release_meta", Path(__file__).with_name("release-meta.py"))
meta = importlib.util.module_from_spec(spec)
spec.loader.exec_module(meta)
REPO = "G-wLine/Jiaolian-Zhinan"
BRANCH = "Android"
CNB = "https://api.cnb.cool"
CGIT = f"https://cnb.cool/{REPO}.git"
CAPI = f"/{REPO}/-"
MAX_ARTIFACT = 48 * 1024 * 1024
OWNER = "G-wLine"
CHAIN_EVENT = "web_trigger_release_full_dual"
API_170 = "api_trigger_release_170"
CHAIN_EVENTS = (CHAIN_EVENT, API_170)
CHAIN_PREPARE = "api_trigger_prepare_release_chain"
PREPARE_EVENT = "web_trigger_prepare_release_dual"
VERIFY_PREPARE_EVENT = "web_trigger_verify_prepared_release_dual"
PREPARE_PIPELINE = "准备正式版未签名 APK"
PREPARE_STAGE = "校验版本、运行测试并编译未签名 APK"
BUILD_SN = re.compile(r"cnb-[a-z0-9]+-[a-z0-9]+")
RUNNER_ID = re.compile(r"cnb-[a-z0-9]+-[a-z0-9]+-[0-9]+")
STAGE_ID = re.compile(r"[A-Za-z0-9_-]+")
RECEIPT = re.compile(
    r"JIAOLIAN_PREPARED_V1 ([0-9a-f]{40}) (" + meta.VERSION + r") "
    r"([1-9][0-9]*) ([1-9][0-9]*) ([0-9a-f]{64})"
)
RECOVER_153 = "web_trigger_release_recover153"
SOURCE_153 = "5b63e7e264af587a6e86d77abbc1288aa956ae65"
DIGEST_153 = "266c79a535a533fa042ff06614bb9474a85858c3c1ceccbfa08b7e148666d228"
NOTES_153 = ("新增交联面条站 11 项可编辑导出，可按 IIN 或城市选择卡名和交易系统，"
             "调整行程与站点匹配，并新增卡包、交易备注及长图保存分享。")


class Stop(Exception):
    """Safe, token-free error."""


class ApiFailure(Stop):
    def __init__(self, stage, status):
        self.status = status
        super().__init__(f"{stage}: HTTP {status}")


class PublicRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, request, fp, code, msg, headers, newurl):
        # Signed CDN redirects must never receive the source Authorization header.
        if request.get_method() not in ("HEAD", "GET") or urllib.parse.urlsplit(newurl).scheme != "https":
            raise Stop("Unexpected redirect for an upload or to a non-HTTPS endpoint")
        redirected = super().redirect_request(request, fp, code, msg, headers, newurl)
        if redirected:
            redirected.remove_header("Authorization")
        return redirected


HTTP = urllib.request.build_opener(PublicRedirect())


def sha(data):
    return hashlib.sha256(data).hexdigest()


def request(stage, method, url, headers=None, body=None, retry=False):
    if urllib.parse.urlsplit(url).scheme != "https":
        raise Stop(f"{stage}: HTTPS required")
    for attempt in range(3 if retry else 1):
        try:
            req = urllib.request.Request(url, data=body, headers=headers or {}, method=method)
            with HTTP.open(req, timeout=85) as response:
                result = response.read(MAX_ARTIFACT + 1)
            if len(result) > MAX_ARTIFACT:
                raise Stop(f"{stage}: response exceeds the size limit")
            return result
        except urllib.error.HTTPError as exc:
            if not retry or attempt == 2 or exc.code not in (404, 429, 500, 502, 503, 504):
                raise ApiFailure(stage, exc.code) from None
        except (urllib.error.URLError, TimeoutError):
            if not retry or attempt == 2:
                raise Stop(f"{stage}: connection failed") from None
        time.sleep(3 * (attempt + 1))
    raise Stop(f"{stage}: no response")


class Api:
    def __init__(self, root, token):
        self.root = root
        self.headers = {"Authorization": "Bearer " + token, "User-Agent": "Jiaolian-CNB-Release",
                        "Accept": "application/vnd.cnb.api+json"}

    def call(self, stage, method, path, payload=None, missing=False):
        if not path.startswith("/") or path.startswith("//"):
            raise Stop(f"{stage}: invalid API path")
        headers = dict(self.headers)
        body = None
        if payload is not None:
            headers["Content-Type"] = "application/json"
            body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        try:
            raw = request(stage, method, self.root + path, headers, body)
        except ApiFailure as exc:
            if missing and exc.status == 404:
                return None
            raise
        if not raw:
            return None
        try:
            return json.loads(raw)
        except ValueError:
            raise Stop(f"{stage}: response was not JSON") from None


def authorize_170(version, code):
    commit = verify_context()
    if ((version, code) != ("1.0.39", 170)
            or os.environ.get("CNB_EVENT") != API_170
            or os.environ.get("CNB_BUILD_USER") != OWNER
            or not BUILD_SN.fullmatch(os.environ.get("CNB_BUILD_ID", ""))
            or os.environ.get("JL_APPROVED_COMMIT") != commit
            or subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip() != commit):
        raise Stop("Only the owner may start the pinned 170 release")
    read_notes(code)
    verify_feedback_endpoint(code)


def verify_chain_origin(commit):
    if os.environ.get("APPLY_TRIGGER_ORIGIN_EVENT") == API_170 and meta.metadata()[:2] != ("1.0.39", 170):
        raise Stop("API coordinator is restricted to 1.0.39 (170)")
    if (os.environ.get("APPLY_TRIGGER_ORIGIN_EVENT") not in CHAIN_EVENTS
            or os.environ.get("APPLY_TRIGGER_REPO_SLUG") != REPO
            or os.environ.get("APPLY_TRIGGER_USER") != OWNER
            or os.environ.get("APPLY_TRIGGER_BRANCH") != BRANCH
            or os.environ.get("APPLY_TRIGGER_COMMIT") != commit
            or not BUILD_SN.fullmatch(os.environ.get("APPLY_TRIGGER_BUILD_ID", ""))):
        raise Stop("Release chain requires an owner-triggered, same-commit coordinator")


def verify_context(publish=False):
    if os.environ.get("CNB_REPO_SLUG") != REPO or os.environ.get("CNB_BRANCH") != BRANCH:
        raise Stop("This release job only runs in the Android branch of the official CNB repository")
    commit = os.environ.get("CNB_COMMIT", "")
    if not re.fullmatch("[0-9a-f]{40}", commit):
        raise Stop("No exact source commit was provided")
    if publish:
        origin = os.environ.get("APPLY_TRIGGER_ORIGIN_EVENT")
        if (os.environ.get("CNB_EVENT") != "api_trigger_release_publish"
                or os.environ.get("APPLY_TRIGGER_REPO_SLUG") != REPO
                or os.environ.get("APPLY_TRIGGER_BRANCH") != BRANCH
                or os.environ.get("APPLY_TRIGGER_COMMIT") != commit
                or os.environ.get("CNB_BUILD_USER") != OWNER
                or origin not in ("web_trigger_release_dual", "web_trigger_release_credentials", RECOVER_153, *CHAIN_EVENTS)):
            raise Stop("Publishing is not allowed outside the approved CNB button")
        if origin in CHAIN_EVENTS:
            verify_chain_origin(commit)
        return commit, origin
    return commit


def verify_signing_context():
    commit = verify_context()
    if (os.environ.get("CNB_EVENT") != "api_trigger_release_sign_dual"
            or os.environ.get("APPLY_TRIGGER_ORIGIN_EVENT") not in ("web_trigger_release_dual", *CHAIN_EVENTS)
            or os.environ.get("APPLY_TRIGGER_REPO_SLUG") != REPO
            or os.environ.get("APPLY_TRIGGER_BRANCH") != BRANCH
            or os.environ.get("APPLY_TRIGGER_COMMIT") != commit
            or os.environ.get("CNB_BUILD_USER") != OWNER):
        raise Stop("Signing must be invoked by the approved CNB button")
    if os.environ.get("APPLY_TRIGGER_ORIGIN_EVENT") in CHAIN_EVENTS:
        verify_chain_origin(commit)
    return commit


def read_notes(code):
    path = Path("jiaolian-android/RELEASE_NOTES_CURRENT.md")
    if not path.is_file():
        raise Stop(f"Missing release notes for versionCode {code}")
    header, _, notes = path.read_text(encoding="utf-8").partition("\n")
    if header.strip() != f"versionCode: {code}" or not notes.strip() or len(notes) > 10000:
        raise Stop(f"Write current release notes beginning with versionCode: {code}")
    return notes.strip()


def verify_prepare_context():
    commit = verify_context()
    event = os.environ.get("CNB_EVENT")
    if (event not in (PREPARE_EVENT, CHAIN_PREPARE)
            or os.environ.get("CNB_BUILD_USER") != OWNER
            or not BUILD_SN.fullmatch(os.environ.get("CNB_BUILD_ID", ""))):
        raise Stop("Prepare must run from an owner-approved CNB event")
    if event == CHAIN_PREPARE:
        verify_chain_origin(commit)
    return commit


def prepared_artifact(cnb, commit, version, code, chain_sn=None):
    if chain_sn is not None and not BUILD_SN.fullmatch(chain_sn):
        raise Stop("Release chain did not provide a valid prepare build number")
    event = CHAIN_PREPARE if chain_sn is not None else PREPARE_EVENT
    # Do not trust a filename, a caller-provided hash or a commit asset alone.
    # Resolve the receipt from a successful owner run of the checked-in prepare event.
    query = urllib.parse.urlencode({
        "sourceRef": BRANCH, "sha": commit, "event": event,
        "status": "success", "userName": OWNER, "page_size": 10,
    })
    history = cnb.call("Find the successful prepare run", "GET", f"{CAPI}/build/logs?{query}")
    if not isinstance(history, dict) or not isinstance(history.get("data"), list):
        raise Stop("CNB did not return trusted build history")
    runs = [x for x in history["data"] if isinstance(x, dict)
            and x.get("sha") == commit and x.get("event") == event
            and (chain_sn is None or x.get("sn") == chain_sn)
            and x.get("status") == "success" and str(x.get("slug", "")).casefold() == REPO.casefold()
            and x.get("sourceRef") in (BRANCH, f"refs/heads/{BRANCH}")
            and str(x.get("userName", "")).casefold() == OWNER.casefold() and not x.get("freeze")
            and isinstance(x.get("sn"), str) and BUILD_SN.fullmatch(x["sn"])]
    if not runs:
        raise Stop("No approved prepare artifact for this commit; run the prepare button first")
    sn = runs[0]["sn"]
    state = cnb.call("Confirm trusted prepare result", "GET", f"{CAPI}/build/status/{sn}")
    pipelines = state.get("pipelinesStatus") if isinstance(state, dict) else None
    if not isinstance(pipelines, dict) or state.get("status") != "success" or len(pipelines) != 1:
        raise Stop("The prepare run is not a successful single-pipeline build")
    pipe_key, pipeline = next(iter(pipelines.items()))
    if not isinstance(pipeline, dict):
        raise Stop("CNB did not return the prepare pipeline")
    pipe_id = pipeline.get("id") or pipe_key
    if not isinstance(pipe_id, str):
        raise Stop("Invalid prepare pipeline ID")
    short = pipe_id.removeprefix(sn + "-")
    qualified = sn + "-" + short
    if (not re.fullmatch(r"[0-9]{1,8}", short) or not RUNNER_ID.fullmatch(qualified)
            or pipeline.get("name") != PREPARE_PIPELINE or pipeline.get("status") != "success"):
        raise Stop("The prepare pipeline identity does not match")
    stages = pipeline.get("stages") or []
    hits = [x for x in stages if isinstance(x, dict) and x.get("name") == PREPARE_STAGE
            and x.get("status") == "success"]
    if len(hits) != 1 or not STAGE_ID.fullmatch(str(hits[0].get("id", ""))):
        raise Stop("The tested APK stage was not uniquely successful")
    stage_id = hits[0]["id"]
    def get_stage(pipeline_id, missing=False):
        return cnb.call("Read the completed test and compile receipt", "GET",
                        f"{CAPI}/build/logs/stage/{sn}/{pipeline_id}/{stage_id}", missing=missing)
    stage = get_stage(pipe_id, missing=True)
    if stage is None:
        # CNB surfaces both numbered and build-qualified forms of the same pipeline ID.
        stage = get_stage(short if pipe_id == qualified else qualified)
    if (not isinstance(stage, dict) or stage.get("status") != "success"
            or stage.get("name") != PREPARE_STAGE or str(stage.get("id")) != str(stage_id)
            or not isinstance(stage.get("content"), list)):
        raise Stop("CNB did not return the completed compile log")
    # CNB stage lines are the output of a fixed script, not user-supplied input.
    # Require a single full receipt line (ANSI SGR is presentation only).
    receipts = []
    for line in stage["content"]:
        if not isinstance(line, str):
            continue
        for entry in re.sub(r"\x1b\[[0-9;]*m", "", line).splitlines():
            match = RECEIPT.fullmatch(entry.strip())
            if match:
                receipts.append(match.groups())
    if len(receipts) != 1 or receipts[0][:3] != (commit, version, str(code)):
        raise Stop("The completed compile log has no unique receipt for this source and version")
    _, _, _, size, digest = receipts[0]
    if len(size) > 8 or not 500000 <= int(size) <= MAX_ARTIFACT:
        raise Stop("Invalid prepared APK size")
    name = f"Jiaolian-{version}-{code}-prepared-{sn}.apk"
    data = commit_asset(cnb, commit, name)
    if data is None or len(data) != int(size) or sha(data) != digest:
        raise Stop("Prepared APK missing, expired or different from the tested artifact")
    print(f"Reusing tested unsigned APK from {sn}, SHA-256 {digest}", flush=True)
    return data


def commit_asset(cnb, commit, name):
    entries = cnb.call("Locate the signed commit asset", "GET", f"{CAPI}/git/commit-assets/{commit}", missing=True)
    matches = [x for x in entries or [] if x.get("name") == name]
    if len(matches) > 1:
        raise Stop("The commit has multiple APKs with the same name")
    if not matches:
        return None
    asset = matches[0]
    data = request("Download the signed commit APK", "GET",
                   f"https://cnb.cool{CAPI}/commit-assets/download/{commit}/{name}", retry=True)
    if len(data) < 500000 or len(data) != asset.get("size_in_byte") or not data.startswith(b"PK"):
        raise Stop("Commit asset isn't the expected signed APK")
    if str(asset.get("hash_algo", "")).lower().replace("-", "") == "sha256" and asset.get("hash_value"):
        if sha(data) != asset["hash_value"].lower():
            raise Stop("Commit asset SHA-256 differs from CNB metadata")
    return data


def release_record(api, tag, create=None):
    path = f"{CAPI}/releases"
    got = api.call("Check CNB release", "GET", f"{path}/tags/{tag}", missing=True)
    if not got:
        releases = api.call("Find CNB draft", "GET", path)
        matches = [x for x in releases if x.get("tag_name") == tag]
        if len(matches) > 1:
            raise Stop("Multiple CNB drafts have the formal release tag")
        got = matches[0] if matches else None
    if got is None and create is not None:
        got = api.call("Create CNB release draft", "POST", path, create)
    if not isinstance(got, dict) or not re.fullmatch(r"[A-Za-z0-9_-]+", str(got.get("id", ""))):
        raise Stop("CNB did not return a release ID")
    if got.get("tag_name") != tag or got.get("prerelease"):
        raise Stop("Unexpected release tag or release type")
    return got


def ensure_assets(api, release, assets, base_download, commit):
    path = f"{CAPI}/releases/{release['id']}"
    if release.get("tag_commitish") not in (None, "", commit):
        raise Stop("CNB release points to a different source commit")
    existing = release.get("assets") or []
    if any(x["name"] not in assets for x in existing):
        raise Stop("Release already contains unrelated attachments; will not alter them")
    for name, data in assets.items():
        content_type = "application/vnd.android.package-archive" if name.endswith(".apk") else "text/plain"
        old = next((x for x in existing if x.get("name") == name), None)
        if old:
            known = old.get("hash_value") if str(old.get("hash_algo", "")).lower().replace("-", "") == "sha256" else None
            if not known:
                known = sha(request("Verify existing CNB attachment", "GET", f"{base_download}/{name}"))
            if known.lower() != sha(data) or int(old.get("size", -1)) != len(data):
                raise Stop("Existing release attachment is different; won't overwrite it")
            continue
        if not release.get("draft"):
            raise Stop("An existing public release is missing an attachment; review before changing it")
        signed = api.call("Get CNB upload URL", "POST", path + "/asset-upload-url",
                          {"asset_name": name, "size": len(data), "ttl": 0, "overwrite": False})
        verify = urllib.parse.urljoin(CNB, signed["verify_url"])
        if not verify.startswith(CNB + path + "/asset-upload-confirmation/"):
            raise Stop("CNB returned an unexpected confirmation URL")
        request("Upload CNB attachment " + name, "PUT", signed["upload_url"],
                {"Content-Type": content_type}, data)
        api.call("Confirm CNB attachment", "POST", verify[len(CNB):], {})
    return path


def git_env(token, login):
    env = {**os.environ, "GIT_TERMINAL_PROMPT": "0", "GCM_INTERACTIVE": "Never"}
    for key in ("CNB_TOKEN", "GIT_TRACE", "GIT_TRACE_CURL", "GIT_CURL_VERBOSE",
                "GIT_ASKPASS", "GIT_CONFIG_COUNT", "GIT_CONFIG_PARAMETERS"):
        env.pop(key, None)
    env["JL_GIT_AUTH"] = "Authorization: Basic " + base64.b64encode(f"{login}:{token}".encode()).decode()
    return env


def git(env, stage, *args, cwd=None):
    r = subprocess.run(["git", "-c", "credential.helper=", "-c", "core.hooksPath=/dev/null",
                        "--config-env=http.extraHeader=JL_GIT_AUTH", *args], cwd=cwd, env=env,
                       stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=120, check=False)
    if r.returncode:
        raise Stop(f"{stage}: git returned {r.returncode} (no credentials logged)")
    return r.stdout.decode("utf-8").strip()


def manifest(old, version, code, min_sdk, notes, download, digest):
    if old.get("schema") != 1 or old.get("channel") != "release" or old.get("packageName") != meta.PACKAGE:
        raise Stop("Unexpected update channel or package")
    if old.get("signerSha256") != meta.CERT:
        raise Stop("The formal signing certificate in the update feed changed")
    previous = old.get("versionCode")
    if type(previous) is not int or previous > code:
        raise Stop("The update feed would be rolled back")
    if previous == code:
        if old.get("sha256") != digest or old.get("files", {}).get("universal") != download:
            raise Stop("This version already points to different update assets")
        return None
    history = {x["versionCode"]: x for x in old.get("history", []) if type(x.get("versionCode")) is int and x["versionCode"] < previous}
    history[previous] = {k: old[k] for k in ("versionCode", "versionName", "notes")}
    return {**old, "versionCode": code, "versionName": version, "minSdk": min_sdk, "notes": notes,
            "files": {"universal": download}, "sha256": digest,
            "history": [history[k] for k in sorted(history)]}


def checkout(env, remote, destination):
    git(env, "Read existing update feed", "clone", "--quiet", "--depth", "1",
        "--no-tags", "--branch", "updates-release", remote, str(destination))
    path = destination / "release.json"
    if path.is_symlink() or not path.is_file():
        raise Stop("The update manifest must be a regular file")
    return path, json.loads(path.read_text(encoding="utf-8-sig"))


def advance(env, remote, path, contents):
    if contents is None:
        return
    path.write_text(json.dumps(contents, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    git(env, "Stage update manifest", "add", "--", "release.json", cwd=path.parent)
    git(env, "Commit update manifest", "-c", "user.name=G-wLine",
        "-c", "user.email=228419849+G-wLine@users.noreply.github.com",
        "commit", "--quiet", "-m", f"Verified Android {contents['versionCode']} in-app update", cwd=path.parent)
    # Normal push is a compare-and-swap against the branch we cloned; never force.
    git(env, "Advance updates-release", "push", remote, "HEAD:refs/heads/updates-release", cwd=path.parent)


def timed(label, action, *args):
    started = time.monotonic()
    try:
        return action(*args)
    finally:
        print(f"JIAOLIAN_RELEASE_TIMING {label} {time.monotonic() - started:.3f}s", flush=True)


def parallel(label, *actions):
    # All calls in a phase finish before a subsequent phase may write. Results
    # remain in input order, and failures propagate without dropping the barrier.
    def run():
        with ThreadPoolExecutor(max_workers=min(4, len(actions))) as pool:
            jobs = [pool.submit(action) for action in actions]
            return [job.result() for job in jobs]
    return timed(label, run)


def verify_public_feed(code, digest, name, base):
    url = f"https://cnb.cool{CAPI}/git/raw/updates-release/release.json"
    for attempt in range(4):
        nonce = f"{code}-{digest[:12]}-{int(time.time())}-{attempt}"
        live = json.loads(request("Verify the public in-app update feed", "GET",
                                  url + "?v=" + nonce, retry=True))
        if (live.get("versionCode"), live.get("sha256"), (live.get("files") or {}).get("universal")) == (
                code, digest, f"{base}/{name}"):
            return
        if type(live.get("versionCode")) is int and live["versionCode"] >= code:
            raise Stop("The public CNB update feed points to conflicting assets or a newer release")
        if attempt < 3:
            time.sleep(3 * (attempt + 1))
    raise Stop("The CNB APK was published; the public update feed still has stale data after rechecking")


def verify_feedback_endpoint(code):
    if code < 169:
        return
    endpoint_file = Path("jiaolian-android/feedback-endpoint.txt")
    endpoint = endpoint_file.read_text(encoding="utf-8").strip() if endpoint_file.is_file() else ""
    try:
        uri = urllib.parse.urlparse(endpoint)
        valid = (uri.scheme == "https" and uri.hostname and not uri.username and not uri.password
                 and uri.path == "/v1/feedback" and not uri.query and not uri.fragment)
    except ValueError:
        valid = False
    if not valid:
        raise Stop("Configure the verified production feedback endpoint before releasing the direct-submit app")


def main(args):
    version, code, min_sdk = meta.metadata()
    if args == ["--authorize-170"]:
        authorize_170(version, code)
        return 0
    if args == ["--preflight"]:
        if code < 154:
            raise Stop("Formal APK preparation is only for 154 and later")
        read_notes(code)
        print(f"Release notes match Android {version} ({code}); no build or publication performed")
        return 0
    if args == ["--check-prepare"]:
        verify_prepare_context()
        verify_feedback_endpoint(code)
        if code < 154:
            raise Stop("Formal APK preparation is only for 154 and later")
        read_notes(code)
        return 0
    if args == ["--check-version"]:
        verify_signing_context()
        verify_feedback_endpoint(code)
        if code < 154:
            raise Stop("The new publishing flow is only for 154 and later")
        read_notes(code)
        return 0
    name = f"Jiaolian-{version}-{code}.apk"
    tag = f"v{version}-{code}"
    cnb_token = os.environ.get("CNB_TOKEN")
    if not cnb_token:
        raise Stop("The authorized CNB job did not receive its temporary token")
    cnb = Api(CNB, cnb_token)
    if args == ["--verify-prepared"]:
        commit = verify_context()
        if os.environ.get("CNB_EVENT") != VERIFY_PREPARE_EVENT or os.environ.get("CNB_BUILD_USER") != OWNER:
            raise Stop("Verification is only allowed from the owner-only check button")
        read_notes(code)
        prepared_artifact(cnb, commit, version, code)
        print("Prepared APK and provenance verified. No signing or publication performed.")
        return 0
    if args == ["--fetch-prepared"]:
        commit = verify_signing_context()
        read_notes(code)
        chain_sn = (os.environ.get("JL_CHAIN_PREPARE_SN", "")
                    if os.environ.get("APPLY_TRIGGER_ORIGIN_EVENT") in CHAIN_EVENTS else None)
        Path("jiaolian-prepared-unsigned.apk").write_bytes(prepared_artifact(cnb, commit, version, code, chain_sn))
        return 0
    if args == ["--fetch-existing"]:
        commit = verify_signing_context()
        if code < 154:
            raise Stop("Re-use is limited to the formal signing button")
        data = commit_asset(cnb, commit, name)
        if data is None:
            return 3
        Path(name).write_bytes(data)
        return 0
    if args:
        raise Stop("Unsupported command")
    commit, origin = verify_context(publish=True)
    env = git_env(cnb_token, "cnb")
    with tempfile.TemporaryDirectory(prefix="jiaolian-publish-") as work:
        path, current = timed("checkout_cnb_update_feed", checkout, env, CGIT, Path(work) / "cnb")
        if origin == "web_trigger_release_credentials":
            cnb.call("Read CNB release access", "GET", f"{CAPI}/releases")
            print(f"Read-only OK: CNB release access and update branch ({current['versionCode']}); no writes attempted")
            return 0
        source_commit = commit
        if origin == RECOVER_153:
            if (version, code) != ("1.0.39", 153):
                raise Stop("The recovery button is only for version 1.0.39 (153)")
            source_commit, digest, notes = SOURCE_153, DIGEST_153, NOTES_153
        else:
            if code < 154:
                raise Stop("This workflow will not publish 153 or older")
            digest = os.environ.get("JL_SIGNED_SHA256", "")
            if not re.fullmatch("[0-9a-f]{64}", digest):
                raise Stop("The upstream signing job did not export a valid SHA-256")
            notes = read_notes(code)
        data = timed("download_signed_commit_apk", commit_asset, cnb, source_commit, name)
        if data is None or sha(data) != digest:
            raise Stop("The upstream company-signed APK and the commit asset do not match")
        base = f"https://cnb.cool{CAPI}/releases/download/{tag}"
        feed = manifest(current, version, code, min_sdk, notes, f"{base}/{name}", digest)
        assets = {name: data, f"SHA256SUMS-{code}.txt": f"{digest}  {name}\n".encode("ascii")}
        draft = {"tag_name": tag, "name": f"交联指南 {version} ({code})",
                 "body": notes + f"\n\nSHA-256: `{digest}`", "draft": True, "prerelease": False,
                 "target_commitish": source_commit}
        release = timed("read_or_create_cnb_draft", release_record, cnb, tag, draft)
        release_path = timed("prepare_cnb_draft_attachments", ensure_assets, cnb, release, assets, base, source_commit)
        if release["draft"]:
            timed("publish_cnb_draft", cnb.call, "Publish the verified CNB draft", "PATCH", release_path,
                  {"draft": False, "make_latest": "true"})

        def check_attachment(file, expected):
            if sha(request("Re-download public CNB APK or hash attachment", "GET",
                           f"{base}/{file}", retry=True)) != sha(expected):
                raise Stop("One public attachment differs; no update feed was changed")

        parallel("verify_cnb_public_attachments",
                 *(lambda f=file, e=expected: check_attachment(f, e) for file, expected in assets.items()))
        timed("advance_cnb_update_feed", advance, env, CGIT, path, feed)
        timed("verify_cnb_public_feed", verify_public_feed, code, digest, name, base)
        print(f"Published {tag} on CNB. In-app update verified. SHA-256 {digest}")
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main(sys.argv[1:]))
    except Stop as exc:
        sys.exit(str(exc))
    except Exception as exc:
        # A raw exception or trace might contain a signed URL or request headers.
        sys.exit(f"Publish stopped: {type(exc).__name__} (private details not logged)")
