// The mailbox: keeps encrypted packages from the phone until the person's own
// server has fetched them. It cannot read them. ../../docs/sync.md
import { DurableObject } from "cloudflare:workers"

const MAX_PACKAGE = 1_900_000 // a row holds 2 MB at most
const MAX_WAITING = 5000
const MAX_BYTES = 500_000_000

const json = (body, status = 200) => Response.json(body, { status, headers: { "cache-control": "no-store" } })
const refuse = (status, code, error) => json({ code, error }, status)

export default {
  async fetch(request, env) {
    const { pathname } = new URL(request.url)
    if (!pathname.startsWith("/api/")) return new Response("Not found", { status: 404 })
    // Checked here, so strangers never wake the mailbox up.
    const bearer = /^Bearer (\S{1,200})$/.exec(request.headers.get("authorization") || "")?.[1] || ""
    const [write, read] = await Promise.all([matches(bearer, env.WRITE_HASH), matches(bearer, env.READ_HASH)])
    if (!write && !read) return refuse(401, "unauthorized", "This key does not fit the mailbox.")
    const route = `${request.method} ${pathname.slice("/api/".length)}`
    const mailbox = env.MAILBOX.getByName("mailbox")
    if (write) {
      if (route === "GET status") return json(await mailbox.status())
      if (route === "POST packages") return put(request, mailbox)
    } else {
      if (route === "GET packages") return json(await mailbox.list())
      const [, method, seq] = /^(GET|DELETE) packages\/(\d{1,15})$/.exec(route) || []
      if (method === "DELETE") return json(await mailbox.remove(Number(seq)))
      if (method === "GET") {
        const blob = await mailbox.get(Number(seq))
        return blob ? new Response(blob, { headers: { "content-type": "application/octet-stream", "cache-control": "no-store" } })
          : refuse(404, "not-found", "This package is not here.")
      }
    }
    return refuse(404, "not-found", "The mailbox does not know this request.")
  }
}

async function put(request, mailbox) {
  if (!(Number(request.headers.get("content-length")) <= MAX_PACKAGE)) return refuse(413, "too-large", "This package is too large.")
  const blob = await request.arrayBuffer()
  // 12 bytes nonce, 16 bytes tag.
  if (blob.byteLength > MAX_PACKAGE || blob.byteLength <= 28) return refuse(400, "bad-request", "This is not a package.")
  const answer = await mailbox.put(blob)
  return answer ? json(answer, 201) : refuse(507, "full", "The mailbox is full.")
}

/** hash: SHA-256 of the token in hex. Without it nobody gets in. */
async function matches(token, hash) {
  if (!/^[0-9a-f]{64}$/.test(hash || "")) return false
  const expected = Uint8Array.from(hash.match(/../g), (b) => parseInt(b, 16))
  return crypto.subtle.timingSafeEqual(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(token)), expected)
}

export class Mailbox extends DurableObject {
  constructor(state, env) {
    super(state, env)
    this.sql = state.storage.sql
    this.sql.exec(`
      CREATE TABLE IF NOT EXISTS package (seq INTEGER PRIMARY KEY AUTOINCREMENT, size INTEGER NOT NULL, blob BLOB NOT NULL);
      CREATE TABLE IF NOT EXISTS meta (name TEXT PRIMARY KEY, value INTEGER NOT NULL) WITHOUT ROWID;
    `)
  }

  status() {
    return {
      fetched: this.sql.exec("SELECT value FROM meta WHERE name = 'fetched'").toArray()[0]?.value ?? null,
      waiting: this.sql.exec("SELECT count(*) AS n FROM package").one().n
    }
  }

  put(blob) {
    const { n, bytes } = this.sql.exec("SELECT count(*) AS n, coalesce(sum(size), 0) AS bytes FROM package").one()
    if (n >= MAX_WAITING || bytes + blob.byteLength > MAX_BYTES) return null
    this.sql.exec("INSERT INTO package (size, blob) VALUES (?, ?)", blob.byteLength, blob)
    return this.status()
  }

  list() {
    this.sql.exec("INSERT OR REPLACE INTO meta VALUES ('fetched', ?)", Date.now())
    return { packages: this.sql.exec("SELECT seq, size FROM package ORDER BY seq LIMIT 1000").toArray() }
  }

  get(seq) {
    return this.sql.exec("SELECT blob FROM package WHERE seq = ?", seq).toArray()[0]?.blob ?? null
  }

  remove(seq) {
    this.sql.exec("DELETE FROM package WHERE seq = ?", seq)
    return { ok: true }
  }
}
