# Import from Apple Health

An iPhone can export everything in its app Health. This app reads the ZIP as it is, on the phone
and without a server. The code is
[`Apple.kt`](../core/src/main/kotlin/io/github/meldgrove/health/core/Apple.kt). Apple does not
document the format; what is said here was checked against a real export of iOS 26.

Each app or device in the export is a source of its own, such as `apple-health/Apple Watch`, because
a watch and a phone count the same steps. They count after all other sources: first a watch, then the
rest. What was typed in there is the source `apple-health//manual`.

Importing a file again changes nothing. A newer export replaces the same days of an older one, and an older one
replaces nothing: the file says when it was made.

## The export

A ZIP without a password. The file that counts is the XML file whose name does not end in `_cda.xml`;
the name depends on the language of the phone. Unpacked it can have several GB, so it is read as a
stream. Apple's description of the format at its top is at times faulty, so it is skipped.

| In the export | Becomes |
| --- | --- |
| `HeartRate`, `RestingHeartRate`, `RespiratoryRate`, `OxygenSaturation`, `VO2Max` | the same |
| `HeartRateVariabilitySDNN` | HRV (SDNN), never mixed with HRV (RMSSD) |
| `AppleSleepingWristTemperature` | skin temperature, at the middle of its night |
| `StepCount` | steps |
| `BodyMass`, `BodyFatPercentage`, `BloodPressureSystolic`, `BloodPressureDiastolic` | weight, body fat, blood pressure |
| `SleepAnalysis` | sleep with its stages |
| `MindfulSession` | mindfulness |
| `Workout` | activity with its distance, active calories and elevation gained |

Everything else is left out, such as noise, hours standing, routes, ECGs and the medical file.

- **Time in bed is no sleep.** An iPhone alone only knows `InBed`. Such nights stay missing.
- **Sleep** comes as single stretches. Those without a gap of more than a second become one session. Where an app gives the
  whole night and its parts, the parts count.
- **Time zone:** all times have the offset of the moment of the export, also those in winter. The moment is right;
  for the time on the clock the time zone of the phone is used, and for sleep the one Apple noted.
- **Activities:** some apps have kept the start of an earlier one for the next ones, which then seem to last
  for days. Such an activity begins as long before its end as it lasted. Of two that still have the
  same source and start the longer one counts.
- **Kinds of activity** that Health has no type for keep their name, such as "Core training".
- Of two values of one type and source that begin at the same time the longer one counts, which holds the other.
