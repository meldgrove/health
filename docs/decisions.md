# Decisions

- **Health Connect passes the data between the apps.** It is part of Android,
  works without Google Play, and other apps write to it already.
- **Android's own Health Connect interface, no library.** Google's library would
  add dependencies and an open service.
- **Weight, body fat and muscle come straight from openScale.** Health Connect has
  no field for muscle in percent. openScale gives its values as JSON in the
  column `values_json`; its older columns come back empty.
- **Weight and body measurements can be typed in.** A tape shows small changes better
  than the body fat most scales work out from weight, height and age. So waist is
  a main value and body fat and muscle are not: they stay under "Data".
- **One typed value per type and day.** Typing again replaces it, an empty field deletes
  it. So correcting needs no page of its own.
- **The journal asks for amounts and times, not for agreement.** Half a glass and a bottle of wine
  are not the same "yes". What can be counted has numbers, what only the person can judge
  has four levels, and the rest is yes or no. The answers are fixed, so they stay comparable.
- **"Last caffeine" instead of "caffeine after 14:00".** One answer fits every limit
  somebody may want to compare later.
- **No and not answered stay apart.** Nothing is chosen beforehand; "No to the other" is a
  tap of its own and leaves out what would be a guess.
- **The morning comes before the values.** Today waits with them until its four answers are saved or
  skipped, once a day and not before 4:00. The other pages stay open.
- **Three ratings: feeling, sleep and readiness.** Somebody can sleep well and still feel bad.
  The general one comes first, so that the others do not change it.
- **Everybody is asked whether something unusual disturbed the night,** every morning and before the
  values. Asked only after bad nights, people would explain away just those. Such a night
  keeps its values, scores and place in the charts, but counts on no side when two kinds of days
  are compared. Not answered is not unusual.
- **The journal has only questions of the app,** no own ones. The database and the server know
  a fixed list of types.
- **Left and right are separate types,** never averaged. One side is asked for at
  first, the right one, as in the NHANES manual.
- **Everything can be measured alone, without marking the skin.** So arm, thigh and hips
  are measured at their widest part and the waist at the navel. Medical manuals
  use places that are hard to find on yourself, so these values compare only with your own.
- **The profile asks only for what the app uses,** and everything can be left out. The age only
  suggests a highest heart rate (208 − 0.7 × age), because people of the same age differ by 10 and
  more. With a medicine that lowers the heart rate there is no suggestion.
- **Body fat from a tape is an estimate of its own,** never mixed with that of a scale. The Navy's
  formula is checked against many people and needs nothing but a tape. It measures the waist of men at the
  navel, like this app, but that of women at the narrowest place. So that is a type of its own, or old
  and new values would mix. It is only asked for if the profile says female.
- **What is worked out from several measurements needs them within 4 weeks,** the longest time
  between two that are asked for. Otherwise there is no value, and the app says what is missing.
- **Today reminds of a measurement only if it was made before.** No notifications,
  because they need a permission.
- **The body changes slowly,** so its newest value is shown with its date when there is
  none today, and its lines go on over days without a value. For what is measured
  with a tape, one value in the period before is enough to compare with.
- **An encrypted copy, off until it is turned on.** The app sends to a mailbox that
  cannot read anything, and the person's own server fetches from there. So the
  server needs no open port and may be off for a while.
  [How it works](sync.md).
- **One direction only.** The phone has the original, the server a copy. That needs
  no rules for conflicts.
