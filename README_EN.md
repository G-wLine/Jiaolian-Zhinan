![Jiaolian Guide banner](readme-assets/banner-en.svg)

[简体中文](README.md) · [English](README_EN.md)

[![Mini Program source](readme-assets/source-en.svg)](jiaolian-recharge) [![Project overview](readme-assets/home-en.svg)](https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/blob/main/README_EN.md) [![Android download](readme-assets/download-en.svg)](https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/releases/latest) [![Report an issue](readme-assets/issues-en.svg)](https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/issues)

# Jiaolian Guide · WeChat Mini Program

Look up transit card top-up channels, payment methods, and eligibility in WeChat without installing the Android app.

## Open in WeChat

Search for **交联指南** or paste the following Mini Program link into WeChat's search bar.

```text
#小程序://交联指南/I4CYWhbBJKzzqBF
```

## Features

| To… | Use… |
| --- | --- |
| Find a channel by region or card name | Search on the home screen or filter by province, city, and district or county. |
| Check payment methods and minimum amounts | Filter channels and open their details to confirm compatible card types, prefixes, and conditions. |
| Identify a card with NFC | Tap **NFC** on the home screen. Support depends on the phone, the WeChat client, and the card. Manual search remains available. |
| Report incorrect data | Use a feedback entry in the app or open a repository [issue][issues]. |

The Mini Program does not take payments, process top-ups, or write to cards. Verify conditions with the card issuer or top-up provider.

## Local development

Import [jiaolian-recharge](jiaolian-recharge) in WeChat DevTools. See [the project configuration](jiaolian-recharge/project.config.json). NFC verification requires a compatible phone and a suitably authorized AppID; simulator results are not a substitute for phone tests. See [iOS device verification notes (Chinese)](jiaolian-recharge/iOS%E7%9C%9F%E6%9C%BA%E9%AA%8C%E8%AF%81.md).

## Frequently asked questions

**What if my phone has no NFC, or the scan fails?** You can still search for top-up channels manually. To scan, enable NFC, move other cards away, and hold one card still against your phone.

**Why does a successful scan show no top-up channels?** Card detection does not mean a compatible channel is listed. Search by issuing region, card name, or number prefix, then check the card type and channel notes.

**Does card acceptance mean I get a local discount?** Not necessarily. Check the base fare, card discount, and transfer discounts separately. Different cards and wallets can have different rates in the same area. “Unverified” does not mean there is no discount.

**How do I report a problem?** Use the Mini Program feedback entry or the CNB form linked below.

## Privacy and feedback

**Privacy.** Searching does not require reading a card. NFC reads only start when you request them; the Mini Program reads available card data and does not write to the card. Do not include a cardholder’s name, identity document number, or backup files in public reports.

**Feedback.** Use the Mini Program’s feedback entry or open [New Issue on CNB][new-issue]. Include a description, steps to reproduce, and the expected result. Sign in if prompted and submit the issue yourself; nothing is posted automatically. Opening the form inside WeChat depends on the Mini Program’s approved web-view domains. If it cannot open, copy the link and open it manually. Android scan-log selection does not apply to the Mini Program.

[release]: https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/releases/latest
[home]: https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/blob/main/README_EN.md
[mini]: https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/blob/WeChat_Mini/README_EN.md
[issues]: https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/issues
[new-issue]: https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/issues/new
