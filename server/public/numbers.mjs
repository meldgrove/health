// What the numbers mean: the same rules as core/ has for the app, checked
// against the same ../../vectors/numbers.json. Days are counted since 1970.
export const MINUTE = 60_000
export const HOUR = 60 * MINUTE
export const DAY = 24 * HOUR

/** What the person typed into the app. */
export const TYPED = "io.github.meldgrove.health"
const OPEN_SCALE = "com.health.openscale"
const GADGETBRIDGE = "nodomain.freeyourgadget.gadgetbridge"
/** Files from a Zepp account. */
export const ZEPP = "zepp-export"
/** From the export of Apple Health: "apple-health/Apple Watch". */
export const APPLE = "apple-health"

/** The types of activity the person can choose in the app, by the number a "sport" has. */
export const CHOSEN_SPORTS = {
  2: "Strength training", 62: "Bodybuilding", 63: "Powerlifting", 14: "Weightlifting", 64: "Functional training", 33: "American football",
  34: "Australian football", 44: "Badminton", 35: "Baseball", 29: "Basketball", 20: "Boot camp", 47: "Boxing", 19: "Calisthenics", 37: "Cricket",
  5: "Cycling", 25: "Dancing", 16: "Elliptical", 21: "Exercise class", 49: "Fencing", 41: "Frisbee", 60: "Golf", 26: "Guided breathing",
  23: "Gymnastics", 31: "Handball", 6: "Hiking", 38: "Ice hockey", 57: "Ice skating", 11: "Indoor cycling", 15: "Interval training (HIIT)",
  48: "Martial arts", 13: "Open water swimming", 50: "Paddling", 61: "Paragliding", 24: "Pilates", 12: "Pool swimming", 46: "Racquetball",
  59: "Rock climbing", 39: "Roller hockey", 1: "Rowing", 9: "Rowing machine", 32: "Rugby", 4: "Running", 51: "Sailing", 53: "Scuba diving",
  58: "Skating", 54: "Skiing", 55: "Snowboarding", 56: "Snowshoeing", 28: "Soccer", 36: "Softball", 45: "Squash", 17: "Stair climbing",
  18: "Stair machine", 22: "Stretching", 52: "Surfing", 43: "Table tennis", 42: "Tennis", 10: "Treadmill", 30: "Volleyball", 3: "Walking",
  40: "Water polo", 27: "Wheelchair", 8: "Yoga"
}

// A source is an app, or an app with the device behind it: "app", "app/Amazfit Helio Strap",
// "app/Polar H10/strap" for a chest strap, "app//manual" for what was typed in there.
export const appOf = (source) => source.split("/")[0]
const isChestStrap = (source) => source.split("/")[2] === "strap"
const isManual = (source) => source.split("/")[2] === "manual"

export const rank = (source) => source === TYPED ? "0" : source.startsWith(OPEN_SCALE) ? `1${source}` : appOf(source) === GADGETBRIDGE ? `2${source}` : source === ZEPP ? "4"
  // A watch is worn all day, a phone often lies on the table.
  : appOf(source) === APPLE ? `${source.includes("Watch") ? 5 : 6}${source}` : `3${source}`
const byRank = (a, b) => (rank(a) < rank(b) ? -1 : rank(a) > rank(b) ? 1 : 0)
/** Which source counts first. list: the order the phone sent for this type. */
export const inOrder = (list = []) => {
  const place = (source) => source === TYPED ? -1 : list.includes(source) ? list.indexOf(source) : list.length
  return (a, b) => place(a) - place(b) || byRank(a, b)
}
export const bestSource = (sources, by = byRank) => [...sources].sort(by)[0]

/**
 * Whose heart rate an activity shows: a chest strap's, otherwise that with the most readings,
 * if it covers at least half of the minutes the best one covers. readings: Map of source to [time, value].
 */
export function heartRateSource(readings, recorder) {
  const minutes = new Map([...readings].map(([source, own]) => [source, new Set(own.map((r) => Math.floor(r[0] / MINUTE))).size]))
  const most = Math.max(...minutes.values())
  return [...readings.keys()].filter((source) => minutes.get(source) * 2 >= most).sort((a, b) =>
    isChestStrap(b) - isChestStrap(a) || readings.get(b).length - readings.get(a).length || (b === recorder) - (a === recorder) || byRank(a, b))[0]
}

