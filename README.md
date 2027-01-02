# Health

Sleep, heart rate, HRV, breathing, blood oxygen, steps, weight, blood pressure
and activities from your own devices on one phone, for Android without Google
services. No account. The data stays on the phone, unless you turn on an encrypted
copy to a server of your own.

![Today, the recovery score, the data, and the insights in dark mode](docs/screenshots.png)

The pictures show invented data.

**State:** release candidate for testing.

## Use

| | |
| --- | --- |
| Today | Three scores from 1 to 100: recovery, sleep and effort. The wide part of each arc is your usual range, the dot is today. Below them what was measured during the night, and your tiles: choose, move and resize them with "Edit". |
| A score | Tap it for what it is made of, its history, what it can't see, and after 90 mornings with the journal whether it fits how you rated your sleep or your readiness. |
| Data | Every value in five groups: scores, sleep, heart, movement and body. For today, or as 4 weeks, 3 months, a year or all years. |
| A value | Tap it anywhere for its history, compared with the time before. The arrows go back to your first value. "All" has a point per month and a list of years: tap one to open it. A dashed line there is a change of device. Activities are listed by year. Sleep also shows single nights, and activities their heart rate zones and what the source measured of distance, pace or speed, power, cadence, elevation and calories. If the source does not know the type of an activity, you can choose it, and for strength training the kind, such as powerlifting. |
| Insights | What goes along with what, the largest differences first: your nights after an activity, a short night or on weekends, and with the journal after alcohol, stress and more. Also what has changed over the months. A difference shows only if chance alone would hardly make it; the table below names all comparisons, also those without a result. Tap one for its nights. At the end: several values side by side, with the days marked on which something happened, and a page to ask about one value and keep the question. |
| Add measurement | "+" below: type in your weight, waist, chest, hips, neck, upper arm and thigh, one side or both. A drawing shows where the tape goes. You choose how often each value is asked for; Today reminds you of what is due. |
| Journal | Off until you start it. Each morning it asks how you feel, how well you slept and how ready you are, from 1 to 10, whether something unusual disturbed the night, such as noise, and what the day before was like, such as alcohol, the last caffeine or stress. You choose from 29 questions. Until you save or skip, Today does not show your values, so that they don't change your answer. You can answer or correct any day later: the page Journal lists the last two weeks. |
| Settings | At the top of each page. Sources: one line for each app and import, with what it may read and what has arrived, and which device counts first for each type. Encrypted copy: on or off, and restoring on a new phone. Profile: birthday, sex, height, sleep you need, highest heart rate for effort and zones, heart rate medicine and dominant hand, all optional. Also the questions of the journal, and how often you are asked to measure. |

Tap a chart, or drag sideways, to see a single value. It stays until you tap the
cross. On the dashboard, point at a chart, or click to keep a value. A missing value
is shown as missing, never as 0. In trends of daily values, such days are grey. The
app gives no advice.

### Worked out from height and tape

Both are marked as calculated and kept apart from what was measured.

- **Waist to height:** the waist at the navel divided by the height.
- **Body fat estimate:** the formula of the US Navy, for adults. It can be off by 3 to 4
  percentage points, so the change says more than the number. It needs height, sex and neck, and
  for men the waist at the navel, for women the hips and the waist at its narrowest place.
  The app asks for that one only if the profile says female. The numbers may be at most 4 weeks apart.

### The scores

The app works them out itself, only from your own values. A score without enough
data stays empty.

- **Recovery:** last night's HRV and resting heart rate, half each, compared with your
  last 60 nights. 50 is your middle. Needs 14 nights.
- **Sleep:** long enough, at your usual hours, undisturbed. The lowest of the three
  is the score. You need 8 hours until you change it, and up to one more after short nights.
- **Effort:** how long and how far your heart rate was raised today, compared with
  the same time on other days. Strength training counts too little.

What is usual is the middle 70 percent of the last 60 days, and for the values of the
night on Today the middle 90 percent.

What differs from usual is green if that is mostly good, such as a higher HRV,
and orange if it is mostly bad. Where it depends on you, such as weight, it has
the color of normal text.

These appear once their first value has arrived: breathing rate, blood oxygen
and skin temperature during sleep, VO₂ max, mindfulness, blood pressure, body
fat, muscle and what you measure with a tape.
Skin temperature is shown as the difference from your usual one, which takes a
week of nights.

