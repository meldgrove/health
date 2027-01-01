// The copy on the server: every sheet as the phone last sent it.
import { randomInt } from "node:crypto"
import { renameSync, rmSync, statSync } from "node:fs"
import { DatabaseSync } from "node:sqlite"
import {
  againstUsual, appOf, bestSource, combined, covers, decodeStages, DETAILS, heartRateSource, HOUR, inOrder, meant, nightly, nights, ownHeartRateSource, pickPressure, pickSource, stepsPerDay, timePerDay, TYPED, workouts
} from "./public/numbers.mjs"

// Every type the phone sends: vectors/types.json. A package with any other is refused as a whole.
export const SAMPLES = [
  "steps", "heart_rate", "resting_heart_rate", "hrv", "weight", "body_fat", "muscle", "hrv_sdnn", "respiratory_rate", "skin_temperature",
  "oxygen_saturation", "vo2_max", "systolic", "diastolic", "distance", "speed", "power", "cycling_cadence", "step_cadence",
  "elevation_gained", "active_calories", "total_calories", "sport", "waist", "chest", "hips", "right_upper_arm", "left_upper_arm", "right_thigh", "left_thigh",
  "feeling", "alcohol", "caffeine", "last_caffeine", "last_meal", "meal_to_sleep", "intermittent_fasting", "water_fasting", "screen_to_sleep",
  "read_in_bed", "shared_bed", "slept_away", "stress", "daylight", "company", "worked_from_home", "travel", "nap", "sauna", "cold_bath", "stretching",
  "nicotine", "cannabis", "melatonin", "magnesium", "painkillers", "illness", "pain", "headache", "period", "sex",
  "sleep_rating", "readiness", "unusual_night", "neck", "narrow_waist"
]
export const SESSIONS = ["sleep", "activity", "mindfulness"]

const AT_NIGHT = ["hrv", "hrv_sdnn"]

/** Measured over a stretch of time. What two of them share counts once. */
const STRETCHES = ["steps", "distance", "elevation_gained", "active_calories", "total_calories", "sleep", "mindfulness"]

const isNumber = Number.isFinite
const isTime = Number.isSafeInteger

export class Store {
  constructor(path) {
    this.db = new DatabaseSync(path)
    this.db.exec(`
      PRAGMA busy_timeout = 10000;
      PRAGMA journal_mode = WAL;
      CREATE TABLE IF NOT EXISTS sheet (type TEXT NOT NULL, source TEXT NOT NULL, day INTEGER NOT NULL, number INTEGER NOT NULL, PRIMARY KEY (type, source, day)) WITHOUT ROWID;
      CREATE TABLE IF NOT EXISTS sample (
        type TEXT NOT NULL, source TEXT NOT NULL, day INTEGER NOT NULL, start INTEGER NOT NULL, end INTEGER NOT NULL, offset_s INTEGER NOT NULL, value REAL NOT NULL,
        PRIMARY KEY (type, source, day, start)
      ) WITHOUT ROWID;
      CREATE INDEX IF NOT EXISTS sample_time ON sample (type, start);
      CREATE TABLE IF NOT EXISTS session (
        type TEXT NOT NULL, source TEXT NOT NULL, day INTEGER NOT NULL, start INTEGER NOT NULL, end INTEGER NOT NULL, offset_s INTEGER NOT NULL, title TEXT NOT NULL, stages TEXT NOT NULL
      );
      CREATE INDEX IF NOT EXISTS session_day ON session (type, source, day);
      CREATE TABLE IF NOT EXISTS other_sheet (
        phone INTEGER NOT NULL, type TEXT NOT NULL, source TEXT NOT NULL, day INTEGER NOT NULL, number INTEGER NOT NULL, PRIMARY KEY (phone, type, source, day)
      ) WITHOUT ROWID;
      CREATE TABLE IF NOT EXISTS meta (name TEXT PRIMARY KEY, value) WITHOUT ROWID;
    `)
    // phone: which phone the row is from, if not from the one that has everything.
    for (const table of ["sample", "session"]) {
      if (!this.db.prepare(`PRAGMA table_info(${table})`).all().some((c) => c.name === "phone")) this.db.exec(`ALTER TABLE ${table} ADD COLUMN phone INTEGER`)
    }
    // Only for a night with another time zone at its start; offset_s is that at its end.
    if (!this.db.prepare("PRAGMA table_info(session)").all().some((c) => c.name === "start_offset_s")) this.db.exec("ALTER TABLE session ADD COLUMN start_offset_s INTEGER")
  }

