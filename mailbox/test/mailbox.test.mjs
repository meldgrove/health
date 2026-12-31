// The mailbox as Cloudflare would run it (wrangler dev), with the server's own
// code. Run in mailbox/: npm test
import { after, before, test } from "node:test"
import assert from "node:assert/strict"
import { spawn } from "node:child_process"
import { existsSync, mkdtempSync, readdirSync, rmSync, writeFileSync } from "node:fs"
import { tmpdir } from "node:os"
import { join } from "node:path"
import { hash, newKey, readToken, seal, writeToken } from "../../server/crypto.mjs"
import { fetchPackages, retryUnreadable } from "../../server/mailbox.mjs"
import { Store } from "../../server/store.mjs"
import { packages } from "../../server/test/sample.mjs"

const PORT = 20_000 + Math.floor(Math.random() * 20_000)
const key = newKey()
const config = { mailbox: `http://localhost:${PORT}`, key }
const work = mkdtempSync(join(tmpdir(), "health-mailbox-"))
let wrangler

before(async () => {
  wrangler = spawn("npx", ["wrangler", "dev", "--port", String(PORT), "--persist-to", join(work, "state"),
    "--var", `WRITE_HASH:${hash(writeToken(key))}`, "--var", `READ_HASH:${hash(readToken(key))}`],
  { cwd: new URL("..", import.meta.url), stdio: "ignore", detached: true, env: { ...process.env, WRANGLER_SEND_METRICS: "false", CI: "1" } })
  for (let i = 0; i < 100; i++) {
    if (await fetch(`${config.mailbox}/`).then((r) => r.status === 404, () => false)) return
    await new Promise((r) => setTimeout(r, 200))
  }
  throw new Error("the mailbox did not start")
})

after(() => {
  process.kill(-wrangler.pid)
  rmSync(work, { recursive: true, force: true })
})

const call = (path, token, method = "GET", body) => fetch(`${config.mailbox}/api/${path}`, { method, body, headers: token ? { authorization: `Bearer ${token}` } : {} })
const put = (body) => call("packages", writeToken(key), "POST", body)

test("each key opens only its own side", async () => {
  for (const token of [null, "x", key, hash(writeToken(key))]) assert.equal((await call("status", token)).status, 401)
  assert.equal((await call("packages", writeToken(key))).status, 404)
  assert.equal((await call("packages/1", writeToken(key))).status, 404)
  assert.equal((await call("packages/1", writeToken(key), "DELETE")).status, 404)
  assert.equal((await call("packages", readToken(key), "POST", Buffer.alloc(100))).status, 404)
  assert.deepEqual(await (await call("status", writeToken(key))).json(), { fetched: null, waiting: 0 })
})

test("refuses what is no package", async () => {
  assert.equal((await put(Buffer.alloc(10))).status, 400)
  assert.equal((await put(Buffer.alloc(1_900_001))).status, 413)
})

test("packages reach the server and leave the mailbox", async () => {
  const store = new Store(join(work, "a.db"))
  // At noon: early in the morning the last night is not over yet.
  const texts = packages(30, Date.UTC(2026, 11, 30, 12))
  for (const text of texts) assert.equal((await put(seal(key, text))).status, 201)
  assert.equal(await fetchPackages(config, store, work), texts.length)
  assert.equal(store.nights().size, 29)
  const { fetched, waiting } = await (await call("status", writeToken(key))).json()
  assert.equal(waiting, 0)
  assert.equal(Date.now() - fetched < 60_000, true)
  assert.equal(await fetchPackages(config, store, work), 0)
})

test("a large package passes", async () => {
  const blob = Buffer.alloc(1_900_000, 7)
  assert.equal((await put(blob)).status, 201)
  const { packages: [{ seq, size }] } = await (await call("packages", readToken(key))).json()
  assert.equal(size, blob.length)
  assert.deepEqual(Buffer.from(await (await call(`packages/${seq}`, readToken(key))).arrayBuffer()), blob)
  await call(`packages/${seq}`, readToken(key), "DELETE")
})

test("what the server cannot read is set aside, and read after an update", async () => {
  const folder = join(work, "b"), store = new Store(join(work, "b.db"))
  await put(seal(newKey(), "{}"))
  await put(seal(key, '{"version":1,"number":1,"sheets":[{"type":"weight","source":"a","day":0,"rows":[[1,1,0,70]]}]}'))
  await put(seal(key, '{"version":9}'))
  assert.equal(await fetchPackages(config, store, folder), 1)
  assert.equal(readdirSync(join(folder, "unreadable")).length, 2)
  const { apply } = store
  store.apply = () => {}
  retryUnreadable(config, store, folder)
  store.apply = apply
  const [left, ...others] = readdirSync(join(folder, "unreadable"))
  assert.equal(others.length, 0)
  assert.equal(store.meta("unreadable") > 0, true)
  store.setMeta("arrived", null)
  // A folder that cannot be listed is not an empty one.
  retryUnreadable(config, store, join(folder, "unreadable", left))
  assert.equal(store.meta("unreadable") > 0, true)
  await put(seal(key, '{"version":9}'))
  await fetchPackages(config, store, folder)
  store.apply = () => {}
  retryUnreadable(config, store, folder)
  store.apply = apply
  assert.equal(store.meta("arrived") > 0, true)
  writeFileSync(join(folder, "unreadable", left), "damaged")
  store.setMeta("unreadable", 1)
  rmSync(join(folder, "unreadable", left))
  retryUnreadable(config, store, folder)
  assert.equal(store.meta("unreadable"), null)
})

test("when storing fails, the package stays in the mailbox", async () => {
  const store = new Store(join(work, "c.db"))
  await put(seal(key, '{"version":1,"number":1,"sheets":[]}'))
  store.apply = () => { throw Object.assign(new Error("database or disk is full"), { code: "ERR_SQLITE_ERROR" }) }
  await assert.rejects(fetchPackages(config, store, work), /full/)
  assert.equal((await (await call("status", writeToken(key))).json()).waiting, 1)
  assert.equal(existsSync(join(work, "unreadable")), false)
})
