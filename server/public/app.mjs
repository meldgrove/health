import { chart, el, scale } from "./charts.mjs"
import { APPLE, DAY, HOUR, MINUTE, PERIODS, REST, TYPED, ZEPP, average, bestSource, dayOf, earlier, gaps, later, lowest, missingTime, number, offsetAt, runs, speedText, speedTitle, total, trend, usual } from "./numbers.mjs"

const time = (millis) => {
  const minutes = Math.round(millis / MINUTE)
  return minutes < 60 ? `${minutes} min` : `${Math.floor(minutes / 60)} h ${minutes % 60} min`
}
const shortTime = (millis) => {
  const minutes = Math.round(millis / MINUTE)
  return `${Math.floor(minutes / 60)}:${String(minutes % 60).padStart(2, "0")}`
}
const plain = (unit, digits) => ({ text: (v) => number(v, digits) + unit, short: (v) => number(v, digits), change: (v) => number(v, digits) })
const signed = (v) => { const amount = number(Math.abs(v), 1); return amount === number(0, 1) ? amount : (v > 0 ? "+" : "−") + amount }
const pair = ([upper, lower]) => `${number(upper)}/${number(lower)}`
// lasting: hardly changes from day to day, so the newest value still tells something. tape: measured once a week or less.
// against: already a difference, so it has no change of its own.
// seldom: not measured every day. sessions: the time of what somebody does on some days. pair: two numbers, never shown alone. Both have no usual range.
// optional: left out until its first value. note: what the name does not tell. scale: only an estimate, by this app or by most scales, so not among the tiles.
const tape = (title) => ({ title, color: "--body", lasting: true, tape: true, optional: true, ...plain(" cm", 1) })
const MEASURES = {
  sleep: { title: "Sleep", color: "--sleep", text: time, short: shortTime, change: time },
  respiratory_rate: { title: "Breathing rate", color: "--sleep", optional: true, note: "The average during sleep", ...plain(" per min", 1) },
  oxygen_saturation: { title: "Blood oxygen", color: "--sleep", optional: true, note: "The average during sleep", ...plain(" %", 1) },
  skin_temperature: {
    title: "Skin temperature vs. usual", color: "--sleep", optional: true, against: true, note: "Calculated: the average during sleep minus what was usual in the 60 nights before",
    ...plain(" °C", 1), text: (v) => `${signed(v)} °C`, short: signed
  },
  hrv: { title: "HRV (RMSSD)", color: "--heart", ...plain(" ms", 0) },
  hrv_sdnn: { title: "HRV (SDNN)", color: "--heart", optional: true, note: "Calculated in another way than RMSSD. The two can't be compared", ...plain(" ms", 0) },
  resting_heart_rate: { title: "Resting heart rate", color: "--heart", ...plain(" bpm", 0) },
  blood_pressure: { title: "Blood pressure", color: "--heart", optional: true, pair: true, note: "Upper and lower, as the average of each day", text: (v) => `${pair(v)} mmHg` },
  vo2_max: { title: "VO₂ max", color: "--heart", optional: true, seldom: true, note: "Most devices estimate it from pulse and pace", ...plain(" ml/kg/min", 1) },
  steps: { title: "Steps", color: "--steps", running: true, ...plain("", 0), short: (v) => (v >= 1000 ? `${number(v / 1000, 1)}k` : number(v)) },
  mindfulness: { title: "Mindfulness", color: "--steps", running: true, sessions: true, optional: true, note: "The average of days with a session", text: time, short: shortTime, change: time },
  weight: { title: "Weight", color: "--body", lasting: true, ...plain(" kg", 1) },
  waist: tape("Waist"), narrow_waist: tape("Narrowest waist"), chest: tape("Chest"), hips: tape("Hips"), neck: tape("Neck"),
  right_upper_arm: tape("Right upper arm"), left_upper_arm: tape("Left upper arm"), right_thigh: tape("Right thigh"), left_thigh: tape("Left thigh"),
  waist_to_height: { ...tape("Waist to height"), note: "Calculated: the waist at the navel divided by the height", ...plain("", 2) },
  body_fat_estimate: {
    ...tape("Body fat estimate"), scale: true, note: "Calculated from height and tape with a formula of the US Navy. It can be off by 3 to 4 percentage points", ...plain(" %", 1)
  },
  body_fat: { title: "Body fat", color: "--body", lasting: true, optional: true, scale: true, ...plain(" %", 1) },
  muscle: { title: "Muscle", color: "--body", lasting: true, optional: true, scale: true, ...plain(" %", 1) }
}
const STAGES = { A: ["Awake", "--awake"], R: ["REM", "--rem"], L: ["Light", "--light"], D: ["Deep", "--deep"], S: ["Asleep", "--sleep"] }
const LANES = ["A", "R", "L", "D"]
const SOURCES = { "nodomain.freeyourgadget.gadgetbridge": "Gadgetbridge", "com.health.openscale": "openScale", [ZEPP]: "Zepp export", [APPLE]: "Apple Health", [TYPED]: "your own entries" }

