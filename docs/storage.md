# Storage

A SQLite database in the app's private storage. The code is
[`Store.kt`](../app/src/main/kotlin/io/github/meldgrove/health/Store.kt).

## Rules

- Every value keeps its **source**: the package name of the app that wrote it, and
  the device behind it if the app names one, such as
  `nodomain.freeyourgadget.gadgetbridge/Amazfit Helio Strap`.
  [`Source.kt`](../core/src/main/kotlin/io/github/meldgrove/health/core/Source.kt) has the
  whole form. Values from two sources stay side by side and are never added up, even if one app wrote both.
- Reading the same data twice changes nothing.
- What a source deletes stays here. Only the person deletes values, in the app, and
  then they stay away even if the source still has them.
- A missing value has no row. A zero that means "not measured" is not stored.
- Times are UTC in milliseconds, with the offset of that moment, so a value stays
  on its day after a trip. A night also has the offset at its start if that was another one.

## Tables

| Table | One row is |
| --- | --- |
| `source` | an app that wrote data, or one of its devices; for openScale also whose measurements these are |
| `record` | a record with the id its app gave it, its state: there, deleted by its source, or deleted in this app, and its version, if the source counts them |
| `sample` | one number at one time, or for a stretch of time. The types and their units are in [`Data.kt`](../core/src/main/kotlin/io/github/meldgrove/health/core/Data.kt) |
| `session` | something with a beginning and an end: sleep with its stages, an activity, or mindfulness |
| `progress` | where reading goes on for one type, and what went wrong last time; also that the activities were read again after more kinds were added |
| `packed` | the readings of one type, day and source together, a second time, for the types with many of them such as heart rate |
| `packed_until` | the first day of a type that is not packed yet |
| `waiting` | a day of one type and source that changed since it was last sent; triggers fill it |
| `sent` | a hash of what was last sent for such a day |

`waiting` and `sent` belong to the [encrypted copy](sync.md).

- **Packed days** are only there to be read fast, and say exactly the same as `sample`, which
  counts. Days before today are packed after the screens have their values. When a value of a packed day is
  added or deleted, a trigger removes the packed days from there on, so what is deleted is gone in both. Then the
  single values are read until the days are packed again. Whoever writes to `sample` needs nothing else for that.
- **Heart rate** is stored per reading, not per record. Gadgetbridge writes many
  readings into one record without a stable id. If it groups them differently next
  time, the readings still have the same times. The same goes for skin temperature,
  speed, power and cadence.
- **Blood pressure** is two samples with the same time and source.
- **The kind of an activity** is a sample too, because its title can be in any
  language.
  The kind the person chose is a sample with the source of typed values. It counts for the
  activity that starts at the same time, and goes when the last recording of it is
  deleted in the app.
- **Sleep** goes by record id, because Gadgetbridge moves the start and end of a
  night when later data arrives and keeps the id.
- **Corrections:** some apps correct a night, steps or a distance by deleting the record and
  writing a new one. So a record its source has deleted goes when another one of the
  same source and type covers some of the same time. Otherwise both would count.
- **Deleted in this app:** the record stays without its values, so that reading it
  again does not bring them back.
- **openScale** has one measurement per person and time. The time is the id here,
  because openScale's own numbers start again when it is reset. If somebody changes
  the time of a measurement there, the old one stays and can be deleted here. openScale names no
  time zone, so a measurement keeps the one the phone had when it was read first.
- **Restored from the [encrypted copy](sync.md#the-way-back):** the server does not know the ids of
  records. So these get names that begin with `restored`, and the state "deleted by its source".
  When the source has delivered all of the same time again, its records take their place.
- **Typed values** have the source `io.github.meldgrove.health` and one record per type and
  day, named after both. A day in the past gets its noon. Deleting one leaves nothing
  behind, because nothing could bring it back.
- **Answers in the journal** are typed values too. "No" is a 0, and what was not answered has no
  row. The three ratings and what disturbed the night are stored on their morning, everything else on the day it is about. What the
  numbers stand for is in [`Journal.kt`](../core/src/main/kotlin/io/github/meldgrove/health/core/Journal.kt).
- **Another person in openScale:** the measurements until then are put aside as the
  source `com.health.openscale#<number> <name>`, which no screen shows. They come back
  when that person is chosen again. Somebody with the same name as before, or
  else the same number, is the same person, for example after a reset.

## Which source is shown

One source per type and day: what was typed first, then openScale, then the source
with values of this type on the most of the last 90 days. What the person puts first for
a type under "Which source counts" comes before openScale and the rest.

**Activities are the exception.** Sessions of different sources that share at least half of
the longer one are recordings of the same workout and one entry. The recording with
the most kinds of values besides heart rate leads: its title, time and values count. The
other recordings only add kinds of values it does not have. Each can be looked at alone
and deleted alone.

The heart rate of an activity comes from a chest strap, otherwise from
the source with the most readings during it. A source that covers less than half of the
time another one covers does not count. A recording looked at alone shows its own. What no
recording has comes from another device of the same app.

## Reading

- **Health Connect:** everything once, then only changes, with one token per type.
  A token expires after 30 days without use; then everything is read again. The
  same happens when access to past data is allowed later, and once after the update that
  brought the devices. A record keeps its id then and moves to its device. What Health
  Connect no longer has stays under the app alone.
  In a list of changes, deletions come first: a record that was deleted and written
  again under its id is in both lists.
- **openScale:** reports no changes, so its list is read in full each time.
  What is missing from it stays here.