/** The same for a recording shown alone: its own, or that of another device of its app, but not of one of the others. */
export const ownHeartRateSource = (readings, recorder, others) => readings.has(recorder) ? recorder
  : heartRateSource(new Map([...readings].filter(([source]) => appOf(source) === appOf(recorder) && !others.includes(source))), recorder)

/** The kinds of value besides heart rate that make a recording a good one, with their types. */
export const DETAILS = {
  distance: ["distance", "speed"], power: ["power"], cadence: ["cycling_cadence", "step_cadence"], elevation: ["elevation_gained"], calories: ["active_calories", "total_calories"]
}

/**
 * Several devices can record the same workout. Sessions of different sources are one if they
 * share at least half of the longer one, each with each other. Newest first. In a workout the
 * first recording is the one with the most kinds of details; a manual entry comes last.
 */
export function workouts(sessions, details) {
  const shared = (a, b) => Math.min(a.end, b.end) - Math.max(a.start, b.start)
  const same = (a, b) => shared(a, b) > 0 && shared(a, b) * 2 >= Math.max(a.end - a.start, b.end - b.start)
  const done = []
  let open = []
  for (const session of [...sessions].sort((a, b) => a.start - b.start || byRank(a.source, b.source) || a.end - b.end)) {
    const over = (group) => group.every((s) => s.end <= session.start)
    done.push(...open.filter(over))
    open = open.filter((group) => !over(group))
    let best = null
    for (const group of open) if (group.every((s) => s.source !== session.source && same(s, session)) && (!best || shared(group[0], session) > shared(best[0], session))) best = group
    if (best) best.push(session)
    else open.push([session])
  }
  return [...done, ...open].map((group) => {
    if (group.length === 1) return group
    const kinds = new Map(group.map((s) => [s, details(s)]))
    return group.sort((a, b) => isManual(a.source) - isManual(b.source) || kinds.get(b) - kinds.get(a) || byRank(a.source, b.source))
  }).sort((a, b) => b[0].end - a[0].end)
}

/**
 * What the person said about an activity belongs to one that starts at the same time. If several
 * do, it is the one that ends closest to the end it had then: a source may correct the end.
 */
export const meant = (end, ends) => ends.toSorted((a, b) => Math.abs(a - end) - Math.abs(b - end) || a - b)[0]

export const dayOf = (time, offset) => Math.floor((time / 1000 + offset) / 86_400)

/** So many days the numbers of one tape value may lie apart. */
const APART = 28

/**
 * What is worked out from the height and a tape: every day on which one of the parts was measured gets
 * a value, with the newest of the others. parts: for each the [day, value, source] of its days.
 */
function fromTape(parts, value) {
  const maps = parts.map((rows) => new Map(rows.map((row) => [row[0], row])))
  return [...new Set(maps.flatMap((m) => [...m.keys()]))].sort((a, b) => a - b).flatMap((day) => {
    const found = maps.map((m) => Array.from({ length: APART + 1 }, (_, ago) => m.get(day - ago)).find(Boolean))
    const result = found.every(Boolean) ? value(...found.map((row) => row[1])) : null
    return result === null ? [] : [[day, result, found[0][2]]]
  })
}

export const waistToHeight = ({ height }, { waist }) => height ? fromTape([waist], (w) => w / height) : []

/** In percent: the formulas of the US Navy (Hodgdon and Beckett 1984). Nothing without height and sex, or if the numbers can't belong to one person. */
export function bodyFatEstimate({ sex, height }, { waist, narrow_waist, hips, neck }) {
  const of = (base, forGirth, girth, forHeight) => {
    const fat = girth > 0 ? 495 / (base - forGirth * Math.log10(girth) + forHeight * Math.log10(height)) - 450 : 0
    return fat >= 2 && fat <= 70 ? fat : null
  }
  if (!height) return []
  if (sex === "male") return fromTape([waist, neck], (w, n) => of(1.0324, 0.19077, w - n, 0.15456))
  if (sex === "female") return fromTape([narrow_waist, hips, neck], (w, h, n) => of(1.29579, 0.35004, w + h - n, 0.221))
  return []
}

