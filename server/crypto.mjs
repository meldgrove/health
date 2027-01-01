// The key and what follows from it. ../docs/sync.md, "Encryption"
import { createCipheriv, createDecipheriv, createHash, hkdfSync, randomBytes } from "node:crypto"
import { gunzipSync, gzipSync } from "node:zlib"

// The format of a package, its first byte. It stands for one algorithm with a
// key of its own, so another algorithm is a new number.
const FORMAT = 2
const LABEL = Buffer.from(`meldgrove-health package ${FORMAT}`)
const BLOCK = 4096
const MAX_TEXT = 50_000_000

const derive = (key, purpose) => Buffer.from(hkdfSync("sha256", bytes(key), Buffer.alloc(0), `meldgrove-health ${purpose}`, 32))

function bytes(key) {
  const raw = Buffer.from(key, "base64url")
  if (raw.length !== 32) throw new Error("This is not a key.")
  return raw
}

export const newKey = () => randomBytes(32).toString("base64url")
export const writeToken = (key) => derive(key, "write").toString("base64url")
export const readToken = (key) => derive(key, "read").toString("base64url")

/** What the mailbox knows instead of the tokens. */
export const hash = (token) => createHash("sha256").update(token).digest("hex")

/** The text of a package, or null if it was not made with this key or has another format. */
export function open(key, sealed) {
  if (sealed[0] !== FORMAT) return null
  try {
    const decipher = createDecipheriv("aes-256-gcm", derive(key, `packages ${FORMAT}`), sealed.subarray(1, 13), { authTagLength: 16 })
    decipher.setAAD(LABEL)
    decipher.setAuthTag(sealed.subarray(-16))
    const plain = Buffer.concat([decipher.update(sealed.subarray(13, -16)), decipher.final()])
    return gunzipSync(plain.subarray(4, 4 + plain.readUInt32BE(0)), { maxOutputLength: MAX_TEXT }).toString()
  } catch {
    return null
  }
}

/** As the phone does it; here for the way back, and for tests. */
export function seal(key, text, nonce = randomBytes(12)) {
  const zipped = gzipSync(text)
  const plain = Buffer.alloc(Math.ceil((4 + zipped.length) / BLOCK) * BLOCK)
  plain.writeUInt32BE(zipped.length)
  zipped.copy(plain, 4)
  const cipher = createCipheriv("aes-256-gcm", derive(key, `packages ${FORMAT}`), nonce)
  cipher.setAAD(LABEL)
  return Buffer.concat([Buffer.from([FORMAT]), nonce, cipher.update(plain), cipher.final(), cipher.getAuthTag()])
}

/** A file with several packages, each after its length. */
export const sealAll = (key, texts) => Buffer.concat(texts.flatMap((text) => {
  const sealed = seal(key, text), length = Buffer.alloc(4)
  length.writeUInt32BE(sealed.length)
  return [length, sealed]
}))