const color = (name) => `var(${name})`
/** "sleep, HRV and steps" */
const listed = (names) => names.length < 2 ? names.join() : `${names.slice(0, -1).join(", ")} and ${names.at(-1)}`
/** "Amazfit Helio Strap, through Gadgetbridge". An app without a known name is left out if there is a device. */
function sourceName(source) {
  const [app, device, kind] = source.split("/")
  if (kind === "manual") return `a manual entry in ${SOURCES[app] ?? app}`
  const name = device || (kind === "strap" ? "a chest strap" : "")
  return name ? [name, SOURCES[app]].filter(Boolean).join(", through ") : SOURCES[app] ?? app
}
const utc = (options) => new Intl.DateTimeFormat("en-GB", { timeZone: "UTC", ...options })
const formats = { day: utc({ day: "numeric", month: "short" }), long: utc({ weekday: "long", day: "numeric", month: "long" }), week: utc({ weekday: "short", day: "numeric", month: "short" }), month: utc({ month: "short", year: "2-digit" }), full: utc({ day: "numeric", month: "short", year: "numeric" }), whole: utc({ month: "short", year: "numeric" }), clock: utc({ hour: "2-digit", minute: "2-digit", hourCycle: "h23" }) }
const day = (d, kind = "day") => formats[kind].format(d * DAY)
/** The clock at a time where the phone was. */
const clock = (t, offset) => formats.clock.format(t + offset * 1000)
const here = (t) => -new Date(t).getTimezoneOffset() * 60
const local = (t) => clock(t, here(t))
const moment = (t) => `${dayOf(t, here(t)) === today() ? "today" : day(dayOf(t, here(t)))}, ${local(t)}`
const today = () => dayOf(Date.now(), here(Date.now()))
const range = (measure, u) => [...new Set([measure.short(u.low), measure.short(u.high)])].join(" to ")

let data
/** What has values, or should have. */
const shown = () => Object.keys(MEASURES).filter((name) => !MEASURES[name].optional || data.values[name].size)
let period = "month"
/** The last day of the trends. Null: today, also after midnight. */
let trendEnd = null
let shownNight = null
/** Which recording, also after new ones arrive. Without one the first of the newest activity. */
let shownRecording = null

// ---- parts -------------------------------------------------------------------

const card = (...children) => el("section", { class: "card" }, ...children)
const dot = (name, square) => el("i", { class: square ? "dot square" : "dot", style: `--c:var(${name})` })

/** "7 h 12 min" with large digits, but "/500 m" is a unit. */
function value(text, { after = "", big = false } = {}) {
  const parts = text.split(/((?<! \/\d*)[+−]?\d[\d.,:]*)/).filter(Boolean).map((part) => (/^[+−]?\d/.test(part) ? el("b", {}, part) : part))
  return el("p", { class: big ? "value big" : "value" }, ...parts, after)
}

/**
 * A title with a text beside it that a chart can change. clear: lets go of what was clicked there.
 * other: a longer text that can follow. Its room is kept, or the chart would move under the pointer.
 */
function head(title, text = "", other = null) {
  const content = (now, clear) => [now, clear ? el("button", { class: "clear", "aria-label": "Choose nothing", onclick: clear }, "×") : ""]
  // The room comes first, because the title stands on the line of the first one, and a text can be empty.
  const live = el("span", {}, text), room = other === null ? [] : [content(other, () => {}), text].map((it) => el("span", { class: "room" }, it))
  return { node: el("div", { class: "head" }, el("h3", {}, title), el("span", { class: "soft rooms" }, room, live)), show: (now, clear) => live.replaceChildren(...content(now ?? text, clear)) }
}

function closest(split, t, away = 5 * MINUTE) {
  const run = split.find((r) => t >= r[0][0] - away && t <= r.at(-1)[0] + away)
  return run?.reduce((a, b) => (Math.abs(b[0] - t) < Math.abs(a[0] - t) ? b : a))
}
const bpm = (split, t) => { const found = closest(split, t); return found ? `${number(found[1])} bpm` : "no value" }

function meter(measure, v, u) {
  const x = (n) => 6 + 88 * Math.min(Math.max((n - u.min) / (u.max - u.min || 1), 0), 1)
  const svg = el("svg", { viewBox: "0 0 100 16", height: 20, "aria-hidden": "true" },
    el("rect", { x: 0, y: 6.5, width: 100, height: 3, rx: 1.5, fill: "var(--hair)" }),
    el("rect", { x: x(u.low) - 2, y: 5, width: x(u.high) - x(u.low) + 4, height: 6, rx: 3, fill: "var(--soft)", opacity: 0.45 }),
    el("circle", { cx: x(v), cy: 8, r: 6, fill: "var(--card)" }), el("circle", { cx: x(v), cy: 8, r: 4.5, fill: color(measure.color) }))
  return svg
}

// ---- today -------------------------------------------------------------------

