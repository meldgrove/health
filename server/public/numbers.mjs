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

export const rank = (source) => source === TYPED ? "0" : source.startsWith(OPEN_SCALE) ? `1${source}` : appOf(source) === GADGETBRIDGE ? `2${source}` : source === ZEPP ? "4" : `3${source}`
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

/** "L0-1800,D1800-3600", in seconds from the start. */
export function decodeStages(text, start) {
  return text.split(",").filter(Boolean).map((part) => {
    const [from, to] = part.slice(1).split("-").map(Number)
    return { kind: part[0], start: start + from * 1000, end: start + to * 1000 }
  }).filter((stage) => "ARLDS".includes(stage.kind))
}

export const total = (night, kind) => night.stages.reduce((sum, s) => sum + (s.kind === kind ? s.end - s.start : 0), 0)

const GAP = 90 * MINUTE

/** One night per day: the longest one of the best source. sessions: { source, start, end, offset, stages }. */
export function nights(sessions, by) {
  const bySource = Map.groupBy(sessions, (s) => s.source)
  const all = []
  for (const [source, own] of bySource) {
    let last = null
    for (const s of own.toSorted((a, b) => a.start - b.start)) {
      if (last && s.start - last.end < GAP) {
        if (s.end > last.end) Object.assign(last, { end: s.end, offset: s.offset })
        last.stages.push(...s.stages)
        last.asleep += s.end - s.start
      } else {
        last = { source, start: s.start, end: s.end, offset: s.offset, stages: [...s.stages], asleep: s.end - s.start }
        all.push(last)
      }
    }
  }
  for (const night of all) {
    night.asleep -= total(night, "A")
    night.day = dayOf(night.end, night.offset)
  }
  const result = new Map()
  for (const [day, same] of Map.groupBy(all, (n) => n.day)) {
    const best = bestSource(same.map((n) => n.source), by)
    result.set(day, same.filter((n) => n.source === best).reduce((a, b) => (b.asleep > a.asleep ? b : a)))
  }
  return result
}

/** The range of most days: 15th to 85th percentile of the 60 days before. values: Map of day to number. */
export function usual(values, today) {
  const sorted = [...values].filter(([day]) => day < today && day >= today - 60).map(([, v]) => v).sort((a, b) => a - b)
  if (sorted.length < 7) return null
  const at = (share) => sorted[Math.trunc((sorted.length - 1) * share)]
  return { low: at(0.15), high: at(0.85), min: sorted[0], max: sorted.at(-1) }
}

export const PERIODS = {
  month: { title: "4 weeks", days: 28, step: 1, before: "4 weeks before" },
  quarter: { title: "3 months", days: 91, step: 1, before: "3 months before" },
  year: { title: "1 year", days: 364, step: 7, before: "year before" }
}

/**
 * running: a sum that still grows, such as steps. Today is then shown but not averaged.
 * enough: compared only when the period before has so many values.
 */
export function trend(values, period, today, running = false, enough = Math.trunc(period.days / 4)) {
  const whole = running ? new Map([...values].filter(([day]) => day !== today)) : values
  const average = (from, to, of = whole) => {
    let sum = 0, count = 0
    for (let day = from; day <= to; day++) if (of.has(day)) { sum += of.get(day); count++ }
    return count ? sum / count : null
  }
  const points = []
  for (let i = period.days / period.step - 1; i >= 0; i--) {
    const to = today - i * period.step
    const from = to - period.step + 1
    points.push({ from, to, value: average(from, to, from === to ? values : whole) })
  }
  const start = points[0].from
  const now = average(start, today)
  const old = start - period.days
  const before = [...values.keys()].filter((day) => day >= old && day < start).length >= enough ? average(old, start - 1) : null
  return { points, average: now, change: now !== null && before !== null ? now - before : null }
}

/** The median time between two readings. readings: [time, value]. */
function usualDistance(readings) {
  const distances = readings.slice(1).map((r, i) => r[0] - readings[i][0]).sort((a, b) => a - b)
  return distances[Math.trunc((distances.length - 1) / 2)] ?? 0
}

/** Time in zones 1 to 5. A reading counts until the next one, unless there is a gap. */
export function zoneTimes(readings, end, highest) {
  const times = [0, 0, 0, 0, 0]
  const longest = Math.min(Math.max(2 * usualDistance(readings), 2 * MINUTE), 10 * MINUTE)
  readings.forEach(([time, value], i) => {
    const zone = [0.6, 0.7, 0.8, 0.9].filter((share) => value >= highest * share).length
    times[zone] += Math.min(Math.max((readings[i + 1]?.[0] ?? end) - time, 0), longest)
  })
  return times
}

/** Splits readings where values are missing. */
export function runs(readings) {
  if (!readings.length) return []
  const gap = Math.max(20 * MINUTE, 3 * usualDistance(readings))
  const result = [[readings[0]]]
  readings.slice(1).forEach((r, i) => { if (r[0] - readings[i][0] > gap) result.push([r]); else result.at(-1).push(r) })
  return result
}
