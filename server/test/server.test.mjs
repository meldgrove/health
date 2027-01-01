// Run in server/: npm test
import { after, test } from "node:test"
import assert from "node:assert/strict"
import { execFile } from "node:child_process"
import { createServer } from "node:http"
import { promisify } from "node:util"
import { existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, statSync, utimesSync, writeFileSync } from "node:fs"
import { tmpdir } from "node:os"
import { join } from "node:path"
import { hash, newKey, open, readToken, seal, sealAll, writeToken } from "../crypto.mjs"
import { SAMPLES, SESSIONS, Store } from "../store.mjs"
import { createWeb } from "../web.mjs"
import * as Numbers from "../public/numbers.mjs"
import { packages } from "./sample.mjs"

const vectors = (name) => JSON.parse(readFileSync(new URL(`../../vectors/${name}`, import.meta.url), "utf8"))
const work = mkdtempSync(join(tmpdir(), "health-server-"))
after(() => rmSync(work, { recursive: true, force: true }))
let count = 0
const newStore = () => new Store(join(work, `${++count}.db`))
const send = (store, number, ...sheets) => store.apply(JSON.stringify({ version: 1, number, highestHeartRate: 185, sheets }))
const weight = (...rows) => ({ type: "weight", source: "scale", day: 0, rows })

test("opens what the phone sealed, and nothing else", () => {
  const { key, writeToken: write, text, fromPhone } = vectors("sealed.json")
  assert.equal(writeToken(key), write)
  assert.notEqual(readToken(key), write)
  const sealed = Buffer.from(fromPhone, "base64")
  assert.equal(open(key, sealed), text)
  assert.equal(sealed.length, 29 + 4096)
  assert.equal(open(key, Buffer.concat([Buffer.from([1]), sealed.subarray(1)])), null)
  assert.equal(open(newKey(), sealed), null)
  sealed[20] ^= 1
  assert.equal(open(key, sealed), null)
  assert.equal(open(key, Buffer.alloc(3)), null)
  assert.match(hash(write), /^[0-9a-f]{64}$/)
})