function tile(name) {
  const measure = MEASURES[name], newest = data.bloodPressure.find((r) => dayOf(r.time, r.offset) <= today())
  // Of blood pressure the newest reading, not the average of the day.
  const values = measure.pair && newest ? new Map([...data.values[name], [dayOf(newest.time, newest.offset), [newest.upper, newest.lower]]]) : data.values[name]
  const now = values.get(today()), u = measure.pair || measure.sessions ? null : usual(values, today(), data.sources[name])
  // What was measured this evening can belong to tomorrow.
  const last = Math.max(...[...values.keys()].filter((d) => d <= today()))
  if (now === undefined && measure.lasting && values.has(last)) return el("section", { class: "card tile" },
    el("div", {}, el("h3", { class: "soft" }, dot(measure.color), measure.title), value(measure.text(values.get(last)))), el("div", { class: "soft" }, `on ${day(last)}`))
  return el("section", { class: "card tile" },
    el("div", {}, el("h3", { class: "soft" }, dot(measure.color), measure.title),
      now === undefined ? el("p", { class: "none" }, "No value today") : value(measure.text(now), { after: measure.running ? " so far" : "" })),
    el("div", { class: "soft" }, now === undefined
      ? values.has(last) ? [day(last), el("br"), measure.text(values.get(last))] : "none so far"
      // A day that is not over can't be compared with whole ones.
      : u && measure.running ? `Usually ${range(measure, u)} a day`
      : u ? [meter(measure, now, u), range(measure, u)]
      : measure.pair ? `at ${clock(newest.time, newest.offset)}` : measure.sessions ? "" : "Usual range after a week with the same device"))
}

function heartToday() {
  const night = data.nights.get(today())
  const midnight = new Date().setHours(0, 0, 0, 0)
  const from = Math.min(midnight - 2 * HOUR, night?.start ?? Infinity), until = new Date(midnight + 1.5 * DAY).setHours(0, 0, 0, 0)
  const title = head("Heart rate", `since ${local(from)}, bpm`)
  const box = card(title.node)
  // One source each for the evening before and today, as in the app: one that has stopped does not hide the other.
  Promise.all([[from, midnight], [midnight, until]].map(([a, b]) => fetchJson(`api/heart?from=${a}&to=${b}`))).then((both) => both.flat()).then((readings) => {
    const split = runs(readings), now = Date.now()
    box.append(chart({
      label: readings.length ? `Heart rate since ${local(from)}, last value ${readings.at(-1)[1]} at ${local(readings.at(-1)[0])}` : "No heart rate yet",
      height: 190, axis: 44,
      onPoint: (at, clear) => title.show(at === null ? null : ((t) => `${local(t)} · ${t > now ? "later today" : bpm(split, t)}`)(from + at * (until - from)), clear),
      draw({ wide, height, grid, line, text, bar, add }) {
        const x = (t) => (t - from) / (until - from) * wide
        const y = scale(Math.min(40, ...readings.map((r) => r[1] - 5)), Math.max(160, ...readings.map((r) => r[1] + 5)), height)
        for (const v of [50, 100, 150]) grid(y(v), String(v))
        for (const run of split) line(run.map(([t, v]) => [x(t), y(v)]), "var(--heart)")
        if (!split.length) text("No heart rate yet", wide / 2, (y(100) + y(150)) / 2)
        if (night) {
          if (!night.stages.length) add("rect", { x: x(night.start), y: height + 6, width: x(night.end) - x(night.start), height: 12, fill: "var(--sleep)" })
          for (const s of night.stages) add("rect", { x: x(s.start), y: height + 6, width: x(s.end) - x(s.start), height: 12, fill: color(STAGES[s.kind][1]) })
          text(`Asleep ${ends(night).map((t) => clockOf(night, t)).join(" to ")}`, x((night.start + night.end) / 2), height + 34)
        }
        for (const a of data.activities.filter((a) => a.end > from)) {
          bar(x(a.start), height + 6, Math.max(4, x(a.end) - x(a.start)), 12, "var(--heart)", 2)
          text(nameOf(a), x((a.start + a.end) / 2), height + 34)
        }
        add("line", { x1: x(now), x2: x(now), y1: 0, y2: height + 18, stroke: "var(--hair)", "stroke-width": 1.5 })
      }
    }))
  }).catch(failed)
  return box
}

// ---- trends ------------------------------------------------------------------

