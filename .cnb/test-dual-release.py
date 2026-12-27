import importlib.util
import io
import json
import os
from pathlib import Path
from tempfile import TemporaryDirectory
from threading import Barrier, Event
import unittest
import urllib.request
from unittest.mock import Mock, patch

spec = importlib.util.spec_from_file_location("release", Path(__file__).with_name("dual-release.py"))
r = importlib.util.module_from_spec(spec)
spec.loader.exec_module(r)
SHA = "abcde" * 8
CTX = dict(CNB_REPO_SLUG=r.REPO, CNB_BRANCH="Android", CNB_COMMIT=SHA,
           CNB_EVENT="api_trigger_release_publish", APPLY_TRIGGER_ORIGIN_EVENT="web_trigger_release_dual",
           APPLY_TRIGGER_REPO_SLUG=r.REPO, APPLY_TRIGGER_BRANCH="Android", APPLY_TRIGGER_COMMIT=SHA,
           CNB_BUILD_USER=r.OWNER)
OLD = dict(schema=1, channel="release", packageName=r.meta.PACKAGE, signerSha256=r.meta.CERT,
           versionCode=153, versionName="1.0.39", notes="153", history=[{"versionCode": 152, "notes": "152"}])


class CnbRelease(unittest.TestCase):
    def test_only_designated_event_commit_owner(self):
        with patch.dict(os.environ, CTX, clear=True):
            self.assertEqual(r.verify_context(True), (SHA, "web_trigger_release_dual"))
        for key, val in (("CNB_BRANCH","feature"), ("APPLY_TRIGGER_COMMIT","1"*40),
                         ("CNB_BUILD_USER","other"), ("APPLY_TRIGGER_ORIGIN_EVENT","push"),
                         ("CNB_EVENT","web_trigger_release_dual")):
            with patch.dict(os.environ, {**CTX, key: val}, clear=True), self.assertRaises(r.Stop):
                r.verify_context(True)

    def test_refuse_downgrade_conflict_and_wrong_signer(self):
        f = r.manifest(OLD,"1.0.40",154,21,"最新","https://example.test/app","d"*64)
        self.assertEqual([152,153], [x["versionCode"] for x in f["history"]])
        self.assertIsNone(r.manifest(f,"1.0.40",154,21,"最新","https://example.test/app","d"*64))
        for source, n, digest in ((f,153,"d"*64),(f,154,"e"*64),({**OLD,"signerSha256":"other"},154,"d"*64)):
            with self.assertRaises(r.Stop):
                r.manifest(source,"1.0.40",n,21,"最新","https://example.test/app",digest)

    def test_cnb_draft_resume_preserves_existing_attachment(self):
        name, data = "Jiaolian-1.0.39-154.apk", b"example apk"
        release = {"id": "abc", "draft": True, "tag_commitish": SHA, "assets": [
            {"name": name, "size": len(data), "hash_algo": "sha256", "hash_value": r.sha(data)}
        ]}
        api = Mock()
        with patch.object(r, "request") as send:
            self.assertEqual(r.ensure_assets(api, release, {name: data}, "https://public", SHA),
                             f"{r.CAPI}/releases/abc")
            with self.assertRaises(r.Stop):
                r.ensure_assets(api, release, {name: b"changed"}, "https://public", SHA)
            send.assert_not_called()
            api.call.assert_not_called()

    def test_cnb_upload_and_confirmation(self):
        name, data = "SHA256SUMS-154.txt", b"hash file"
        api = Mock()
        path = f"{r.CAPI}/releases/xyz"
        api.call.side_effect = [
            {"verify_url": path + "/asset-upload-confirmation/key/path", "upload_url": "https://upload.example/x"}, None]
        with patch.object(r, "request") as send:
            self.assertEqual(r.ensure_assets(api, {"id": "xyz", "draft": True, "tag_commitish": SHA},
                                             {name: data}, "https://public", SHA), path)
            self.assertEqual(send.call_args.args[1:3], ("PUT", "https://upload.example/x"))
            self.assertEqual(api.call.call_args.args[1], "POST")

    def test_public_redirect_drops_token_and_refuses_http(self):
        x=urllib.request.Request("https://api.cnb.cool/files",headers={"Authorization":"Bearer test"})
        redir=r.PublicRedirect().redirect_request(x,io.BytesIO(),302,"",{},"https://cdn.test/file")
        self.assertIsNone(redir.get_header("Authorization"))
        with self.assertRaises(r.Stop):
            r.PublicRedirect().redirect_request(x,io.BytesIO(),302,"",{},"http://cdn.test/file")

    def test_check_credentials_never_mutates(self):
        fake=Mock()
        fake.call.return_value=[]
        with patch.dict(os.environ,{**CTX,"APPLY_TRIGGER_ORIGIN_EVENT":"web_trigger_release_credentials",
                                    "CNB_TOKEN":"test"},clear=True):
            with patch.object(r,"Api",return_value=fake), patch.object(r,"checkout",return_value=(None,OLD)), \
                 patch.object(r,"advance") as advance, patch.object(r,"request") as send:
                self.assertEqual(r.main([]),0)
                advance.assert_not_called();send.assert_not_called()
                self.assertTrue(all(c.args[1]=="GET" for c in fake.call.call_args_list))

    def test_parallel_phase_overlaps_and_waits_on_error(self):
        both_started = Barrier(2, timeout=3)
        finished = Event()

        def fails():
            both_started.wait()
            raise r.Stop("one destination unavailable")

        def completes():
            both_started.wait()
            finished.set()

        with self.assertRaisesRegex(r.Stop, "destination unavailable"):
            r.parallel("test_phase", fails, completes)
        self.assertTrue(finished.is_set())

    def exercise_publish(self, signed, request_side_effect, asset_side_effect=None):
        source = {**CTX, "CNB_TOKEN": "test", "JL_SIGNED_SHA256": r.sha(signed)}
        api = Mock()
        with patch.dict(os.environ, source, clear=True), patch.object(r, "Api", return_value=api) as api_client, \
             patch.object(r.meta, "metadata", return_value=("1.0.39", 154, 21)), \
             patch.object(r, "read_notes", return_value="new"), patch.object(r, "commit_asset", return_value=signed), \
             patch.object(r, "checkout", return_value=(None, OLD)) as checkout, \
             patch.object(r, "release_record", return_value={"id": "1", "draft": True}), \
             patch.object(r, "ensure_assets", return_value="/release/1", side_effect=asset_side_effect), \
             patch.object(r, "request", side_effect=request_side_effect) as send, \
             patch.object(r, "advance") as advance:
            try:
                result = r.main([])
            except r.Stop as exc:
                result = str(exc)
            return result, api_client, api, checkout, send, advance

    def test_upload_failure_prevents_publication(self):
        result, _, api, _, send, advance = self.exercise_publish(
            b"signed apk", None, asset_side_effect=r.Stop("draft upload failed"))
        self.assertEqual(result, "draft upload failed")
        api.call.assert_not_called()
        send.assert_not_called()
        advance.assert_not_called()

    def test_bad_public_download_blocks_cnb_update_feed(self):
        for wrong in (".apk", ".txt"):
            signed = b"signed apk"
            digest = r.sha(signed)
            with self.subTest(wrong=wrong):
                def download(stage, method, url, **kwargs):
                    self.assertTrue(url.startswith("https://cnb.cool/"))
                    if url.endswith(wrong):
                        return b"not same"
                    if url.endswith(".txt"):
                        return f"{digest}  Jiaolian-1.0.39-154.apk\n".encode("ascii")
                    return signed
                result, _, _, _, _, advance = self.exercise_publish(signed, download)
                self.assertIn("public attachment differs", result)
                advance.assert_not_called()

    def test_publication_and_feed_use_cnb_only_and_verify_after_advance(self):
        signed = b"signed apk"
        digest = r.sha(signed)
        name = "Jiaolian-1.0.39-154.apk"
        url = f"https://cnb.cool{r.CAPI}/releases/download/v1.0.39-154/{name}"
        downloads = Event()
        both_started = Barrier(2, action=downloads.set, timeout=3)
        def download(stage, method, address, **kwargs):
            self.assertTrue(address.startswith("https://cnb.cool/"))
            if address.endswith((".apk", ".txt")):
                both_started.wait()
                return signed if address.endswith(".apk") else f"{digest}  {name}\n".encode("ascii")
            self.assertTrue(downloads.is_set())
            return json.dumps({"versionCode": 154, "sha256": digest, "files": {"universal": url}}).encode()
        result, api_client, _, checkout, send, advance = self.exercise_publish(signed, download)
        self.assertEqual(result, 0)
        api_client.assert_called_once_with(r.CNB, "test")
        self.assertEqual(checkout.call_args.args[1], r.CGIT)
        self.assertEqual(advance.call_args.args[1], r.CGIT)
        self.assertEqual(advance.call_args.args[3]["files"]["universal"], url)
        self.assertEqual(len(send.call_args_list), 3)
        self.assertIn("/updates-release/release.json", send.call_args_list[-1].args[2])

if __name__ == "__main__":
    unittest.main()