test("counts like the app", () => {
  const { nights, usual, trends, zones, sources, orders, heartRateSources, workouts, meant, againstUsual, nightly, timePerDay, pressure, sports, details, shapes, stepsPerDay, devices, covers } = vectors("numbers.json")
  assert.deepEqual([...sources.given].sort(Numbers.inOrder()), sources.sorted)
  for (const { list, given, sorted } of orders) assert.deepEqual([...given].sort(Numbers.inOrder(list)), sorted)
  for (const { recorder, times, others, expected } of heartRateSources) {
    const readings = new Map(Object.entries(times).map(([source, own]) => [source, own.map((t) => [t, 100])]))
    assert.equal((others ? Numbers.ownHeartRateSource(readings, recorder, others) : Numbers.heartRateSource(readings, recorder)) ?? null, expected)
  }
  for (const { stretches, start, end, expected } of covers) assert.equal(Numbers.covers(stretches, start, end), expected)
  for (const { end, ends, expected } of meant) assert.equal(Numbers.meant(end, ends), expected)
  for (const { given, expected } of workouts) {
    assert.deepEqual(Numbers.workouts(given.map(([source, start, end, details]) => ({ source, start, end, details })), (s) => s.details).map((group) => group.map((s) => [s.source, s.start])), expected)
  }
  const found = Numbers.nights(nights.sessions.map((s) => ({ ...s, stages: Numbers.decodeStages(s.stages, s.start) })))
  assert.deepEqual([...found.values()].map((n) => ({
    day: n.day, source: n.source, start: n.start, end: n.end, asleep: n.asleep, deep: Numbers.total(n, "D"), awake: Numbers.total(n, "A"),
    sleep: n.sleep, offsets: [n.start, n.end].map((t) => Numbers.offsetAt(n, t))
  })).sort((a, b) => a.day - b.day), nights.expected)
  const other = Numbers.nights(nights.sessions.map((s) => ({ ...s, stages: Numbers.decodeStages(s.stages, s.start) })).reverse())
  assert.deepEqual([...other.values()].map((n) => [n.day, n.sleep]).sort((a, b) => a[0] - b[0]), nights.expected.map((n) => [n.day, n.sleep]))
  const values = new Map(usual.values)
  assert.deepEqual(Numbers.usual(values, usual.today), usual.expected)
  assert.equal(Numbers.usual(new Map([...values].slice(-6)), usual.today), null)
  for (const { period, running, enough, end, values: own, average, change, points, gaps } of trends) {
    const t = Numbers.trend(own ? new Map(own) : values, Numbers.PERIODS[period], usual.today, running, enough, undefined, end)
    assert.deepEqual([t.average, t.change, t.points.map((p) => p.value)].flat().map((v) => v && Number(v.toFixed(6))), [average, change, ...points])
    assert.deepEqual(Numbers.gaps(t.points), gaps)
  }
  for (const { today, values: all, usual: range, change, months } of devices) {
    const own = new Map(all.map(([day, value]) => [day, value])), by = new Map(all.map(([day, , source]) => [day, source]))
    assert.deepEqual(Numbers.usual(own, today, by), range)
    const found = Numbers.trend(own, Numbers.PERIODS.month, today, false, undefined, by).change
    assert.equal(found && Number(found.toFixed(6)), change)
    assert.deepEqual(Numbers.trend(own, Numbers.PERIODS.all, today, false, undefined, by).devices, months)
  }
  const rounded = (v) => Number(v.toFixed(6)), sorted = (all) => all.map(([day, value, source]) => [day, rounded(value), source]).sort((a, b) => a[0] - b[0] || (a[2] < b[2] ? -1 : 1))
  assert.deepEqual(sorted(Numbers.againstUsual(againstUsual.values)), againstUsual.expected)
  assert.deepEqual(sorted(Numbers.nightly(nightly.asleep, nightly.night, nightly.whole)), nightly.expected)
  assert.deepEqual(sorted(Numbers.timePerDay(timePerDay.sessions)), timePerDay.expected)
  assert.deepEqual(sorted(Numbers.stepsPerDay(stepsPerDay.rows)), stepsPerDay.expected)
  assert.deepEqual(Numbers.pickPressure(pressure.readings).map((r) => r.time), pressure.expected)
  for (const { profile, values, expected } of shapes) {
    const days = { waist: [], narrow_waist: [], hips: [], neck: [], ...values }
    assert.deepEqual({ waist_to_height: sorted(Numbers.waistToHeight(profile, days)), body_fat_estimate: sorted(Numbers.bodyFatEstimate(profile, days)) }, expected)
  }
  for (const [id, expected] of Object.entries(sports)) {
    assert.deepEqual([Numbers.speedTitle(id), Numbers.speedText(id, 3.21), Numbers.speedText(id, 0.2), Numbers.distanceText(id, 950.4), Numbers.distanceText(id, 12345.6)], expected)
  }
  for (const { recordings, sport, expected } of details) {
    const given = recordings.map((r) => ({ ...r, samples: Object.fromEntries(Object.entries(r.samples).map(([type, rows]) => [type, rows.map(([start, end, value]) => ({ start, end, value }))])) }))
    const { facts, curves, borrowed, divided, distanceTime } = Numbers.combined(given, sport ?? given[0].samples.sport?.[0].value ?? 0)
    assert.deepEqual({ facts, divided, distanceTime, borrowed: Object.fromEntries([...Map.groupBy(borrowed, (b) => b[0])].map(([source, own]) => [source, own.map((b) => b[1])])), ...Object.fromEntries(["speed", "power"].map((type) => [type, (curves[type] ?? []).map((r) => r[1])])) }, expected)
  }
  for (const { readings, end, highest, expected, missing, average, runs } of zones) {
    assert.deepEqual(Numbers.zoneTimes(readings, end, highest), expected)
    assert.deepEqual([Numbers.missingTime(expected, end), readings.length ? rounded(Numbers.average(readings, end)) : Numbers.average(readings, end), Numbers.runs(readings, 2 * Numbers.MINUTE).map((run) => run.length)], [missing, average, runs])
  }
})

test("a sheet replaces the one before, also when it is empty", () => {
  const store = newStore()
  send(store, 1, weight([1000, 1000, 0, 75], [2000, 2000, 0, 76]))
  assert.deepEqual(store.days("weight"), [[0, 76, "scale"]])
  send(store, 2, weight([1000, 1000, 0, 75]))
  assert.deepEqual(store.days("weight"), [[0, 75, "scale"]])
  send(store, 3, weight())
  assert.deepEqual(store.days("weight"), [])
  assert.equal(store.meta("highest"), 185)
})

test("an old package that comes late or twice changes nothing", () => {
  const store = newStore()
  send(store, 5, weight([1000, 1000, 0, 75]))
  send(store, 4, weight([1000, 1000, 0, 99]))
  send(store, 5, weight([1000, 1000, 0, 99]))
  assert.deepEqual(store.days("weight"), [[0, 75, "scale"]])
  assert.equal(store.meta("number"), 5)
})

test("takes every type the phone sends", () => {
  const { samples, sessions, chosenSports } = vectors("types.json")
  assert.deepEqual([SAMPLES, SESSIONS, Numbers.CHOSEN_SPORTS], [samples, sessions, chosenSports])
  const store = newStore()
  send(store, 1, ...samples.map((type) => ({ type, source: "a", day: 0, rows: [[1000, 1000, 0, 5]] })), ...sessions.map((type) => ({ type, source: "a", day: 0, rows: [[1000, 2000, 0, "", ""]] })))
  for (const type of samples) assert.deepEqual(store.days(type), [[0, 5, "a"]])
  for (const type of sessions) assert.equal(store.sessions(type).length, 1)
})