function trendCard(name) {
  const measure = MEASURES[name], p = PERIODS[period], all = p === PERIODS.all, end = all ? today() : trendEnd ?? today()
  const of = (values) => trend(values, p, today(), measure.running, measure.tape ? 1 : undefined, data.sources[name], end)
  // The first one stands for both halves of a pair: they always come together.
  const both = measure.pair && [0, 1].map((i) => of(new Map([...data.values[name]].map(([d, v]) => [d, v[i]])))), t = both ? both[0] : of(data.values[name])
  const each = (get) => both ? both.map(get) : get(t)
  const amount = t.change === null || both || measure.against ? null : measure.change(Math.abs(t.change))
  const change = amount === null ? "" : amount === measure.change(0) ? `same as ${p.before}` : `${t.change > 0 ? "+" : "−"}${amount} vs. ${p.before}`
  if (t.average === null) return card(head(measure.title, change).node, el("p", { class: "none" }, end === today() && data.values[name].has(today()) ? "Only today so far" : "No values in this period"))
  const label = all || p.step > 1 ? "month" : "day", average = measure.text(each((one) => one.average))
  const title = head(measure.title, change, `average ${average}`)
  // A day without what nobody measures every day is no gap.
  const missing = measure.lasting || measure.pair || measure.sessions || measure.seldom ? [] : gaps(t.points)
  const mean = () => value(average, { after: " average" })
  const single = (i) => {
    const { from, to, value: found } = t.points[i]
    // A day that is not over is no low one.
    const after = all ? ` in ${day(to, "whole")}` : from !== to ? ` week to ${day(to)}` : measure.running && to === today() ? " so far today" : ` on ${day(to)}`
    return found === null ? el("p", { class: "value" }, el("b", {}, "No value"), after) : value(measure.text(each((one) => one.points[i].value)), { after })
  }
  // The room of the tallest one is kept here too. Which one wraps depends on the width, so all of them are there.
  const live = el("div", {}, mean()), large = el("div", { class: "rooms" }, [mean(), ...t.points.map((_, i) => single(i))].map((it) => el("div", { class: "room" }, it)), live)
  return card(title.node, large, measure.note && el("p", { class: "soft note" }, `${measure.note}.`), chart({
    label: `${measure.title}, ${p.title}: average ${average}. ${change}`, height: 80, slots: t.points.length,
    onPoint(at, clear) {
      title.show(at === null ? null : `average ${average}`, clear)
      live.replaceChildren(at === null ? mean() : single(Math.min(Math.floor(at * t.points.length), t.points.length - 1)))
    },
    draw({ wide, height, grid, line, bar, add, axis }) {
      const lines = both || [t], values = lines.flatMap((one) => one.points.map((q) => q.value)).filter((v) => v !== null), slot = wide / t.points.length
      const x = (i) => (i + 0.5) * slot
      // Or an empty place would look like 0, or like a low value.
      for (const [from, to] of missing) add("rect", { x: from * slot, y: 0, width: (to - from + 1) * slot, height, fill: "var(--soft)", opacity: 0.13 })
      for (const i of t.devices) add("line", { x1: i * slot, x2: i * slot, y1: 0, y2: height, stroke: "var(--soft)", "stroke-width": 1.5, "stroke-dasharray": "4 4" })
      if (measure.running) {
        grid(height)
        const w = Math.min(24, slot - Math.min(2, slot / 3))
        t.points.forEach((q, i) => { if (q.value !== null) { const h = q.value / Math.max(...values) * (height - 4); bar(x(i) - w / 2, height - h, w, h, color(measure.color)) } })
      } else {
        const pad = (Math.max(...values) - Math.min(...values)) * 0.1 || 1
        const y = scale(Math.min(...values) - pad, Math.max(...values) + pad, height, 6)
        for (const one of lines) {
          grid(y(one.average))
          let run = []
          one.points.forEach((q, i) => {
            if (q.value !== null) run.push([x(i), y(q.value)])
            // What hardly changes is measured now and then, so its line goes on to the next value.
            if ((q.value === null && !measure.lasting || i === one.points.length - 1) && run.length) { line(run, color(measure.color)); run = [] }
          })
          const last = one.points.findLastIndex((q) => q.value !== null)
          add("circle", { cx: x(last), cy: y(one.points[last].value), r: 5, fill: color(measure.color), stroke: "var(--card)", "stroke-width": 2 })
        }
      }
      axis([[0, day(t.points[0].from, label)], [wide / 2, day(t.points[t.points.length >> 1].from, label)], [wide, day(t.points.at(-1).to, label)]])
    }
  }), (missing.length > 0 || t.devices.length > 0) && el("p", { class: "soft" }, [missing.length && "Grey: no value", t.devices.length && "Dashed line: another device from here on, so the two sides can't be compared"].filter(Boolean).join(". ")))
}

/** The stretch of time that the trends show, and arrows to the ones before and after it. */
function stretch() {
  const p = PERIODS[period], end = trendEnd ?? today(), start = end - p.days + 1
  if (p === PERIODS.all) return null
  const first = Math.min(...shown().flatMap((name) => [...data.values[name].keys()].reduce((a, b) => Math.min(a, b), today())))
  const move = (to, name) => { trendEnd = to === today() ? null : to; replace("trends", trends()); (document.querySelector(`#trends [aria-label="${name}"]:enabled`) ?? document.querySelector("#trends [aria-pressed=true]")).focus() }
  const arrow = (name, sign, on, to) => el("button", { "aria-label": name, disabled: !on, onclick: () => move(to, name) }, sign)
  return el("div", { class: "stretch" }, arrow(`${p.title} before`, "‹", start > first, earlier(p, end, first)),
    el("span", { role: "status" }, `${day(start, "full")} to ${end === today() ? "today" : day(end, "full")}`), arrow(`${p.title} after`, "›", end < today(), later(p, end, today())),
    end < today() && el("button", { onclick: () => move(today()) }, "Back to today"))
}

