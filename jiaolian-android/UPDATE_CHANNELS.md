# Android 更新渠道

| 构建 | 安装包名 | 桌面名称 | 更新渠道 | 签名 |
| --- | --- | --- | --- | --- |
| debug | com.zhinan.jiaolian.test | 交联指南·测试 | test | CNB 专用固定测试证书 |
| release | com.example.jiaolian | 交联指南 | release | 原公司证书 |

正式版 1.0.38 (147) 沿用 139 的包名和公司证书。测试版仍为 1.0.38-beta.7 (146)。正式版读取 updates-release/release.json，测试版读取 updates-test/test.json。正式版仅通过 CNB 专用密钥仓签名，验签后只发布到 CNB Release，回下载校验后才推进 CNB 应用更新清单。GitHub 只同步源码。

## 配置更新地址

Gradle 参数：

- `jiaolianTestUpdateUrl`、`jiaolianReleaseUpdateUrl`：各自的 HTTPS JSON 地址，空值表示该构建不联网检查。
- `jiaolianTestDownloadHosts`、`jiaolianReleaseDownloadHosts`：逗号分隔的额外允许域名；默认只允许清单自身域名。只放域名，不包含协议、路径或凭据。

客户端不内置仓库令牌。若测试 APK 只允许授权用户下载，可以公开最小、无敏感内容的测试更新清单，可保留需要登录的网页作为备用入口；如果连测试清单也必须保密，则需另外设计用户认证，不能把共用令牌打进 APK。

示例（仅用于说明，版本及证书摘要必须从对应已签名 APK 核对）：

```json
{
  "schema": 1,
  "channel": "test",
  "packageName": "com.zhinan.jiaolian.test",
  "versionCode": 140,
  "versionName": "1.0.38",
  "minSdk": 21,
  "signerSha256": "<对应已签名 APK 的 64 位十六进制证书 SHA-256>",
  "notes": "本次更新内容",
  "files": {
    "universal": "https://updates.example.org/download/test.apk"
  }
}
```

先核验 APK 的包名、签名、版本和实际可下载状态，再修改该渠道的清单。清单发布在稳定的 HTTPS URL，正文返回 200，不依赖重定向。下载时允许匹配的设备 ABI；没有相符的专用包则用 `universal`。当前 APK 没有 `lib/<ABI>/*.so`，发布一个通用包即可。只有将来引入原生库时才拆分实际构建得出的架构。

应用同意隐私政策后，在启动时后台检查一次；确认已是最新版本时显示提示；自动检查失败时保持静默。也可在「关于 → 检查更新」手动检查。请求不发送卡号、设备 ID、签名摘要或其他应用字段。弹窗显示渠道、当前版本、新版本和可滚动的纯文本日志；稍后不下载。正式版与测试版均支持在应用内下载。仅测试版保留浏览器授权备用入口。应用不访问浏览器凭据，不静默安装。不能把长时令牌、共用令牌或签名下载地址写进公开清单。同签名覆盖由 Android 安装器验证。

## 跨版本日志

清单顶层 `notes` 始终写下载目标版本自己的日志，不把旧版揉进一段。新增可选 `history`，在发布时保留同一渠道各已发布版本的独立记录。App 只显示「本机 versionCode < 记录 versionCode ≤ 下载目标 versionCode」的版本，新到旧排列；历史中与目标重复的记录不能替换顶层日志。旧清单没有这个字段时仍显示目标版本自己的日志。

发布 142 时，`history` 从已发布记录接续（顶层另写 142 本次日志）：

```json
[
  {
    "versionCode": 141,
    "versionName": "1.0.38-beta.2",
    "notes": "读卡提示分成两行；卡种类型、互通卡种分别显示。\n发卡地区省略通名，补充住建部及可核实的地方卡发卡信息。\n展开位置按最长页预留，切应用不挪上沿。"
  },
  {
    "versionCode": 140,
    "versionName": "1.0.38-beta.1",
    "notes": "测试包使用独立包名 com.zhinan.jiaolian.test，与正式版可分别安装。"
  }
]
```

例如 140 升 142 显示 142、141 两段，不再重复 140；141 升 142 只显示 142。没有真实记录的版本不要补写猜测。


## 正式版应用内下载

正式版从 files.universal 读取公开 HTTPS APK 直链，使用清单顶层 sha256 校验。分架构包使用各自的 nativeArtifacts[abi].sha256。没有可验证的包时停止更新。正式渠道无需令牌，下载后核对包名、版本号和签名，用户同意后由系统安装。

## CNB 测试版应用内下载

测试清单可按与 `files` 相同的 ABI 键额外配置 `nativeArtifacts`，条目格式为
`{"fileName":"<Release APK 附件名称>","sha256":"<APK SHA-256>"}`。原 `files` 保留该版本的
私有 Release 页面链接，供旧版客户端和网页备用下载。应用内下载只接受固定测试仓库的 Release，
不影响正式渠道。令牌由测试者在手机上输入，建议只授予该测试仓库的 `repo-release:r`、设置短有效期。
令牌只发送给 `api.cnb.cool`，不随重定向转发，不写入清单或 APK。首次成功校验后，按用户选择通过 Android Keystore 加密保存在本机；低于 Android 6.0 时不保存。后续点下载可直接复用，权限失效可重新输入，「关于」中可清除。下载到应用缓存，
校验 SHA-256、包名、版本和签名后，让 Android 系统确认安装。