test("a package counts as a whole or not at all", () => {
  const store = newStore()
  for (const bad of [{ type: "mood", source: "a", day: 0, rows: [] }, { type: "steps", source: "a", day: 0, rows: [[1, 2, 0, "many"]] }]) {
    assert.throws(() => send(store, 1, weight([1000, 1000, 0, 75]), bad), /unknown/)
  }
  assert.throws(() => store.apply('{"version":2}'), /newer version/)
  assert.deepEqual(store.days("weight"), [])
})

test("sources stay side by side, and the better one is shown", () => {
  const store = newStore()
  const steps = (source, value) => ({ type: "steps", source, day: 0, rows: [[1000, 2000, 0, value], [3000, 4000, 0, value]] })
  send(store, 1, steps("other.app", 500), steps("nodomain.freeyourgadget.gadgetbridge", 100))
  assert.deepEqual(store.days("steps"), [[0, 200, "nodomain.freeyourgadget.gadgetbridge"]])
})

test("an activity shows the best heart rate, and whose it is", () => {
  const store = newStore()
  const beats = (source, ...rows) => ({ type: "heart_rate", source, day: 0, rows })
  send(store, 1, beats("a.band", [1000, 1000, 0, 100]), beats("b.strap", [1000, 1000, 0, 150], [2000, 2000, 0, 151]))
  assert.deepEqual(store.heart(0, 9999), [[1000, 100]])
  assert.deepEqual(store.heartDuring({ source: "a.band", start: 0, end: 9999 }), { heartSource: "b.strap", heart: [[1000, 150], [2000, 151]] })
  assert.deepEqual(store.heartDuring({ source: "a.band", start: 5000, end: 9999 }), { heartSource: null, heart: [] })
})

test("the order of the phone decides, and an older app sends none", () => {
  const store = newStore(), band = "nodomain.freeyourgadget.gadgetbridge/A", ring = "nodomain.freeyourgadget.gadgetbridge/B"
  const steps = (source, value) => ({ type: "steps", source, day: 0, rows: [[1000, 2000, 0, value]] })
  send(store, 1, steps(band, 100), steps(ring, 500))
  assert.deepEqual(store.days("steps"), [[0, 100, band]])
  store.apply(JSON.stringify({ version: 1, number: 2, order: { steps: [ring, band] }, sheets: [] }))
  assert.deepEqual(store.days("steps"), [[0, 500, ring]])
  send(store, 3)
  assert.deepEqual(store.days("steps"), [[0, 500, ring]])
})

test("the kind of an activity comes from the person, not from another app", () => {
  const store = newStore()
  const sport = (source, ...rows) => ({ type: "sport", source, day: 0, rows })
  send(store, 1, sport("a.band", [1000, 2000, 0, 2], [5000, 6000, 0, 2]), sport(Numbers.TYPED, [1000, 2000, 0, 63]))
  assert.deepEqual([...store.chosenSports()], [["1000 2000", 63]])
  send(store, 2, { type: "activity", source: "a.band", day: 0, rows: [[1000, 1300, 0, "", ""], [1000, 2100, 0, "", ""]] })
  assert.deepEqual([...store.chosenSports()], [["1000 2100", 63]], "not the short one with the same start")
  send(store, 3, sport(Numbers.TYPED))
  assert.equal(store.chosenSports().size, 0)
})

test("a recording alone has nothing from another activity", () => {
  const store = newStore(), M = 60_000, strap = "app/Polar H10/strap"
  const activity = (source, start, end) => ({ type: "activity", source, day: 0, rows: [[start, end, 0, "", ""]] })
  const heart = { type: "heart_rate", source: strap, day: 0, rows: [[10 * M, 10 * M, 0, 120], [11 * M, 11 * M, 0, 130]] }
  const band = { source: "app/Band", start: 0, end: 60 * M }
  send(store, 1, activity(band.source, 0, 60 * M), activity("watch", 0, 60 * M), heart)
  assert.equal(store.heartDuring(band, true).heartSource, strap)
  send(store, 2, activity(strap, 10 * M, 20 * M))
  assert.equal(store.heartDuring(band, true).heartSource, null)
  // What begins as an activity ends belongs to the next one.
  send(store, 3, { type: "power", source: "app/Band", day: 0, rows: [[60 * M, 60 * M, 0, 200]] })
  assert.deepEqual(store.workouts().map((all) => all.map((r) => r.source)).sort(), [["app/Band", "watch"], [strap]])
})

test("HRV after 18:00 belongs to the next day, on the clock of the phone", () => {
  const store = newStore()
  const H = 3_600_000
  send(store, 1, { type: "hrv", source: "a", day: 0, rows: [[16 * H, 16 * H, 0, 30], [17 * H, 17 * H, 3600, 40], [23 * H, 23 * H, 3600, 60]] })
  assert.deepEqual(store.days("hrv"), [[0, 30, "a"], [1, 50, "a"]])
})