function trends() {
  const choose = el("div", { class: "switch", role: "group", "aria-label": "Period" }, Object.entries(PERIODS).map(([key, p]) =>
    el("button", { "aria-pressed": String(key === period), onclick: () => { period = key; replace("trends", trends()); document.querySelector("#trends [aria-pressed=true]").focus() } }, p.title)))
  return el("div", { id: "trends" }, el("div", { class: "bar" }, el("h2", {}, "Trends"), choose), stretch(), el("div", { class: "grid" }, shown().map(trendCard)))
}

// ---- sleep -------------------------------------------------------------------

const clockOf = (night, time) => clock(time, offsetAt(night, time))
const between = (night) => `${clockOf(night, night.start)} to ${clockOf(night, night.end)}`
/** From falling asleep to waking: some sources let a night begin before sleep and end after it. */
const ends = (night) => [night.sleep[0][0], night.sleep.at(-1)[1]]

function hours(night, wide) {
  const length = night.end - night.start, step = length > 5 * HOUR ? 2 * HOUR : HOUR, shift = night.offset * 1000
  const ticks = [night.start]
  for (let t = Math.ceil((night.start + shift) / step) * step - shift; t < night.end; t += step) if (t - night.start > length / 8 && night.end - t > length / 8) ticks.push(t)
  return [...ticks, night.end].map((t) => [(t - night.start) / length * wide, clockOf(night, t)])
}

function nightCard(night) {
  const u = usual(data.values.sleep, night.day, data.sources.sleep), whole = between(night)
  const at = (place) => night.start + place * (night.end - night.start)
  const parts = [value(time(night.asleep), { big: true }), u && el("p", { class: "soft" }, `Usually ${time(u.low)} to ${time(u.high)}`)]
  if (!night.stages.some((s) => LANES.includes(s.kind))) return card(...parts, el("p", {}, `${whole}, without sleep stages${total(night, "A") > 0 ? `. Awake for ${time(total(night, "A"))}` : ""}`))
  const title = head("Stages", whole), lane = 28
  const withStages = [...data.nights].filter(([, n]) => n.stages.length)
  // A device that does not know REM did not measure 0 minutes of it.
  const known = (kind, source) => withStages.some(([, n]) => n.source === source && n.stages.some((s) => s.kind === kind))
  const reported = (n, kind) => total(n, kind) > 0 || (n.stages.some((s) => !"AS".includes(s.kind)) && known(kind, n.source))
  return card(...parts, el("br"), title.node, chart({
    label: `Sleep stages from ${whole}`, height: lane * 4,
    onPoint: (place, clear) => title.show(place === null ? null : `${clockOf(night, at(place))} · ${STAGES[night.stages.find((s) => at(place) >= s.start && at(place) < s.end)?.kind]?.[0] ?? "no value"}`, clear),
    draw({ wide, grid, bar, axis }) {
      LANES.forEach((_, i) => grid((i + 1) * lane))
      for (const s of night.stages.filter((s) => LANES.includes(s.kind))) {
        const w = Math.max(2, (s.end - s.start) / (night.end - night.start) * wide - 2)
        bar(Math.min((s.start - night.start) / (night.end - night.start) * wide + 1, wide - w), LANES.indexOf(s.kind) * lane + 4, w, lane - 8, color(STAGES[s.kind][1]))
      }
      axis(hours(night, wide))
    }
  }), el("table", { class: "stages" }, el("tbody", {}, LANES.filter((kind) => reported(night, kind)).map((kind) => {
    const u = usual(new Map([...data.nights].filter(([, n]) => reported(n, kind)).map(([d, n]) => [d, total(n, kind)])), night.day, data.sources.sleep)
    return el("tr", {}, el("td", {}, dot(STAGES[kind][1], true), STAGES[kind][0]), el("td", {}, time(total(night, kind))), el("td", {}, u ? range(MEASURES.sleep, u) : ""))
  }))))
}

function heartAsleep(night) {
  const title = head("Heart rate asleep"), box = card(title.node)
  fetchJson(`api/heart?from=${night.start}&to=${night.end}`).then((readings) => {
    if (!readings.length) return box.append(el("p", { class: "none" }, "No values for this night"))
    const low = Math.min(...readings.map((r) => r[1])), asleep = lowest(night, readings), high = Math.max(...readings.map((r) => r[1])), split = runs(readings), length = night.end - night.start
    const found = asleep ? `lowest ${number(asleep[1])} bpm` : "no value while asleep"
    title.show(found)
    box.append(chart({
      label: `Heart rate during the night, ${found}`, height: 90,
      onPoint: (at, clear) => title.show(at === null ? found : `${clockOf(night, night.start + at * length)} · ${bpm(split, night.start + at * length)}`, clear),
      draw({ wide, height, line, axis }) {
        const y = scale(low - 1, high + 1, height, 2)
        for (const run of split) line(run.map(([t, v]) => [(t - night.start) / length * wide, y(v)]), "var(--heart)")
        axis(hours(night, wide))
      }
    }))
  }).catch(failed)
  return box
}

