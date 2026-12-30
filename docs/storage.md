# Storage

A SQLite database in the app's private storage. The code is
[`Store.kt`](../app/src/main/kotlin/io/github/meldgrove/health/Store.kt).

## Rules

- Every value keeps its **source**: the package name of the app that wrote it.
  Values from two sources stay side by side and are never added up.
- Reading the same data twice changes nothing.
- A missing value has no row. A zero that means "not measured" is not stored.
- Times are UTC in milliseconds, with the offset of that moment, so a value stays
  on its day after a trip.

## Tables

| Table | One row is |
| --- | --- |
| `source` | an app that wrote data |
| `record` | a record with the id its app gave it, for changes and deletions |
| `sample` | one number at one time: steps, heart rate, resting heart rate, HRV, weight, body fat, muscle |
| `session` | something with a beginning and an end: sleep with its stages, or an activity |
| `progress` | where reading goes on for one type, and what went wrong last time |
| `waiting` | a day of one type and source that changed since it was last sent; triggers fill it |
| `sent` | a hash of what was last sent for such a day |

`waiting` and `sent` belong to the [encrypted copy](sync.md).

- **Heart rate** is stored per reading, not per record. Gadgetbridge writes many
  readings into one record without a stable id. If it groups them differently next
  time, the readings still have the same times. When such a record is deleted, the
  time it covered is read again, because another record may hold the same readings.
- **Sleep** goes by record id, because Gadgetbridge moves the start and end of a
  night when later data arrives and keeps the id.

## Which source is shown

One source per type and day: openScale first, then Gadgetbridge, then the others
by name.

## Reading

- **Health Connect:** everything once, then only changes, with one token per type.
  A token expires after 30 days without use; then everything is read again. The
  same happens when access to past data is allowed later.
  In a list of changes, deletions come first: a record that was deleted and written
  again under its id is in both lists.
- **openScale:** reports no changes, so its list is read in full each time and
  replaces the stored one. An empty list replaces nothing: openScale also answers
  with an empty list when it fails.