/** "L0-1800,D1800-3600", in seconds from the start. */
export function decodeStages(text, start) {
  return text.split(",").filter(Boolean).map((part) => {
    const [from, to] = part.slice(1).split("-").map(Number)
    return { kind: part[0], start: start + from * 1000, end: start + to * 1000 }
  }).filter((stage) => "ARLDSW".includes(stage.kind))
}

/** W: so long awake, but the source does not say when. */
export const total = (night, kind) => night.stages.reduce((sum, s) => sum + (s.kind === kind ? s.end - s.start : 0), 0) + (kind === "A" ? night.awakeSometime : 0)

const GAP = 90 * MINUTE

// Which of two sessions counts where they overlap. The last four only so that it is always the same one.
const asText = (s) => s.stages.map((stage) => `${stage.kind}${(stage.start - s.start) / 1000}-${(stage.end - s.start) / 1000}`).join()
const byFirst = (a, b) => a.start - b.start || b.end - a.end || b.stages.length - a.stages.length || (asText(a) < asText(b) ? -1 : asText(a) > asText(b) ? 1 : 0) ||
  a.offset - b.offset || (a.startOffset ?? a.offset) - (b.startOffset ?? b.offset)

/**
 * What a night is made of its sessions: { source, start, end, offset, startOffset, stages }. Of the time
 * that two of them share the one that began first counts. sleep: all but the time awake.
 */
function toNight(unsorted) {
  const sessions = unsorted.toSorted(byFirst), last = sessions.reduce((a, b) => (b.end > a.end ? b : a)), [first] = sessions
  const stages = [], sleep = []
  let until = -Infinity, awakeSometime = 0
  for (const s of sessions) {
    let from = Math.max(s.start, until)
    if (s.end <= from) continue
    until = s.end
    const own = s.stages.map((stage) => ({ ...stage, start: Math.max(stage.start, from) })).filter((stage) => stage.end > stage.start).sort((a, b) => a.start - b.start)
    awakeSometime += own.reduce((sum, stage) => sum + (stage.kind === "W" ? stage.end - stage.start : 0), 0)
    stages.push(...own.filter((stage) => stage.kind !== "W"))
    for (const awake of own) if (awake.kind === "A" && awake.start < s.end) {
      if (awake.start > from) sleep.push([from, awake.start])
      from = Math.max(from, awake.end)
    }
    if (s.end > from) sleep.push([from, s.end])
  }
  return {
    source: first.source, start: first.start, end: last.end, offset: last.offset, startOffset: first.startOffset ?? first.offset, day: dayOf(last.end, last.offset),
    stages, sleep, awakeSometime, asleep: sleep.reduce((sum, [start, end]) => sum + end - start, 0) - awakeSometime, parts: sessions.map((s) => [s.start, s.end + 1]), whole: [[first.start, last.end + 1]]
  }
}

/** The time zone at a time of the night. Between its ends this computer knows when the clocks were changed, if it was there. */
export function offsetAt(night, time) {
  if (night.startOffset === night.offset || time >= night.end) return night.offset
  if (time <= night.start) return night.startOffset
  const here = (at) => -new Date(at).getTimezoneOffset() * 60
  return here(night.start) === night.startOffset && here(night.end) === night.offset ? here(time) : time - night.start < night.end - time ? night.startOffset : night.offset
}

/** The lowest of some readings while asleep. readings: [time, value]. */
export const lowest = (night, readings) => readings.filter(([time]) => night.sleep.some(([start, end]) => time >= start && time < end)).reduce((a, b) => (a && a[1] <= b[1] ? a : b), null)

/**
 * The values of each night of something that may be measured all day. asleep: [day, average while asleep, source].
 * inNight: from its start to its end, with the number of readings. whole: as if the source sums it up. A source that measures often counts only while
 * asleep. One that sums up a night in a single value may write it at any time.
 */
export function nightly(asleep, inNight, whole) {
  const often = new Set(inNight.filter((v) => v[3] >= 4).map((v) => v[2]))
  return [...asleep.filter((v) => often.has(v[2])).map((v) => v.slice(0, 3)), ...whole.filter((v) => !often.has(v[2])).map((v) => v.slice(0, 3))]
}

