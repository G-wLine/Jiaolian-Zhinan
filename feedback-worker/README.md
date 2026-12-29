# 交联指南反馈网关：Cloudflare Workers + D1

生产入口：`https://jiaolian-feedback.gwline.workers.dev/v1/feedback`。
健康检查：`GET https://jiaolian-feedback.gwline.workers.dev/healthz`。
Worker 固定只往 CNB 的 `G-wLine/Jiaolian-Zhinan` 创建 Issue，不需要用户登录 CNB，不会自动测试发帖。此目录不包含密钥、数据库实例 ID 或用户数据。

## 用 Cloudflare 控制台部署

1. 在 **Storage & databases → D1** 创建一套独立数据库，例如 `jiaolian-feedback`。打开数据库 **Console**，执行 [schema.sql](schema.sql)；若控制台只接受一条语句，就依次运行各条语句。
2. 在 **Workers & Pages → jiaolian-feedback → Bindings** 添加类型 **D1 database** 的绑定，变量名为 **`DB`**，选上面那套 D1。
3. 在该 Worker 的 **Settings → Variables and Secrets** 添加以下两项，类型选 **Secret**：
   - **`FEEDBACK_CNB_TOKEN`**：CNB 专用服务账号令牌，权限仅给 [CNB OpenAPI](https://api.cnb.cool/swagger.json) 要求的 `repo-issue:rw`，限定为目标仓库。不要让这个账号有构建、发布、代码读写或管理员权限。关闭任何可由不可信 Issue 内容触发的特权自动化。
   - **`FEEDBACK_DATA_KEY`**：另外生成的 64 位小写十六进制密钥，例如用 `openssl rand -hex 32`。它与 CNB 令牌不同，同时用于带域分离的幂等校验、IP 限流标记和联系方式加密。记录到受控密码库，不要发到聊天、仓库或 APK。不要无计划更换该密钥，否则原密文无法解密，已存在的重试校验不再匹配；取消/更新 CNB 令牌不需要修改数据密钥。
4. 打开 Worker 的代码编辑器，用 [worker.js](worker.js) 完整替换初始代码并部署。它是独立 ES Module，不需要 npm 包或其他运行文件。关闭 Preview URLs，保留上述生产地址；不要配置记录请求正文或请求头的日志/跟踪。
5. 在 **Settings → Triggers → Cron Triggers** 添加 **`0 * * * *`**（每小时）。这是联系信息清理，不连接 CNB。
6. 访问 **`/healthz`**，预期 HTTP 200、`{"version":1,"configured":true}`、`Cache-Control: no-store`。503 表示缺绑定、密钥格式不符或表结构未生效；200 不代表 CNB 令牌权限已通过生产写入测试。**不要把真实用户信息或测试 Issue 作为探活。**

参考：[D1/Worker 绑定](https://developers.cloudflare.com/d1/get-started/)、[Cron Triggers](https://developers.cloudflare.com/workers/configuration/cron-triggers/)。

### 可选：Wrangler 方式

如果由 Wrangler 管理，不要同时在控制台修改 Cron。先复制 [wrangler.example.jsonc](wrangler.example.jsonc) 为 `wrangler.jsonc`，填入已建数据库 ID，再在确认要部署后执行：

```sh
npx wrangler d1 execute jiaolian-feedback --remote --file schema.sql
npx wrangler secret put FEEDBACK_CNB_TOKEN
npx wrangler secret put FEEDBACK_DATA_KEY
npx wrangler deploy
```

只有部署者可以看 D1；不需要签发 Cloudflare API 令牌给 Worker 或 APK。

分开验收：GET /healthz 只检测文本服务的本地配置；GET /healthz/attachments 区分附件开关和附件迁移是否生效，返回 enabled、schemaReady、ready。只有两项都通过才返回 200。两者都不会上传文件或调用 CNB，也不能证明 CNB 实际能收附件。

## 安卓与微信小程序接口契约

- `POST /v1/feedback`，`Content-Type: application/json; charset=utf-8`，UTF-8 请求体最大 160 KiB。
- `requestId` 是小写带连字符的 UUID v4；同一份响应不明确的提交必须沿用原编号和内容。
- `title` 必填、单行最多 120 个 Unicode 字符；`body` 必填、最多 24,000 个 Unicode 字符。允许正文换行、制表符；拒绝不可见控制符。
- `publicId` 必填，1–40 个 Unicode 字母、十进制数字或 `_.-`。只按自填公开标识显示，不核验身份。
- `source` 选填，只接受下表的值。不提供时不贴来源标签；不读取正文里的「页面」作为来源。既有请求的重试结果不会因此改变。
- `platform` 选填，提供时只接受精确的 `android`（平台：安卓）或 `wechat_mini`（平台：微信小程序）。平台、来源、类型分别贴标；旧请求缺省不猜平台，网页 Issue 不由此网关猜平台。
- `contact` 选填，允许不传/null/空字符串，最多 200 个 Unicode 字符；单行。已填联系方式不可出现在公开字段里。其他私人数据仍需用户在公开预览中主动检查和删除。
- 成功 `201 {"number":42,"feedbackId":"<requestId>"}`。已成功的同编号同内容重试返回既有编号。不同内容 `409 request_conflict`；重复在途 `409 in_progress`；结果不明 `409 delivery_unknown`，不会再发送。明确被 CNB 拒绝 `502 upstream_rejected`；服务未配置或 D1 不可用 `503 unavailable`。
- 输入错误为 `400 invalid_*` 或 `contact_public`；超出请求大小为 `413 too_large`、类型错误 `415 invalid_content_type`。每 IP 60 秒 3 次，整个 Worker/D1 每小时 60 次，超额 `429 rate_limited`。公网应用仍建议配额告警与额外反滥用措施。

公开正文末尾是「提交者 ID（用户自填，未验证）：…」和「反馈编号：…」。实际 Issue 作者是令牌所属服务账号。向 CNB 仅发送 Issue 标题、带公开标识的正文和固定 `work_mode:false`；禁重定向，网络请求 8 秒超时。

## 自动标签

先确认 CNB 创建成功，并把 Issue 编号保存到 D1，再调用 [CNB 添加 Issue 标签](https://api.cnb.cool/swagger.json)：
`POST /G-wLine/Jiaolian-Zhinan/-/issues/{number}/labels`，请求体为 `{"labels":["已有标签名"]}`。这是追加操作，不替换现有标签，不创建仓库标签。令牌仍仅需要 `repo-issue:rw`，服务账号在此公开仓库需 Reporter 或更高角色；不需要 `repo-notes:rw`。缺权限、标签不存在或网络失败时，用户仍收到已经创建的 Issue 编号，不重新创建 Issue。管理员须先在仓库中定义以下精确标签；平台标签为 **平台：安卓**、**平台：微信小程序**，按请求字段有则加，没有则不加。

| source | 来源标签 |
| --- | --- |
| `home` | 来源：首页 |
| `card_pack` | 来源：我的卡包 |
| `transaction_history` | 来源：卡内记录 |
| `card_info` | 来源：卡片信息 |
| `fare_info` | 来源：优惠信息 |
| `recharge_channel` | 来源：充值渠道 |
| `search_results` | 来源：搜索结果 |

类型八选一：**类型：读卡失败**、**类型：卡片识别错误**、**类型：交易记录错误**、**类型：票价与优惠错误**、**类型：充值渠道问题**、**类型：卡包与备份异常**、**类型：App 功能异常**、**类型：待分类**。充值渠道误报、补录、更新共用一个标签，与来源互不替代。仅用用户输入的标题和「问题描述」选类型，不读页面名、反馈范围、日志、ID、联系方式或自动字段。证据不足或多个问题冲突时用「待分类」。

纯文本反馈只需更新 Worker 代码和预建标签，不需要新增 D1 表、绑定或密钥。未带平台的请求保留原 V1（无来源）/V2（有来源）指纹字节；新平台字段纳入 V3。匹配既有 V1/V2 预约的升级重试仍返回旧结果，不重发 Issue 或补贴标签。新的 V3 预约若改动平台或其它字段，沿用原编号会冲突而不会新建。

### 新建 Issue 的默认元数据

仅对本次真正新建且编号已保存的 Issue 操作，重试不会重新写已有 Issue。用 `POST /-/issues/{number}/assignees` 追加固定处理人 `G-wLine`（不使用会整体替换名单的 PATCH），不会移除其他处理人。读取新 Issue 当前详情后，如果起始日期为空且可比对的修订没有变化，通过 `PATCH /-/issues/{number}` 只写 `start_date`。日期按收到提交时的 `Asia/Shanghai` 当天生成（`YYYY-MM-DD`）；不从用户正文取日期或处理人，不填结束日期，也不改标题、正文或状态。优先级仅创建时设置：明确核心阻断且不能绕过为 P1，一般问题或不明确为 P2，明确低影响补录或建议为 P3，P0 留给人工。自定义属性为反馈编号、提交者ID、影响版本、涉及地区／系统、是否有替代办法、发生日期；无可靠值或冲突则留空。提交者ID为用户确认公开的自填 ID，不是经验证的账号。已有起始日期时保留不动，CNB 返回强 ETag 时带上 `If-Match`。CNB 未承诺无 ETag 时的读写条件原子性：此时只尝试刚新建、刚确认尚未设置的日期，不对已有 Issue 补写。如追加处理人、日期或标签失败，反馈本身仍保持已提交，不重发 Issue。继续使用目标仓库已有的 `repo-issue:rw` 和 Reporter 权限。

GET /v1/feedback/status/{requestId} 允许用完整 UUID v4 核对原反馈，只返回提交状态、原反馈编号及已创建时的 Issue 编号。缺记录返回 404，不能据此认定一定未提交；不返回联系方式、正文、附件或自填 ID，不创建 Issue、不重复发送通知。

## 图片与录屏

已有生产 Worker 若从控制台开启附件，再用 Wrangler 部署时应保留 `vars.FEEDBACK_ATTACHMENTS_ENABLED = "1"`；示例配置已同步该开关，并通过 `keep_vars` 保留控制台已有变量。密钥仍只在 Worker 中管理。

只有用户确认公开预览后才上传。先在同一个 D1 数据库执行 [attachments-migration.sql](attachments-migration.sql)，再启用普通变量 FEEDBACK_ATTACHMENTS_ENABLED=1。小程序须把同一个正式 HTTPS 域名登记为 request 和 uploadFile 合法域名，并声明相册附件的公开反馈用途；不关闭域名校验。

- POST /v1/feedback/attachments/{requestId}/{slot}，slot 为 0–3，multipart 的唯一字段固定为 file。图片 JPEG/PNG/WebP/GIF ≤ 8 MiB，MP4 ≤ 20 MiB。服务器有独立文件限流并按文件头判断类型；原文件名不传给 CNB。
- 返回 201/200 和 attachmentId。同槽同文件复用收据，不同文件拒绝；上传失败只允许有界重试。客户端再在原来的 POST /v1/feedback 中附加有序 attachments 字符串数组，最多 4 项；不接受客户端提供附件链接。图片内嵌，MP4 为下载链接。
- CNB 专用令牌只用于官方附件组和 Issue API，不传给客户端或文件存储。待发布的附件链接、文件摘要和限流标记在 D1 临时留存，不存媒体字节；24 小时加下一轮清理间隔后删除本地收据。已发布附件继续由 CNB 管理。本地清理不代表删除 CNB 上的文件。
- 不自动识别或涂改截图、录屏、声音或照片嵌入信息。发布前在本地确认没有需要隐藏的内容。

## 数据与运维

D1 不存明文联系方式、标题、正文、用户 ID、完整请求、令牌、明文 IP 或上游响应。联系方式是 AES-GCM 密文，在当前 D1 表中最多保留 30 天加下一轮定时清理间隔；明确被 CNB 拒绝的联系方式立即清空。用于限流的带密钥 IP 标记保留 1 小时加清理间隔。备份与 D1 Time Travel 可能在 Cloudflare 自身的恢复窗口内仍保有历史密文，请按私有数据管理并限制访问。

只有获准联络反馈者时，运维人员才应通过 D1 控制台依反馈编号查询 `request_id,contact_ciphertext`。将结果的一条记录保存到权限受限的本地 JSON（形如 `{"request_id":"…","contact_ciphertext":"…"}`），在可信终端用本地密钥文件解密，例：

```sh
FEEDBACK_DATA_KEY_FILE=/protected/feedback-data-key node decrypt-contact.mjs < private/contact-row.json
```

此命令只允许在未录屏、未记录会话的本地交互终端显示联系方式，不访问网络，也不会把明文写入文件。重定向、管道或 CI 非交互环境中会拒绝输出。不要把结果贴进公开 Issue 或日志；用完删除临时文件。Worker 没有联系信息读取或解密的 HTTP 端点。

网络结果不明时，可到 CNB 搜索正文中的「反馈编号」。找到并核对后，维护者才可在 D1 修正对应行的 `state='created', issue_number=<该 Issue 编号>`。不要自动重发。SQLite 中先原子占位、再访问 CNB，可保证并发与重试不重复发帖，但不能在 CNB 没返回收据时承诺一定送达。

## 本地测试

```sh
cd feedback-worker
node --test worker.test.mjs
```

要求 Node.js 24+。测试以 Fetch Request 调用 Worker 入口，D1 绑定由 Node 的真实 SQLite 执行器模拟，CNB 网络请求一律 mock，不连线上服务。覆盖字段分离加密、重复提交/并发、限流、未知交付、超限、健康检查与清理。
