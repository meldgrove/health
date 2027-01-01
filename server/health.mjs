#!/usr/bin/env -S node --disable-warning=ExperimentalWarning
// The command on the server. README.md, "Copy to your own server"
import { chmodSync, mkdirSync, readFileSync, renameSync, writeFileSync } from "node:fs"
import { homedir } from "node:os"
import { join } from "node:path"
import { hash, newKey, readToken, sealAll, writeToken } from "./crypto.mjs"
import { fetchPackages, retryUnreadable, Unreachable } from "./mailbox.mjs"

const HELP = `Usage: node health.mjs <command>

  secrets FILE      makes the key if there is none, and writes what the mailbox needs to know to FILE
  mailbox ADDRESS   remembers the mailbox, such as https://health-mailbox.NAME.workers.dev, and tries it
  link              shows the code and the link that connect the phone. Keep them secret
  restore FILE      writes everything stored here to FILE, encrypted, for a new phone
  fetch             fetches once
  run               fetches every minute, serves the dashboard, and keeps backup.db in the folder,
                    a copy for backup programs that is at most six hours old

Settings: HEALTH_FOLDER (default ~/.local/share/health), HEALTH_PORT (default 47240),
HEALTH_OWNER (the only Tailscale login that may open the dashboard).`

const folder = process.env.HEALTH_FOLDER || join(homedir(), ".local/share/health")
const configFile = join(folder, "config.json")

const COPY_AGE = 6 * 3_600_000

class Problem extends Error {}

function readConfig() {
  try { return JSON.parse(readFileSync(configFile, "utf8")) } catch (e) {
    if (e.code === "ENOENT") return {}
    throw e
  }
}

function writeSecret(path, text) {
  writeFileSync(`${path}.new`, text, { mode: 0o600 })
  renameSync(`${path}.new`, path)
}

function connected() {
  const config = readConfig()
  if (!config.key || !config.mailbox) throw new Problem("Not set up yet: run secrets and mailbox first.")
  return config
}

async function openStore() {
  const { Store } = await import("./store.mjs")
  return new Store(join(folder, "health.db"))
}

const commands = {
  secrets(file) {
    if (!file) throw new Problem("Name a file for the secrets.")
    const config = readConfig()
    if (!config.key) {
      config.key = newKey()
      writeSecret(configFile, JSON.stringify(config, null, 2))
    }
    writeSecret(file, JSON.stringify({ WRITE_HASH: hash(writeToken(config.key)), READ_HASH: hash(readToken(config.key)) }))
    console.log(`Written to ${file}. Deploy the mailbox with: npx wrangler deploy --secrets-file ${file}`)
  },

  async mailbox(address) {
    const url = URL.parse(address || "")
    if (!url || (url.protocol !== "https:" && url.hostname !== "localhost")) throw new Problem("Give an address that starts with https://.")
    const config = { ...readConfig(), mailbox: url.origin }
    if (!config.key) throw new Problem("Run secrets first.")
    const response = await fetch(`${config.mailbox}/api/packages`, { redirect: "error", headers: { authorization: `Bearer ${readToken(config.key)}` } }).catch(() => null)
    if (!response) throw new Problem("Nothing answers at this address.")
    if (!response.ok) throw new Problem(response.status === 401 ? "This mailbox has other secrets." : `The mailbox answered with an error (${response.status}).`)
    writeSecret(configFile, JSON.stringify(config, null, 2))
    console.log(`Connected to ${config.mailbox}. Next: link`)
  },

  async link() {
    const { mailbox, key } = connected()
    const link = `meldgrove-health://pair?mailbox=${encodeURIComponent(mailbox)}&key=${key}`
    const { default: qrcode } = await import("qrcode-generator")
    const code = qrcode(0, "L")
    code.addData(link)
    code.make()
    // Black on white in every terminal, two rows per line, with the white border that scanners need.
    const dark = (row, column) => row >= 0 && column >= 0 && row < code.getModuleCount() && column < code.getModuleCount() && code.isDark(row, column)
    for (let row = -4; row < code.getModuleCount() + 4; row += 2) {
      let line = ""
      for (let column = -4; column < code.getModuleCount() + 4; column++) line += " ▄▀█"[(dark(row, column) ? 2 : 0) + (dark(row + 1, column) ? 1 : 0)]
      console.log(`\x1b[30;107m${line}\x1b[0m`)
    }
    console.log(`\n${link}\n\nWhoever has this can read your health data. Scan the code with the phone's camera,\nor copy the link and paste it in Health > Settings > Sources and encrypted copy.`)
  },

  async restore(file) {
    if (!file) throw new Problem("Name a file, such as ~/health.restore.")
    const config = connected()
    const store = await openStore()
    // What the old phone sent last has to be in the file.
    await fetchPackages(config, store, folder)
    const texts = store.restore()
    store.close()
    if (!texts.length) throw new Problem("Nothing is stored here yet.")
    writeSecret(file, sealAll(config.key, texts))
    console.log(`Written to ${file}. Connect the new phone with the link first, then bring the file there and choose it in\nHealth > Settings > Sources and encrypted copy > Restore from a file. Only a phone with the link can read it.`)
  },

  async fetch() {
    const config = connected()
    const store = await openStore()
    retryUnreadable(config, store, folder)
    console.log(`${await fetchPackages(config, store, folder)} packages stored.`)
    store.close()
  },

  async run() {
    const { createWeb } = await import("./web.mjs")
    const config = connected()
    const store = await openStore()
    retryUnreadable(config, store, folder)
    let error = null
    let fetchedAt = null
    let running = null
    let copyProblem = null
    const fetchNow = () => running ??= fetchPackages(config, store, folder)
      .then(() => { error = null; fetchedAt = Date.now() }, (e) => {
        const text = e instanceof Unreachable ? e.message : `Storing failed: ${e.message}`
        if (text !== error) console.error(text)
        error = text
      })
      .finally(() => { running = null })
    const status = () => ({ error: error ?? (copyProblem && `The copy for the backup failed: ${copyProblem}`), fetchedAt, arrivedAt: store.meta("arrived"), unreadableAt: store.meta("unreadable") })
    const port = Number(process.env.HEALTH_PORT || 47240)
    const web = createWeb({ store, status, fetchNow, owner: process.env.HEALTH_OWNER })
    web.listen(port, "127.0.0.1", () => console.log(`Dashboard: http://127.0.0.1:${port}`))
    const copy = () => {
      try {
        store.copyTo(join(folder, "backup.db"), COPY_AGE)
        copyProblem = null
      } catch (e) {
        if (e.message !== copyProblem) console.error(`Copy for the backup failed: ${e.message}`)
        copyProblem = e.message
      }
    }
    const work = () => fetchNow().then(copy)
    work()
    const timer = setInterval(work, 60_000)
    for (const signal of ["SIGINT", "SIGTERM"]) process.on(signal, async () => {
      clearInterval(timer)
      web.close()
      web.closeAllConnections()
      await running
      store.close()
      process.exit(0)
    })
  }
}

const [name, ...rest] = process.argv.slice(2)
if (!Object.hasOwn(commands, name ?? "")) {
  console.log(HELP)
  process.exit(name ? 2 : 0)
}
process.umask(0o077)
mkdirSync(folder, { recursive: true, mode: 0o700 })
chmodSync(folder, 0o700)
try { await commands[name](...rest) } catch (e) {
  if (!(e instanceof Problem || e instanceof Unreachable)) throw e
  console.error(e.message)
  process.exit(1)
}
