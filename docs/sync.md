# The encrypted copy

```text
phone > encrypts > mailbox (Cloudflare) > server fetches, decrypts, stores > dashboard
```

One direction only: nothing on the server changes the phone, unless the person brings a
file from there to [a new phone](#the-way-back).

## The key

`node health.mjs secrets` makes one random key of 32 bytes. Phone and server have it
(the link carries it to the phone), the mailbox does not. HKDF-SHA256 with an empty
salt makes three from it:

| Info text | Use |
| --- | --- |
| `meldgrove-health packages 2` | encrypts the packages in format 2, AES-256-GCM |
| `meldgrove-health write` | the phone's token: put packages in, ask for the state |
| `meldgrove-health read` | the server's token: list, fetch and delete packages |

The mailbox knows only the SHA-256 hashes of the two tokens.

A new key: delete `config.json` on the server and start again with step 1 of the
[setup](../README.md#copy-to-your-own-server). The data stays, and the phone sends
everything once more.

## What is sent

A **sheet** holds all values of one type from one source that start on one day (UTC).
It replaces the earlier sheet of that day; an empty one means that the values were
deleted. So nothing has to arrive in order or only once.

The server gets what the screens of the app can show. The dashboard shows it too, except
the journal, which is only stored, and the three scores, which the app works out itself. What its source has deleted but
the app keeps is sent; what is deleted in the app also goes from the server. If
another person is chosen in openScale, their values replace the ones before, and those
put aside stay on the phone only. The type of an activity a person chose is sent as
type `sport` with the source `io.github.meldgrove.health`.

A **package** holds many sheets as JSON:

```json
{"version":1,"number":1800000000000,"phone":4503599627370495,"highestHeartRate":190,"profile":{"birthday":"1988-04-12","sex":"male","height":180.0,"heartMedicine":false,"hand":"right","sleepNeed":null},"order":{"weight":["com.health.openscale"]},"chosen":["weight"],"person":"1 Ada","sheets":[
  {"type":"weight","source":"com.health.openscale","day":20833,"rows":[[1800000000000,1800000000000,3600,75.5]]},
  {"type":"sleep","source":"example","day":20833,"rows":[[1800000000000,1800003600000,3600,"","L0-1800,D1800-3600"]]}]}
```

- A row is start, end, offset from UTC in seconds, then the value; for sleep,
  activities and mindfulness the title and the stages (seconds since the start).
  A night has the offset at its end, and then that at its start if the time zone changed.
- `order` says for each type which source counts first, so the dashboard shows the same.
  `chosen` names the types for which the person has put a source first. What was
  chosen last counts, on whichever phone, until it is taken back there. Otherwise the order of the first phone does, and another only adds types
  without any: a new one does not know the sources of before.
- `person` is whose measurements those of openScale are, by number and name there.
- When only one of these, `highestHeartRate` or `profile` has changed, a package without sheets is sent.
- `number` always grows. The server ignores a sheet with a lower number than the one
  it has, so an old package cannot bring back old values.
- `phone` is a random number of each installation, or null if it sent before there were such
  numbers: see [the way back](#the-way-back).
- `highestHeartRate` is null until the person sets it. The server then keeps the one it has.
- `profile` is what the person told about themselves, height in cm and sleep in milliseconds. It is null until
  they tell something, and what they left out is null in it. The server only takes over what changed since the last
  package of the same phone, so two phones take nothing away from each other. The page shows only what is worked out from it.
- Encrypted: the format (one byte, 2), 12 bytes nonce, the encrypted text, 16 bytes
  tag; the additional data is `meldgrove-health package 2`. The text is its zipped length (4 bytes), the zipped
  JSON, and zeros up to a multiple of 4096 bytes, which hides the exact amount.

`vectors/sealed.json` is an example. The database remembers which days changed and a
hash of what was sent, so values that were only read again are not sent again.

## The way back

`node health.mjs restore FILE` writes everything the server has as packages like those of
the phone, encrypted with the same key, each after its length in 4 bytes. Each says which part
of how many it is, so a file that is not complete is refused. The app reads all of it or nothing.

- **On the phone,** restored values are stored like those their source has deleted: they
  stay until the source delivers the same again, which then takes their place. What is already on the phone
  stays as it is, and so does what was deleted there after an earlier restore.
- **A part never takes the place of the whole.** Of steps, distance, calories, sleep and mindfulness, a value goes only
  when others cover all of its time. If they cover a part, both stay, and the time they share counts once. If
  both begin at the same time, only the longer one is stored. An activity goes as soon as another one of the same source shares time with it.
- **openScale:** if somebody else is chosen there on the new phone, the measurements of the file are put aside.
- **Settings:** the file brings the highest heart rate, the profile and the sources that were put first. What the person has set on the phone stays.
- **On the server,** a new phone often has only a part of a day. So a sheet replaces only
  what the same phone sent before, and what it has for the same time, by the same rule; the rest of the day
  stays. Only one phone replaces whole sheets: the one the
  server had first, and after a restore the one that
  has read the file. It knows its new `phone` number from there, and sends everything once more.
  The server keeps the numbers of the phones before, so a package of theirs that comes late brings back nothing old.
- What was typed on two phones about one day is in the file once, the last one.
- An old file also brings back what was deleted after it was made.

## Another algorithm

The format stands for one algorithm with a key of its own. To replace the algorithm,
give `FORMAT` in `Box.kt` and `server/crypto.mjs` the next number, change both, and
write `vectors/sealed.json` again (`VectorsTest.kt`). There is one format at a time, so
nobody can make the server take a weaker one. The key and the link stay: the updated app
notices the new number and sends everything once more.

App and server then have to be updated both, best the app first. The server keeps what it
cannot read yet in `unreadable` and reads it after its own update. With the server first,
packages of the old app stay in that folder. The updated app has sent their content
again, so delete them and restart the server.

## When

- The phone sends after each reading: when the app is opened, and about every hour
  when there is a connection. What could not be sent waits for the next time.
  With the battery usage "Optimized", Android may hold this back for many hours, so
  the app asks for "Unrestricted" under "Encrypted copy".
  After a "Force stop" in Android's settings, it sends again once the app is opened.
- The server looks into the mailbox every minute and deletes what it has stored.
- The mailbox holds up to 5000 packages or 500 MB. If the server is off for longer,
  the phone waits and says so.
- A package the server cannot read goes to its folder `unreadable` and is tried again
  after a restart, because an update may help. Otherwise update the server before the app:
  it refuses packages with types it does not know (`vectors/types.json`).

## What others can see

- **Cloudflare:** when the phone sends, its address, and roughly how much.
- **Somebody with the link:** everything. It has the key.
- **Somebody with access to the server:** everything. The data is not encrypted there.
