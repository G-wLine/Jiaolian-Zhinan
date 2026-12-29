"""Anonymous Android feedback gateway. Run behind a dedicated HTTPS reverse proxy."""
import hashlib
import hmac
import html
import ipaddress
import json
import os
import re
import secrets
import sqlite3
import time
import unicodedata
import uuid
from contextlib import closing
from datetime import datetime, timedelta, timezone
from typing import NamedTuple
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError
from http import HTTPStatus
from http.client import HTTPException
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.error import HTTPError
from urllib.parse import unquote
from urllib.request import HTTPRedirectHandler, ProxyHandler, Request, build_opener

CNB_URL = "https://api.cnb.cool/G-wLine/Jiaolian-Zhinan/-/issues"
MAX_BYTES = 160 * 1024
RESPONSE_LIMIT = 128 * 1024
CONTACT_TTL = 30 * 86400
PLATFORM_LABELS = {'android': '平台：安卓', 'wechat_mini': '平台：微信小程序'}
SOURCE_LABELS = {'home': '来源：首页', 'card_pack': '来源：我的卡包', 'transaction_history': '来源：卡内记录', 'card_info': '来源：卡片信息', 'fare_info': '来源：优惠信息', 'recharge_channel': '来源：充值渠道', 'search_results': '来源：搜索结果'}
TYPE_RULES = (
    ('类型：读卡失败', re.compile(r'(?:NFC|读卡|贴卡|读取卡片|扫卡|感应卡).{0,12}(?:失败|超时|失灵|无响应|没反应|不响应|不可用|读不到|读不出|报错)|读不到卡|读不出卡|无法读卡|读卡异常|NFC异常', re.I)),
    ('类型：卡片识别错误', re.compile(r'(?:卡名|卡种|卡型|卡片名称|卡号|应用类型|发卡地区|发卡地|卡片识别|识别卡).{0,16}(?:不对|错误|不符|识别错|误识别|错了|混淆|不准确)|卡片识别错误|卡片识别有误|识错卡|认错卡', re.I)),
    ('类型：交易记录错误', re.compile(r'(?:交易记录|卡内记录|乘车记录|行程|扣款记录|进出站|交易时间|交易金额|消费记录).{0,18}(?:不对|错误|有误|不符|误识别|漏了|缺失|丢失|重复|错了|没有|少了|对不上)|(?:线路|站点|站名|终端|闸机|扣款).{0,10}(?:识别错|错误|错了|不对)', re.I)),
    ('类型：票价与优惠错误', re.compile(r'(?:票价|基准价|优惠|折扣|换乘减免|实收价|减免).{0,18}(?:不对|错误|有误|不符|未显示|没显示|不适用|缺失|更新|补充|错了|对不上)|票价与优惠错误|优惠信息错误', re.I)),
    ('类型：充值渠道问题', re.compile(r'(?:充值渠道|充值入口|充值路径|充值方式|充值链接|充值页面).{0,20}(?:失效|打不开|错误|有误|不对|下线|缺失|漏了|更新|变更|改名|取消|新增|补充|补录|没有|无结果|搜不到|打不开|不支持|无法)|(?:新增|补充|补录|补个|添加|修改|更新|纠正|没有|搜不到|找不到|无法打开|申请添加).{0,16}(?:充值渠道|充值入口|充值路径|充值方式|充值链接)|渠道(?:更新|错误)|搜不到.{0,10}充值|充值失败', re.I)),
    ('类型：卡包与备份异常', re.compile(r'(?:卡包|备份|恢复|导入|单卡备份).{0,16}(?:异常|失败|报错|打不开|没保存|无法|丢失|损坏|不成功|不能|出错|没有|不显示|重复)|无法(?:保存到卡包|备份|恢复|导入)|换机后.{0,12}(?:丢失|没了|找不到)', re.I)),
    ('类型：App 功能异常', re.compile(r'(?:App|应用|界面|按钮|页面|首页|搜索|返回|更新|安装|导出|启动).{0,12}(?:崩溃|闪退|卡死|无响应|没反应|打不开|异常|失败|报错|白屏|黑屏)|闪退|崩溃|卡死|白屏|黑屏', re.I)),
)