function lastNights() {
  const COUNT = 30, days = Array.from({ length: COUNT }, (_, i) => today() - COUNT + 1 + i)
  const title = head(`Last ${COUNT} nights`, "falling asleep to waking")
  const hour = (t, n) => (t / 1000 + offsetAt(n, t) - n.day * 86_400) / 3600
  const shown = days.map((d) => data.nights.get(d)).filter(Boolean)
  const top = Math.min(-1, ...shown.map((n) => hour(ends(n)[0], n))), bottom = Math.max(8, ...shown.map((n) => hour(ends(n)[1], n)))
  const svg = chart({
    label: `Sleep times of the last ${COUNT} nights`, height: 170, right: 44, slots: COUNT, keep: false, // A click opens the night.
    onPoint(at) {
      const d = at === null ? null : days[Math.min(Math.floor(at * COUNT), COUNT - 1)], n = data.nights.get(d)
      title.show(d && `${day(d)} · ${n ? ends(n).map((t) => clockOf(n, t)).join(" to ") : "no value"}`)
    },
    draw({ wide, height, grid, bar, text, axis }) {
      const y = (h) => (h - top) / (bottom - top) * height, slot = wide / COUNT, w = Math.min(14, slot * 0.6)
      for (let h = -8; h <= 16; h += 4) if (h >= top && h <= bottom) grid(y(h), `${String((h + 24) % 24).padStart(2, "0")}:00`)
      days.forEach((d, i) => {
        const n = data.nights.get(d), x = (i + 0.5) * slot
        if (!n) return text("–", x, y(3))
        bar(x - w / 2, y(hour(ends(n)[0], n)), w, y(hour(ends(n)[1], n)) - y(hour(ends(n)[0], n)), "var(--sleep)", 4).setAttribute("opacity", d === shownNight ? 1 : 0.55)
      })
      axis([[0, day(days[0])], [wide, "today"]])
    }
  })
  svg.style.cursor = "pointer"
  svg.addEventListener("click", (event) => {
    const box = svg.getBoundingClientRect(), at = (event.clientX - box.left) / (box.width - 44)
    showNight(days[Math.min(Math.max(Math.floor(at * COUNT), 0), COUNT - 1)])
  })
  return card(title.node, svg)
}

function showNight(d, focus) {
  shownNight = d
  replace("sleep", sleep())
  if (focus) document.querySelector(`#sleep [aria-label="${focus}"]`).focus()
}

function sleep() {
  shownNight ??= today()
  const night = data.nights.get(shownNight), first = Math.min(...data.nights.keys())
  const step = (sign, label, by, enabled) => el("button", { class: "round", "aria-label": label, disabled: !enabled, onclick: () => showNight(shownNight + by, label) }, sign)
  return el("div", { id: "sleep" },
    el("div", { class: "bar" }, el("div", {}, el("h2", {}, "Sleep"), el("p", { class: "soft" }, `Night to ${day(shownNight, "long")}${night ? `, from ${sourceName(night.source)}` : ""}`)),
      el("div", {}, step("‹", "Night before", -1, shownNight > first), " ", step("›", "Next night", 1, shownNight < today()))),
    el("div", { class: "two" }, night ? nightCard(night) : card(el("p", { class: "none" }, "No sleep recorded for this night")),
      el("div", { class: "stack" }, night && heartAsleep(night), lastNights())))
}

// ---- activities --------------------------------------------------------------

const nameOf = (a) => a.chosen || a.title || "Activity"
const notMeasured = (a) => missingTime(a.zones, a.end - a.start)
const zoneBar = (a) => el("div", { class: "zones", role: "img", "aria-label": [...a.zones.map((z, i) => z && `zone ${i + 1}: ${time(z)}`), notMeasured(a) && `not measured: ${time(notMeasured(a))}`].filter(Boolean).join(", ") },
  a.zones.map((z, i) => z > 0 && el("i", { style: `flex:${z};background:var(--zone${i + 1})` })), notMeasured(a) > 0 && el("i", { style: `flex:${notMeasured(a)};background:var(--hair)` }))
const pulse = (a) => `${number(average(a.heart, a.end))} bpm`
const when = (a) => { const d = dayOf(a.start, a.offset); return `${d === today() ? "Today" : day(d, "week")}, ${clock(a.start, a.offset)}` }

const recordings = (a) => [a, ...a.others]
const keyOf = (r) => `${r.source} ${r.start} ${r.end}`
/** The device alone. */
const shortName = (source) => { const [app, device, kind] = source.split("/"); return kind === "manual" ? "Manual entry" : device || SOURCES[app] || app }
/** With its app if two of all have the same name. */
const nameAmong = (source, all, name) => new Set(all.filter((s) => name(s) === name(source))).size < 2 ? name(source)
  : `${shortName(source)}, through ${SOURCES[source.split("/")[0]] ?? source.split("/")[0]}`

