"""Sync the Android source tree to the existing GitHub Android branch, not Releases."""
import base64
import os
import re
import subprocess
import sys

REMOTE = "https://github.com/G-wLine/Jiaolian-Zhinan.git"
REF = "refs/heads/Android"
SHA = re.compile(r"[a-f0-9]{40}")

def git(args, env=None):
    if env is None:
        opts = ["-c", "core.hooksPath=/dev/null"]
        env = {k: os.environ[k] for k in ("PATH", "HOME") if k in os.environ}
    else:
        opts = ["-c", "credential.helper=", "-c", "core.hooksPath=/dev/null",
                "--config-env=http.extraHeader=JL_GIT_AUTH"]
    p = subprocess.run(["git", *opts, *args], env=env, capture_output=True, text=True, timeout=120)
    if p.returncode:
        raise RuntimeError(f"Git {args[0]} failed ({p.returncode}); no token or HTTP trace logged")
    return p.stdout.strip()

PUBLIC_DOC = {".cnb.yml", "README.md", "README_EN.md", "readme-assets/cnb-download-qr.png"}
DOC_IMAGE = re.compile(r"readme-assets/(?:android|banner|download|guide|home|issues|mini|source)-(?:en|zh)[.]svg")
GATEWAY_SOURCE = {"feedback-server/.gitignore", "feedback-server/README.md",
                  "feedback-server/feedback_gateway.py", "feedback-server/test_feedback_gateway.py",
                  "feedback-worker/.gitignore", "feedback-worker/README.md", "feedback-worker/worker.js",
                  "feedback-worker/schema.sql", "feedback-worker/attachments-migration.sql",
                  "feedback-worker/QA-SECOND-ISSUE.md", "feedback-worker/wrangler.example.jsonc",
                  "feedback-worker/worker.test.mjs", "feedback-worker/decrypt-contact.mjs"}
GATEWAY_SOURCE.update({
    "contact-admin/.gitignore",
    "contact-admin/README.md",
    "contact-admin/google-auth.mjs",
    "contact-admin/issue-mail-link.patch",
    "contact-admin/package-lock.json",
    "contact-admin/package.json",
    "contact-admin/worker.mjs",
    "contact-admin/worker.test.mjs",
    "contact-admin/wrangler.example.jsonc",
})
FORBIDDEN = (".apk", ".aab", ".jks", ".p12", ".keystore", ".pem", ".sqlite", ".db", ".env")

def allowed_source_file(path):
    return (not path.lower().endswith(FORBIDDEN)
            and (path.startswith((".cnb/", "jiaolian-android/")) or path in PUBLIC_DOC
                 or DOC_IMAGE.fullmatch(path) is not None or path in GATEWAY_SOURCE))

def main():
    expected = os.environ.get("CNB_COMMIT", "")
    if (os.environ.get("CNB_EVENT") != "web_trigger_sync_github_android_source"
            or os.environ.get("CNB_REPO_SLUG") != "G-wLine/Jiaolian-Zhinan"
            or os.environ.get("CNB_BRANCH") != "Android"
            or os.environ.get("CNB_BUILD_USER") != "G-wLine"
            or not SHA.fullmatch(expected)
            or git(["rev-parse", "HEAD"]) != expected):
        raise RuntimeError("GitHub source sync requires the owner and exact Android commit")
    tree = git(["rev-parse", expected + "^{tree}"])
    files = git(["-c", "core.quotepath=false", "ls-tree", "-r", "--name-only", tree]).splitlines()
    if not files or not all(allowed_source_file(p) for p in files):
        raise RuntimeError("Unexpected non-source file in the Android tree; sync stopped")
    token = os.environ.get("JIAOLIAN_GITHUB_RELEASE_TOKEN", "")
    if not token:
        raise RuntimeError("GitHub source sync credential unavailable")
    auth = "Authorization: Basic " + base64.b64encode(("x-access-token:" + token).encode()).decode()
    env = {k: os.environ[k] for k in ("PATH", "HOME") if k in os.environ}
    env.update(GIT_TERMINAL_PROMPT="0", GCM_INTERACTIVE="Never", JL_GIT_AUTH=auth,
               GIT_AUTHOR_NAME="G-wLine", GIT_AUTHOR_EMAIL="G-wLine@users.noreply.github.com",
               GIT_COMMITTER_NAME="G-wLine", GIT_COMMITTER_EMAIL="G-wLine@users.noreply.github.com")
    git(["fetch", "--no-tags", REMOTE, REF], env)
    parent = git(["rev-parse", "FETCH_HEAD"])
    if not SHA.fullmatch(parent):
        raise RuntimeError("Could not verify GitHub Android parent")
    if git(["rev-parse", parent + "^{tree}"]) == tree:
        print(f"GitHub Android source already matches CNB {expected} at GitHub {parent}")
        return
    snap = git(["commit-tree", tree, "-p", parent, "-m", f"同步 Android 源码（CNB {expected[:12]}）\n\nCNB-Source: {expected}"], env)
    if not SHA.fullmatch(snap):
        raise RuntimeError("Unexpected source snapshot commit ID")
    # No force, tags, release assets, package metadata or update branch writes.
    git(["push", REMOTE, f"{snap}:{REF}"], env)
    remote_line = git(["ls-remote", REMOTE, REF], env).split()
    if remote_line != [snap, REF]:
        raise RuntimeError("GitHub Android ref did not confirm the synced snapshot")
    print(f"Synced only the GitHub Android source tree {tree}: CNB {expected}, GitHub {snap}")

if __name__ == "__main__":
    try:
        main()
    except RuntimeError as exc:
        sys.exit(str(exc))
