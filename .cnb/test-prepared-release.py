"""Regression checks for the two-phase APK workflow."""
import importlib.util
import json
import os
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import Mock, patch
from urllib.parse import parse_qs, urlparse
import zipfile

def load(filename):
    spec = importlib.util.spec_from_file_location(filename, Path(__file__).with_name(filename))
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module

r = load("dual-release.py")
content = load("apk-content.py")
SHA, SN = "a" * 40, "cnb-x12-1abcdefg"
PID = SN + "-001"
DATA = b"PK" + b"b" * 550000
HASH = r.sha(DATA)
VERSION, CODE = "1.0.39", 160
STAGE = {"name": r.PREPARE_STAGE, "id": "1", "status": "success"}
RECEIPT = f"JIAOLIAN_PREPARED_V1 {SHA} {VERSION} {CODE} {len(DATA)} {HASH}"
RUN = {"sha": SHA, "status": "success", "slug": r.REPO, "sourceRef": "Android",
       "sn": SN, "event": r.PREPARE_EVENT, "userName": r.OWNER}
CTX = dict(CNB_REPO_SLUG=r.REPO, CNB_BRANCH=r.BRANCH, CNB_COMMIT=SHA,
           CNB_EVENT=r.PREPARE_EVENT, CNB_BUILD_USER=r.OWNER, CNB_BUILD_ID=SN)

def fake(run=None, state=None, stage=None):
    p = Mock()
    p.call.side_effect = [
        {"data": [RUN if run is None else run]},
        {"status": "success", "pipelinesStatus": {PID: {"id": PID, "name": r.PREPARE_PIPELINE,
         "status": "success", "stages": [STAGE]}}} if state is None else state,
        {**STAGE, "content": ["OK", "\x1b[32m"+RECEIPT+"\x1b[0m"]} if stage is None else stage,
    ]
    return p