- **The way back is a file,** made on the server and chosen in the app. The mailbox stays
  as it is, and nobody who gets into the server can change a phone. [How it works](sync.md#the-way-back).
- **The link has its own scheme** (`meldgrove-health:`), so no website ever sees the
  key in it. Any website or app can offer such a link, so the app asks first.
- **The app asks for the network on GrapheneOS.** There it is a permission, and an update
  that needs it for the first time starts without it. Unless an app declares that it
  knows this, GrapheneOS only lets it look as if there was no connection.
- **Android's own parts for sending:** `HttpURLConnection` and `JobScheduler`. Libraries
  would add code and permissions for little.
- **A device is a source of its own.** Somebody can wear a band and a chest strap that
  write through the same app. As one source they would overwrite each other's readings
  and add up their steps. Which source counts is worked out per type, because the
  best device for sleep need not be the best one for workouts. The person can put another
  one first under "Which source counts". It then counts on past days too, so a trend does not jump.
- **A manual entry in another app is a source too,** so it never looks measured.
- **A copy on the phone.** Health Connect can be set to delete old data and lets apps read
  only 30 days without a second permission. The copy also makes the screens fast.
  [How it is kept](storage.md).
- **The copy keeps what a source deletes.** The app can't tell cleaning up from
  correcting a mistake, and lost history can't be brought back. So wrong values are
  deleted in this app: a night, an activity or a measurement on the scale.
- **An import from Zepp or Apple Health is a source of its own and counts last.** It fills in the
  days before a move and hides nothing newer. It can be removed as a whole.
  [How Zepp is read](zepp.md), [how Apple Health is read](apple-health.md).
- **The app reads when it is opened,** and in the background only for the encrypted
  copy. Nothing is lost in between: Health Connect lists the changes since the last
  time.
- **A value is compared with the person's own usual range:**
  the 15th to 85th percentile of the last 60 days without today, from 7 values
  on. Only days of the same device count, because two never measure the same. So after a
  change there is no usual range for a week, and no change to the period before until
  both have enough values of the new one.
- **A color says whether a difference is mostly good or bad:** green or orange, such
  as for a higher or a lower HRV. Weight, body fat, body measurements, light
  sleep, skin temperature and the times of a night keep the color of normal text,
  because it depends on the person.
- **Three scores from 1 to 100, without a unit.** They have to rest on what is measured well
  and on studies, and to fit how the person feels. The last one the app checks itself, with the
  journal: from 90 mornings on it says whether the sleep score goes together with the rating of the
  sleep, and the recovery with the readiness (rank correlation of at least 0.3). A rating is
  never part of a score. One that does not hold up is changed or removed.
- **Recovery is HRV and resting heart rate, half each,** as distances from the person's own middle
  of the last 60 nights, turned into a share of nights. HRV counts as a logarithm, because
  it grows in ratios. Sleep is not in it, or one bad night would count twice.
- **The lowest part is the sleep score.** Weights would need a reason nobody has, and would let
  a long night hide a wrong time. At half of what is needed a part is 0. Sleep stages do not
  count: devices only estimate them.
- **How much sleep somebody needs differs,** so it can be set. After short nights it grows by the
  average that was missing in the last 7, one hour at most. Training does not raise it: studies
  find only small effects on the time asleep.
- **Undisturbed is 100 from 85 percent asleep on,** which the National Sleep Foundation calls good.
  Many bands miss short times awake, so only clearly broken nights lower it.
- **Effort is Banister's training impulse,** each minute weighted by the heart rate between resting
  and highest. Below 30 percent nothing counts. 100 points are a score of 63, so it never
  reaches an end. Days measured for less than two thirds are left out. Each day counts with the
  resting heart rate of that day and the 60 before it, or a fitter heart would change the past.
- **Effort misses strength training.** It needs how hard it felt, and training is not logged in this
  app. It may come from another app later.
- **The values of the night have a wider range,** the middle 90 percent. With five values at once,
  one is outside of 70 percent on most days. Only the side that goes with strain is marked, and
  only two or more together are pointed out.
- **The scores are only in the app,** not on the server's page yet, until they have proven themselves.
- **Today shows no past days.** They are one tap away.
- **Older values are read only when somebody looks at them.** The app reads the last two years, a year and the
  one before it, and the rest once a page needs it, until the app is closed. Effort is worked out only for the last
  6 months, because that reads every heart rate value.
- **Days that are over are also stored packed,** one row per type, day and source. Two years of heart rate are
  more than a million rows, and reading them took most of the time at the start. Averages per day would be
  smaller, but effort, zones and the values of the night need the readings. It takes about a tenth more space.
- **All years have a point per month and mark where the device changed.** They have no usual range and no
  change, because most of them come from more than one device. In a month with two devices the one with more days stands for it.
- **Four pages and "+" at the bottom.** Today is the look in the morning, Journal is what the person
  says, Insights is what the app finds out, Data is everything it has. What is set once is in the
  settings at the top, so that it takes no place below.
- **Steps and effort are compared with the same time of day,** or every morning would look
  like a day with too few. The time is that of the last reading, not of the clock,
  because a watch may not have passed on its steps yet.
  Days on which nothing was measured before that time are left out. The dashboard only
  shows what is usual for a whole day.
- **A value counts as missing** when it was there on more than 7 of the last 14
  days. Somebody who steps on the scale once a week is not told about it daily.
- **A sleep stage counts only if the source has ever reported it.** Otherwise a
  watch without REM would show 0 minutes.
- **Insights name no cause.** They put two kinds of nights next to each other, by what the journal
  or the devices tell about the day: 29 questions, and weekends, activities, high effort, short
  and late nights. What is high, short or late is the person's own middle, because a fixed value
  would fit few people.
- **Rather miss something than show what is not there.** 34 factors and six values make about 200
  comparisons, and one in twenty would look like something by chance. So a difference shows only
  with 10 nights on each side, if it is clear for all comparisons together (exact rank sum test,
  Holm, 5 percent), and if the older and the newer half of these nights agree. It looks at
  180 days. Where a side begins is chosen by the answers alone, never by the nights. Only nights of
  one source count.
- **Each night is compared with the four weeks around it.** Values move over the months, and so do
  habits. Compared as they are, most people would see something that is not there: in a simulation
  20 to 95 percent of them, now under 3. Nights that resemble the ones before them count for less.
  The screens show the values as they were measured.
- **Changes over months** are a trend of up to 26 weeks (Mann-Kendall, 2.5 percent for all values
  together), only of the newest device and from 12 weeks on.
- **The factor is the title of a finding,** and the largest difference comes first: where the two
  kinds of nights overlap least. Values that differ on the same days are one finding.
- **The table of all comparisons also names what is not clear** and what still needs nights. An
  empty result is one too. No single night is explained.
- **Asking a question only looks up a comparison.** All are made anyway, so asking often does not
  find more by chance.
- **Marked days stand on the morning after,** where the values of that night are.
- **The tiles and the kept questions stay on the phone** and are not part of the encrypted copy.
- **"Not allowed", "nothing yet" and "failed" stay apart,** and a missing value is
  never shown as 0. In the trend of what is measured every day, days without a value are grey,
  and a comparison names the lowest and the highest day: an empty place or the left end of a
  scale looks like 0 otherwise.
- **A night without a minute of sleep is no night.** Some devices write one when somebody only
  lay awake. As 0 minutes it would pull down averages and the sleep score.
- **A night belongs to the day it ends.** Sessions less than 90 minutes apart are
  one night, because some devices end a session when somebody gets up. The longest
  one per day counts; time awake does not. Time that two sessions share counts once.
- **A night has two time zones if the clocks changed or somebody travelled.** Falling asleep
  and waking are on the clock of their own moment.
- **RMSSD and SDNN are two metrics.** Both are called HRV and counted in
  milliseconds, but their numbers can't be compared. Each has its own type in the
  database, its own usual range and its own trend.
- **Breathing rate, blood oxygen, skin temperature and HRV count only while asleep.** Some
  devices measure all day, and movement and warm rooms change the values. A source that
  has fewer than four readings in every night sums it up instead, and may write that at any
  time: its value counts as it is.
- **The average heart rate of a day is over time.** Devices measure every second during a workout,
  but only every one to ten minutes otherwise.
  Averaged per reading, an hour of sport would outweigh the day. Days measured for less than two
  thirds are left out.
- **Averages of a workout are over time too,** not over its readings.
- **Skin temperature is a difference:** the night's average minus the median of
  the 60 nights before, from 7 nights on. The temperature itself depends on the
  device and how it is worn. Sources that send only differences without the
  temperature they start from are left out.
- **Blood pressure is always two numbers,** and every reading of the source
  shown is listed. A day with several readings is averaged in the trend only.
- **New metrics stay hidden until their first value,** so nobody looks at rows for
  devices they don't have.
- **A workout recorded by several devices is one entry.** A rower knows the distance, a
  chest strap the heart rate. So each kind of value comes from the device that is best at
  it, which is named, and never from two at once. The other recordings stay and can be shown.
- **The active time of a day covers all workouts,** whoever recorded them. Time that two of
  them share counts once.
- **Workout details come only from apps that recorded the workout,** and every
  device behind a value is named. Another app may have counted other steps or meters. A total and its parts are not
  added up, and time that two records share counts once. If the distance was measured for less than two thirds of
  the workout, the pace is over that time only, and the app says so. Average power counts breaks that the device reports as 0; average cadence leaves them out,
  as sports devices do.
- **The kinds of activity are those of Health Connect,** all 60, because nothing else can
  arrive. Apple Health knows more, such as pickleball. If the source gives an activity a
  title, that is shown instead. Indoors and outdoors have their own names where
  Health Connect tells them apart, but count the same way.
- **The type of an activity can be chosen where its source does not know it:** any type if it
  gives none, as Gadgetbridge does for "Unknown activity", and the kind of strength
  training, because sources only know that and weightlifting. The choice is stored as a value of this app beside
  what the source says, so it can be taken back and reading again does not change it.
- **Heart rate zones** start at 60, 70, 80 and 90 percent of the highest heart
  rate, which is 190 until it is changed.
- **The app needs a privacy page for Health Connect** (`VIEW_PERMISSION_USAGE` in
  the manifest). Without it Android refuses the permission request without a
  message.
- **After two refusals the app opens its own settings page,** because Android no
  longer shows the question. Health Connect's page for a single app is closed to
  normal apps.
- **Android 16 or newer.** Older versions would need code and tests that nobody
  uses.
- **A font of its own,** cut down to 70 KB, because the look rests on large numbers.
- **Compose without Material.** The app draws its few parts itself, which keeps it
  small.
- **`core` has no Android code,** so its tests run on any machine.