  close() { this.db.close() }

  /**
   * Writes a copy to path for a backup program, unless the one there is
   * younger than maxAge. The database itself changes while it is being read;
   * the copy is complete, and only takes its place after a check.
   */
  copyTo(path, maxAge) {
    // The clock counts whole milliseconds, the file's time has parts of one.
    const age = Date.now() - Math.floor(statSync(path, { throwIfNoEntry: false })?.mtimeMs ?? 0)
    if (age >= 0 && age < maxAge) return false
    const draft = `${path}.new`
    rmSync(draft, { force: true })
    this.db.prepare("VACUUM INTO ?").run(draft)
    const copy = new DatabaseSync(draft, { readOnly: true })
    try {
      const [result] = Object.values(copy.prepare("PRAGMA quick_check(1)").get())
      if (result !== "ok") throw new Error(`the copy is damaged (${result})`)
    } finally { copy.close() }
    renameSync(draft, path)
    return true
  }

  meta(name) { return this.db.prepare("SELECT value FROM meta WHERE name = ?").get(name)?.value ?? null }
  setMeta(name, value) { this.db.prepare("INSERT OR REPLACE INTO meta VALUES (?, ?)").run(name, value) }

  /** What the person told about themselves: birthday, sex, height and more. Empty until the phone sends it. */
  profile() { return JSON.parse(this.meta("profile") ?? "{}") }