/** One night per day: the longest one of the best source. One without a minute of sleep is none. */
export function nights(sessions, by) {
  const bySource = Map.groupBy(sessions, (s) => s.source)
  const all = []
  for (const own of bySource.values()) {
    let until = -Infinity
    for (const s of own.toSorted((a, b) => a.start - b.start)) {
      if (s.start - until < GAP) all.at(-1).push(s); else all.push([s])
      until = s.start - until < GAP ? Math.max(until, s.end) : s.end
    }
  }
  const result = new Map()
  for (const [day, same] of Map.groupBy(all.map(toNight).filter((n) => n.asleep >= MINUTE), (n) => n.day)) {
    const best = bestSource(same.map((n) => n.source), by)
    result.set(day, same.filter((n) => n.source === best).reduce((a, b) => (b.asleep > a.asleep ? b : a)))
  }
  return result
}

/** One source per day. values: [day, value, source]. */
export const pickSource = (values, by) => [...Map.groupBy(values, (v) => v[0]).values()].map((same) => {
  const best = bestSource(same.map((v) => v[2]), by)
  return same.find((v) => v[2] === best)
}).sort((a, b) => a[0] - b[0])

/** The time of all sessions by the day on which they begin, per source. Time that two of them share counts once. */
export const timePerDay = (sessions) => [...Map.groupBy(sessions, (s) => s.source)].flatMap(([source, own]) => {
  const days = new Map()
  let until = -Infinity
  for (const s of own.toSorted((a, b) => a.start - b.start)) {
    const time = s.end - Math.max(s.start, until), day = dayOf(s.start, s.offset)
    if (time <= 0) continue
    until = s.end
    days.set(day, (days.get(day) ?? 0) + time)
  }
  return [...days].map(([day, time]) => [day, time, source])
})

const DAYS = 60, ENOUGH = 7

/**
 * How far each day is from what was usual before it: the median of the 60 days before. Days
 * with fewer than 7 values before them are left out. Per source, because two devices never
 * measure the same skin.
 */
export const againstUsual = (values) => [...Map.groupBy(values, (v) => v[2]).values()].flatMap((own) => own.flatMap(([day, value, source]) => {
  const before = own.filter((v) => v[0] < day && v[0] >= day - DAYS).map((v) => v[1]).sort((a, b) => a - b)
  return before.length < ENOUGH ? [] : [[day, value - (before[(before.length - 1) >> 1] + before[before.length >> 1]) / 2, source]]
}))

/** All blood pressure readings of one source per day. readings: { source, time, offset, upper, lower }. */
export const pickPressure = (readings, by) => [...Map.groupBy(readings, (r) => dayOf(r.time, r.offset)).values()].flatMap((same) => {
  const best = bestSource(same.map((r) => r.source), by)
  return same.filter((r) => r.source === best)
})

/**
 * The range of most days: 15th to 85th percentile of the 60 days before. values: Map of day to number. With sources, a Map too,
 * only days count that the device of today measured, or of the newest day before it: two never measure the same.
 */
export function usual(values, today, sources) {
  const source = sources && Array.from({ length: DAYS + 1 }, (_, ago) => sources.get(today - ago)).find(Boolean)
  const sorted = [...values].filter(([day]) => day < today && day >= today - DAYS && sources?.get(day) === source).map(([, v]) => v).sort((a, b) => a - b)
  if (sorted.length < ENOUGH) return null
  const at = (share) => sorted[Math.trunc((sorted.length - 1) * share)]
  return { low: at(0.15), high: at(0.85), min: sorted[0], max: sorted.at(-1) }
}

export const PERIODS = {
  month: { title: "4 weeks", days: 28, step: 1, before: "4 weeks before" },
  quarter: { title: "3 months", days: 91, step: 1, before: "3 months before" },
  year: { title: "1 year", days: 364, step: 7, before: "year before" },
  // From the first value on, so it has no length and nothing before it.
  all: { title: "All", days: 0, step: 0 }
}

/** The end of the period before this one, or of the first one that is full. */
export const earlier = (period, end, first) => Math.min(end, Math.max(end - period.days, first + period.days - 1))
export const later = (period, end, today) => Math.min(end + period.days, today)

/** The first day of the month so many months after that of a day. */
const monthOf = (day, after = 0) => { const date = new Date(day * DAY); return Date.UTC(date.getUTCFullYear(), date.getUTCMonth() + after, 1) / DAY }

/**
 * running: a sum that still grows, such as steps. Today is then shown but not averaged. end: the last day of the period.
 * enough: compared only when this period and the one before have so many values, with sources (a Map of day to device) from the newest one.
 * devices: the points from which on another device measured. Only all years tell, which have a point per month.
 */
