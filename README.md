<p align="center">
  <img src="app/src/main/ic_launcher-playstore.png" alt="Zarf logo" width="144">
</p>

# Zarf

Zarf is an Android email client focused on multi-account use, direct provider integrations, and a clean Compose-based UI.

The app currently supports:
- Google via Gmail API
- Microsoft / Outlook / Hotmail / Live via Microsoft Graph
- IMAP/SMTP accounts in preview mode, including provider-specific discovery paths for Yahoo, Yandex, YaaniMail, iCloud, AOL, Mynet, Mail.ru, and custom IMAP

## Current status

- Google and Microsoft flows are the primary stable integrations.
- IMAP support is shipped behind rollout flags and is still considered preview.
- Yahoo is currently usable through IMAP + app password. Yahoo OAuth code exists in the project, but production mail scope approval is still pending.
- Yandex also typically requires an app password instead of the regular account password.

## Features

- Multi-account inbox with local persistence
- Google OAuth + Gmail API sync
- Microsoft OAuth + Graph API sync
- Thunderbird-style IMAP autodiscovery flow with manual fallback
- Conversation/thread detail view with quick reply
- Compose screen with:
  - multiple recipients
  - optional Cc / Bcc
  - attachments
  - basic formatting shortcuts for bold / italic / links
- Attachment listing and download support
- Swipe gestures with user-configurable left/right actions
- Quick Settings tile for manual sync
- Localized UI: Turkish and English
- Light, dark, and system theme modes
- Notification actions:
  - mark as read
  - delete
  - inline reply

## Provider support

| Provider | Transport | Status | Notes |
| --- | --- | --- | --- |
| Google / Gmail | Gmail API | Stable | OAuth sign-in |
| Microsoft / Outlook / Hotmail / Live | Microsoft Graph | Stable | OAuth sign-in |
| Yahoo | IMAP/SMTP | Preview | Use app password |
| Yandex | IMAP/SMTP | Preview | Use app password and enable IMAP |
| YaaniMail / Superonline | IMAP/SMTP | Preview | IMAP may need to be enabled on provider side |
| iCloud / AOL / Mynet / Mail.ru | IMAP/SMTP | Preview | Behavior depends on provider settings and app-password policy |
| Custom IMAP | IMAP/SMTP | Preview | Manual configuration supported |

## Tech stack

- Kotlin
- Jetpack Compose
- Material 3
- Hilt
- Room
- WorkManager
- Retrofit + OkHttp
- JavaMail for IMAP/SMTP
- AndroidX Security Crypto
- Coil

## Requirements

- Android Studio with Android SDK 35
- JDK 17
- Android device or emulator running Android 8.0+ (`minSdk 26`)

Current Android config:
- `compileSdk 35`
- `targetSdk 34`
- `minSdk 26`
- `versionName 4.5.6`

## Build and run

Debug build:

```bash
./gradlew :app:assembleDebug
```

Release build:

```bash
./gradlew :app:assembleRelease
```

Open the project in Android Studio and run the `app` module on a device or emulator.

## IMAP rollout flags

These flags are defined in `app/build.gradle.kts`:

- `FEATURE_IMAP_ROLLOUT`
- `FEATURE_IMAP_UI`
- `FEATURE_IMAP_AUTO_PREFETCH`

At the moment:
- IMAP rollout is enabled
- IMAP UI is enabled
- IMAP auto-prefetch is disabled

## Security and storage

- Account passwords, access tokens, and refresh tokens are stored in `EncryptedSharedPreferences`.
- Local account and mail data are stored in Room.
- `android:allowBackup` is disabled to avoid restoring encrypted state onto a different keystore.

## Project structure

```text
app/        Android application
docs/       Internal rollout / implementation notes
website/    Static project website
```

## Notes for contributors

- Google and Microsoft integrations should be treated as the baseline and must not regress while IMAP work continues.
- IMAP provider behavior varies by vendor. Test with real accounts before changing autodiscovery or auth behavior.
- Yahoo and Yandex often require provider-side setup, not just code changes.

## Website

The repository also contains the static website used for the project:

- `website/index.html`
- `website/index-en.html`
- `website/privacy.html`
- `website/privacy-en.html`

Live site:
- `https://zarfmail.vercel.app/`

## Contact

- GitHub: `https://github.com/xinzore/Zarf-Mail`
- Email: `xinzore@gmail.com`
