![交联指南横幅](readme-assets/banner-zh.svg)

[简体中文](README.md) · [English](README_EN.md)

[![Android 下载](readme-assets/download-zh.svg)](https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/releases/latest) [![使用与开发](readme-assets/guide-zh.svg)](jiaolian-android/README.md) [![微信小程序](readme-assets/mini-zh.svg)](https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/blob/WeChat_Mini/README.md) [![提交反馈](readme-assets/issues-zh.svg)](https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/issues)

# 交联指南 · Android

查交通卡充值渠道，或用支持 NFC 的手机贴卡查看可读的卡片和交易信息。


- **正式包**：从 [CNB 发布页][release] 下载 APK，或在应用内检查更新。
- **源码**：打开 [jiaolian-android](jiaolian-android)；需要 JDK 17 和 Android SDK 34。
- **微信小程序**：在微信顶部搜索框粘贴 `#小程序://交联指南/I4CYWhbBJKzzqBF`，或搜索「交联指南」。

## 常见问题

**没有 NFC，或者贴卡读不到，怎么办？** 仍然可以手动查充值渠道。想读卡时，先打开 NFC，移开其他卡片，把单张卡贴稳后重试。

**读卡成功，为什么找不到充值渠道？** 能读卡不代表已有适用渠道。可用发卡地、卡名或号段手动搜索，再核对卡种和渠道备注。

**同一张卡为什么有不同余额和记录？** 一张实体卡可能同时有交通部、住建部或地方钱包。请按应用分别查看余额和记录，不要把它们相加。

**为什么有些线路和站名只显示原码？** 没有收录，或同一个编码还不能唯一对应时，会保留原码，不猜站名。新版安卓可只选有问题的记录反馈。

**为什么卡包历史比卡内记录多？** 卡片通常只保留最近一部分记录，卡包还能查看之前保存的记录。已经被卡片覆盖、又没保存过的记录，不能靠重读找回。

**能刷卡就能享受本地优惠吗？** 不一定。基准价、刷卡折扣和换乘优惠分开看。同一地区，不同钱包或卡种的优惠也可能不同。「未核实」不等于「无优惠」。

**换手机或覆盖安装失败怎么办？** 先备份卡包，别直接卸载。换机后从备份恢复；覆盖失败时先核对正式版或测试版，以及安装包来源。

**反馈时会带什么？** 新版安卓（尚未发布）有当次读卡日志时默认附带，可先看全文、取消或只选需要的段落。交通卡号不会仅因号码完整而被遮盖；识别到的姓名、证件号码等身份字段会换成占位值并注明，原值不入日志。你在 App 内确认公开预览后才会提交，无需另外到 CNB 确认。

## 隐私与反馈

**隐私。** 搜索充值渠道不需要读取卡片。只有主动启动 NFC 读卡，应用才会读取卡片开放的数据，不会写卡。安卓卡包保存在本机；请自行保管备份文件，不要贴到公开 Issue。

**安卓反馈（新版功能，尚未发布）。** 首页和卡包各页都有反馈入口。卡内记录可选范围，优惠信息可逐条反馈。有当次读卡日志时默认附带；可先查看全文、取消附带或只选相关段落。

**日志脱敏（新版安卓）。** 交通卡号不会仅因号码完整而被遮盖。识别到的姓名、证件号码等身份字段会换成占位值并注明，原值不写入日志，同一段落的其他内容照常保留。非标准明文仅在有明确线索时识别，公开前请检查预览。

**提交（新版功能，尚未发布）。** 安卓和微信小程序都先预览，再在客户端确认直提 CNB，无需复制或登录 CNB。提交者ID为用户自填，会公开，不代表已核验身份；选填的联系方式仅供反馈处理人员联系，不会公开。

**图片与录屏（新版）。** 可选照片或 MP4 录屏，最多 4 个附件。确认发送前可预览、移除；附件会随 Issue 公开，请检查画面、声音及文件附带信息。若提交结果不明确，先用原反馈编号核对，不要重新发一条。

[release]: https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/releases/latest
[mini]: https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/blob/WeChat_Mini/README.md
[issues]: https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/issues
[new-issue]: https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/issues/new