HRV is calculated in two ways, RMSSD and SDNN. Their numbers can't be compared,
so the app keeps them apart. Health Connect only knows RMSSD; nothing delivers
SDNN yet ([#3](https://github.com/meldgrove/health/issues/3)).

In English, with light and dark mode, large text and screen readers.

## Where the data comes from

| Data | Path |
| --- | --- |
| Sleep, heart rate, HRV, resting heart rate, breathing rate, blood oxygen, skin temperature, VO₂ max, steps | Your watch or band > [Gadgetbridge](https://gadgetbridge.org) > Health Connect |
| Weight, body fat, muscle | Bluetooth scale > [openScale](https://github.com/oliexdev/openScale) |
| Weight, waist, chest, hips, neck, upper arm, thigh | Typed into this app |
| Activities, blood pressure, mindfulness | Any app that writes them to Health Connect |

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
2. Open Health > Choose sources > Health Connect > Allow access. Android asks a second time for
   past data; without it, only the last 30 days arrive.
3. If you use openScale, allow access to it under Choose sources > openScale.

4. If you used an iPhone before: on it, open Health, tap your picture and "Export All Health Data".
   Bring the ZIP to this phone and choose it under Settings > Sources > Apple Health. It brings back
   sleep, heart rate, HRV, steps, weight, activities and more ([details](docs/apple-health.md)).
5. If you used the Zepp app before: export your data there, then pick the ZIP under
   Settings > Sources > Zepp. It brings back sleep, heart rate, steps
   and weight ([details](docs/zepp.md)).

The app reads new data whenever it is opened, and with the encrypted copy about
every hour.

## Copy to your own server

Optional. The phone encrypts its data and puts it into a mailbox at Cloudflare.
Your server fetches it from there, decrypts it and shows a dashboard. The mailbox
holds only what is not fetched yet and cannot read it. The server needs no open
port. How it works: [docs/sync.md](docs/sync.md).

![The dashboard with today, trends and sleep](docs/dashboard.png)

You need a Cloudflare account (the free plan is enough), and a computer that is
always on, with Linux and Node.js 22.13 or newer.

1. On the server:

   ```bash
   git clone https://github.com/meldgrove/health ~/.local/share/health-app
   cd ~/.local/share/health-app/server && npm ci
   node health.mjs secrets ~/mailbox-secrets.json
   cd ../mailbox && npm ci
   npx wrangler login
   npx wrangler deploy --secrets-file ~/mailbox-secrets.json
   rm ~/mailbox-secrets.json
   ```

2. Wrangler prints the address of the mailbox. Connect the server and start it:

   ```bash
   cd ../server
   node health.mjs mailbox https://health-mailbox.NAME.workers.dev
   mkdir -p ~/.config/systemd/user && cp health.service ~/.config/systemd/user/
   systemctl --user enable --now health
   loginctl enable-linger
   ```

3. `node health.mjs link` shows a code. Scan it with the phone's camera and open
   it with Health. The camera of GrapheneOS first shows the link as text, with a
   button "Open with". Or copy the link on the phone and use Settings >
   Encrypted copy > Paste link. **Whoever has the code can read your
   health data.**
4. On the phone, under Settings > Encrypted copy, tap "Allow in the
   background", so that new data is sent while the app is closed. Then open
   Android's settings for the app and choose App battery usage > Allow background
   usage > Unrestricted. Otherwise Android may hold the sending back for many hours.

The dashboard is at `http://127.0.0.1:47240`, on the server only. To open it from
your other devices, put something in front that checks who is asking, such as
`tailscale serve --bg --https=8444 http://127.0.0.1:47240`, and name yourself in
`~/.config/health/env`: `HEALTH_OWNER=you@example.com` (your Tailscale login).

The server keeps everything in `~/.local/share/health`: the key in `config.json`,
and the data **not encrypted** in `health.db`. A backup program should take
`backup.db`, a complete copy that is at most six hours old, not `health.db`, which
changes while it is read.

### A new phone

1. Update the server first: one older than the app lets the new phone replace full days.
   Then install Health and connect it with the link, as in step 3 above. What the new phone
   has is added to the copy and replaces nothing there.
2. Once the old phone has sent for the last time, run on the server, in `server/`:
   `node health.mjs restore ~/health.restore`. The file is encrypted.
3. Bring it to the phone in any way, and choose it under Settings > Encrypted copy >
   Restore from a file. Then delete it in both places.

Everything the server has comes back with its sources, also what you typed and your profile. The look of Today, which
questions the journal asks and the other settings do not. Choosing the file again changes nothing.

## Privacy

- **Internet:** the app connects to nothing until you accept the link of your own
  mailbox, and then only to that address. Everything is encrypted before it leaves
  the phone. The mailbox sees when the phone sends, from which address, and about
  how much. On GrapheneOS you can also take away the network permission.
- **Permissions:** reading 20 types from Health Connect, and data older than
  30 days. The route of an activity is not one of them. For the encrypted copy:
  internet, seeing whether there is a connection, starting after a restart, and
  reading in the background, which Android asks you about. openScale offers only
  one permission for reading and writing; this app only reads.
  [`scripts/check-apk.sh`](scripts/check-apk.sh) checks each build.
- **Stored on the phone:** a copy of what it reads, in the app's private
  storage. It is left out of backups and deleted with the app. There is no
  export yet.
- **Typed values, your profile and the answers in the journal exist only in this app.** With the encrypted copy they are also
  on your server, and can come [back to a new phone](#a-new-phone).
- **Kept until you delete it:** values stay when Gadgetbridge, openScale or
  Health Connect deletes them. You can delete a night, an activity, a
  measurement or a blood pressure reading in this app.
- No analytics, no crash reports. The code from others is Kotlin, its
  coroutines and JSON library, and AndroidX with Compose, all under Apache 2.0.
  The font is Instrument Sans, under the
  [SIL Open Font License](app/src/main/assets/InstrumentSans-OFL.txt).

This is not a medical device.

## Build

Needs JDK 21 and the Android SDK (`ANDROID_HOME`).

```bash
./gradlew :app:assembleDebug                # app/build/outputs/apk/debug
./gradlew :core:test :app:testDebugUnitTest :app:lintRelease
(cd server && npm ci && npm test)
(cd mailbox && npm ci && npm test)          # also the way from phone to server
```

The debug build installs beside a release as `io.github.meldgrove.health.debug`.

- `core`: what the numbers mean, plain Kotlin
- `app`: reading, storage and screens
- `mailbox`: the Cloudflare Worker that holds encrypted packages
- `server`: fetches and stores them, and shows the dashboard
- `vectors`: examples that app and server must read the same way
- `samples`: writes 60 days of invented data to Health Connect, for an emulator

Why the app is built this way: [docs/decisions.md](docs/decisions.md). How the
data is kept: [docs/storage.md](docs/storage.md). The encrypted copy:
[docs/sync.md](docs/sync.md).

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