export function trend(values, period, today, running = false, enough = Math.trunc(period.days / 4), sources, end = today) {
  const whole = running ? new Map([...values].filter(([day]) => day !== today)) : values
  const average = (from, to, of = whole) => {
    let sum = 0, count = 0
    for (let day = from; day <= to; day++) if (of.has(day)) { sum += of.get(day); count++ }
    return count ? sum / count : null
  }
  const points = []
  if (period === PERIODS.all) {
    // Two months at least, or there would be no line.
    const first = Math.min(monthOf([...whole.keys()].filter((day) => day <= today).reduce((a, b) => Math.min(a, b), today)), monthOf(today, -1))
    const devices = []
    let device
    for (let from = first; from <= today; from = monthOf(from, 1)) {
      const to = Math.min(monthOf(from, 1) - 1, today), count = new Map()
      for (let day = from; day <= to; day++) if (whole.has(day) && sources?.has(day)) count.set(sources.get(day), (count.get(sources.get(day)) ?? 0) + 1)
      // Two devices can take turns, so the one with the most days stands for a month.
      const [most] = [...count].sort((a, b) => b[1] - a[1] || (a[0] < b[0] ? -1 : 1))
      if (most && device && most[0] !== device) devices.push(points.length)
      device = most?.[0] ?? device
      points.push({ from, to, value: average(from, to) })
    }
    return { points, average: average(first, today), change: null, devices }
  }
  for (let i = period.days / period.step - 1; i >= 0; i--) {
    const to = end - i * period.step
    const from = to - period.step + 1
    points.push({ from, to, value: average(from, to, from === to ? values : whole) })
  }
  const start = points[0].from
  const source = sources?.get(Math.max(...[...sources.keys()].filter((day) => day <= end)))
  const alike = new Map([...whole].filter(([day]) => sources?.get(day) === source))
  const side = (from, to) => [...alike.keys()].filter((day) => day >= from && day <= to).length >= enough ? average(from, to, alike) : null
  const now = side(start, end), before = side(start - period.days, start - 1)
  return { points, average: average(start, end), change: now !== null && before !== null ? now - before : null, devices: [] }
}

/** The stretches of points without a value, as first and last index. */
export function gaps(points) {
  const all = []
  points.forEach(({ value }, i) => { if (value === null) { if (all.at(-1)?.[1] === i - 1) all.at(-1)[1] = i; else all.push([i, i]) } })
  return all
}

/** Rows and strides come every few seconds, so a longer pause is a rest. */
export const REST = MINUTE / 6

const NEAR = 5

/** The middle one of the times between two readings, for the readings from one to another. readings: [time, value]. */
function middleDistance(readings, from, to) {
  const near = []
  for (let j = Math.max(from, 0); j <= to && j < readings.length - 1; j++) near.push(readings[j + 1][0] - readings[j][0])
  return near.sort((a, b) => a - b)[(near.length - 1) >> 1] ?? 0
}

/**
 * The usual time between two readings next to the one after the reading i: the middle of the five
 * before it or after it, whichever is longer, because a device that measures every ten minutes may
 * do so every second during a workout. Or the time between three readings next to it at regular
 * distances, where a device has just begun to measure more rarely. An hour at most. Of only two
 * readings it is the time between them, and of a single one a minute.
 */
const usualDistance = (readings, i) => Math.min(Math.max(middleDistance(readings, i - NEAR, i - 1), middleDistance(readings, i + 1, i + NEAR), regularDistance(readings, i)) || (readings[i + 1]?.[0] - readings[i][0]) || MINUTE, HOUR)

function regularDistance(readings, i) {
  let longest = 0
  for (let j = Math.max(i - 2, 0); j <= i && j + 2 < readings.length; j++) {
    const one = readings[j + 1][0] - readings[j][0], two = readings[j + 2][0] - readings[j + 1][0]
    if (10 * Math.min(one, two) >= 9 * Math.max(one, two)) longest = Math.max(longest, one, two)
  }
  return longest
}

/** Whether a device measures more rarely from the reading i on: the last one of a workout says nothing about the rest after it. */
const slowsDown = (readings, i, distance) => i > 0 && distance > 2 * Math.max(middleDistance(readings, i - NEAR, i - 1), readings[i][0] - readings[i - 1][0])

