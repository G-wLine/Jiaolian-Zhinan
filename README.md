![交联指南横幅](readme-assets/banner-zh.svg)

[简体中文](README.md) · [English](README_EN.md)

[![小程序源码](readme-assets/source-zh.svg)](jiaolian-recharge) [![项目总览](readme-assets/home-zh.svg)](https://cnb.cool/G-wLine/Jiaolian-Zhinan) [![Android 下载](readme-assets/download-zh.svg)](https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/releases/latest) [![提交反馈](readme-assets/issues-zh.svg)](https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/issues)

# 交联指南 · 微信小程序

在微信里查交通卡支持哪些充值渠道、支付方式和适用条件，不需要安装 Android App。


## 打开小程序

复制下面的微信小程序链接，在微信顶部搜索框粘贴并打开。也可以在微信直接搜索「交联指南」。

```text
#小程序://交联指南/I4CYWhbBJKzzqBF
```

## 功能

| 你想做什么 | 怎么用 |
| --- | --- |
| 按地区或卡名找渠道 | 在首页用关键词搜索，或按省、市、区县筛选。 |
| 查支付方式和起充金额 | 通过筛选找渠道，在详情中核对适用卡种、号段和备注。 |
| 用 NFC 识别卡片 | 在兼容设备的首页点 NFC 后贴卡。能否读取取决于手机、微信客户端和卡片；不支持时仍可手动查询。 |
| 反馈错漏 | 在结果页或详情页使用反馈入口，也可到仓库提交 [Issues][issues]。 |

本小程序只提供信息查询，不办理充值、支付或写卡。请以发卡机构及充值入口实际页面为准。

## 本地开发

在微信开发者工具导入 [jiaolian-recharge](jiaolian-recharge)，项目设置见 [project.config.json](jiaolian-recharge/project.config.json)。预览真实 NFC 读卡需使用有相应权限的 AppID 和兼容手机，不能用模拟器结果代替真机测试。iOS 排查见 [真机验证说明](jiaolian-recharge/iOS%E7%9C%9F%E6%9C%BA%E9%AA%8C%E8%AF%81.md)。

## 常见问题

**没有 NFC，或者贴卡读不到，怎么办？** 仍然可以手动查充值渠道。想读卡时，先打开 NFC，移开其他卡片，把单张卡贴稳后重试。

**读卡成功，为什么找不到充值渠道？** 能读卡不代表已有适用渠道。可用发卡地、卡名或号段手动搜索，再核对卡种和渠道备注。

**能刷卡就能享受本地优惠吗？** 不一定。基准价、刷卡折扣和换乘优惠分开看。同一地区，不同钱包或卡种的优惠也可能不同。「未核实」不等于「无优惠」。

**发现数据有误，怎么反馈？** 用小程序内的反馈入口，或打开下方的 CNB 表单。

## 隐私与反馈

**隐私。** 搜索无需读取卡片。只有你主动启动 NFC 读卡，小程序才会读取卡片开放的数据，不会写卡。请勿在公开反馈里填写持卡人姓名、证件号码等身份信息，也不要附上备份文件。

**反馈。** 用小程序内的反馈入口，或打开 [CNB 新建 Issue][new-issue]，写明问题、复现步骤和预期结果。按 CNB 的提示登录后由你提交，不会自动发布。微信内能否直达取决于小程序的业务域名配置；若打不开，可复制链接后打开。本页不适用安卓的读卡日志选段功能。

[home]: https://cnb.cool/G-wLine/Jiaolian-Zhinan
[release]: https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/releases/latest
[issues]: https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/issues
[new-issue]: https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/issues/new