test("HRV measured all day counts only while asleep", () => {
  const store = newStore(), H = 3_600_000
  const hrv = (source, ...rows) => ({ type: "hrv", source, day: 0, rows: rows.map(([hour, value]) => [hour * H, hour * H, 0, value]) })
  send(store, 1, { type: "sleep", source: "a", day: 0, rows: [[0, 8 * H, 0, "", "L0-7200,A7200-10800,L10800-28800"]] },
    hrv("a", [1, 50], [2, 20], [2.5, 20], [4, 60], [5, 50], [6, 60], [12, 20]), hrv("b", [12, 44]))
  assert.deepEqual(store.asleep("hrv", [...store.nights().values()]), [[0, 55, "a"]])
})

test("a night with two time zones keeps both, also for a phone", () => {
  const store = newStore(), H = 3_600_000, rows = [[0, 8 * H, 3600, "", "", 7200], [12 * H, 13 * H, 3600, "", ""]]
  send(store, 1, { type: "sleep", source: "a", day: 0, rows })
  assert.deepEqual(store.sessions("sleep").map((s) => [s.startOffset, s.offset]), [[7200, 3600], [3600, 3600]])
  assert.deepEqual(JSON.parse(store.restore()[0]).sheets[0].rows, rows)
  assert.throws(() => send(store, 2, { type: "sleep", source: "a", day: 0, rows: [[0, H, 0, "", "", "x"]] }))
})

test("breathing counts during sleep only, and blood pressure only as a pair", () => {
  const store = newStore(), H = 3_600_000
  const sleep = (start, end) => [start * H, end * H, 0, "", ""]
  const at = (type, ...rows) => ({ type, source: "a", day: 0, rows: rows.map(([hour, value]) => [hour * H, hour * H, 0, value]) })
  send(store, 1, { type: "sleep", source: "a", day: 0, rows: [sleep(1, 4), sleep(3, 5), sleep(6, 8)] },
    at("respiratory_rate", [0.5, 30], [2, 14], [3.5, 16], [5.5, 30], [7, 15], [12, 30]), at("systolic", [9, 120], [10, 130]), at("diastolic", [9, 80], [11, 90]))
  assert.deepEqual(store.asleep("respiratory_rate", [...store.nights().values()]), [[0, 15, "a"]])
  assert.deepEqual(store.bloodPressure().map((r) => [r.time, r.upper, r.lower]), [[9 * H, 120, 80]])
})

test("an activity is filled up from others, but not from another app's devices", () => {
  const store = newStore(), M = 60_000
  const during = (type, source, value) => ({ type, source, day: 0, rows: [[0, 30 * M, 0, value]] })
  const activity = (source) => ({ type: "activity", source, day: 0, rows: [[0, 30 * M, 0, "", ""]] })
  const rower = { source: "app/Rower", start: 0, end: 30 * M }, band = { ...rower, source: "app/Band" }
  send(store, 1, activity(rower.source), activity(band.source), during("sport", rower.source, 1), during("distance", rower.source, 6000), during("distance", band.source, 5000),
    during("active_calories", band.source, 300), during("power", "app/Meter", 150), during("elevation_gained", "other", 9))
  const { facts, borrowed } = store.details([rower, band])
  assert.deepEqual(facts, [["Distance", "6,000 m"], ["Average pace", "2:30 /500 m"], ["Average power", "150 W"], ["Active calories", "300 kcal"]])
  assert.deepEqual(borrowed, [["app/Meter", "power"], ["app/Band", "calories"]])
  assert.deepEqual(store.details([band]).facts.map(([name]) => name), ["Distance", "Average speed", "Average power", "Active calories"])
  assert.equal(store.details([rower, band], 5).facts[1][1], "12.0 km/h")
})

/** The packages in a file for a phone. */
function parts(key, file) {
  const found = []
  for (let at = 0; at < file.length; at += 4 + file.readUInt32BE(at)) found.push(JSON.parse(open(key, file.subarray(at + 4, at + 4 + file.readUInt32BE(at)))))
  return found
}

test("a new phone adds to what is there, and takes over once it has the history", () => {
  const store = newStore(), H = 3_600_000
  const from = (phone, number, ...sheets) => store.apply(JSON.stringify({ version: 1, number, phone, sheets }))
  const steps = (...rows) => ({ type: "steps", source: "a", day: 0, rows: rows.map(([start, end, value]) => [start * H, end * H, 0, value]) })
  const sleep = (...rows) => ({ type: "sleep", source: "a", day: 0, rows: rows.map(([start, end]) => [start * H, end * H, 0, "", ""]) })
  from(11, 1, steps([8, 9, 100], [9, 10, 100]), sleep([1, 7]))
  from(11, 2, steps([8, 9, 100], [9, 10, 200]))
  assert.equal(store.days("steps")[0][1], 300)
  from(22, 3, steps([9, 10, 200], [12, 13, 50]), sleep([1, 7.5]), weight([1000, 1000, 0, 75]))
  assert.equal(store.days("steps")[0][1], 350, "the new phone has only a part of the day")
  assert.equal(store.sessions("sleep").length, 1, "the same night counts once")
  from(22, 4, steps([12, 13, 60]))
  assert.equal(store.days("steps")[0][1], 160, "its own values it can change")
  from(22, 5, steps([9, 10, 200], [12, 13, 60]))
  from(11, 6, steps([8, 9, 110], [9, 10, 200]))
  assert.equal(store.days("steps")[0][1], 370, "the old phone is still there")

  const key = newKey(), [file] = parts(key, sealAll(key, store.restore()))
  assert.deepEqual(file.sheets.find((s) => s.type === "steps"), steps([8, 9, 110], [9, 10, 200], [12, 13, 60]))
  from(22, 7, steps([8, 9, 110], [12, 13, 70]))
  assert.equal(store.days("steps")[0][1], 380, "a file alone changes nothing")
  from(file.phone, 8, steps([8, 9, 110]))
  assert.equal(store.days("steps")[0][1], 110, "now it may also delete")
  from(11, 9, steps([20, 21, 5]))
  assert.equal(store.days("steps")[0][1], 115, "the old phone only adds")
})

