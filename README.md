# Sharechat Downloader

A small, friendly Android app that saves images and videos from **public ShareChat posts** to your gallery — in original quality, watermark-free. Built with Kotlin + Jetpack Compose.

**Paste a link → detect → download → saved.** That's the whole app.

## Features

- **Paste & auto-detect** — paste a ShareChat post link (or let auto-paste grab it from your clipboard when you open the app) and the media is detected automatically.
- **Clean downloads** — pulls ShareChat's `/compressed/` (non-watermarked) variant via Open Graph tags, not the `/attributed/` (watermarked) copy.
- **Library** — a gallery of everything you've saved, backed by MediaStore so it always reflects what's on disk. Tap any item to open it.
- **English & हिंदी** — full in-app localization with a live language switch.
- **Light & dark themes.**
- **No runtime permissions** — saves to the gallery via MediaStore (Android 10+ scoped storage). Only the normal `INTERNET` permission is used; users never see a permission prompt.

## Tech

- Kotlin, Jetpack Compose (Material 3), single-Activity.
- `minSdk 29`, `targetSdk 34`.
- No third-party networking libs — plain `HttpURLConnection` + coroutines.
- Design system: custom Compose theme (tokens, type, shapes) bundled fonts (Outfit / Plus Jakarta Sans / DM Mono).

## Building

```bash
# Requires Android SDK + JDK 17
./gradlew assembleDebug        # debug APK
./gradlew assembleRelease      # signed release APK (needs keystore.properties, see below)
```

Debug builds work out of the box. For a **release** build you must provide your own signing config — create a `keystore.properties` in the project root:

```properties
storeFile=release.keystore
storePassword=YOUR_STORE_PASSWORD
keyAlias=YOUR_ALIAS
keyPassword=YOUR_KEY_PASSWORD
```

> `keystore.properties`, `release.keystore`, and `local.properties` are intentionally **git-ignored** — they are never committed.

## How it works

ShareChat renders Open Graph (`og:video` / `og:image`) and JSON-LD tags into every public post page. The app fetches the page, extracts the direct CDN media URL (preferring the clean video variant, skipping the branding watermark image), and streams it into the gallery via `MediaStore`.

## Disclaimer

For downloading content you have the right to save. Respect [ShareChat's Terms of Service](https://help.sharechat.com/policies/terms/) and the original creators' rights. Not affiliated with ShareChat.