/** Readings during an activity, all on the same time axis. lines: drawn across with their number. */
function curve({ title, a, readings, stroke, text, top = "highest", lines = [], shortest = 2 * MINUTE, height = 90 }) {
  const values = readings.map((r) => r[1]), low = Math.min(...values), high = Math.max(...values), length = a.end - a.start, split = runs(readings, shortest)
  const highest = `${top} ${text(high)}`, above = head(title, highest)
  return [above.node, chart({
    label: `${title} during the activity, ${highest}`, height, right: 34,
    onPoint(at, clear) {
      const found = at === null ? null : closest(split, a.start + at * length, shortest / 4)
      above.show(at === null ? null : `${time(at * length)} · ${found ? text(found[1]) : "no value"}`, clear)
    },
    draw({ wide, height, grid, line, axis }) {
      const air = (high - low) * 0.1 || 1, y = scale(low - air, high + air, height)
      for (const v of lines) if (v > low && v < high) grid(y(v), String(v))
      for (const run of split) line(run.map(([t, v]) => [(t - a.start) / length * wide, y(v)]), stroke)
      axis([[0, "0 min"], [wide / 2, time(length / 2)], [wide, time(length)]])
    }
  })]
}

const capital = (text) => text[0].toUpperCase() + text.slice(1)

/** The first recording has the best heart rate and is filled up from the others, and each of these has only its own. */
function detail(workout, show) {
  const all = recordings(workout), a = all.find((r) => keyOf(r) === shownRecording) ?? workout
  const sources = [...all.map((r) => r.source), a.heartSource, ...a.borrowed.map(([source]) => source)].filter(Boolean)
  const fact = (text, name) => el("div", {}, value(text), el("p", { class: "soft" }, name))
  const speed = speedTitle(a.sport), { heart, curves } = a
  const beats = heart.map((r) => r[1]), step = Math.max(...beats) - Math.min(...beats) > 60 ? 30 : 20
  const elsewhere = Map.groupBy([...(a.heartSource && a.heartSource !== a.source ? [[a.heartSource, "heart rate"]] : []), ...a.borrowed], ([source]) => source)
  return card(head(nameOf(a), when(a)).node, all.length > 1 && el("p", { class: "soft" }, `Recorded by ${all.length} sources`),
    all.length > 1 && el("div", { class: "switch", role: "group", "aria-label": "Recording" }, all.map((r) =>
      el("button", { "aria-pressed": String(r === a), onclick: () => show(r) }, nameAmong(r.source, sources, shortName)))),
    el("div", { class: "facts" }, fact(time(a.end - a.start), "Time"), fact(heart.length ? pulse(a) : "none", "Average heart rate"), a.facts.map(([name, text]) => fact(text, name))),
    a.divided !== null && el("p", { class: "soft note" }, `Average ${speed}: ${a.distanceTime ? `only over the ${time(a.distanceTime)} for which the distance was measured` : `distance divided by ${a.divided ? `the ${time(a.divided)} of its recording` : "time"}, breaks included`}.`),
    heart.length ? [
      curve({ title: "Heart rate", a, readings: heart, stroke: "var(--heart)", text: (v) => `${number(v)} bpm`, lines: Array.from({ length: 10 }, (_, i) => 40 + i * step).filter((v) => v <= 220), height: 150 }),
      zoneBar(a), el("div", { class: "keys soft" }, a.zones.map((z, i) => z > 0 && el("span", {}, dot(`--zone${i + 1}`, true), `Zone ${i + 1}: ${time(z)}`)), notMeasured(a) > 0 && el("span", {}, `Not measured: ${time(notMeasured(a))}`))
    ].flat() : el("p", { class: "soft" }, "No heart rate for this activity."),
    curves.speed && curve({ title: capital(speed), a, readings: curves.speed, stroke: "var(--steps)", text: (v) => speedText(a.sport, v), top: "fastest", shortest: REST }),
    curves.power && curve({ title: "Power", a, readings: curves.power, stroke: "var(--steps)", text: (v) => `${number(v)} W`, shortest: REST }),
    el("p", { class: "soft note" }, [
      `From ${nameAmong(a.source, sources, sourceName)}${a.chosen ? `, which calls it “${a.title}”. You chose the type` : ""}.`,
      ...[...elsewhere].map(([source, own]) => `${capital(listed(own.map(([, what]) => what)))} from ${nameAmong(source, sources, sourceName)}.`),
      heart.length && `Zones for a highest heart rate of ${data.highest}.`
    ].filter(Boolean).join(" ")))
}

function activities() {
  const all = data.activities
  if (!all.length) return el("div", { id: "activities" }, el("div", { class: "bar" }, el("h2", {}, "Activities")), card(el("p", { class: "none" }, "No activities yet")))
  const shownActivity = Math.max(0, all.findIndex((a) => recordings(a).some((r) => keyOf(r) === shownRecording)))
  const LIST = 8, start = Math.max(0, Math.min(shownActivity - 3, all.length - LIST))
  const show = (r, button) => { shownRecording = keyOf(r); replace("activities", activities()); document.querySelector(`#activities ${button}[aria-pressed=true]`)?.focus() }
  return el("div", { id: "activities" },
    el("div", { class: "bar" }, el("h2", {}, "Activities"), el("span", { class: "soft" }, `${data.moreActivities ? "the newest " : ""}${all.length}`)),
    el("div", { class: "two" }, detail(all[shownActivity], (r) => show(r, ".switch ")), card(all.slice(start, start + LIST).map((a, i) =>
      el("button", { class: "item", "aria-pressed": String(start + i === shownActivity), onclick: () => show(a, ".item") },
        head(nameOf(a), when(a)).node,
        el("div", { class: "head" }, el("span", { class: "soft" }, time(a.end - a.start)), el("span", {}, a.heart.length ? pulse(a) : "No heart rate")),
        a.zones && zoneBar(a))))))
}

