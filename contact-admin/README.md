# 交联指南 · 私密联系方式查询

这是独立 Worker，不改公开反馈地址或数据库结构。仅允许配置的 Gmail。
Worker 通过 Google OpenID Connect 校验 ID Token 的签名、签发方、受众、有效期、nonce
及已验证邮箱。短期登录会话与反馈加密密钥分离。无需开通 Cloudflare Access。

1. 在 Google Auth Platform 建立 Web application OAuth client，受众仅开放给业主测试账号。
   注册重定向 URI：https://jiaolian-contact-admin.gwline.workers.dev/auth/google/callback 。
   仅请求 openid 与 email，不授权读邮件、Drive 或联系人。
2. 在独立 Worker 配置 ADMIN_ORIGIN、ADMIN_EMAIL、GOOGLE_CLIENT_ID，绑定正在使用的
   jiaolian-feedback D1 为 DB。将 Google client secret、独立随机的 64 位十六进制
   ADMIN_SESSION_KEY、已有的 FEEDBACK_DATA_KEY 分别以加密 Secret 保存。原密钥只在
   安全渠道填写；不要用新密钥替代旧数据密钥。不执行数据库迁移。
3. 运行 npm ci、npm test、npm run bundle，发布 dist/worker.js。
   用登出浏览器验证无法查，再用允许的账号验证合成 Issue #2。
   打开 /issue/2 只显示按钮，点「查看联系方式」才读取。页面不缓存，没有列表、导出或写入。
4. 确认 Google 登录及合成查询成功后，再对既有通知邮件脚本应用 issue-mail-link.patch（git apply --unidiff-zero），
   为已有邮件任务设置 ISSUE_CONTACT_ADMIN_ENABLED=1。不增设第二个通知任务，不补寄历史通知。
   邮件只放固定域名的单条查询链接，不放联系方式。
5. 新平台字段可不填、可自定义。QQ、手机号、邮箱仅在显式指定对应平台时校验。先部署公开
   反馈 Worker 再发布新版安卓和小程序；接收旧客户端，旧记录显示平台未填写。
