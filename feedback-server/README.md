# 交联指南反馈网关

安卓把用户预览后确认公开的反馈提交给此网关；网关固定在
`G-wLine/Jiaolian-Zhinan` 创建 CNB Issue。App 不需要 CNB 登录或访问令牌。
`publicId` 是用户自填的公开标识，不验证其身份；CNB Issue 的实际作者是服务专用账号。
可选联系方式保存在网关的私有 SQLite 文件中，不发给 CNB，也不通过 API 公开读取。

## 接口

- `POST /v1/feedback`，UTF-8、`Content-Type: application/json`，最大 160 KiB。不接受 chunked、压缩或未声明字段。
- `requestId`：小写带连字符的 UUID v4；对于同一份待确认或重试的表单保持不变。
- `title`：必填，单行，最多 120 个 Unicode 字符。
- `body`：必填，最多 24,000 个 Unicode 字符。提交前预览确认；有读卡日志时默认附带已脱敏日志，用户可取消或选段。不要加入未脱敏身份信息或联系方式。
- `publicId`：必填，1–40 个 Unicode 字母、十进制数字或 `_.-`。
- `source`：选填，`home`、`card_pack`、`transaction_history`、`card_info`、`fare_info`、`recharge_channel`、`search_results`。仅这些结构化值用于自动来源标签，旧客户端不补来源。
- `platform` 选填，提供时只接受精确的 `android`（平台：安卓）或 `wechat_mini`（平台：微信小程序）。平台、来源、类型分别贴标；旧请求缺省不猜平台，网页 Issue 不由此网关猜平台。
- `contact`：可省略或传 null/空字符串；非空最多 200 个 Unicode 字符、单行。不能在公开字段里重复填写同一联系方式。
- `201 {"number":42,"feedbackId":"<requestId>"}`；同一编号及内容已成功时，返回已有 Issue 编号，不新建。
- `409 request_conflict`：同一编号携带不同内容；`409 in_progress`：同一提交正在进行；`409 delivery_unknown`：可能已创建，不能用新编号重发。
- `400 invalid_*` 或 `contact_public`：检查输入；`413 too_large`：请求体超限；`415 invalid_content_type`：类型不符；`429 rate_limited`：稍后重试；`502 upstream_rejected`：CNB 明确拒绝、未确认创建；`503 unavailable`：网关存储故障。错误不带上游内容。
- `GET /healthz`：仅返回 `{"version":1,"configured":true}` 或 503/false，`Cache-Control: no-store`。它检查本地配置就绪与数据库读取，不会联系 CNB 或创建样本。

公开 Issue 的正文末尾为「提交者 ID（用户自填，未验证）：…」和「反馈编号：…」。网关发给 CNB 的字段只有 `title`、`body` 及 `work_mode: false`。数据库不保存标题、正文、明文 IP 或上游响应。所填联系方式不作为公开内容传出；如果用户把其他隐私手工写进正文，预览仍需自行检查，不应把校验当成匿名化工具。

## 自动标签

