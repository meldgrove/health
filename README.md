# Health

Sleep, heart rate, HRV, steps, weight and activities from your own devices on
one phone, for Android without Google services. No account, no server, no
internet permission.

![Today, a night, an activity, and the trends in dark mode](docs/screenshots.png)

The pictures show invented data.

**State:** release candidate for testing.

## Use

| | |
| --- | --- |
| Today | Heart rate since the evening before, and each value next to your usual range: the middle 70 percent of the last 60 days. |
| Trends | 4 weeks, 3 months or a year, compared with the time before. |
| Sleep | One night with its stages and heart rate, and the last 14 nights. |
| Body | Weight, body fat and muscle. |
| Activity | Time, heart rate and heart rate zones. |
| Sources | What the app may read, what has arrived from which app, and your highest heart rate for the zones. |

Hold a finger on a chart to see single values. A missing value is shown as
missing, never as 0. There are no scores and no advice.

In English, with light and dark mode, large text and screen readers.

## Where the data comes from

| Data | Path |
| --- | --- |
| Sleep, heart rate, HRV, resting heart rate, steps | Your watch or band > [Gadgetbridge](https://gadgetbridge.org) > Health Connect |
| Weight, body fat, muscle | Bluetooth scale > [openScale](https://github.com/oliexdev/openScale) |
| Activities | Any app that writes them to Health Connect |

Health Connect is part of Android and passes health data between apps. Other
apps that write to it work too. If two apps deliver the same value, one is
shown and they are never added up.

## Requirements

Android 16 or newer. Tested on an emulator with Android 17; made for
GrapheneOS.

## Install

Add `https://github.com/meldgrove/health` in Obtainium, an app that installs
and updates apps from GitHub releases. For release candidates, turn on "Include
prereleases" there. Before the first start, compare the certificate in
AppVerifier with this one:

```text
io.github.meldgrove.health
A1:10:14:1C:1E:02:BC:1E:FC:FA:C1:AD:9B:11:67:6B:0B:75:E6:B1:F6:4E:F2:15:16:2A:24:56:D4:91:23:FC
```

1. In Gadgetbridge, turn on Health Connect in the settings and let it write.
2. Open Health > Choose sources > Allow access. Android asks a second time for
   past data; without it, only the last 30 days arrive.
3. If you use openScale, allow access to it on the same page.

The app reads new data whenever it is opened.

## Privacy

- **No internet:** the app does not ask for Android's `INTERNET` permission, so
  Android blocks every connection. App info > Permissions shows this, and
  [`scripts/check-apk.sh`](scripts/check-apk.sh) checks each build.
- **Permissions:** reading eight types from Health Connect, and data older than
  30 days. openScale offers only one permission for reading and writing; this
  app only reads.
- **Stored on the phone:** a copy of what it reads, in the app's private
  storage. It is left out of backups and deleted with the app. There is no
  export yet.
- **Kept until you delete it:** values stay when Gadgetbridge, openScale or
  Health Connect deletes them. You can delete a night, an activity or a
  measurement in this app.
- No analytics, no crash reports. The code from others is Kotlin, its
  coroutines, and AndroidX with Compose, all under Apache 2.0.

This is not a medical device.

## Build

Needs JDK 21 and the Android SDK (`ANDROID_HOME`).

```bash
./gradlew :app:assembleDebug                # app/build/outputs/apk/debug
./gradlew :core:test :app:testDebugUnitTest :app:lintRelease
```

The debug build installs beside a release as `io.github.meldgrove.health.debug`.

- `core`: what the numbers mean, plain Kotlin
- `app`: reading, storage and screens
- `samples`: writes 60 days of invented data to Health Connect, for an emulator

Why the app is built this way: [docs/decisions.md](docs/decisions.md). How the
data is kept: [docs/storage.md](docs/storage.md).

## Releases

For maintainers: Actions > Release > Run workflow, on `main` after CI has
passed. Choose which part of the version to raise; the first release with
`minor` is 0.1.0. "Dry run" builds and signs without publishing.

Every release is signed with the same key, or Android rejects the update. The
workflow reads it from the secrets `HEALTH_KEYSTORE_BASE64` and
`HEALTH_KEYSTORE_PASSWORD` and stops if it is a different one.

## License

Copyright 2026 Meldgrove

Licensed under the [Apache License 2.0](LICENSE).
