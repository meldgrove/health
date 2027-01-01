# Import from Zepp

Years of data stay in a Zepp account when somebody moves to Gadgetbridge. The app takes
them from files the person picks. The code is
[`Zepp.kt`](../core/src/main/kotlin/io/github/meldgrove/health/core/Zepp.kt); what is said here about
time was checked against a real account with a strap that Gadgetbridge had read too.

Everything gets the source `zepp-export`. It counts last, because it only fills in what the
other sources do not have, and its last day ends when it was made. Importing a file again
changes nothing; a newer export adds what is new, and an older one replaces nothing of a newer
one: the ZIP says when its files were made.

## The export

A ZIP with the AES encryption of WinZip, one folder per table with one CSV file, UTF-8, with a
header row.

| Table | Gives | Columns used |
| --- | --- | --- |
| `HEARTRATE_AUTO` | heart rate per minute | date, time, heartRate |
| `ACTIVITY_MINUTE` | steps per minute | date, time, steps |
| `SLEEP` | nights | date, start, stop, and the sums of the stages |
| `SLEEP_MINUTE` | the stages of each minute | date, time, stage |
| `BODY` | weight | time, weight |

- `SLEEP` and `BODY` give times in UTC. The minute tables count from midnight where the person
  lived, without saying where that was, so the time zone of the phone is used. They count on
  when the clocks change: a day on which they go back has a `24:59`.
- `SLEEP_MINUTE` carries the date after the real one. Each night is checked: stages that do not add
  up to the sums in `SLEEP` are left out, and the night is stored without stages.
- `SLEEP.naps` holds a few seconds each, which are no naps. They are left out.
- The workouts in `SPORT` have only a number for their kind, which nobody explains. They are left out.

## HRV and resting heart rate

They are not in the export. Whoever gets them from their account as JSON can import that file the same way:
`streams["readiness/watch_score"].items[].value` with `timestamp` (midnight), `timestampUpdate`,
`timezoneId`, `sleepHRV` (RMSSD in ms) and `sleepRHR` (bpm). A day can be listed several times; the newest
counts.

Gadgetbridge delivers the same HRV: both gave the same value for every shared minute. So the
two can be drawn as one line.