网关先持久化 CNB 返回的 Issue 编号，再通过 CNB 的 `POST /{repo}/-/issues/{number}/labels` 提交已有标签名。追加不覆盖现有标签，也不会创建新标签；即使追加失败，反馈仍返回创建成功，不重发 Issue。需要仓库 Reporter 或更高角色和现有 `repo-issue:rw` 令牌。精确标签名称见 [Worker 的自动标签说明](../feedback-worker/README.md#自动标签)。充值渠道误报、补录、更新使用「类型：充值渠道问题」；平台标签独立于来源和类型；旧 V1/V2 指纹保持不变，带平台新请求才生成 V3，重试旧已存在的反馈不会补贴标签或重建。类型分类只看标题和用户填写的「问题描述」，忽略环境、反馈范围、日志与联系方式。证据不足或有冲突时显示「类型：待分类」。

### 新建 Issue 的默认元数据

仅对本次真正新建且编号已保存的 Issue 操作，重试不会重新写已有 Issue。用 `POST /-/issues/{number}/assignees` 追加固定处理人 `G-wLine`（不使用会整体替换名单的 PATCH），不会移除其他处理人。读取新 Issue 当前详情后，如果起始日期为空且可比对的修订没有变化，通过 `PATCH /-/issues/{number}` 只写 `start_date`。日期按收到提交时的 `Asia/Shanghai` 当天生成（`YYYY-MM-DD`）；不从用户正文取日期或处理人，不填优先级、自定义属性，也不改标题、正文或状态。已有起始日期时保留不动，CNB 返回强 ETag 时带上 `If-Match`。CNB 未承诺无 ETag 时的读写条件原子性：此时只尝试刚新建、刚确认尚未设置的日期，不对已有 Issue 补写。如追加处理人、日期或标签失败，反馈本身仍保持已提交，不重发 Issue。继续使用目标仓库已有的 `repo-issue:rw` 和 Reporter 权限。

## 部署

1. 用 Python 3.10+、SQLite 3.24+（Python 标准库即可）和专用非特权系统用户。挂载该用户拥有的持久化目录，权限 `0700`，仅服务及获准的运维有访问权限。不要放在 Web 根目录或仓库里。备份加密并遵守同样的联系方式保留期限。
2. 按 [CNB Open API](https://api.cnb.cool/swagger.json) 为服务账号配置 Issue 令牌，权限取 `repo-issue:rw`，访问范围限制到目标仓库，避免给它代码、构建、发布或管理员权限；关闭来自 Issue 正文的特权自动化。通过 `FEEDBACK_CNB_TOKEN_FILE` 传入令牌文件路径，文件仅服务可读；或者由服务管理器注入 `FEEDBACK_CNB_TOKEN`，不要写进 APK/源码。令牌缺失时服务拒绝启动。
3. 用服务管理器启动 `python3 feedback_gateway.py`。可设置 `FEEDBACK_DB=/var/lib/jiaolian-feedback/feedback.sqlite` 和 `FEEDBACK_PORT=8080`。服务只监听 `127.0.0.1`；通过同主机或同网络命名空间的反代提供 HTTPS，反代只允许公开两个接口。反代应限制请求与连接、关闭反馈路径的访问日志和正文记录，并禁用失败时自动重试 POST。网关禁止上游重定向和环境代理，出站需要 DNS 和到 `api.cnb.cool:443` 的 TLS 连接。
4. 如启用 `FEEDBACK_TRUST_LOCAL_PROXY=1`，反代必须用已验证客户端地址覆盖而非转发传入的 `X-Real-IP`。否则网关按实际 TCP 对端限流，所有反代流量会共用一个限流地址。网关默认每地址每分钟 3 次、全局每小时 60 次，另限制并发；公网反代仍应独立防滥用。
5. 先查询 HTTPS 的 `GET /healthz`，再将实际的 `https://<域名>/v1/feedback` 写入 Android 源码的 `jiaolian-android/feedback-endpoint.txt`（仅公开 URL，不含密钥）。不要用真实数据或向生产仓库发送试单来探活。首次线上测试需要运维确认权限和目标。

Nginx 常见配置片段（放在已有证书的 HTTPS `server` 内；同时启用上面的可信本机反代开关）：

```nginx
location = /v1/feedback {
    limit_except POST { deny all; }
    client_max_body_size 160k;
    client_body_timeout 10s;
    proxy_connect_timeout 3s;
    proxy_read_timeout 15s;
    proxy_next_upstream off;
    proxy_set_header X-Real-IP $remote_addr;
    access_log off;
    proxy_pass http://127.0.0.1:8080;
}
location = /healthz {
    limit_except GET { deny all; }
    access_log off;
    proxy_pass http://127.0.0.1:8080;
}
```

### 不确定是否提交成功

网关先将待提交请求写入 SQLite，再发给 CNB。超时、崩溃或异常返回可能发生在 CNB 已创建之后，所以保留原反馈编号，不自动二次创建。运维可按正文末尾「反馈编号」检查 CNB 后，再在数据库离线校正 `state='created', number=<Issue号>`；没有充分证据时保持待核实，不重放。明确拒绝时清空联系方式。联系方式在成功或不确定记录中最多保留 30 天，运行时定期清理，启动和收到提交时也会清理；匿名去重凭证和 Issue 编号保留，避免晚到重试造成重复。

## 测试

```sh
cd feedback-server
PYTHONDONTWRITEBYTECODE=1 python3 -m unittest -v
```

测试从回环 HTTP 路由进入，CNB 由 mock 替代；不使用真实令牌，不提交真实 Issue。