// ---- all values ----------------------------------------------------------------

function table() {
  const days = Array.from({ length: 60 }, (_, i) => today() - i)
  const sources = [...new Set([...Object.values(data.days).flat().map(([, , s]) => s), ...data.bloodPressure.map((r) => r.source)])].sort((a, b) => (bestSource([a, b]) === a ? -1 : 1)).map(sourceName)
  return el("details", { class: "card", style: "margin-top:2.25rem" }, el("summary", {}, "The last 60 days as a table"), el("div", { class: "scroll" }, el("table", {},
    el("thead", {}, el("tr", {}, el("th", { scope: "col" }, "Day"), shown().map((name) => el("th", { scope: "col" }, MEASURES[name].title, MEASURES[name].pair && ", average")))),
    el("tbody", {}, days.map((d) => el("tr", {}, el("td", {}, day(d, "week")), shown().map((name) => {
      const v = data.values[name].get(d)
      return v === undefined ? el("td", { class: "soft" }, "none") : el("td", {}, MEASURES[name].text(v))
    })))))), sources.length > 0 && el("p", { class: "soft" }, `From ${sources.join(", ")}.`))
}

// ---- page ----------------------------------------------------------------------

async function fetchJson(path, options) {
  const response = await fetch(path, options)
  if (!response.ok) throw new Error(await response.text())
  return response.json()
}

const replace = (id, node) => document.getElementById(id).replaceWith(node)

function showStatus({ error, arrivedAt, unreadableAt }) {
  const state = document.getElementById("state")
  const old = arrivedAt && Date.now() - arrivedAt > 26 * HOUR
  state.textContent = [
    error, arrivedAt ? `Newest data from the phone: ${moment(arrivedAt)}.` : "Nothing from the phone yet.", old && "The phone has not sent anything for more than a day.",
    unreadableAt && `Some data could not be read (${moment(unreadableAt)}). Update the server and the app.`
  ].filter(Boolean).join(" ")
  state.classList.toggle("warn", Boolean(error || old || unreadableAt))
}

function failed(error) {
  const state = document.getElementById("state")
  state.textContent = `The data could not be shown: ${error.message}`
  state.classList.add("warn")
}

let version = null
async function load() {
  const next = await fetchJson("api/summary")
  showStatus(next.status)
  document.getElementById("date").textContent = day(today(), "long")
  // Only when something is new, so nobody is interrupted while reading.
  const now = `${next.status.arrivedAt} ${today()}`
  if (now === version) return
  if (version && !version.endsWith(` ${today()}`)) shownNight = null
  version = now
  const values = Object.fromEntries(Object.entries(next.days).map(([name, all]) => [name, new Map(all.map(([d, v]) => [d, v]))]))
  values.sleep = new Map(next.nights.map((n) => [n.day, n.asleep]))
  // Time that somebody spent is the same on all devices, so sessions have none.
  const sources = Object.fromEntries(Object.entries(next.days).filter(([name]) => !MEASURES[name]?.sessions).map(([name, all]) => [name, new Map(all.map(([d, , s]) => [d, s]))]))
  sources.sleep = new Map(next.nights.map((n) => [n.day, n.source]))
  sources.blood_pressure = new Map(next.bloodPressure.map((r) => [dayOf(r.time, r.offset), r.source]))
  const mean = (all) => all.reduce((a, b) => a + b, 0) / all.length
  values.blood_pressure = new Map([...Map.groupBy(next.bloodPressure, (r) => dayOf(r.time, r.offset))].map(([d, all]) => [d, [mean(all.map((r) => r.upper)), mean(all.map((r) => r.lower))]]))
  data = { ...next, values, sources, nights: new Map(next.nights.map((n) => [n.day, n])) }
  const main = document.getElementById("main")
  if (!next.status.arrivedAt && !next.nights.length && !next.activities.length && !next.bloodPressure.length && Object.values(next.days).every((all) => !all.length)) {
    return main.replaceChildren(card(el("p", {}, "No data yet. Connect the phone with the link from ", el("code", {}, "node health.mjs link"), ".")))
  }
  main.replaceChildren(heartToday(), el("div", { class: "grid", style: "margin-top:.9rem" }, shown().filter((name) => !MEASURES[name].scale).map(tile)),
    el("p", { class: "soft", style: "margin:.75rem .25rem 0" }, "Dot: today. Darker bar: your usual range over the last 60 days."), trends(), sleep(), activities(), table())
}

const button = document.getElementById("fetch")
button.addEventListener("click", async () => {
  button.disabled = true
  try { showStatus(await fetchJson("api/fetch", { method: "POST" })); await load() } catch (e) { failed(e) } finally { button.disabled = false }
})
load().catch(failed)
setInterval(() => { if (!document.hidden) load().catch(failed) }, 60_000)
document.addEventListener("visibilitychange", () => { if (!document.hidden) load().catch(failed) })