  /**
   * Stores the text of a package, all of it or nothing. A sheet replaces the
   * one before, unless that came with a higher number. Throws on what it does
   * not understand.
   *
   * A new phone may have only a part of a day. So a sheet only replaces what the
   * same phone sent, and what it has for the same time: of a stretch of time only what
   * it covers, or a part would take the place of the whole. The phone that has read
   * the file from restore() takes over everything.
   */
  apply(text) {
    const { version, number, phone = null, highestHeartRate, profile, order, chosen = [], person = null, sheets } = JSON.parse(text)
    if (version !== 1 || !isTime(number) || (phone !== null && !isTime(phone)) || !Array.isArray(sheets)) throw new Error("This package is from a newer version of the app.")
    const sample = this.db.prepare("INSERT INTO sample VALUES (?, ?, ?, ?, ?, ?, ?, ?)")
    const session = this.db.prepare("INSERT INTO session VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")
    this.db.exec("BEGIN IMMEDIATE")
    try {
      const own = this.#rowsOf(phone)
      // The numbers of two phones say nothing about each other: their clocks differ.
      const [sheetTable, columns, ...mine] = own === null ? ["sheet", "type, source, day, number"] : ["other_sheet", "phone, type, source, day, number", own]
      const newer = this.db.prepare(`SELECT 1 FROM ${sheetTable} WHERE ${own === null ? "" : "phone = ? AND "}type = ? AND source = ? AND day = ? AND number >= ?`)
      const mark = this.db.prepare(`INSERT OR REPLACE INTO ${sheetTable} (${columns}) VALUES (${own === null ? "" : "?, "}?, ?, ?, ?)`)
      const tableOf = (type) => SAMPLES.includes(type) ? "sample" : SESSIONS.includes(type) ? "session" : null
      // First all that these sheets replace goes, or it would still seem to cover something.
      const taken = sheets.filter(({ type, source, day, rows }) => {
        const table = tableOf(type)
        if (!table || typeof source !== "string" || !isTime(day) || !Array.isArray(rows)) throw new Error("This package holds something unknown.")
        if (newer.get(...mine, type, source, day, number)) return false
        this.db.prepare(`DELETE FROM ${table} WHERE type = ? AND source = ? AND day = ? AND phone IS ?`).run(type, source, day, own)
        mark.run(...mine, type, source, day, number)
        return true
      })
      for (const { type, source, day, rows } of taken) {
        const table = tableOf(type)
        // What overlaps may belong to the day before or after.
        const near = "type = ? AND source = ? AND day BETWEEN ? - 1 AND ? + 1 AND phone IS NOT ?"
        const others = this.db.prepare(`SELECT 1 FROM ${table} WHERE ${near} LIMIT 1`).get(type, source, day, day, own)
        const same = this.db.prepare(`DELETE FROM ${table} WHERE ${near} AND (start = ? OR (start < ? AND end > ?))`)
        const where = [type, source, day, day, own], stays = new Set()
        if (others && STRETCHES.includes(type)) {
          const before = this.db.prepare(`SELECT start, end FROM ${table} WHERE type = ? AND source = ? AND day BETWEEN ? - 1 AND ? + 1 AND phone IS ?`).all(...where)
          const arriving = taken.filter((s) => s.type === type && s.source === source && Math.abs(s.day - day) <= 1).flatMap((s) => s.rows)
          const here = [...before.map((r) => [r.start, r.end]), ...arriving].sort((a, b) => a[0] - b[0]), gone = this.db.prepare(`DELETE FROM ${table} WHERE ${near} AND start = ? AND end = ?`)
          for (const { start, end } of this.db.prepare(`SELECT start, end FROM ${table} WHERE ${near}`).all(...where)) if (covers(here, start, end)) gone.run(...where, start, end); else stays.add(start)
        }
        for (const [start, end, offset, value, stages, startOffset = null] of rows) {
          const valid = isTime(start) && isTime(end) && isTime(offset) && (table === "sample" ? isNumber(value) : typeof value === "string" && typeof stages === "string" && (startOffset === null || isTime(startOffset)))
          if (!valid) throw new Error("This package holds something unknown.")
          if (others && !STRETCHES.includes(type)) same.run(...where, start, end, start)
          // Only one can begin at the same time: the longer one, which the other phone has.
          if (table === "sample" && stays.has(start)) continue
          if (table === "sample") sample.run(type, source, day, start, end, offset, value, own)
          else session.run(type, source, day, start, end, offset, value, stages, own, startOffset)
        }
      }
      const last = own === null ? "number" : `number ${own}`
      if (number > (this.meta(last) ?? 0)) {
        this.setMeta(last, number)
        if (isTime(highestHeartRate)) this.setMeta("highest", highestHeartRate)
        if (profile) {
          // Only what changed on this phone: another one may know more, or something newer.
          const before = JSON.parse(this.meta(`profile ${phone}`) ?? "{}")
          const told = Object.fromEntries(Object.entries(profile).filter(([name, value]) => value !== (before[name] ?? null)))
          this.setMeta("profile", JSON.stringify({ ...this.profile(), ...told }))
          this.setMeta(`profile ${phone}`, JSON.stringify(profile))
        }
        if (person !== null && (own === null || this.meta("person") === null)) this.setMeta("person", person)
        // Older versions of the app send none.
        if (order) this.#setOrder(order, chosen, phone, own === null)
      }
      this.db.exec("COMMIT")
    } catch (e) {
      this.db.exec("ROLLBACK")
      throw e
    }
  }