test("the numbers of two phones are not compared, and what overlaps at midnight counts once", () => {
  const store = newStore(), M = 60_000, DAY = 86_400_000
  const from = (phone, number, type, day, ...rows) => store.apply(JSON.stringify({ version: 1, number, phone, sheets: [{ type, source: "a", day, rows }] }))
  const values = () => store.db.prepare("SELECT value FROM sample ORDER BY type, start").all().map((r) => r.value)
  from(11, 100, "weight", 0, [1000, 1000, 0, 75])
  from(22, 130, "weight", 0, [3000, 3000, 0, 77])
  from(11, 120, "weight", 0, [1000, 1000, 0, 75], [2000, 2000, 0, 76])
  assert.deepEqual(values(), [75, 76, 77], "late, but newer than what this phone sent before")
  from(22, 129, "weight", 0)
  assert.equal(values().length, 3, "older than what this phone sent before")
  from(11, 131, "steps", 0, [DAY - 10 * M, DAY + 10 * M, 0, 100])
  from(22, 132, "steps", 1, [DAY, DAY + 5 * M, 0, 60])
  assert.deepEqual(values(), [100, 60, 75, 76, 77])
  assert.deepEqual(store.days("steps").map(([day, value]) => [day, value]), [[0, 50], [1, 50]], "a part does not take the place of the whole")
  const { phone } = JSON.parse(store.restore()[0])
  from(phone, 50, "weight", 0, [1000, 1000, 0, 74])
  assert.deepEqual(values(), [100, 60, 74], "takes over, also if its clock is behind")
  from(11, 120, "weight", 0, [1000, 1000, 0, 75])
  from(22, 130, "weight", 0, [3000, 3000, 0, 77])
  assert.deepEqual(values(), [100, 60, 74], "packages from before that come late")
})

test("of two phones, a part does not take the place of the whole", () => {
  const store = newStore(), H = 3_600_000
  const from = (phone, number, type, ...rows) => store.apply(JSON.stringify({ version: 1, number, phone, sheets: [{ type, source: "a", day: 0, rows: rows.map(([start, end, value]) => [start * H, end * H, 0, ...type === "steps" ? [value] : ["", ""]]) }] }))
  const steps = () => store.db.prepare("SELECT value FROM sample ORDER BY start").all().map((r) => r.value)
  from(11, 1, "steps", [8, 10, 200])
  from(22, 2, "steps", [8, 9, 90])
  assert.deepEqual(steps(), [200], "both begin at the same time")
  from(22, 3, "steps", [9, 10, 110])
  assert.deepEqual([steps(), store.days("steps")[0][1]], [[200, 110], 200])
  from(22, 4, "steps", [8, 9, 90], [9, 10, 110])
  assert.deepEqual(steps(), [90, 110], "together they say the same")
  const B = 24 * H, day = (day, ...rows) => ({ type: "distance", source: "a", day, rows: rows.map(([start, end]) => [start * H, end * H, 0, 1]) })
  const packed = (phone, number, ...sheets) => store.apply(JSON.stringify({ version: 1, number, phone, sheets }))
  packed(11, 1, day(0, [23, 25]))
  packed(22, 2, day(0, [22, 24]))
  packed(22, 3, day(1, [24, 25]), day(0, [22, 23]))
  assert.equal(store.db.prepare("SELECT count(*) AS n FROM sample WHERE type = 'distance' AND start < ? AND end >= ?").get(B, B).n, 1, "23:00 to 24:00 is still there")
  from(11, 5, "sleep", [1, 7])
  from(22, 6, "sleep", [5, 7.5])
  assert.deepEqual([...store.nights().values()].map((n) => [n.start / H, n.end / H]), [[1, 7.5]])
  from(11, 7, "activity", [12, 14])
  from(22, 8, "activity", [12, 13])
  assert.equal(store.sessions("activity").length, 1, "an activity was corrected")
})

