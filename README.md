# ImageFap for Mihon — early Android extension scaffold

Experimental standalone extension targeting `tachiyomix` 1.6. GitHub Actions builds it; no PC or local Android build setup is required.

## Status and limitations

This is an **early, unverified scaffold**, not a tested release. The site's current HTML and anti-bot behavior can change. Gallery listing/search/photo selectors in `ImageFap.kt` must be validated against pages reachable from your network. The first GitHub Actions build may expose API or dependency issues that need correction before Mihon can load the APK.

Current intended features:
- gallery listing and text search
- one chapter per gallery
- photo-page to image URL resolution
- basic gallery metadata

It does **not** bypass CAPTCHAs, login walls, age checks, or other access controls. If human verification appears, use ImageFap in your normal browser.

## Upload from Android

1. Open your repo: https://github.com/lumyuttt343-spec/imagefap-mihon
2. Extract this ZIP on your phone.
3. In GitHub, open the repo and choose **Add file → Upload files**.
4. Select the *contents* of the extracted `imagefap-mihon-project` folder, including the hidden `.github` folder. If Android's file picker hides dot-folders, enable showing hidden files.
5. Commit to `main`.
6. Open the **Actions** tab and wait for **Build ImageFap Mihon extension**.
7. Open the successful run and download `imagefap-mihon-debug`. Extract that artifact ZIP to get the APK.

## Compatibility

- Extension library: `com.github.mihonapp:tachiyomix:1.6`
- Minimum Android SDK: 26
- Mihon extension content warning: NSFW (2); adults 18+ only
- Build output: debug-signed APK for personal testing, not a store release

Reference: https://github.com/mihonapp/tachiyomix
