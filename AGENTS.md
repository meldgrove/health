# Rules for AI agents

- Real health data, exports, backups of other apps and keys never go into this
  repository, its tests, screenshots, issues or pull requests. Use invented
  data; `samples` writes some to an emulator.
- The app connects only to the mailbox the person has accepted, and sends only
  encrypted packages. A new permission or connection needs a maintainer's decision
  and goes into `scripts/check-apk.sh` and `README.md`.
- The mailbox never gets a key or a value it can read.
- What `core` and `server/public/numbers.mjs` both work out is the same, and
  checked against `vectors/`.
- A missing value is shown as missing, never as 0. Every value keeps its source,
  and values from two sources are never added up.
- A value worked out by this app never looks like a measured one.
- Put rules about numbers into `core`, with a test.
- Look at changed screens in light and dark mode, with large text and with
  missing data.
- Repository files are short and in plain language.