const isGap = (readings, i, distance) => distance > 2 * usualDistance(readings, i) || slowsDown(readings, i, distance)

/**
 * How long each reading counts: until the next one, or until end. Before a gap, and at the end
 * without an end, it counts as long as the one before it did. Nothing shorter than shortest is a gap.
 */
export function lengths(readings, end = Infinity, shortest = 2 * MINUTE) {
  let before = Infinity
  return readings.map(([time], i) => {
    const distance = (readings[i + 1]?.[0] ?? end) - time
    return before = distance <= shortest || !isGap(readings, i, distance) ? Math.max(distance, 0) : Math.min(before, Math.max(usualDistance(readings, i), 1))
  })
}

/** The average over time: a device may measure every minute and then every second, and each minute counts the same. */
export function average(readings, end, shortest) {
  const all = lengths(readings, end, shortest), whole = all.reduce((a, b) => a + b, 0)
  return whole ? readings.reduce((sum, r, i) => sum + r[1] * all[i], 0) / whole : null
}

/** Time in zones 1 to 5, without gaps. */
export function zoneTimes(readings, end, highest) {
  const times = [0, 0, 0, 0, 0], all = lengths(readings, end)
  readings.forEach(([, value], i) => { times[[0.6, 0.7, 0.8, 0.9].filter((share) => value >= highest * share).length] += all[i] })
  return times
}

/** What is missing from a length in the times of its zones. 0 if it is less than a tenth. */
export function missingTime(times, length) {
  const missing = length - times.reduce((a, b) => a + b, 0)
  return missing * 10 >= length ? Math.max(missing, 0) : 0
}

/** Splits readings where values are missing. */
export function runs(readings, shortest = 20 * MINUTE) {
  if (!readings.length) return []
  const result = [[readings[0]]]
  readings.slice(1).forEach((r, i) => {
    const distance = r[0] - readings[i][0]
    if (distance > shortest && isGap(readings, i, distance)) result.push([r]); else result.at(-1).push(r)
  })
  return result
}

// ---- workouts ----------------------------------------------------------------

/** What these sports count pace by, in meters: [per, distance always in meters]. All others have a speed. */
const PACE = { 1: [500, true], 9: [500, true], 7: [100, true], 12: [100, true], 13: [100, true], 3: [1000], 4: [1000], 6: [1000], 10: [1000], 56: [1000] }

export const number = (value, digits = 0) => value.toLocaleString("en", { minimumFractionDigits: digits, maximumFractionDigits: digits })

/** sport: its number. */
export const speedTitle = (sport) => PACE[sport] ? "pace" : "speed"

/** From meters per second: "2:05 /500 m", or "24.3 km/h" where nobody counts in pace. */
export function speedText(sport, value) {
  const [per] = PACE[sport] ?? []
  if (!per) return `${number(value * 3.6, 1)} km/h`
  // Slower than an hour per kilometer no pace is easy to read.
  if (value < 1 / 3.6) return value * 3.6 < 0.05 ? "standing" : `${number(value * 3.6, 1)} km/h`
  const seconds = Math.round(per / value)
  return `${Math.trunc(seconds / 60)}:${String(seconds % 60).padStart(2, "0")} /${per === 1000 ? "km" : `${per} m`}`
}

export const distanceText = (sport, meters) => PACE[sport]?.[1] || meters < 1000 ? `${number(meters)} m` : `${number(meters / 1000, 2)} km`

/**
 * What each stretch of one source adds. Some apps write a total and its parts: what lies inside a stretch
 * that is already counted does not count again, and of one that lasts longer only the rest does.
 */
export function counted(rows) {
  let until = -Infinity
  return rows.toSorted((a, b) => a.start - b.start || b.end - a.end).flatMap((row) => {
    const from = Math.max(row.start, until)
    if (row.start < until && row.end <= until) return []
    until = row.end
    return [from === row.start ? row : { ...row, start: from, value: row.value * (row.end - from) / (row.end - row.start) }]
  })
}

const sum = (stretches) => stretches.reduce((all, row) => all + row.value, null)

/** Whether some stretches of time, [start, end] in the order in which they begin, together hold all from start to end. */
export function covers(stretches, start, end) {
  let until = start
  for (const [from, to] of stretches) if (from <= until) until = Math.max(until, to)
  return until >= end
}