class PrepareRelease(unittest.TestCase):
    def test_beta_version_receipt_has_unchanged_five_fields(self):
        candidate=RECEIPT.replace(VERSION, "1.0.40_beta.1")
        self.assertEqual(r.RECEIPT.fullmatch(candidate).groups()[:3], (SHA, "1.0.40_beta.1", str(CODE)))
        self.assertIsNone(r.RECEIPT.fullmatch(candidate.replace("_beta.1", "_beta.0")))

    def test_direct_feedback_requires_production_url(self):
        with patch.object(r, "Path") as path:
            path.return_value.is_file.return_value = False
            r.verify_feedback_endpoint(168)
            with self.assertRaises(r.Stop):
                r.verify_feedback_endpoint(169)
            path.return_value.is_file.return_value = True
            for bad in ["http://example.com/v1/feedback", "https://example.com/", "https://user@example.com/v1/feedback", "https://example.com/v1/feedback?test=1"]:
                path.return_value.read_text.return_value = bad
                with self.subTest(bad=bad), self.assertRaises(r.Stop):
                    r.verify_feedback_endpoint(169)
            path.return_value.read_text.return_value = "https://example.com/v1/feedback"
            r.verify_feedback_endpoint(169)

    def test_prepare_only_from_approved_owner_event(self):
        with patch.dict(os.environ, CTX, clear=True):
            self.assertEqual(r.verify_prepare_context(), SHA)
        for key, bad in [("CNB_EVENT", "push"), ("CNB_BRANCH", "preview"), ("CNB_BUILD_USER", "other"),
                         ("CNB_BUILD_ID", "../fake"), ("CNB_REPO_SLUG", "other/repo"), ("CNB_COMMIT", "")]:
            with self.subTest(key=key), patch.dict(os.environ, {**CTX, key: bad}, clear=True):
                with self.assertRaises(r.Stop):
                    r.verify_prepare_context()

    def test_api_170_coordinator(self):
        ctx = {**CTX, "CNB_EVENT": r.API_170, "JL_APPROVED_COMMIT": SHA}
        with patch.dict(os.environ, ctx, clear=True), patch.object(r.subprocess, "check_output", return_value=SHA), \
                patch.object(r, "read_notes"), patch.object(r, "verify_feedback_endpoint"):
            r.authorize_170("1.0.39", 170)
            for key in ctx:
                with self.subTest(key=key), patch.dict(os.environ, {key: "invalid"}), self.assertRaises(r.Stop):
                    r.authorize_170("1.0.39", 170)
            with self.assertRaises(r.Stop):
                r.authorize_170("1.0.39", 171)
            with patch.object(r.subprocess, "check_output", return_value="b" * 40), self.assertRaises(r.Stop):
                r.authorize_170("1.0.39", 170)

    def test_all_three_chain_roles_require_same_owner_origin_and_commit(self):
        self.check_chain(r.CHAIN_EVENT)

    def test_api_chain_enforces_owner_commit_and_version(self):
        with patch.object(r.meta, "metadata", return_value=("1.0.39", 170, 26)):
            self.check_chain(r.API_170)
        with patch.object(r.meta, "metadata", return_value=("1.0.39", 171, 26)), self.assertRaises(r.Stop):
            self.check_chain(r.API_170)

    def check_chain(self, source):
        origin = dict(APPLY_TRIGGER_REPO_SLUG=r.REPO, APPLY_TRIGGER_BRANCH=r.BRANCH,
                      APPLY_TRIGGER_COMMIT=SHA, APPLY_TRIGGER_ORIGIN_EVENT=source,
                      APPLY_TRIGGER_USER=r.OWNER, APPLY_TRIGGER_BUILD_ID="cnb-xyz-1aaaaaaa")
        roles = ((r.CHAIN_PREPARE, r.verify_prepare_context),
                 ("api_trigger_release_sign_dual", r.verify_signing_context),
                 ("api_trigger_release_publish", lambda: r.verify_context(True)[0]))
        for event, verify in roles:
            baseline = {**CTX, **origin, "CNB_EVENT": event}
            with patch.dict(os.environ, baseline, clear=True):
                self.assertEqual(verify(), SHA)
            for var in origin:
                with self.subTest(event=event, var=var), patch.dict(os.environ, {**baseline, var: "invalid"}, clear=True):
                    with self.assertRaises(r.Stop):
                        verify()

    def test_chain_reads_only_successful_exact_child_receipt(self):
        run = {**RUN, "event": r.CHAIN_PREPARE}
        api = fake(run=run)
        with patch.object(r, "commit_asset", return_value=DATA) as asset:
            self.assertEqual(r.prepared_artifact(api, SHA, VERSION, CODE, SN), DATA)
        self.assertIn(r.CHAIN_PREPARE, api.call.call_args_list[0].args[2])
        for child_sn, wrong_run in ((SN, RUN), ("cnb-xyz-1aaa", run), ("", run), (SN, {**run, "status": "failed"})):
            with patch.object(r, "commit_asset") as asset, self.assertRaises(r.Stop):
                r.prepared_artifact(fake(run=wrong_run), SHA, VERSION, CODE, child_sn)
            asset.assert_not_called()

    def test_validated_receipt_admits_only_exact_asset(self):
        api = fake()
        with patch.object(r, "commit_asset", return_value=DATA) as asset:
            self.assertEqual(r.prepared_artifact(api, SHA, VERSION, CODE), DATA)
        asset.assert_called_once_with(api, SHA, f"Jiaolian-{VERSION}-{CODE}-prepared-{SN}.apk")
        query = parse_qs(urlparse(api.call.call_args_list[0].args[2]).query)
        self.assertEqual(query["event"], [r.PREPARE_EVENT])
        self.assertEqual(query["sha"], [SHA])
        self.assertTrue(all(call.args[1] == "GET" for call in api.call.call_args_list))

    def test_untrusted_build_metadata_cannot_select_asset(self):
        for key, val in [("sha", "b"*40), ("status", "error"), ("sourceRef", "preview"),
                         ("event", "push"), ("slug", "fork/repo"), ("userName", "other"), ("freeze", True)]:
            with self.subTest(key=key), patch.object(r, "commit_asset") as asset:
                with self.assertRaises(r.Stop):
                    r.prepared_artifact(fake(run={**RUN, key: val}), SHA, VERSION, CODE)
                asset.assert_not_called()

    def test_unmatched_pipeline_and_stage_fail_closed(self):
        for state in [
            {"status": "error", "pipelinesStatus": {}},
            {"status": "success", "pipelinesStatus": {"001": {"name": "unrelated", "status": "success"}}},
            {"status": "success", "pipelinesStatus": {PID: {"name": r.PREPARE_PIPELINE, "status": "success",
                                                            "stages": [{**STAGE, "status": "skipped"}]}}},
        ]:
            with self.subTest(state=state), patch.object(r, "commit_asset") as asset:
                with self.assertRaises(r.Stop):
                    r.prepared_artifact(fake(state=state), SHA, VERSION, CODE)
                asset.assert_not_called()

    def test_forged_or_duplicate_receipt_and_tampered_apk_are_rejected(self):
        for log in [[], [RECEIPT, RECEIPT], [RECEIPT.replace(SHA, "b"*40)], ["echo " + RECEIPT],
                    [RECEIPT.replace(str(CODE), "161")]]:
            with self.subTest(log=log), patch.object(r, "commit_asset") as asset:
                with self.assertRaises(r.Stop):
                    r.prepared_artifact(fake(stage={**STAGE, "content": log}), SHA, VERSION, CODE)
                asset.assert_not_called()
        for other in [None, b"PK" + b"c" * 550000, b"PK"]:
            with self.subTest(present=other is not None), patch.object(r, "commit_asset", return_value=other):
                with self.assertRaises(r.Stop):
                    r.prepared_artifact(fake(), SHA, VERSION, CODE)

    def test_short_cache_lag_is_retried_but_conflict_stops(self):
        base = "https://cnb.example/release"
        good = {"versionCode": CODE, "sha256": HASH, "files": {"universal": base + "/app.apk"}}
        with patch.object(r, "request", side_effect=[json.dumps({"versionCode": 159}).encode(),
              json.dumps(good).encode()]) as req, patch.object(r.time, "sleep"):
            r.verify_public_feed(CODE, HASH, "app.apk", base)
            self.assertTrue(req.call_args_list[1].args[2].startswith("https://cnb.cool/"))
            self.assertIn("/git/raw/updates-release/release.json", req.call_args_list[1].args[2])
            self.assertEqual(req.call_count, 2)
        with patch.object(r, "request", return_value=json.dumps({**good, "sha256": "c"*64}).encode()), \
             self.assertRaisesRegex(r.Stop, "conflicting"):
            r.verify_public_feed(CODE, HASH, "app.apk", base)

    def test_signing_may_not_change_tested_apk_payload(self):
        with TemporaryDirectory() as d:
            u, s = Path(d)/"unsigned.apk", Path(d)/"signed.apk"
            def write(path, value):
                with zipfile.ZipFile(path, "w") as z:
                    z.writestr("AndroidManifest.xml", b"meta")
                    z.writestr("classes.dex", b"code")
                    z.writestr("assets/example", value)
                    if path==s:
                        z.writestr("META-INF/TEST.SF", b"signature")
            write(u, b"value")
            write(s, b"value")
            self.assertTrue(content.identical(u, s))
            write(s, b"changed")
            self.assertFalse(content.identical(u, s))

if __name__ == "__main__":
    unittest.main()
