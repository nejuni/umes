# umes

A small Android browser on the built-in WebView, with an ad blocker and tabs that sleep to save RAM and battery.
Kotlin, package `com.nejuni.umes`, minSdk 30, targetSdk 36.

## Build with GitHub Actions

1. Create a repository and push everything here, **including the hidden `.github` folder**.
2. Push to `main` or `master`, or run **Actions → Build & Release umes APK**.
3. Download the `umes-apk` artifact. WebView apps have no native code, so one universal APK covers all phones.
4. To publish a release, push a tag such as `v1.0.0` (or enter it when running the workflow by hand).

### Signing

Add these repository secrets so every build is signed with the same key and updates install over older ones:
`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`. Without them each run uses a
temporary debug key, and you must uninstall before installing a newer build.

    keytool -genkeypair -v -keystore umes.jks -alias umes -keyalg RSA -keysize 2048 -validity 10000
    base64 -w0 umes.jks     # paste the output into KEYSTORE_BASE64

There is no Gradle wrapper. The workflow installs Gradle 9.8.0 (AGP 9.5.1, JDK 17).

## Ad blocker

- Blocks third-party requests to a short built-in list (`app/src/main/assets/blocklist.txt`).
- **Settings → Update ad filter list** downloads the much larger StevenBlack hosts list.
- Hides a few common ad boxes with CSS. **Menu → Hide an element** hides anything else, per site.
- Per-site "Allow ads", a blocked-request counter, and pop-up blocking.
- It works by domain, so ads served from the site's own domain (YouTube video ads, for example) get through.

## Saving RAM and battery

- Idle tabs sleep after 10 min, 30 min or 2 h; at most 2–4 stay live.
- Tabs that play media, use the camera or mic, are loading, wait on a dialog or hold unsent text stay awake.
- Waking restores history, scroll position, the largest inner scroller and `sessionStorage`, behind a screenshot.
- Low memory and battery saver shorten the wait. Screenshots are kept in files.
- Restored tabs create no WebView until you open them.
- Background loads queue, media pauses when you switch tabs, video waits for a tap, 60 Hz by default.
- Optional auto-close of unused tabs, with a 30-day closed-tabs list.

## Browser basics

Address bar with search, tabs, pinned tabs, private tabs (if the phone's WebView supports profiles),
bookmarks, history, downloads, file upload, full-screen video, find in page, desktop site.

## Limits

- Audio is not guaranteed to continue while umes is in the background (there is no foreground service).
- After a restart, a tab's back list is restored only if WebView accepts the saved data; the page always reloads.
- `blob:` downloads are not supported.
- `sessionStorage` restore and in-page media detection need a reasonably recent Android System WebView.