test("the file has one value of each day from what was typed", () => {
  const store = newStore(), H = 3_600_000, typed = "io.github.meldgrove.health"
  const from = (phone, number, source, type, ...rows) => store.apply(JSON.stringify({ version: 1, number, phone, sheets: [{ type, source, day: 0, rows: rows.map(([hour, value]) => [hour * H, hour * H, 0, value]) }] }))
  from(11, 1, typed, "waist", [12, 84])
  from(22, 2, typed, "waist", [13, 85])
  from(11, 3, "scale", "weight", [7, 75], [8, 76])
  from(11, 4, typed, "sport", [9, 1], [15, 2])
  const rows = Object.fromEntries(JSON.parse(store.restore()[0]).sheets.map((s) => [s.type, s.rows.map((r) => r[3])]))
  assert.deepEqual(rows, { waist: [85], weight: [75, 76], sport: [1, 2] })
  assert.deepEqual(store.days("waist").map((d) => d[1]), [85], "like the page")
})

test("another phone does not change the order, except where the person chose", () => {
  const store = newStore()
  const from = (phone, number, order, chosen, person, to = store) => to.apply(JSON.stringify({ version: 1, number, phone, order, chosen, person, sheets: number === 1 ? [weight([1000, 1000, 0, 75])] : [] }))
  const now = (of = store) => { const { order, chosen, person } = JSON.parse(of.restore()[0]); return [order, chosen, person] }
  from(11, 1, { steps: ["a", "b"], sleep: [] }, ["steps"], "1 Ada")
  from(22, 2, { steps: ["b"], weight: ["c"] }, [], "1 Ben")
  assert.deepEqual(now(), [{ steps: ["a", "b"], weight: ["c"] }, ["steps"], "1 Ada"])
  from(22, 3, { steps: ["b", "a"], weight: ["c"] }, ["steps"], null)
  assert.deepEqual(now()[0].steps, ["b", "a"], "chosen there later")
  from(11, 4, { steps: ["a", "b"], sleep: [] }, ["steps"], "1 Ada")
  assert.deepEqual(now()[0].steps, ["b", "a"], "nothing new from the first phone")
  from(11, 5, { steps: ["a", "b"], sleep: ["b"] }, ["steps", "sleep"], "1 Ada")
  assert.deepEqual(now()[0], { steps: ["b", "a"], sleep: ["b"], weight: ["c"] }, "only what changed there")
  from(22, 6, { steps: ["c"], weight: ["c"] }, [])
  assert.deepEqual(now().slice(0, 2), [{ steps: ["c"], sleep: ["b"], weight: ["c"] }, ["sleep"]], "until the first phone says one")
  from(11, 7, { steps: ["a", "b"], sleep: ["b"] }, ["steps", "sleep"], "1 Ada")
  assert.deepEqual(now(), [{ steps: ["a", "b"], sleep: ["b"], weight: ["c"] }, ["sleep", "steps"], "1 Ada"], "taken back on the other phone")
  from(22, 8, { steps: ["b"] }, ["steps"])
  from(11, 9, { steps: ["c", "b"], sleep: ["b"] }, ["steps", "sleep"], "1 Ada")
  from(11, 10, { steps: ["b", "c"], sleep: [] }, [], "2 Ada")
  from(22, 11, { steps: ["b"] }, ["steps"])
  assert.deepEqual(now(), [{ steps: ["b", "c"], sleep: [], weight: ["c"] }, [], "2 Ada"], "taken back on the phone that chose last")
  const old = newStore()
  from(11, 1, undefined, undefined, undefined, old)
  assert.deepEqual(now(old), [null, [], null], "an older app sends none")
})

test("the highest heart rate comes from each phone, whatever its clock says", () => {
  const store = newStore(), from = (phone, number, highestHeartRate) => store.apply(JSON.stringify({ version: 1, number, phone, highestHeartRate, sheets: [weight([1000, 1000, 0, 75])] }))
  from(11, 100, 185)
  from(22, 130, null)
  from(11, 120, 190)
  from(11, 110, 180)
  const { phone, highestHeartRate } = JSON.parse(store.restore()[0])
  assert.equal(highestHeartRate, 190)
  from(phone, 50, 191)
  assert.equal(store.meta("highest"), 191)
})

test("of a profile only what changed on a phone counts", () => {
  const store = newStore(), from = (phone, number, profile, to = store) => to.apply(JSON.stringify({ version: 1, number, phone, profile, sheets: [] }))
  store.apply(JSON.stringify({ version: 1, number: 9, phone: 1, profile: null, sheets: [weight([1000, 1000, 0, 75])] }))
  assert.deepEqual([store.profile(), newStore().restore()], [{}, []])
  from(1, 10, { sex: null, height: 180 })
  from(1, 11, null)
  from(1, 12)
  from(2, 5, { sex: "male", height: null })
  from(1, 13, { sex: null, height: 180 })
  assert.deepEqual(store.profile(), { sex: "male", height: 180 }, "neither phone takes away what only the other knows")
  const { phone, profile } = JSON.parse(store.restore()[0])
  assert.deepEqual(profile, { sex: "male", height: 180 })
  from(phone, 6, { sex: "male", height: 180 })
  from(phone, 7, { sex: "male", height: null })
  from(1, 14, { sex: null, height: 180 })
  assert.deepEqual(store.profile(), { sex: "male", height: null }, "what was deleted stays deleted")
  const next = JSON.parse(store.restore()[0]).phone
  from(phone, 8, { sex: "female", height: null })
  from(next, 1, { sex: null, height: null })
  assert.deepEqual(store.profile(), { sex: null, height: null }, "deleted before the first package")
  const last = JSON.parse(store.restore()[0]).phone
  from(next, 2, { sex: null, height: 170 })
  from(last, 1, { sex: null, height: null })
  assert.deepEqual(store.profile(), { sex: null, height: 170 }, "changed on the other phone since the file")
  const only = newStore()
  from(1, 1, { height: 180 }, only)
  assert.deepEqual(only.restore().map((text) => JSON.parse(text)).map((p) => [p.parts, p.profile, p.sheets]), [[1, { height: 180 }, []]], "without any measurement")
})

