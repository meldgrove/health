// Fetches packages from the mailbox and empties it.
import { mkdirSync, readdirSync, readFileSync, rmSync, writeFileSync } from "node:fs"
import { join } from "node:path"
import { open, readToken } from "./crypto.mjs"

export class Unreachable extends Error {}

async function call(config, path, method = "GET") {
  let response
  try {
    response = await fetch(`${config.mailbox}/api/${path}`, {
      method, redirect: "error", signal: AbortSignal.timeout(60_000), headers: { authorization: `Bearer ${readToken(config.key)}` }
    })
  } catch (e) {
    throw new Unreachable(`The mailbox could not be reached (${e.cause?.code || e.name}).`)
  }
  if (response.status === 401) throw new Unreachable("The mailbox does not know this server's key. Set its secrets again.")
  if (!response.ok) throw new Unreachable(`The mailbox answered with an error (${response.status}).`)
  return response
}

/**
 * Stores every waiting package, then deletes it from the mailbox. What cannot be
 * read goes into the folder "unreadable" instead of getting lost. Returns how
 * many were stored.
 */
export async function fetchPackages(config, store, folder) {
  let stored = 0
  while (true) {
    const { packages } = await (await call(config, "packages")).json()
    if (!packages.length) break
    for (const { seq } of packages) {
      const sealed = Buffer.from(await (await call(config, `packages/${seq}`)).arrayBuffer())
      try {
        const text = open(config.key, sealed)
        if (text === null) throw new Error("This package was made with another key or by another version of the app, or is damaged.")
        store.apply(text)
        store.setMeta("arrived", Date.now())
        stored++
      } catch (e) {
        // The database's own trouble, such as a full disk: the package stays in the mailbox.
        if (e.code === "ERR_SQLITE_ERROR") throw e
        const place = join(folder, "unreadable")
        mkdirSync(place, { recursive: true, mode: 0o700 })
        writeFileSync(join(place, `${Date.now()}-${seq}.bin`), sealed, { mode: 0o600 })
        store.setMeta("unreadable", Date.now())
        console.error(`Package ${seq}: ${e.message} Kept in ${place}.`)
      }
      await call(config, `packages/${seq}`, "DELETE")
    }
  }
  return stored
}

/** After an update, the server may understand what it could not read before. With nothing left, the dashboard stops saying so. */
export function retryUnreadable(config, store, folder) {
  const place = join(folder, "unreadable")
  let files = []
  try { files = readdirSync(place).filter((name) => name.endsWith(".bin")) } catch (e) {
    if (e.code !== "ENOENT") return console.error(`${place} could not be read: ${e.message}`)
  }
  let left = files.length
  for (const name of files) {
    const text = open(config.key, readFileSync(join(place, name)))
    if (text === null) continue
    try { store.apply(text) } catch { continue }
    store.setMeta("arrived", Date.now())
    rmSync(join(place, name))
    left--
  }
  if (!left) store.setMeta("unreadable", null)
}
