# The encrypted copy

```text
phone > encrypts > mailbox (Cloudflare) > server fetches, decrypts, stores > dashboard
```

One direction only: nothing on the server changes the phone.

## The key

`node health.mjs secrets` makes one random key of 32 bytes. Phone and server have it
(the link carries it to the phone), the mailbox does not. HKDF-SHA256 with an empty
salt makes three from it:

| Info text | Use |
| --- | --- |
| `meldgrove-health packages` | encrypts the packages, AES-256-GCM |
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

The server gets what the screens of the app can show. The dashboard does not show
all of it yet: breathing, blood oxygen, skin temperature, VO₂ max, blood pressure,
mindfulness and workout details are only stored. What its source has deleted but
the app keeps is sent; what is deleted in the app also goes from the server. If
another person is chosen in openScale, their values replace the ones before, and those
put aside stay on the phone only. The kind of strength training a person chose is sent as
type `sport` with the source `io.github.meldgrove.health`.

A **package** holds many sheets as JSON:

```json
{"version":1,"number":1800000000000,"highestHeartRate":190,"sheets":[
  {"type":"weight","source":"com.health.openscale","day":20833,"rows":[[1800000000000,1800000000000,3600,75.5]]},
  {"type":"sleep","source":"example","day":20833,"rows":[[1800000000000,1800003600000,3600,"","L0-1800,D1800-3600"]]}]}
```

- A row is start, end, offset from UTC in seconds, then the value; for sleep,
  activities and mindfulness the title and the stages (seconds since the start).
- `number` always grows. The server ignores a sheet with a lower number than the one
  it has, so an old package cannot bring back old values.
- Encrypted: 12 bytes nonce, the encrypted text, 16 bytes tag; the additional data is
  `meldgrove-health package 1`. The text is its zipped length (4 bytes), the zipped
  JSON, and zeros up to a multiple of 4096 bytes, which hides the exact amount.

`vectors/sealed.json` is an example. The database remembers which days changed and a
hash of what was sent, so values that were only read again are not sent again.

## When

- The phone sends after each reading: when the app is opened, and about every hour
  when there is a connection. What could not be sent waits for the next time.
- The server looks into the mailbox every minute and deletes what it has stored.
- The mailbox holds up to 5000 packages or 500 MB. If the server is off for longer,
  the phone waits and says so.
- A package the server cannot read goes to its folder `unreadable` and is tried again
  after a restart, because an update may help. So update the server before the app: it
  refuses packages with types it does not know (`vectors/types.json`).

## What others can see

- **Cloudflare:** when the phone sends, its address, and roughly how much.
- **Somebody with the link:** everything. It has the key.
- **Somebody with access to the server:** everything. The data is not encrypted there.