test("the file for a phone has what was still in the mailbox", async () => {
  const folder = join(work, "waiting"), key = newKey(), file = join(folder, "file")
  let waiting = [seal(key, JSON.stringify({ version: 1, number: 1, phone: 11, sheets: [weight([1000, 1000, 0, 75])] }))]
  const mailbox = createServer((request, response) => {
    if (request.method === "DELETE") waiting = []
    response.end(request.method === "GET" && request.url.endsWith("/1") ? waiting[0] : JSON.stringify({ packages: waiting.map(() => ({ seq: 1 })) }))
  })
  await new Promise((done) => mailbox.listen(0, "127.0.0.1", done))
  mkdirSync(folder)
  writeFileSync(join(folder, "config.json"), JSON.stringify({ key, mailbox: `http://127.0.0.1:${mailbox.address().port}` }))
  try {
    await promisify(execFile)(process.execPath, [new URL("../health.mjs", import.meta.url).pathname, "restore", file], { env: { ...process.env, HEALTH_FOLDER: folder } })
  } finally { mailbox.close() }
  assert.deepEqual(parts(key, readFileSync(file)).flatMap((p) => p.sheets), [weight([1000, 1000, 0, 75])])
})

test("a phone from before there were numbers stays the one that has everything", () => {
  const store = newStore(), from = (phone, number, ...rows) => store.apply(JSON.stringify({ version: 1, number, phone, sheets: [weight(...rows)] }))
  const all = () => store.db.prepare("SELECT value FROM sample ORDER BY start").all().map((r) => r.value)
  send(store, 1, weight([1000, 1000, 0, 75], [2000, 2000, 0, 76]))
  from(22, 2, [3000, 3000, 0, 77])
  assert.deepEqual(all(), [75, 76, 77])
  from(null, 3, [1000, 1000, 0, 75])
  assert.deepEqual(all(), [75, 77])
  const { phone } = JSON.parse(store.restore()[0])
  from(phone, 4, [1000, 1000, 0, 75], [3000, 3000, 0, 77])
  from(null, 5, [4000, 4000, 0, 78])
  assert.deepEqual(all(), [75, 77, 78], "after a restore it only adds")
})

test("the file for a phone is complete and in parts", () => {
  const store = newStore()
  for (const text of packages(20, Date.UTC(2026, 11, 30, 12))) store.apply(text)
  const texts = store.restore(100_000), all = texts.map((t) => JSON.parse(t))
  assert.equal(all.length > 5 && texts.every((t) => t.length < 200_000), true)
  assert.deepEqual(all.map((p) => [p.part, p.parts, p.phone, p.highestHeartRate]), all.map((_, i) => [i + 1, all.length, all[0].phone, 190]))
  const copy = newStore()
  all.forEach((p, i) => copy.apply(JSON.stringify({ ...p, number: i + 1 })))
  const rows = (s, table) => s.db.prepare(`SELECT * FROM ${table} ORDER BY type, source, day, start`).all()
  for (const table of ["sample", "session"]) assert.deepEqual(rows(copy, table), rows(store, table))
  // The app reads the same file: RestoreTest.kt
  const path = new URL("../../vectors/restore.json", import.meta.url)
  if (process.env.WRITE_VECTORS === "1") {
    const small = newStore(), { key } = vectors("sealed.json")
    small.setMeta("order", JSON.stringify({ sleep: ["b", "a"], weight: ["scale"] }))
    small.setMeta("chosen", JSON.stringify({ sleep: "1" }))
    small.setMeta("person", "1 Ada B")
    small.setMeta("profile", JSON.stringify({ birthday: "1988-04-12", sex: "female", height: 170.5, heartMedicine: null }))
    send(small, 1, weight([1000, 1000, 3600, 75.5]), { type: "sleep", source: "a \"band\"", day: 0, rows: [[1000, 5000, 0, "Nacht für zwei", "L0-2,D2-4"]] })
    const given = small.restore(50)
    writeFileSync(path, JSON.stringify({ key, file: sealAll(key, given).toString("base64"), phone: JSON.parse(given[0]).phone, sheets: given.flatMap((t) => JSON.parse(t).sheets.map((s) => JSON.stringify(s))) }, null, 1) + "\n")
  }
  const { key, file, phone, sheets } = vectors("restore.json"), read = parts(key, Buffer.from(file, "base64"))
  assert.deepEqual([read.length, read[1].phone, ...read.flatMap((p) => p.sheets.map((s) => JSON.stringify(s)))], [2, phone, ...sheets])
})