class InputError(Exception):
    pass


class UpstreamRejected(Exception):
    """The upstream explicitly rejected the create request."""


class UpstreamUnknown(Exception):
    """The request might have created an issue. Never create it again automatically."""


def canonical_json(value):
    return json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(",", ":")).encode("utf-8")


def unique_fields(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise InputError("invalid_json")
        result[key] = value
    return result


def public_fold(value):
    # Catch compatibility forms, invisible formatting, markdown punctuation and whitespace.
    decoded = html.unescape(unquote(value))
    return "".join(ch for ch in unicodedata.normalize("NFKC", decoded).casefold() if ch.isalnum())


def issue_evidence(title, body):
    headings = re.compile(r"^ {0,3}#{1,6}\s*(.*?)\s*#*\s*$")
    auto = re.compile(
        r"^\s*(?:(?:[-*]|>)\s*)?(?:页面|来源|反馈范围|读卡日志|应用版本|App\s*版本|数据版本|环境|公开\s*ID|提交者\s*ID|联系方式|反馈编号)\s*[：:]|^\s*APDU[|：:]",
        re.I
    )
    parts = []
    active = fenced = False
    for line in body.split("\n"):
        if re.match(r"^\s{0,3}(?:```|~~~)", line):
            fenced = not fenced
            continue
        if fenced or line.startswith(("    ", "\t")):
            continue
        heading = headings.match(line)
        if heading:
            active = bool(re.fullmatch(r"(?:问题描述|实际情况)[：:]?", heading[1]))
            continue
        if active and not auto.match(line):
            parts.append(line)
    return title+"\n"+"\n".join(parts)


def issue_properties(body, feedback_id, public_id):
    specs = [
        ("affected_version", {"环境"}, r"(?:App\s*版本|应用版本|影响版本|小程序版本)\s*[：:]\s*(v?\d+(?:\.\d+){1,3}(?:[-_.][A-Za-z0-9]+(?:[-_.][A-Za-z0-9]+)*)?)"),
        ("affected_area", {"反馈范围","环境","问题描述","实际情况"}, r"(?:涉及地区(?:[／/]系统)?|地区(?:[／/]系统)?|渠道)\s*[：:]\s*([\u3400-\u9fff][\u3400-\u9fffA-Za-z0-9 /／·（）()－-]{0,59})"),
        ("workaround", {"问题描述","实际情况"}, r"(?:是否有替代办法|有无替代办法|替代办法)\s*[：:]\s*(有|无|是|否)"),
        ("occurred_date", {"反馈范围","问题描述","实际情况"}, r"发生日期\s*[：:]\s*(20\d{2}-\d{2}-\d{2})"),
    ]
    from datetime import date
    values = {key:set() for key,_,_ in specs}
    heading = ""
    fenced = False
    for line in body.split("\n"):
        if re.match(r"^ {0,3}(?:```|~~~)",line):
            fenced = not fenced
            continue
        if fenced or line.startswith(("    ","\t")):
            continue
        found = re.fullmatch(r" {0,3}#{1,6}\s+(.+?)\s*#*\s*",line)
        if found:
            heading = found[1]
            continue
        item = re.sub(r"^[-*]\s+","",line.strip())
        for key,sections,rule in specs:
            match = re.fullmatch(rule,item,re.I) if heading in sections else None
            if not match or len(match[1]) > 64:
                continue
            value = match[1]
            if key=="occurred_date":
                try:
                    date.fromisoformat(value)
                except ValueError:
                    continue
            if key=="affected_area" and re.search(r"\d{7,}",value):
                continue
            values[key].add(("有" if value in ("有","是") else "无") if key=="workaround" else value)
    return [{"key":"feedback_id","value":feedback_id},{"key":"submitter_id","value":public_id}]+[
        {"key":key,"value":next(iter(items))} for key,items in values.items() if len(items)==1]


def issue_priority(title, body):
    evidence = issue_evidence(title, body)
    core = r"所有.{0,5}(?:卡|设备).{0,8}(?:无法读卡|读卡失败|读不了|无法读取|都读不到)|(?:卡包|备份恢复).{0,12}(?:完全无法|全部失败|始终打不开|一直打不开|无法打开|无法恢复|无法使用)"
    blocked = r"(?:没有|并无|不存在|无)(?:任何)?(?:替代办法|替代方案|其他办法|绕过办法)|(?:无法|不能)绕过"
    narrow = r"仅|只有|单张|某张|某款|某个机型|一条记录|其他.{0,7}(?:正常|可用)|(?:可以|可通过|能通过).{0,15}(?:替代|绕过)"
    low = r"补充|新增|建议|文案|错别字|措辞"
    failure = r"失效|不可用|无法|失败|报错|不符|识别错误|扣错|异常|崩溃|闪退|损坏|打不开|不能|有误|错误|泄露|丢失|不生效|更新后"
    if re.search(core, evidence, re.I) and re.search(blocked, evidence) and not re.search(narrow, evidence):
        return "P1"
    if re.search(low, evidence) and not re.search(failure, evidence, re.I):
        return "P3"
    return "P2"


def issue_labels(title, body, source, platform=None):
    types = set()
    for block in re.split(r"[。！？，；!?;,\n]+", issue_evidence(title,body)):
        matches = [name for name, rule in TYPE_RULES if rule.search(block)]
        for name in matches:
            if (name != "类型：App 功能异常" or len(matches) == 1 or
                re.search(r"(?:卡死|白屏|黑屏|闪退|崩溃|App.{0,8}打不开|应用.{0,8}打不开)", block, re.I)):
                types.add(name)
    kind = next(iter(types)) if len(types) == 1 else "类型：待分类"
    platforms = [PLATFORM_LABELS[platform]] if platform else []
    sources = [SOURCE_LABELS[source]] if source else []
    return platforms + sources + [kind]


def parse_submission(raw):
    try:
        req = json.loads(raw.decode("utf-8", errors="strict"), object_pairs_hook=unique_fields)
    except (UnicodeError, ValueError, RecursionError) as exc:
        raise InputError("invalid_json") from exc
    if (not isinstance(req, dict) or
        not {"requestId", "title", "body", "publicId"} <= req.keys() or
        req.keys() - {"requestId", "title", "body", "publicId", "contact", "source", "platform"}):
        raise InputError("invalid_fields")
    key = req["requestId"]
    try:
        parsed = uuid.UUID(key) if isinstance(key, str) else None
        if parsed is None or parsed.version != 4 or str(parsed) != key:
            raise ValueError
    except (ValueError, AttributeError):
        raise InputError("invalid_request_id") from None

    def field(name, max_len, required=True, multiline=False):
        error = re.sub(r"([A-Z])", lambda m: "_" + m[0].lower(), name)
        value = req.get(name)
        if value is None and not required:
            return ""
        if not isinstance(value, str) or len(value) > max_len:
            raise InputError("invalid_" + error)
        if any(unicodedata.category(ch) in {"Cc", "Cs", "Cf"} and
               not (multiline and ch in "\r\n\t") for ch in value):
            raise InputError("invalid_" + error)
        value = value.strip()
        if required and not value:
            raise InputError("invalid_" + error)
        return value

    title = field("title", 120)
    body = field("body", 24000, multiline=True).replace("\r\n", "\n").replace("\r", "\n")
    public_id = field("publicId", 40)
    if not all(unicodedata.category(ch)[0] == "L" or unicodedata.category(ch) == "Nd" or
               ch in "_.-" for ch in public_id):
        raise InputError("invalid_public_id")
    contact = field("contact", 200, required=False)
    public = (title, body, public_id, key)
    if contact and (
        any(contact.casefold() in value.casefold() for value in public) or
        (public_fold(contact) and any(public_fold(contact) in public_fold(value) for value in public))
    ):
        raise InputError("contact_public")
    source = req.get("source")
    if source is not None and (not isinstance(source, str) or source not in SOURCE_LABELS):
        raise InputError("invalid_source")
    platform = req.get("platform")
    if "platform" in req and (not isinstance(platform, str) or platform not in PLATFORM_LABELS):
        raise InputError("invalid_platform")
    return (key, title, body, public_id, contact, source, platform)


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


class IssueReceipt(NamedTuple):
    number: int
    updated_at: str | None


def china_submission_date(timestamp):
    try:
        zone = ZoneInfo("Asia/Shanghai")
    except ZoneInfoNotFoundError:
        # Contemporary CNB submissions are UTC+8 year-round, even on a platform without tzdata.
        zone = timezone(timedelta(hours=8))
    return datetime.fromtimestamp(timestamp, zone).date().isoformat()


class CNBClient:
    def __init__(self, token, opener=None):
        self.token = token
        self.opener = opener or build_opener(ProxyHandler({}), NoRedirect())

    def __call__(self, title, body):
        req = Request(CNB_URL, data=canonical_json({"title": title, "body": body, "work_mode": False, "priority": issue_priority(title, body)}),
                      headers={"Authorization": "Bearer " + self.token,
                               "Accept": "application/vnd.cnb.api+json",
                               "Content-Type": "application/json",
                               "User-Agent": "Jiaolian-Feedback-Gateway/1"},
                      method="POST")
        try:
            with self.opener.open(req, timeout=8) as response:
                if response.status != HTTPStatus.CREATED:
                    raise UpstreamUnknown
                raw = response.read(RESPONSE_LIMIT + 1)
                if len(raw) > RESPONSE_LIMIT:
                    raise UpstreamUnknown
                parsed = json.loads(raw)
                number = parsed["number"]
                # CNB Swagger documents 'number' as a string; expose a positive JSON int.
                if isinstance(number, str) and re.fullmatch(r"[1-9][0-9]{0,9}", number):
                    number = int(number)
                if type(number) is not int or not 0 < number <= 2147483647:
                    raise UpstreamUnknown
                updated = parsed.get("updated_at")
                return IssueReceipt(number, updated if isinstance(updated, str) else None)
        except HTTPError as exc:
            code = exc.code
            exc.close()
            if code in {400, 401, 403, 404, 409, 413, 415, 422, 429}:
                raise UpstreamRejected from None
            raise UpstreamUnknown from None
        except (OSError, ValueError, TypeError, KeyError, HTTPException):
            raise UpstreamUnknown from None


    def request(self, number, suffix, method, payload=None, etag=None):
        headers = {"Authorization":"Bearer "+self.token, "Accept":"application/vnd.cnb.api+json",
                   "User-Agent":"Jiaolian-Feedback-Gateway/1"}
        if payload is not None:
            headers["Content-Type"] = "application/json"
        if etag:
            headers["If-Match"] = etag
        return Request(f"{CNB_URL}/{number}{suffix}", data=canonical_json(payload) if payload is not None else None,
                       method=method, headers=headers)

    def mutate(self, number, suffix, method, payload, etag=None, timeout=2):
        try:
            with self.opener.open(self.request(number,suffix,method,payload,etag), timeout=timeout):
                pass
        except HTTPError as exc:
            exc.close()
        except (OSError, HTTPException):
            pass

    def append_labels(self, number, labels):
        self.mutate(number,"/labels","POST",{"labels":labels},timeout=4)

    def set_initial_start(self, number, updated_at, day):
        try:
            with self.opener.open(self.request(number,"","GET"), timeout=2) as response:
                if response.status != 200:
                    return
                raw = response.read(RESPONSE_LIMIT+1)
                if len(raw)>RESPONSE_LIMIT:
                    return
                current = json.loads(raw)
                observed = response.headers.get("ETag") if response.headers else None
            if (str(current.get("number")) != str(number) or current.get("started_at") not in (None,"") or
                current.get("start_date") not in (None,"") or
                (updated_at and current.get("updated_at") != updated_at)):
                return
            etag = observed if observed and observed.startswith('"') and observed.endswith('"') else None
            self.mutate(number,"","PATCH",{"start_date":day},etag)
        except HTTPError as exc:
            exc.close()
        except (OSError, HTTPException, ValueError, AttributeError):
            pass

    def enrich(self, number, updated_at, labels, timestamp, properties):
        self.set_initial_start(number,updated_at,china_submission_date(timestamp))
        self.mutate(number,"/assignees","POST",{"assignees":["G-wLine"]})
        self.append_labels(number,labels)
        self.mutate(number,"/property","PATCH",{"properties":properties})


class Gateway:
    def __init__(self, db_path, create_issue, clock=time.time):
        self.path = Path(db_path).absolute()
        self.issue = create_issue
        self.enrich = getattr(create_issue, "enrich", None)
        self.clock = clock
        parent = self.path.parent
        parent.mkdir(mode=0o700, parents=True, exist_ok=True)
        if os.name == "posix" and (parent.is_symlink() or parent.stat().st_mode & 0o077
                                  or parent.stat().st_uid != os.geteuid()):
            raise RuntimeError("Database directory must be owner-only (0700)")
        if not self.path.exists() and not self.path.is_symlink():
            fd = os.open(self.path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
            os.close(fd)
        if (self.path.is_symlink() or not self.path.is_file() or
            (os.name == "posix" and (self.path.stat().st_mode & 0o077 or
                                    self.path.stat().st_uid != os.geteuid()))):
            raise RuntimeError("Database file must be regular and owner-only (0600)")
        with closing(self.connect()) as db, db:
            db.executescript("""
                CREATE TABLE IF NOT EXISTS meta (name TEXT PRIMARY KEY, value BLOB NOT NULL);
                CREATE TABLE IF NOT EXISTS feedback (
                    id TEXT PRIMARY KEY,
                    fingerprint TEXT NOT NULL,
                    state TEXT NOT NULL,
                    number INTEGER,
                    contact TEXT,
                    created INTEGER NOT NULL
                );
                CREATE INDEX IF NOT EXISTS feedback_contact_expiry ON feedback(created)
                    WHERE contact IS NOT NULL;
                CREATE TABLE IF NOT EXISTS rate (
                    bucket TEXT NOT NULL,
                    until INTEGER NOT NULL,
                    count INTEGER NOT NULL,
                    PRIMARY KEY(bucket, until)
                );
                CREATE INDEX IF NOT EXISTS rate_expiry ON rate(until);
            """)
            db.execute("INSERT OR IGNORE INTO meta VALUES ('dedupe-key', ?)", (secrets.token_bytes(32),))
            self.key, = db.execute("SELECT value FROM meta WHERE name='dedupe-key'").fetchone()
            self.purge(db, int(self.clock()))

    def connect(self):
        db = sqlite3.connect(self.path, timeout=3)
        db.execute("PRAGMA secure_delete=ON")
        return db

    @staticmethod
    def purge(db, now):
        db.execute("UPDATE feedback SET contact=NULL WHERE contact IS NOT NULL AND created<=?", (now-CONTACT_TTL,))
        db.execute("DELETE FROM rate WHERE until<=?", (now,))

    def fingerprint(self, data):
        return hmac.new(self.key, canonical_json(data), hashlib.sha256).hexdigest()

    def submit(self, data, ip):
        key, title, body, public_id, contact, source, platform = data
        old_fingerprint = self.fingerprint(data[:5])
        source_fingerprint = self.fingerprint(data[:6]) if source else old_fingerprint
        fingerprint = self.fingerprint(("feedback-dedupe-v3", *data)) if platform else source_fingerprint
        supported_fingerprints = (fingerprint, source_fingerprint, old_fingerprint)
        now = int(self.clock())
        with closing(self.connect()) as db, db:
            db.execute("BEGIN IMMEDIATE")
            self.purge(db, now)
            old = db.execute("SELECT fingerprint,state,number,created FROM feedback WHERE id=?", (key,)).fetchone()
            if old:
                if not any(hmac.compare_digest(old[0], fp) for fp in supported_fingerprints):
                    return 409, {"error": "request_conflict"}
                if old[1] == "created":
                    return 201, {"number": old[2], "feedbackId": key}
                if old[1] == "rejected":
                    return 502, {"error": "upstream_rejected"}
                pending = old[1] == "pending" and now-old[3] < 45
                return 409, {"error": "in_progress" if pending else "delivery_unknown", "feedbackId": key}
            ident = self.fingerprint(("ip", ip))
            buckets = [(ident, (now//60+1)*60, 3), ("global", (now//3600+1)*3600, 60)]
            for bucket, until, limit in buckets:
                row = db.execute("SELECT count FROM rate WHERE bucket=? AND until=?", (bucket, until)).fetchone()
                if row and row[0] >= limit:
                    return 429, {"error": "rate_limited"}
            for bucket, until, _ in buckets:
                db.execute("INSERT INTO rate VALUES (?, ?, 1) ON CONFLICT(bucket,until) DO UPDATE SET count=count+1",
                           (bucket, until))
            db.execute("INSERT INTO feedback VALUES (?,?,'pending',NULL,?,?)", (key, fingerprint, contact or None, now))
        issue_body = "提交者 ID（用户自填，未验证）：" + public_id + "\n\n反馈编号：" + key + "\n\n" + body
        try:
            receipt = self.issue(title, issue_body)
            if isinstance(receipt, IssueReceipt):
                number, updated_at = receipt
            else:
                number, updated_at = receipt, None
        except UpstreamRejected:
            with closing(self.connect()) as db, db:
                db.execute("UPDATE feedback SET state='rejected', contact=NULL WHERE id=?", (key,))
            return 502, {"error": "upstream_rejected"}
        except UpstreamUnknown:
            with closing(self.connect()) as db, db:
                db.execute("UPDATE feedback SET state='unknown' WHERE id=?", (key,))
            return 409, {"error": "delivery_unknown", "feedbackId": key}
        with closing(self.connect()) as db, db:
            db.execute("UPDATE feedback SET state='created', number=? WHERE id=?", (number,key))
        if self.enrich:
            try:
                self.enrich(number,updated_at,issue_labels(title, body, source, platform),now,issue_properties(body,key,public_id))
            except Exception:
                # Enrichment must never lose a durable success or expose an upstream traceback.
                pass
        return 201, {"number": number, "feedbackId": key}


class Handler(BaseHTTPRequestHandler):
    server_version = "FeedbackGateway"
    sys_version = ""

    def setup(self):
        self.request.settimeout(10)
        super().setup()

    def log_message(self, *args):
        # Neither request metadata (including URLs/IPs) nor payloads/credentials are logged.
        pass

    def send_error(self, code, message=None, explain=None):
        self.reply(code, {"error": "invalid_http"})

    def reply(self, status, payload):
        encoded = canonical_json(payload)
        try:
            self.send_response(status)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(encoded)))
            self.send_header("Cache-Control", "no-store")
            self.send_header("X-Content-Type-Options", "nosniff")
            self.send_header("Connection", "close")
            self.end_headers()
            self.wfile.write(encoded)
        except OSError:
            pass
        finally:
            self.close_connection = True

    def client_ip(self):
        address = self.client_address[0]
        if self.server.trust_local_proxy and ipaddress.ip_address(address).is_loopback:
            forwarded = self.headers.get_all("X-Real-IP", [])
            if len(forwarded) != 1:
                raise InputError("invalid_proxy")
            try:
                address = str(ipaddress.ip_address(forwarded[0]))
            except ValueError:
                raise InputError("invalid_proxy") from None
        return address

    def do_GET(self):
        if self.path != "/healthz":
            self.reply(404, {"error": "not_found"})
            return
        try:
            with closing(self.server.gateway.connect()) as db:
                configured = db.execute("SELECT 1 FROM meta WHERE name='dedupe-key'").fetchone()
                if not configured:
                    raise sqlite3.OperationalError
        except sqlite3.Error:
            self.reply(503, {"version": 1, "configured": False})
            return
        self.reply(200, {"version": 1, "configured": True})

    def do_POST(self):
        if self.path != "/v1/feedback":
            self.reply(404, {"error": "not_found"})
            return
        if (self.headers.get_content_type() != "application/json" or
            self.headers.get("Content-Encoding", "identity").lower() != "identity"):
            self.reply(415, {"error": "invalid_content_type"})
            return
        lengths = self.headers.get_all("Content-Length", [])
        if self.headers.get_all("Transfer-Encoding") or len(lengths) != 1 or not re.fullmatch(r"[0-9]{1,9}", lengths[0]):
            self.reply(400, {"error": "invalid_length"})
            return
        size = int(lengths[0])
        if size > MAX_BYTES:
            self.reply(413, {"error": "too_large"})
            return
        try:
            client = self.client_ip()
            raw = self.rfile.read(size)
            if len(raw) != size:
                raise InputError("invalid_length")
            data = parse_submission(raw)
            status, payload = self.server.gateway.submit(data, client)
        except InputError as exc:
            status, payload = 400, {"error": str(exc)}
        except OSError:
            status, payload = 408, {"error": "incomplete_request"}
        except sqlite3.Error:
            status, payload = 503, {"error": "unavailable"}
        self.reply(status, payload)


class Server(ThreadingHTTPServer):
    request_queue_size = 16
    daemon_threads = True

    def __init__(self, address, gateway, trust_local_proxy=False):
        import threading
        self.gateway = gateway
        self.trust_local_proxy = trust_local_proxy
        self.slots = threading.BoundedSemaphore(16)
        self.next_purge = 0.0
        super().__init__(address, Handler)

    def process_request(self, request, client_address):
        if not self.slots.acquire(blocking=False):
            self.shutdown_request(request)
            return
        try:
            super().process_request(request, client_address)
        except Exception:
            self.slots.release()
            raise

    def process_request_thread(self, request, client_address):
        try:
            super().process_request_thread(request, client_address)
        finally:
            self.slots.release()

    def handle_error(self, request, client_address):
        # The default implementation prints client addresses and tracebacks.
        pass

    def service_actions(self):
        now = time.monotonic()
        if now >= self.next_purge:
            self.next_purge = now + 3600
            try:
                with closing(self.gateway.connect()) as db, db:
                    self.gateway.purge(db, int(self.gateway.clock()))
            except sqlite3.Error:
                pass


def main():
    os.umask(0o077)
    token_file = os.environ.get("FEEDBACK_CNB_TOKEN_FILE")
    try:
        token = (Path(token_file).read_text() if token_file else
                 os.environ.get("FEEDBACK_CNB_TOKEN", "")).strip()
    except OSError:
        raise SystemExit("Unable to read the CNB token")
    if not re.fullmatch(r"[\x21-\x7e]{12,1024}", token):
        raise SystemExit("Set a valid, server-only CNB Issue token")
    try:
        gateway = Gateway(os.environ.get("FEEDBACK_DB", "private/feedback.sqlite"), CNBClient(token))
        port = int(os.environ.get("FEEDBACK_PORT", "8080"))
        if not 1 <= port <= 65535:
            raise ValueError
        with Server(("127.0.0.1", port), gateway, os.environ.get("FEEDBACK_TRUST_LOCAL_PROXY") == "1") as server:
            server.serve_forever()
    except (OSError, ValueError, RuntimeError, sqlite3.Error):
        raise SystemExit("Gateway setup failed: check database permissions and listen port")
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
