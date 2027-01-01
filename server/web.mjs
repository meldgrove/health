// The dashboard. Listens on this computer only; tailscale serve or another
// proxy in front decides who gets in.
import { createServer } from "node:http"
import { readFile } from "node:fs/promises"
import { bodyFatEstimate, CHOSEN_SPORTS, waistToHeight, zoneTimes } from "./public/numbers.mjs"

const FILES = {
  "/": ["index.html", "text/html"], "/app.mjs": ["app.mjs", "text/javascript"], "/charts.mjs": ["charts.mjs", "text/javascript"],
  "/numbers.mjs": ["numbers.mjs", "text/javascript"], "/style.css": ["style.css", "text/css"], "/icon.svg": ["icon.svg", "image/svg+xml"]
}
const HEADERS = {
  "content-security-policy": "default-src 'none'; script-src 'self'; style-src 'self' 'unsafe-inline'; connect-src 'self'; img-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'",
  "referrer-policy": "no-referrer", "x-content-type-options": "nosniff", "cache-control": "no-store"
}
const ACTIVITIES = 100
/** What the page shows per day. The other types are only stored. */
const SHOWN = [
  "steps", "resting_heart_rate", "hrv", "hrv_sdnn", "vo2_max", "weight", "waist", "narrow_waist", "chest", "hips", "neck", "right_upper_arm", "left_upper_arm", "right_thigh", "left_thigh", "body_fat", "muscle"
]

/** The same, but only during the night. */
const ASLEEP = ["respiratory_rate", "oxygen_saturation", "skin_temperature"]

/** Everything the page shows, except the heart rate of single days. */
function summary(store, status) {
  const highest = store.meta("highest") ?? 190
  const activities = store.workouts(), chosen = store.chosenSports(), nights = [...store.nights().values()]
  const days = Object.fromEntries(SHOWN.map((type) => [type, store.days(type)])), profile = store.profile()
  return {
    status: status(), highest,
    days: {
      ...days, waist_to_height: waistToHeight(profile, days), body_fat_estimate: bodyFatEstimate(profile, days),
      ...Object.fromEntries(ASLEEP.map((type) => [type, store.asleep(type, nights)])),
      mindfulness: store.mindfulness()
    },
    bloodPressure: store.bloodPressure(), nights,
    // The first recording gets the best heart rate, the others only their own.
    activities: activities.slice(0, ACTIVITIES).map((recordings) => {
      const sport = recordings.map((r) => chosen.get(`${r.start} ${r.end}`)).find(Boolean)
      const [first, ...others] = recordings.map(({ source, start, end, offset, title }, i) => {
        const { heartSource, heart } = store.heartDuring({ source, start, end }, i > 0)
        return {
          source, start, end, offset, title, chosen: CHOSEN_SPORTS[sport], heartSource, heart, zones: heart.length ? zoneTimes(heart, end, highest) : null, ...store.details(i ? [recordings[i]] : recordings, sport)
        }
      })
      return { ...first, others }
    }),
    moreActivities: activities.length > ACTIVITIES
  }
}

/** owner: the only Tailscale login that may look, if set. fetchNow: looks into the mailbox. */
export function createWeb({ store, status, fetchNow, owner }) {
  return createServer(async (request, response) => {
    const answer = (code, type, body) => response.writeHead(code, { ...HEADERS, "content-type": `${type}; charset=utf-8` }).end(body)
    const json = (body) => answer(200, "application/json", JSON.stringify(body))
    try {
      if (owner && request.headers["tailscale-user-login"] !== owner) return answer(403, "text/plain", "This dashboard belongs to somebody else.")
      // No other website may use the visitor's access.
      if (!["same-origin", "none", undefined].includes(request.headers["sec-fetch-site"]) && request.headers["sec-fetch-mode"] !== "navigate") return answer(403, "text/plain", "Not from here.")
      const url = new URL(request.url, "http://localhost")
      const route = `${request.method} ${url.pathname}`
      if (route === "GET /api/summary") return json(summary(store, status))
      if (route === "GET /api/heart") {
        const [from, to] = ["from", "to"].map((name) => Number(url.searchParams.get(name)))
        if (!(to > from && to - from <= 3 * 86_400_000)) return answer(400, "text/plain", "At most three days.")
        return json(store.heart(from, to))
      }
      if (route === "POST /api/fetch") {
        await fetchNow()
        return json(status())
      }
      const file = request.method === "GET" && FILES[url.pathname]
      if (!file) return answer(404, "text/plain", "Not found")
      return answer(200, file[1], await readFile(new URL(`public/${file[0]}`, import.meta.url)))
    } catch (e) {
      console.error(e)
      return answer(500, "text/plain", "Something went wrong. The log says more.")
    }
  })
}