test("a database from before phones had numbers gets them", () => {
  const path = join(work, "old.db"), old = new Store(path)
  for (const table of ["sample", "session"]) old.db.exec(`ALTER TABLE ${table} DROP COLUMN phone`)
  old.close()
  const store = new Store(path)
  send(store, 1, weight([1000, 1000, 0, 75]))
  store.close()
  const again = new Store(path)
  assert.deepEqual(again.days("weight"), [[0, 75, "scale"]])
  again.close()
})

test("the copy for the backup is complete, and renewed when it is old", t => {
  const store = newStore(), path = join(work, "backup.db"), HOUR = 3_600_000
  send(store, 1, weight([1000, 1000, 0, 75]))
  writeFileSync(`${path}.new`, "left from a crash")
  assert.equal(store.copyTo(path, HOUR), true)
  send(store, 2, weight([1000, 1000, 0, 80]))
  const days = () => { const copy = new Store(path); try { return copy.days("weight") } finally { copy.close() } }
  assert.deepEqual(days(), [[0, 75, "scale"]])
  assert.equal(store.copyTo(path, HOUR), false)
  const clock = t.mock.method(Date, "now", () => Math.floor(statSync(path).mtimeMs))
  assert.equal(store.copyTo(path, HOUR), false, "in the millisecond it was made")
  clock.mock.restore()
  utimesSync(path, new Date(), new Date(Date.now() - 2 * HOUR))
  assert.equal(store.copyTo(path, HOUR), true)
  assert.deepEqual(days(), [[0, 80, "scale"]])
  assert.equal(existsSync(`${path}.new`), false)
  store.db.close()
  utimesSync(path, new Date(0), new Date(0))
  assert.throws(() => store.copyTo(path, HOUR))
  assert.equal(statSync(path).size > 0, true)
})

test("the dashboard answers its owner only", async () => {
  const store = newStore()
  // At noon: early in the morning the last night is not over yet.
  for (const text of packages(70, Date.UTC(2026, 11, 30, 12))) store.apply(text)
  let fetched = 0
  const web = createWeb({ store, status: () => ({ error: null }), fetchNow: async () => { fetched++ }, owner: "me@example" })
  await new Promise((done) => web.listen(0, "127.0.0.1", done))
  const get = (path, headers = {}, method = "GET") => fetch(`http://127.0.0.1:${web.address().port}${path}`, { method, headers: { "tailscale-user-login": "me@example", ...headers } })
  try {
    assert.equal((await get("/", { "tailscale-user-login": "you@example" })).status, 403)
    assert.equal((await get("/api/summary", { "sec-fetch-site": "cross-site", "sec-fetch-mode": "cors" })).status, 403)
    const page = await get("/")
    assert.match(page.headers.get("content-security-policy"), /default-src 'none'/)
    const summary = await (await get("/api/summary")).json()
    assert.equal(summary.nights.length, 69)
    assert.equal(summary.days.weight.length > 60, true)
    assert.equal(summary.days.heart_rate, undefined)
    assert.deepEqual([summary.days.waist.length, summary.days.right_thigh.length, summary.days.left_thigh], [10, 3, []])
    assert.deepEqual([summary.days.waist_to_height.length, summary.days.body_fat_estimate.length, summary.profile], [10, 9, undefined])
    assert.deepEqual(["respiratory_rate", "oxygen_saturation", "skin_temperature", "mindfulness"].map((type) => summary.days[type].length), [69, 69, 62, 35])
    assert.equal(summary.bloodPressure.length, 36)
    const [{ start, end, heart, zones, title, source, heartSource, others }] = summary.activities
    assert.equal(heart.length, 384)
    assert.deepEqual([title, source, heartSource, ...others.flatMap((r) => [r.source, r.heartSource])].map((s) => s.split("/")[1] ?? s), ["Rowing", "Concept2 PM5", "Polar H10", "Amazfit Helio Strap", "Amazfit Helio Strap"])
    assert.deepEqual([summary.activities[0].chosen, summary.activities[1].title, summary.activities[1].chosen], [undefined, "Krafttraining", "Powerlifting"])
    assert.equal(zones.reduce((a, b) => a + b), end - start)
    assert.equal((await (await get(`/api/heart?from=${start}&to=${end}`)).json()).length, 32)
    assert.equal((await get("/api/heart?from=0&to=99999999999")).status, 400)
    assert.equal((await get("/api/fetch", {}, "POST")).status, 200)
    assert.equal(fetched, 1)
    for (const path of ["/config.json", "/../crypto.mjs", "/api/fetch"]) assert.equal((await get(path)).status, 404)
  } finally {
    web.close()
    web.closeAllConnections()
  }
})
