// Invented data in the form the phone sends it. Also fills a mailbox for a
// look at the dashboard: node test/sample.mjs MAILBOX KEY
import { seal, writeToken } from "../crypto.mjs"
import { DAY, MINUTE } from "../public/numbers.mjs"

const BAND = "nodomain.freeyourgadget.gadgetbridge/Amazfit Helio Strap", STRAP = "io.github.example.rowing/Polar H10/strap", ROWER = "nodomain.freeyourgadget.gadgetbridge/Concept2 PM5", SCALE = "com.health.openscale", HAND = "io.github.meldgrove.health", CUFF = "io.github.example.pressure/Upper arm monitor", CALM = "io.github.example.calm"

/** The same numbers in every run. */
function random(seed) {
  let state = seed * 7919 + 17
  return (below) => { state = (state * 1103515245 + 12345) % 2147483648; return Math.floor(state / 2147483648 * below) }
}

/** The sheets of a day, up to now. ago: days before today; the device was not worn 4 days ago. */
function sheetsOf(day, ago, now) {
  const offset = 3600, r = random(day), at = (minutes) => day * DAY - offset * 1000 + minutes * MINUTE
  const sheets = []
  const add = (type, source, rows) => { rows = rows.filter((row) => row[1] <= now); if (rows.length) sheets.push({ type, source, rows }) }
  const rows = ago % 3 === 0
  if (ago !== 4) {
    let end = -60 + r(40)
    const start = end, stages = []
    for (let cycle = 0; cycle < 5; cycle++) for (const [kind, length] of [["L", 30 + r(15)], ["D", 30 - cycle * 5 + r(6)], ["L", 10 + r(10)], ["R", 8 + cycle * 5 + r(6)], ["A", 1 + r(4)]]) {
      stages.push(`${kind}${(end - start) * 60}-${(end - start + length) * 60}`)
      end += length
    }
    add("sleep", BAND, [[at(start), at(end), offset, "", stages.join(",")]])
    add("hrv", BAND, Array.from({ length: 8 }, (_, i) => [at(i * 45), at(i * 45), offset, 35 + r(30)]))
    add("resting_heart_rate", BAND, [[at(420), at(420), offset, 50 + r(8)]])
    const asleep = (type, every, value) => add(type, BAND, Array.from({ length: Math.trunc((end - start) / every) }, (_, i) => [at(start + i * every), at(start + i * every), offset, value()]))
    asleep("respiratory_rate", 30, () => 13.5 + r(20) / 10)
    asleep("oxygen_saturation", 60, () => 95 + r(4))
    asleep("skin_temperature", 20, () => 33.8 + r(8) / 10 + (day % 9) / 20)
    if (ago % 3 === 0) add("vo2_max", BAND, [[at(770), at(770), offset, 44 + r(20) / 10]])
    const nextStart = 1440 - 60 + random(day + 1)(40)
    add("heart_rate", BAND, Array.from({ length: 1440 }, (_, m) => {
      const wave = Math.sin(m / 37 + day) + Math.sin(m / 11)
      const bpm = m < end || m >= nextStart ? 53 + 2 * wave : rows && m >= 730 && m < 762 ? 112 + Math.min(m - 730, 12) * 3 + 4 * wave : 74 + 6 * wave
      return [at(m), at(m), offset, Math.trunc(bpm) + r(4)]
    }))
    add("steps", BAND, Array.from({ length: 15 }, (_, i) => [at(420 + i * 60), at(440 + i * 60), offset, 100 + r(900)]))
  }
  add("weight", SCALE, [[at(430), at(430), offset, 75 + r(15) / 10]])
  add("body_fat", SCALE, [[at(430), at(430), offset, 18 + r(20) / 10]])
  if (ago < 45) add("muscle", SCALE, [[at(430), at(430), offset, 41 + r(15) / 10]])
  if (ago % 7 === 2) add("waist", HAND, [[at(435), at(435), offset, 84 + Math.round(ago / 10) / 2 + r(10) / 10]])
  if (ago % 28 === 2) for (const [type, size] of [["chest", 101], ["hips", 97], ["neck", 38], ["right_upper_arm", 33], ["right_thigh", 56]]) add(type, HAND, [[at(435), at(435), offset, size + r(10) / 10]])
  if (ago % 4 === 1) for (const time of [440, 1260]) for (const [type, low, range] of [["systolic", 116, 12], ["diastolic", 74, 9]]) add(type, CUFF, [[at(time), at(time), offset, low + r(range)]])
  if (ago % 2 === 1) add("mindfulness", CALM, [[at(1290), at(1300 + r(8)), offset, "", ""]])
  if (rows) {
    const rowing = (every, value) => Array.from({ length: 32 * 60 / every }, (_, i) => i * every / 60).filter((m) => m % 11 < 10).map((m) => [at(730) + Math.round(m * MINUTE), at(730) + Math.round(m * MINUTE), offset, value()])
    add("speed", ROWER, rowing(5, () => 3.7 + r(40) / 100))
    add("power", ROWER, rowing(5, () => 140 + r(50)))
    add("total_calories", ROWER, [[at(730), at(762), offset, 380 + r(40)]])
    add("sport", ROWER, [[at(730), at(762), offset, 9]])
    if (ago !== 4) add("step_cadence", BAND, rowing(60, () => 23 + r(5)))
    add("activity", ROWER, [[at(730), at(762), offset, "Rowing", ""]])
    add("distance", ROWER, [[at(730), at(762), offset, 7000 + r(500)]])
    // The band recorded it too, and a chest strap measured the heart rate.
    if (ago !== 4) add("activity", BAND, [[at(727), at(765), offset, "Rudern", ""]])
    add("heart_rate", STRAP, Array.from({ length: 32 * 12 }, (_, i) => [at(730 + i / 12), at(730 + i / 12), offset, 114 + Math.min(Math.trunc(i / 12), 12) * 3 + r(4)]))
  }
  if (ago % 3 === 1) {
    add("activity", BAND, [[at(1080), at(1130), offset, "Krafttraining", ""]])
    add("sport", HAND, [[at(1080), at(1130), offset, 63]])
  }
  return sheets
}

/** The texts of packages with a history of so many days, cut into UTC days as the phone does it. */
export function packages(days, now = Date.now()) {
  const byKey = new Map()
  const today = Math.floor((now / 1000 + 3600) / 86_400)
  for (let ago = 0; ago < days; ago++) for (const { type, source, rows } of sheetsOf(today - ago, ago, now)) for (const row of rows) {
    const day = Math.floor(row[0] / DAY), key = `${type} ${source} ${day}`
    if (!byKey.has(key)) byKey.set(key, { type, source, day, rows: [] })
    byKey.get(key).rows.push(row)
  }
  const sheets = [...byKey.values()], texts = []
  for (let i = 0; i < sheets.length; i += 100) texts.push(JSON.stringify({ version: 1, number: now + i, highestHeartRate: 190, profile: { birthday: "1988-04-12", sex: "male", height: 180, heartMedicine: false, hand: "right", sleepNeed: null }, sheets: sheets.slice(i, i + 100) }))
  return texts
}

if (process.argv[1] === import.meta.filename) {
  const [mailbox, key] = process.argv.slice(2)
  for (const text of packages(420)) {
    const response = await fetch(`${mailbox}/api/packages`, { method: "POST", headers: { authorization: `Bearer ${writeToken(key)}` }, body: seal(key, text) })
    if (!response.ok) throw new Error(await response.text())
  }
}