/** Adds up stretches of one source. Null without any. */
export const addUp = (rows) => sum(counted(rows))

/** In one part for each day by the clock, as if it was spread evenly. */
function perDay(row) {
  const midnight = (dayOf(row.start, row.offset) + 1) * DAY - row.offset * 1000
  if (row.end <= midnight) return [row]
  const part = (start, end) => ({ ...row, start, end, value: row.value * (end - start) / (row.end - row.start) })
  return [part(row.start, midnight), ...perDay(part(midnight, row.end))]
}

/** What the records of steps of one source add to each day. Every part is whole, and together they are as many as there were. */
function wholeSteps(rows) {
  const whole = new Set(rows)
  let sum = 0
  return counted(rows).flatMap((row) => {
    // Rounded as a sum for as long as records overlap, or each of them could add half a step.
    if (whole.has(row)) sum = 0
    return perDay(row).map((part) => {
      const before = Math.round(sum)
      sum += part.value
      return { ...part, value: Math.round(sum) - before }
    })
  })
}

/** The steps of each day and source: [day, value, source]. rows: { source, start, end, offset, value }. */
export const stepsPerDay = (rows) => [...Map.groupBy(rows, (row) => row.source)].flatMap(([source, own]) =>
  [...Map.groupBy(wholeSteps(own), (row) => dayOf(row.start, row.offset))].map(([day, parts]) => [day, parts.reduce((sum, row) => sum + row.value, 0), source]))

/**
 * An activity as its first recording measured it. What that did not measure comes from the first
 * of the others that did. Only what was measured: nothing here stands for a missing value.
 * recordings: { source, start, end, samples: type to rows }. divided: the average speed is distance
 * divided by time, and by how much if not by the time of the activity, otherwise 0. distanceTime: for so
 * long the distance was measured, if that is less than two thirds of the time.
 */
export function combined(recordings, sport) {
  const [lead] = recordings, facts = [], curves = {}, borrowed = []
  let note = null, distanceTime = null
  for (const [detail, types] of Object.entries(DETAILS)) {
    const from = recordings.find((r) => types.some((type) => r.samples[type]?.length))
    if (!from) continue
    if (from.source !== lead.source) borrowed.push([from.source, detail])
    const rows = (type) => from.samples[type] ?? []
    const mean = (type) => average(rows(type).map((r) => [r.start, r.value]), from.end, REST)
    const put = (name, value, text) => { if (value !== null) facts.push([name, text(value)]) }
    const length = from.end - from.start
    if (detail === "distance") {
      const stretches = counted(rows("distance")), distance = sum(stretches), divided = distance !== null && length > 0
      const measured = stretches.reduce((all, row) => all + row.end - row.start, 0)
      if (measured > 0 && measured * 3 < length * 2) distanceTime = measured
      put("Distance", distance, (v) => distanceText(sport, v))
      put(`Average ${speedTitle(sport)}`, divided ? distance / ((distanceTime ?? length) / 1000) : mean("speed"), (v) => speedText(sport, v))
      // The time that speed is over, if another recording measured the distance and took longer or shorter.
      if (divided) note = length === lead.end - lead.start ? 0 : length
    }
    if (detail === "power") put("Average power", mean("power"), (v) => `${number(v)} W`)
    if (detail === "cadence") {
      put("Average cadence", mean("cycling_cadence"), (v) => `${number(v)} rpm`)
      put("Average cadence", mean("step_cadence"), (v) => `${number(v)} steps/min`)
    }
    if (detail === "elevation") put("Elevation gained", addUp(rows("elevation_gained")), (v) => `${number(v)} m`)
    if (detail === "calories") {
      put("Active calories", addUp(rows("active_calories")), (v) => `${number(v)} kcal`)
      put("Total calories", addUp(rows("total_calories")), (v) => `${number(v)} kcal`)
    }
    // Within the time of the first one, because all curves have the same axis.
    for (const type of ["speed", "power"]) if (types.includes(type)) {
      const readings = rows(type).filter((r) => r.start >= lead.start && r.start <= lead.end).map((r) => [r.start, r.value])
      if (readings.length > 1) curves[type] = readings
    }
  }
  return { sport, facts, curves, borrowed, divided: note, distanceTime }
}