  /**
   * What the person chose last counts, on whichever phone, until they take it back there. The first phone also says the
   * order of all other types. Another only adds those without any, because it does not know the sources of before.
   */
  #setOrder(order, chosen, phone, first) {
    // chosen: on which phone, by type.
    const all = JSON.parse(this.meta("order") ?? "{}"), by = JSON.parse(this.meta("chosen") ?? "{}"), own = String(phone)
    // What was chosen on this phone: when it told last, and now.
    const told = JSON.parse(this.meta(`order ${phone}`) ?? "{}"), now = Object.fromEntries(chosen.map((type) => [type, order[type]?.[0]]))
    for (const type of new Set([...Object.keys(order), ...Object.keys(told)])) {
      const back = by[type] === own && !(type in now)
      if (back) delete by[type]
      if (type in now && (now[type] !== told[type] || by[type] === own || (first && !by[type]))) by[type] = own
      else if (by[type] || !(back || (first ? order[type]?.length : !all[type]?.length))) continue
      all[type] = order[type] ?? []
    }
    this.setMeta("order", JSON.stringify(all))
    this.setMeta("chosen", JSON.stringify(by))
    this.setMeta(`order ${phone}`, JSON.stringify(now))
  }

  /**
   * What marks the rows of a phone: nothing for the one that has everything, which is the first one or
   * the one that restored it. Phones that sent before there were numbers have none.
   */
  #rowsOf(phone) {
    if (phone === this.meta("phone")) return null
    if (phone !== null && phone === this.meta("restored")) {
      for (const table of ["sample", "session"]) this.db.prepare(`UPDATE ${table} SET phone = NULL WHERE phone IS NOT NULL`).run()
      // The numbers of the phones before stay, or a package of theirs that comes late would bring back old values.
      const before = this.meta("phone") ?? 0
      this.db.prepare("INSERT OR REPLACE INTO other_sheet (phone, type, source, day, number) SELECT ?, type, source, day, number FROM sheet").run(before)
      this.db.exec("DELETE FROM sheet")
      this.db.prepare("UPDATE OR REPLACE meta SET name = ? WHERE name = 'number'").run(`number ${before}`)
      this.setMeta("restored", null)
    } else if (this.meta("phone") !== null || this.db.prepare("SELECT 1 FROM sheet LIMIT 1").get()) return phone ?? 0
    this.setMeta("phone", phone)
    return null
  }

  /**
   * Everything in the form of packages, for a phone to read. It then sends under the number it
   * finds in there, which tells that it has all of this.
   */
  restore(length = 2_000_000) {
    const texts = []
    let size = Infinity
    const phone = randomInt(1, 2 ** 48 - 1)
    for (const [types, columns] of [[SAMPLES, "start, end, offset_s, value"], [SESSIONS, "start, end, offset_s, title, stages, start_offset_s"]]) {
      const table = types === SAMPLES ? "sample" : "session"
      // What the person typed on two phones about one day counts once: the last one, as on the page. The app keeps one per day.
      const last = table === "session" ? "" : `AND (source != '${TYPED}' OR type = 'sport' OR NOT EXISTS (SELECT 1 FROM sample AS later
        WHERE later.type = sample.type AND later.source = sample.source AND later.day BETWEEN sample.day - 2 AND sample.day + 2 AND later.start > sample.start
        AND (later.start / 1000 + later.offset_s) / 86400 = (sample.start / 1000 + sample.offset_s) / 86400))`
      const rows = this.db.prepare(`SELECT ${columns} FROM ${table} WHERE type = ? AND source = ? AND day = ? ${last} ORDER BY start`)
      for (const { type, source, day } of this.db.prepare(`SELECT DISTINCT type, source, day FROM ${table} ORDER BY day`).all()) {
        const text = JSON.stringify({ type, source, day, rows: rows.all(type, source, day).map((row) => Object.values(row).filter((value) => value !== null)) })
        if (size + text.length > length) { texts.push([]); size = 0 }
        texts.at(-1).push(text)
        size += text.length
      }
    }
    const highestHeartRate = this.meta("highest"), profile = this.meta("profile")
    if (!texts.length && (profile ?? highestHeartRate) !== null) texts.push([])
    this.setMeta("restored", phone)
    if (profile) this.setMeta(`profile ${phone}`, profile)
    const order = this.meta("order"), chosen = JSON.stringify(Object.keys(JSON.parse(this.meta("chosen") ?? "{}"))), person = JSON.stringify(this.meta("person"))
    return texts.map((sheets, i) => `{"version":1,"part":${i + 1},"parts":${texts.length},"phone":${phone},"highestHeartRate":${highestHeartRate},"profile":${profile},"order":${order},"chosen":${chosen},"person":${person},"sheets":[${sheets.join(",")}]}`)
  }

  /** Decides between sources in the order the phone has for a type. */
  order(type) {
    const list = JSON.parse(this.meta("order") ?? "{}")[type]
    return inOrder(Array.isArray(list) ? list : [])
  }

  /** One value per day, from the best source: [day, value, source]. Steps added up, otherwise the last value. */
  days(type) { return pickSource(this.#perDay(type), this.order(type)) }

  #perDay(type) {
    if (type === "steps") return stepsPerDay(this.db.prepare("SELECT source, start, end, offset_s AS offset, value FROM sample WHERE type = 'steps' ORDER BY start").all())
    const value = AT_NIGHT.includes(type) ? "avg(value)" : "value"
    // HRV is measured at night: what comes after 18:00 belongs to the next day.
    const shift = AT_NIGHT.includes(type) ? 6 * HOUR / 1000 : 0
    return this.db.prepare(`SELECT (start / 1000 + offset_s + ${shift}) / 86400 AS on_day, source, ${value} AS value, max(start) FROM sample WHERE type = ? GROUP BY on_day, source`).all(type)
      .map((r) => [r.on_day, r.value, r.source])
  }

  /** The same for what may be measured all day, but only tells something asleep: the value of each night. See nightly. */
  asleep(type, nights) {
    const asleep = this.#during(type, nights, "sleep"), inNight = this.#during(type, nights, "whole")
    const rows = nightly(asleep, inNight, AT_NIGHT.includes(type) ? this.#perDay(type) : this.#during(type, nights, "parts"))
    return pickSource(type === "skin_temperature" ? againstUsual(rows) : rows, this.order(type))
  }

  /** The average in some stretches of each night, and how many readings there are. */
  #during(type, nights, stretches) {
    const times = nights.flatMap((night) => night[stretches].map(([start, end]) => [night.day, start, end]))
    // CROSS JOIN keeps SQLite to this order: one look into the index per stretch. DISTINCT, because sessions can overlap.
    return this.db.prepare(`
      WITH night AS (SELECT value ->> 0 AS on_day, value ->> 1 AS first, value ->> 2 AS last FROM json_each(?))
      SELECT on_day, source, avg(value) AS value, count(*) AS readings FROM (
        SELECT DISTINCT on_day, start, source, sample.value FROM night CROSS JOIN sample ON type = ? AND start >= first AND start < last
      ) GROUP BY on_day, source`).all(JSON.stringify(times), type).map((r) => [r.on_day, r.value, r.source, r.readings])
  }

  /** Newest first. Only whole readings: one half says nothing. */
  bloodPressure() {
    const readings = this.db.prepare(`
      SELECT upper.source, upper.start AS time, upper.offset_s AS offset, upper.value AS upper, lower.value AS lower FROM sample AS upper
      JOIN sample AS lower ON lower.type = 'diastolic' AND lower.start = upper.start AND lower.source = upper.source
      WHERE upper.type = 'systolic' ORDER BY upper.start DESC`).all()
    return pickPressure(readings, this.order("systolic"))
  }

  mindfulness() { return pickSource(timePerDay(this.sessions("mindfulness")), this.order("mindfulness")) }

  sessions(type) {
    return this.db.prepare("SELECT source, start, end, offset_s AS offset, title, stages, ifnull(start_offset_s, offset_s) AS startOffset FROM session WHERE type = ? ORDER BY start").all(type)
      .map((s) => ({ ...s, stages: decodeStages(s.stages, s.start) }))
  }

  /** What the person says an activity was, as the number of a sport by its start and end. */
  chosenSports() {
    const at = this.db.prepare("SELECT end FROM session WHERE type = 'activity' AND start = ?")
    return new Map(this.db.prepare("SELECT start, end, value FROM sample WHERE type = 'sport' AND source = ?").all(TYPED)
      .map((r) => [`${r.start} ${meant(r.end, at.all(r.start).map((s) => s.end)) ?? r.end}`, r.value]))
  }

  nights() { return nights(this.sessions("sleep"), this.order("sleep")) }

  /** Heart rate in a stretch of time by source: Map of source to [time, value]. */
  heartRates(from, to) {
    const rows = this.db.prepare("SELECT source, start, value FROM sample WHERE type = 'heart_rate' AND start >= ? AND start < ? ORDER BY start").all(from, to)
    return new Map([...Map.groupBy(rows, (r) => r.source)].map(([source, own]) => [source, own.map((r) => [r.start, r.value])]))
  }

  /** The same from the best source. */
  heart(from, to) {
    const all = this.heartRates(from, to)
    return all.get(bestSource(all.keys(), this.order("heart_rate"))) ?? []
  }

  /** The activities, each with its recordings. */
  workouts() {
    const types = Object.entries(DETAILS).flatMap(([kind, own]) => own.map((type) => [type, kind]))
    const found = this.db.prepare(`SELECT DISTINCT type FROM sample WHERE type IN (${types.map(() => "?")}) AND source = ? AND start >= ? AND start < ? AND end <= ?`)
    const kinds = new Map(types)
    return workouts(this.sessions("activity"), ({ source, start, end }) => new Set(found.all(...kinds.keys(), source, start, end, end).map((r) => kinds.get(r.type))).size)
  }

  /** The sources with an activity of their own during a time. What they measured belongs to that. */
  recorders(from, to) {
    return this.db.prepare("SELECT DISTINCT source FROM session WHERE type = 'activity' AND start < ? AND end > ?").all(to, from).map((r) => r.source)
  }

  /** What a source measured during a session, then what other devices of the same app did. */
  measured({ source, start, end }) {
    const types = [...Object.values(DETAILS).flat(), "sport"], app = appOf(source)
    const rows = this.db.prepare(`SELECT source, type, start, end, value FROM sample WHERE type IN (${types.map(() => "?")})
      AND start >= ? AND start < ? AND end <= ? AND (source = ? OR substr(source, 1, ?) = ?) ORDER BY start`).all(...types, start, end, end, app, app.length + 1, `${app}/`)
    const all = Map.groupBy(rows, (r) => r.source)
    return [source, ...[...all.keys()].filter((s) => s !== source).sort()].map((s) => ({ source: s, start, end, samples: Object.groupBy(all.get(s) ?? [], (r) => r.type) }))
  }

  /**
   * The details of an activity. The first recording leads, and the others only add what that did
   * not measure. Last come devices of the same apps, unless they have a recording of their own
   * during that time. No other app: it may have counted something else. sport: what the person chose.
   */
  details(recordings, sport) {
    const all = recordings.map((r) => this.measured(r))
    const recorders = this.recorders(Math.min(...recordings.map((r) => r.start)), Math.max(...recordings.map((r) => r.end)))
    const rest = all.flatMap((own) => own.slice(1)).filter((r) => !recorders.includes(r.source))
    return combined([...all.map((own) => own[0]), ...rest], sport ?? all[0][0].samples.sport?.[0].value ?? 0)
  }

  /** What an activity shows, and where it comes from. alone: only what belongs to this recording. */
  heartDuring({ source, start, end }, alone) {
    const all = this.heartRates(start, end), best = alone ? ownHeartRateSource(all, source, this.recorders(start, end)) : heartRateSource(all, source)
    return { heartSource: best ?? null, heart: all.get(best) ?? [] }
  }
}
