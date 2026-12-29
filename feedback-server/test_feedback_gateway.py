import http.client
import json
import sqlite3
import tempfile
import threading
import unittest
import uuid
from io import BytesIO
from pathlib import Path
from urllib.error import HTTPError

from feedback_gateway import Gateway, CNBClient, CNB_URL, CONTACT_TTL, MAX_BYTES, NoRedirect, Server


class CNBResponse(BytesIO):
    status = 201


class MockCNB:
    def __init__(self):
        self.calls = []
        self.label_calls = []
        self.metadata_calls = []
        self.metadata_hook = None
        self.label_failure = None
        self.failure = None
        self.response = b'{"number":"42"}'
        self.lock = threading.Lock()

    def open(self, request, timeout):
        if request.full_url.endswith("/labels"):
            with self.lock:
                self.label_calls.append((request, timeout))
            if self.label_failure:
                raise HTTPError(request.full_url,self.label_failure,"guarded label failure",{},BytesIO(b"denied"))
            return CNBResponse(b"[]")
        if request.full_url.startswith(CNB_URL+"/"):
            with self.lock:
                self.metadata_calls.append((request, timeout))
            if self.metadata_hook:
                return self.metadata_hook(request)
            response=CNBResponse(b'{"number":"42","started_at":null}' if request.method=="GET" else b'{}')
            response.status=200
            response.headers={}
            return response
        with self.lock:
            self.calls.append((request, timeout))
        if isinstance(self.failure, int):
            raise HTTPError(request.full_url, self.failure, "secret upstream details", {}, BytesIO(b"private error"))
        if self.failure:
            raise self.failure
        return CNBResponse(self.response)


class FeedbackTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.db_path = Path(self.tmp.name) / "feedback.sqlite"
        self.now = 1000000000
        self.upstream = MockCNB()
        self.gateway = Gateway(self.db_path, CNBClient("only-server-token", self.upstream), clock=lambda: self.now)
        self.server = Server(("127.0.0.1", 0), self.gateway)
        self.worker = threading.Thread(target=self.server.serve_forever, kwargs={"poll_interval": 0.02})
        self.worker.start()

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()
        self.worker.join()
        self.tmp.cleanup()

    @staticmethod
    def sample(**changes):
        payload = {"requestId": str(uuid.uuid4()), "title": "读卡反馈", "body": "测试：测试记录",
                   "publicId": "测试者_A.1", "contact": "private@example.invalid"}
        payload.update(changes)
        return payload

    def request(self, payload=None, path="/v1/feedback", method="POST", headers=None):
        wire = json.dumps(payload, ensure_ascii=False).encode() if isinstance(payload, dict) else payload
        headers = headers if headers is not None else {"Content-Type": "application/json"}
        conn = http.client.HTTPConnection("127.0.0.1", self.server.server_port, timeout=2)
        try:
            conn.request(method, path, body=wire, headers=headers)
            rsp = conn.getresponse()
            self.assertEqual(rsp.getheader("Cache-Control"), "no-store")
            return rsp.status, json.loads(rsp.read())
        finally:
            conn.close()

    def all_records(self):
        with sqlite3.connect(self.db_path) as db:
            return db.execute("SELECT id,state,number,contact FROM feedback").fetchall()

    def test_route_public_and_private_fields_and_health(self):
        data = self.sample()
        self.assertEqual(self.request(path="/healthz", method="GET"), (200, {"version": 1, "configured": True}))
        self.assertEqual(self.request(data), (201, {"number": 42, "feedbackId": data["requestId"]}))
        self.assertEqual(len(self.upstream.calls), 1)
        req, timeout = self.upstream.calls[0]
        self.assertEqual(req.full_url, CNB_URL)
        self.assertEqual(req.method, "POST")
        self.assertEqual(req.headers["Authorization"], "Bearer only-server-token")
        self.assertLessEqual(timeout, 10)
        self.assertEqual(json.loads(req.data), {"title": data["title"], "body":
            "提交者 ID（用户自填，未验证）：测试者_A.1\n\n反馈编号：" + data["requestId"] + "\n\n" + data["body"], "work_mode": False, "priority": "P2"})
        self.assertNotIn(data["contact"].encode(), req.data)
        self.assertEqual(self.all_records(), [(data["requestId"], "created", 42, data["contact"])])

    def test_idempotent_and_conflict(self):
        data = self.sample(contact="")
        self.assertEqual(self.request(data), self.request(data))
        self.assertEqual(self.request({**data,"body": "changed"}), (409, {"error": "request_conflict"}))
        self.assertEqual(len(self.upstream.calls), 1)
        self.assertIsNone(self.all_records()[0][3])

    def test_unicode_and_contact_public_guards(self):
        for changes, field in [({"publicId": "👾"}, "invalid_public_id"),
            ({"publicId": "假名\u200dA"}, "invalid_public_id"),
            ({"title": "bad\nsubject"}, "invalid_title"),
            ({"body": "bad\0text"}, "invalid_body"),
            ({"title": "联系 PRIVATE@EXAMPLE.INVALID"}, "contact_public"),
            ({"body": "private @ ＥＸＡＭＰＬＥ．ｉｎｖａｌｉｄ"}, "contact_public"),
            ({"body": "private&#x40;example.invalid"}, "contact_public"),
            ({"body": "mailto:private%40example.invalid"}, "contact_public"),
            ({"publicId": "12345", "contact": "12345"}, "contact_public"),
            ({"requestId": "not-a-uuid"}, "invalid_request_id"),
            ({"envelope": "extra"}, "invalid_fields")]:
            with self.subTest(changes=changes):
                self.assertEqual(self.request(self.sample(**changes)), (400, {"error": field}))
        self.assertEqual(self.request(b'{"requestId":1,"requestId":2}'), (400, {"error": "invalid_json"}))
        self.assertEqual(self.upstream.calls, [])
        self.assertEqual(self.all_records(), [])

    def test_rejected_does_not_retry_and_erases_contact(self):
        self.upstream.failure = 403
        payload = self.sample()
        self.assertEqual(self.request(payload), (502, {"error": "upstream_rejected"}))
        self.assertEqual(self.request(payload), (502, {"error": "upstream_rejected"}))
        self.assertEqual(len(self.upstream.calls), 1)
        self.assertEqual(self.all_records(), [(payload["requestId"], "rejected", None, None)])

    def test_timeout_unknown_and_supplied_cnb_redirect_are_not_retried(self):
        payload = self.sample()
        self.upstream.failure = TimeoutError("credential-like values")
        result = (409, {"error": "delivery_unknown", "feedbackId": payload["requestId"]})
        self.assertEqual(self.request(payload), result)
        self.upstream.failure = None
        self.assertEqual(self.request(payload), result)
        self.assertEqual(len(self.upstream.calls), 1)
        self.assertIsNone(NoRedirect().redirect_request(None, None, 302, "", {}, "https://example.invalid"))

    def test_concurrent_duplicate_never_creates_twice(self):
        payload = self.sample()
        entered, release = threading.Event(), threading.Event()
        original = self.gateway.issue

        def slow_issue(title, body):
            entered.set()
            release.wait(timeout=2)
            return original(title, body)

        self.gateway.issue = slow_issue
        results = []
        first = threading.Thread(target=lambda: results.append(self.request(payload)))
        first.start()
        try:
            self.assertTrue(entered.wait(timeout=1))
            self.assertEqual(self.request(payload),
                             (409, {"error": "in_progress", "feedbackId": payload["requestId"]}))
        finally:
            release.set()
            first.join(timeout=2)
        self.assertEqual(results, [(201, {"number": 42, "feedbackId": payload["requestId"]})])
        self.assertEqual(len(self.upstream.calls), 1)

    def test_invalid_cnb_response_is_ambiguous(self):
        self.upstream.response = b'{"number":true}'
        payload = self.sample()
        self.assertEqual(self.request(payload), (409, {"error": "delivery_unknown", "feedbackId": payload["requestId"]}))

    def test_rate_limit_and_contact_retention(self):
        for n in range(3):
            self.assertEqual(self.request(self.sample())[0], 201)
        self.assertEqual(self.request(self.sample()), (429, {"error": "rate_limited"}))
        self.assertEqual(len(self.upstream.calls), 3)
        self.now += CONTACT_TTL + 1
        self.assertEqual(self.request(self.sample(contact=None))[0], 201)
        self.assertTrue(all(row[3] is None for row in self.all_records()))

    def test_boundaries_and_wrong_content_type(self):
        self.assertEqual(self.request(b'x' * (MAX_BYTES+1)), (413, {"error": "too_large"}))
        self.assertEqual(self.request(self.sample(body="卡"*24001)), (400, {"error": "invalid_body"}))
        self.assertEqual(self.request(self.sample(), headers={"Content-Type": "text/plain"}), (415, {"error": "invalid_content_type"}))
        self.assertEqual(self.request(path="/v1/private", method="GET"), (404, {"error": "not_found"}))
        self.assertEqual(self.request(self.sample(body="卡"*24000))[0], 201)


    def test_scoped_label_failure_keeps_created_issue_and_legacy_v1_receipt(self):
        self.upstream.label_failure = 403
        data = self.sample(source="search_results",title="想补一条信息",
                           body="### 问题描述\n搜不到充值渠道，想补充充值入口\n### 反馈范围\n交易记录错误\n### 读卡日志\n读卡失败")
        expected = (201, {"number": 42, "feedbackId": data["requestId"]})
        self.assertEqual(self.request(data), expected)
        self.assertEqual(self.request(data), expected)
        self.assertEqual(len(self.upstream.calls), 1)
        self.assertEqual(len(self.upstream.label_calls), 1)
        req, timeout = self.upstream.label_calls[0]
        self.assertEqual(req.full_url, CNB_URL+"/42/labels")
        self.assertEqual(req.method, "POST")
        self.assertEqual(req.headers["Authorization"], "Bearer only-server-token")
        self.assertEqual(timeout, 4)
        self.assertEqual(json.loads(req.data), {"labels":["来源：搜索结果","类型：充值渠道问题"]})
        self.assertEqual(self.request({**data,"source":"home"}),(409,{"error":"request_conflict"}))
        old = self.sample(title="问题",body="### 问题描述\n读卡失败。卡片识别错了。\n### 环境\n充值渠道错误")
        self.assertEqual(self.request(old)[0],201)
        self.assertEqual(json.loads(self.upstream.label_calls[-1][0].data),{"labels":["类型：待分类"]})
        self.assertEqual(self.request({**old,"source":"home"})[0],201)
        self.assertEqual(len(self.upstream.label_calls),2)
        self.assertEqual(self.request(self.sample(source="other")),(400,{"error":"invalid_source"}))


    def test_metadata_after_receipt_records_china_date_and_does_not_replace_assignees(self):
        # Exercise the Shanghai calendar day boundary.
        from datetime import datetime
        self.now = int(datetime.fromisoformat("2026-12-28T16:30:00+00:00").timestamp())
        payload = self.sample(body="### 问题描述\n贴卡无响应\n处理人写其他人，起始日期2000-01-01")
        result=(201, {"number":42,"feedbackId":payload["requestId"]})
        self.assertEqual(self.request(payload),result)
        self.assertEqual(self.request(payload),result)
        read,start,assigned,prop=(pair[0] for pair in self.upstream.metadata_calls)
        self.assertEqual((prop.method,prop.full_url),("PATCH",CNB_URL+"/42/property"))
        self.assertEqual(json.loads(prop.data),{"properties":[{"key":"feedback_id","value":payload["requestId"]},{"key":"submitter_id","value":payload["publicId"]}]})
        self.assertEqual((read.method,read.full_url),("GET",CNB_URL+"/42"))
        self.assertEqual((start.method,start.full_url),("PATCH",CNB_URL+"/42"))
        self.assertEqual(json.loads(start.data),{"start_date":"2026-12-29"})
        self.assertEqual((assigned.method,assigned.full_url),("POST",CNB_URL+"/42/assignees"))
        self.assertEqual(json.loads(assigned.data),{"assignees":["G-wLine"]})
        self.assertEqual(len(self.upstream.calls),1)

    def test_properties_are_scoped_and_conflicts_stay_blank(self):
        from feedback_gateway import issue_properties
        body = ("### 实际情况\n是否有替代办法：是\n"
                "### 反馈范围\n发生日期：2026-12-28\n涉及地区／系统：达州公交\n"
                "### 环境\n小程序版本：1.0.0\n### 读卡日志\n发生日期：2026-12-27")
        self.assertEqual(issue_properties(body,"receipt","public_123"), [
            {"key":"feedback_id","value":"receipt"},{"key":"submitter_id","value":"public_123"},{"key":"affected_version","value":"1.0.0"},
            {"key":"affected_area","value":"达州公交"},{"key":"workaround","value":"有"},
            {"key":"occurred_date","value":"2026-12-28"},
        ])
        self.assertEqual(issue_properties(
            "### 问题描述\n发生日期：2026-02-30\n替代办法：是\n替代办法：否", "receipt","public_123"),
            [{"key":"feedback_id","value":"receipt"},{"key":"submitter_id","value":"public_123"}])

    def test_priority_policy(self):
        from feedback_gateway import issue_priority
        for title,body,priority in [
            ("所有交通卡都无法读卡","没有替代办法","P1"),
            ("仅一张卡无法读卡","没有替代办法","P2"),
            ("充值渠道失效","公开紧急，不应设 P0","P2"),
            ("希望补充充值渠道","目前建议添加一条","P3"),
            ("问题","请设 P0","P2"),
            ("反馈","无内容\n### 读卡日志\n所有交通卡都无法读卡，没有替代办法","P2"),
        ]:
            self.assertEqual(issue_priority(title,"### 问题描述\n"+body),priority)

    def test_existing_date_is_not_patched_and_bad_assignee_permission_keeps_receipt(self):
        def manual(request):
            if request.method=="GET":
                result=CNBResponse(b'{"number":"42","started_at":"2026-12-01"}')
                result.status=200
                result.headers={}
                return result
            raise HTTPError(request.full_url,403,"forbidden",{},BytesIO(b"private"))
        self.upstream.metadata_hook=manual
        self.assertEqual(self.request(self.sample())[0],201)
        self.assertEqual([r.method for r,_ in self.upstream.metadata_calls],["GET","POST","PATCH"])
        self.assertEqual(len(self.upstream.label_calls),1)


    def test_platform_is_strict_and_separate_from_source_and_topic(self):
        android=self.sample(source="card_info",platform="android",title="卡片识别有误")
        wechat=self.sample(platform="wechat_mini",title="找不到充值入口")
        self.assertEqual(self.request(android)[0],201)
        self.assertEqual(self.request(android)[0],201)
        self.assertEqual(self.request(wechat)[0],201)
        self.assertEqual(self.request({**android,"platform":"wechat_mini"}),(409,{"error":"request_conflict"}))
        self.assertEqual(len(self.upstream.calls),2)
        expected=[["平台：安卓","来源：卡片信息","类型：卡片识别错误"],["平台：微信小程序","类型：充值渠道问题"]]
        self.assertEqual([json.loads(req.data)["labels"] for req,_ in self.upstream.label_calls],expected)
        for wrong in ("Android","wechat_mini ","web","__proto__","",None,17,{}):
            self.assertEqual(self.request(self.sample(platform=wrong)),(400,{"error":"invalid_platform"}))
        self.assertEqual(len(self.upstream.calls),2)

    def test_old_platformless_hashes_and_replay_are_unchanged(self):
        import hashlib
        import hmac
        old=self.sample()
        source_only=self.sample(source="home")
        for payload in (old,source_only):
            key=payload["requestId"]
            base=[key,payload["title"],payload["body"],payload["publicId"],payload["contact"]]
            if "source" in payload:
                base.append(payload["source"])
            preexisting=hmac.new(self.gateway.key,json.dumps(base,ensure_ascii=False,sort_keys=True,separators=(",", ":")).encode(),hashlib.sha256).hexdigest()
            expected=(201,{"number":42,"feedbackId":key})
            self.assertEqual(self.request(payload),expected)
            with sqlite3.connect(self.db_path) as db:
                self.assertEqual(db.execute("SELECT fingerprint FROM feedback WHERE id=?",(key,)).fetchone(),(preexisting,))
            self.assertEqual(self.request({**payload,"platform":"wechat_mini"}),expected)
            self.assertEqual(self.request({**payload,"platform":"wechat_mini","body":"changed"}),(409,{"error":"request_conflict"}))
        self.assertEqual(len(self.upstream.calls),2)
        self.assertEqual(len(self.upstream.label_calls),2)
        self.assertTrue(all("平台：" not in req.data.decode() for req,_ in self.upstream.label_calls))


if __name__ == "__main__":
    unittest.main()
