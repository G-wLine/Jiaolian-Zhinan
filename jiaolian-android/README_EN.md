![Jiaolian Guide banner](../readme-assets/banner-en.svg)

[简体中文](README.md) · [English](README_EN.md)

[![Android download](../readme-assets/download-en.svg)](https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/releases/latest) [![Project overview](../readme-assets/home-en.svg)](https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/blob/main/README_EN.md) [![WeChat Mini Program](../readme-assets/mini-en.svg)](https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/blob/WeChat_Mini/README_EN.md) [![Report an issue](../readme-assets/issues-en.svg)](https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/issues)

# Jiaolian Guide · Android User and Developer Guide

Search for transit card top-up options, or scan supported cards with NFC to see available balances and recent transactions.

## Install

<a href="https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/releases/latest"><img src="../readme-assets/cnb-download-qr.png" alt="Scan to open the CNB download page" width="150" height="150"></a>

Download the universal APK from [CNB Releases][release]. If you already have the app, go to **About → Check for updates**. If Android reports a signature mismatch, keep the existing app and card wallet while you verify the installer source.

Requires Android 5.0 (API 21) or later. Search does not require NFC; card reading needs NFC enabled and a compatible phone and card. The release package is `com.example.jiaolian`; the test package is `com.zhinan.jiaolian.test`. Both can be installed side by side.

## Features

| To… | Use… |
| --- | --- |
| Find top-up options | Search by card name or prefix, region, channel, payment method, or minimum amount. |
| Read a card | Tap **NFC** on the home screen. If multiple card applications are detected, switch between them in card details. |
| Review transactions or save a card | View available records after a scan, or add the card to the wallet. |
| Prepare records for 面条站 | Open the export form from a transaction, review and copy it, or stage it for batch export. |

The reader does not write to cards. Balances, station names, and transactions depend on the card's readable fields and available reference data. Payments and top-ups are handled by the destination provider.

## Build and test

Open this directory in Android Studio with JDK 17 and Android SDK 34, or run the Gradle wrapper:

```bash
./gradlew :app:testReleaseUnitTest :app:assembleDebug
```

The debug APK is in `app/build/outputs/apk/debug/` and is not the production-signed CNB APK. On Windows, you can run the same tasks from Android Studio. Channel, card, and link data are in `app/src/main/assets/`. Keep original identifiers and leading zeros when editing dictionaries. Test unknown card types, unmatched channels, and links that fail to open. Automated tests do not replace NFC checks on a phone.

## WeChat Mini Program

Paste `#小程序://交联指南/I4CYWhbBJKzzqBF` into the WeChat search bar or open the [Mini Program guide][mini]. For older Android implementation notes, see the archived history in the [Chinese guide](README.md).

## Frequently asked questions

**What if my phone has no NFC, or the scan fails?** You can still search for top-up channels manually. To scan, enable NFC, move other cards away, and hold one card still against your phone.

**Why does a successful scan show no top-up channels?** Card detection does not mean a compatible channel is listed. Search by issuing region, card name, or number prefix, then check the card type and channel notes.

**Why does one card show different balances and records?** One physical card can contain a national interoperable application, a City Union application, or a local wallet. View each application's balance and records separately instead of adding them together.

**Why do some routes or stops show codes instead of names?** If a code is missing from the reference data or has more than one possible match, the app keeps the original code instead of guessing. The upcoming Android version lets you select only the records you want to report.

**Why does my saved wallet have more records than the card?** Cards usually retain only recent transactions. Your saved wallet can show earlier records you kept. Scanning again cannot recover records that the card has overwritten and you never saved.

**Does card acceptance mean I get a local discount?** Not necessarily. Check the base fare, card discount, and transfer discounts separately. Different cards and wallets can have different rates in the same area. “Unverified” does not mean there is no discount.

**What if I switch phones or an update won't install?** Back up the wallet before uninstalling anything. Restore from your backup after switching phones. If an update fails to install over the existing app, verify its source and whether it is the release or test build.

**What is included in an issue report?** In the upcoming Android release, the current scan log is included by default when available. You can preview it, remove it, or select specific sections. A transit card number is not masked just because it is complete. Detected identity fields such as names and identity document numbers are replaced with labelled placeholders; the original values are not logged. The app sends nothing until you preview and confirm submission to CNB.

## Privacy and feedback

**Privacy.** Searching for top-up channels does not require reading a card. NFC reads only start when you request them; the app reads available card data and does not write to the card. The Android wallet is stored on your device. Keep backups private and do not attach them to a public issue.

**Android feedback (upcoming release).** The home screen and all wallet tabs have a feedback entry. You can select which transactions to report or report one fare or discount entry. The current scan log is included by default when available. Preview the full text, exclude the log, or choose individual sections.

**Log redaction (upcoming Android release).** Transit card numbers are not masked just because they are complete. Detected identity fields such as names and identity document numbers are replaced with labelled placeholders. The original values are not logged, and the rest of the section is retained. Non-standard cleartext is detected only when there are clear clues; check the preview before posting publicly.

**Submission.** On Android, preview the public report and submit it directly to CNB. The self-reported, unverified ID is public. Optional contact details are available only to feedback maintainers and are not published. No copying or CNB login is required. If the result is unclear, reopen Feedback to check the original receipt without automatically resubmitting. Only the receipt ID is retained for recovery, not the draft, contact details, or attachments. The upcoming release also supports up to four optional photos or MP4 recordings. Preview or remove them before confirming, and attach only media you are willing to make public.

[release]: https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/releases/latest
[home]: https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/blob/main/README_EN.md
[mini]: https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/blob/WeChat_Mini/README_EN.md
[issues]: https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/issues
[new-issue]: https://cnb.cool/G-wLine/Jiaolian-Zhinan/-/issues/new
