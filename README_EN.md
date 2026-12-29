![Jiaolian Guide banner](readme-assets/banner-en.svg)

[简体中文](README.md) · [English](README_EN.md)

[![Android download](readme-assets/download-en.svg)](https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/releases/latest) [![User and developer guide](readme-assets/guide-en.svg)](jiaolian-android/README_EN.md) [![WeChat Mini Program](readme-assets/mini-en.svg)](https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/blob/WeChat_Mini/README_EN.md) [![Report an issue](readme-assets/issues-en.svg)](https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/issues)

# Jiaolian Guide · Android

Find transit card top-up channels and read available card and transaction information on NFC-capable phones.

- **Install:** Download the APK from [CNB Releases][release], or check for updates in the app.
- **Source:** See [features, privacy, and developer setup](jiaolian-android/README_EN.md). Building requires JDK 17 and Android SDK 34.
- **WeChat Mini Program:** Search for **交联指南** in WeChat or paste `#小程序://交联指南/I4CYWhbBJKzzqBF`.

## Frequently asked questions

**What if my phone has no NFC, or the scan fails?** You can still search for top-up channels manually. To scan, enable NFC, move other cards away, and hold one card still against your phone.

**Why does a successful scan show no top-up channels?** Card detection does not mean a compatible channel is listed. Search by issuing region, card name, or number prefix, then check the card type and channel notes.

**Why does one card show different balances and records?** One physical card can contain a national interoperable application, a City Union application, or a local wallet. View each application's balance and records separately instead of adding them together.

**Why do some routes or stops show codes instead of names?** If a code is missing from the reference data or has more than one possible match, the app keeps the original code instead of guessing. The upcoming Android version lets you select only the records you want to report.

**Why does my saved wallet have more records than the card?** Cards usually retain only recent transactions. Your saved wallet can show earlier records you kept. Scanning again cannot recover records that the card has overwritten and you never saved.

**Does card acceptance mean I get a local discount?** Not necessarily. Check the base fare, card discount, and transfer discounts separately. Different cards and wallets can have different rates in the same area. “Unverified” does not mean there is no discount.

**What if I switch phones or an update won't install?** Back up the wallet before uninstalling anything. Restore from your backup after switching phones. If an update fails to install over the existing app, verify its source and whether it is the release or test build.

**What is included in an issue report?** In the upcoming Android release, the current scan log is included by default when available. You can preview it, remove it, or select specific sections. A transit card number is not masked just because it is complete. Detected identity fields such as names and identity document numbers are replaced with labelled placeholders; the original values are not logged. The app posts only after you confirm the public preview; no second confirmation on CNB is required.

## Privacy and feedback

**Privacy.** Searching for top-up channels does not require reading a card. NFC reads only start when you request them; the app reads available card data and does not write to the card. The Android wallet is stored on your device. Keep backups private and do not attach them to a public issue.

**Android feedback (upcoming release).** The home screen and all wallet tabs have a feedback entry. You can select which transactions to report or report one fare or discount entry. The current scan log is included by default when available. Preview the full text, exclude the log, or choose individual sections.

**Log redaction (upcoming Android release).** Transit card numbers are not masked just because they are complete. Detected identity fields such as names and identity document numbers are replaced with labelled placeholders. The original values are not logged, and the rest of the section is retained. Non-standard cleartext is detected only when there are clear clues; check the preview before posting publicly.

**Submission (upcoming).** On Android and in the WeChat Mini Program, preview and confirm the public report in the client to submit it directly to CNB. The self-reported submitter ID is public and unverified; optional contact details are only available to feedback maintainers. No copying or CNB login is required.

**Photos and recordings (upcoming).** Add up to four optional photos or MP4 recordings. You can preview or remove them before confirming. Attachments are public in the issue, so check what the files show, what they record, and any embedded information. If the result is unclear, check the original feedback number before posting again.

[release]: https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/releases/latest
[home]: https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/blob/main/README_EN.md
[mini]: https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/blob/WeChat_Mini/README_EN.md
[issues]: https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/issues
[new-issue]: https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/issues/new
