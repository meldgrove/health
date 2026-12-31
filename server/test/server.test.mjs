// Run in server/: npm test
import { after, test } from "node:test"
import assert from "node:assert/strict"
import { existsSync, mkdtempSync, readFileSync, rmSync, statSync, utimesSync, writeFileSync } from "node:fs"
import { tmpdir } from "node:os"
import { join } from "node:path"
import { hash, newKey, open, readToken, seal, writeToken } from "../crypto.mjs"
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
  const { nights, usual, trends, zones, sources, orders, heartRateSources, workouts, meant } = vectors("numbers.json")
  assert.deepEqual([...sources.given].sort(Numbers.inOrder()), sources.sorted)
  for (const { list, given, sorted } of orders) assert.deepEqual([...given].sort(Numbers.inOrder(list)), sorted)
  for (const { recorder, times, others, expected } of heartRateSources) {
    const readings = new Map(Object.entries(times).map(([source, own]) => [source, own.map((t) => [t, 100])]))
    assert.equal((others ? Numbers.ownHeartRateSource(readings, recorder, others) : Numbers.heartRateSource(readings, recorder)) ?? null, expected)
  }
  for (const { end, ends, expected } of meant) assert.equal(Numbers.meant(end, ends), expected)
  for (const { given, expected } of workouts) {
    assert.deepEqual(Numbers.workouts(given.map(([source, start, end, details]) => ({ source, start, end, details })), (s) => s.details).map((group) => group.map((s) => [s.source, s.start])), expected)
  }
  const found = Numbers.nights(nights.sessions.map((s) => ({ ...s, stages: Numbers.decodeStages(s.stages, s.start) })))
  assert.deepEqual([...found.values()].map((n) => ({
    day: n.day, source: n.source, start: n.start, end: n.end, asleep: n.asleep, deep: Numbers.total(n, "D"), awake: Numbers.total(n, "A")
  })).sort((a, b) => a.day - b.day), nights.expected)
  const values = new Map(usual.values)
  assert.deepEqual(Numbers.usual(values, usual.today), usual.expected)
  assert.equal(Numbers.usual(new Map([...values].slice(-6)), usual.today), null)
  for (const { period, running, enough, values: own, average, change, points } of trends) {
    const t = Numbers.trend(own ? new Map(own) : values, Numbers.PERIODS[period], usual.today, running, enough)
    assert.deepEqual([t.average, t.change, t.points.map((p) => p.value)].flat().map((v) => v && Number(v.toFixed(6))), [average, change, ...points])
  }
  for (const { readings, end, highest, expected } of zones) assert.deepEqual(Numbers.zoneTimes(readings, end, highest), expected)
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
  assert.deepEqual([...store.chosenSports()], [["1000 2000", "Powerlifting"]])
  send(store, 2, { type: "activity", source: "a.band", day: 0, rows: [[1000, 1300, 0, "", ""], [1000, 2100, 0, "", ""]] })
  assert.deepEqual([...store.chosenSports()], [["1000 2100", "Powerlifting"]], "not the short one with the same start")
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
