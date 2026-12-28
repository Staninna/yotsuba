# Yotsuba

A 4chan browser for Android 17. One module, Compose with Material 3 Expressive, Room, wired by
hand. It is the owner's own app with one user and one phone: no upstream, one branch `main`, tags
`v<versionName>`. `/droid` holds the shared conventions for commit identity, signing and backups;
skip its fork, sync and upstream-PR workflows.

## Working with the owner

Yotsuba is Claude's app to build; the owner uses it and gives feedback on releases. Make the
product and design calls, plan in a scratch file, build, verify, publish.

## Releases

- **`versionName` equals the release tag minus the `v`.** The release workflow fails otherwise,
  because Obtainium compares them. `./bump.sh` raises `versionCode` and `versionName` together,
  writes the changelog, commits and tags.
- **CI signs, from repository secrets.** The keystore sits at `~/.secrets/yotsuba/release.p12` and
  stays there. A local release build falls back to the debug key on purpose.
- **Debug builds install as `dev.stan.yotsuba.dev`**, "Yotsuba dev", with their own data, beside
  the release build.
- **Everything in an APK is public.** Keep credentials out of it.

## Writing

Periods and commas instead of em dashes, everywhere: comments, commits, changelogs, docs, strings.
`./changelog.sh --check` tests `changelog/` only.

## Layers

`domain` is pure Kotlin. `data` knows nothing about `ui`. `LayersTest` fails on a wrong import.
`AppContainer` builds every part; `YotsubaApp.container` is where a test puts its own.

[`CONTEXT-MAP.md`](CONTEXT-MAP.md) says where each subject lives and what its words mean.
[`docs/adr/`](docs/adr/) says why; read ADR-0004 before touching the vault, the sync or a table.

## Storage rules

- **A server object is written once and never changed.** A new version gets a new random name and
  the old one is deleted. That is what makes sync conflicts impossible; an in-place update brings
  them back.
- **A `media` row is its own queue.** `onPhone` and `uploadedAt` say what is still to do, so work
  survives the process. State goes in those columns, never only in memory.
- **A file leaves the phone only after a fresh listing shows its whole object on the server.** The
  row is then `away` and its preview stays. ADR-0005 has the rules.
- **The class names in `domain/model/PostAnnotations.kt` are written into saved threads.** Renaming
  or moving one makes those unreadable. `StoredThreadTest` holds a 2.4.0 file.
- **Backup-ready:** Seedvault carries the database, settings, login and key. The files in
  `files/vault/` are excluded for size and come back from Nextcloud. A new stored file is in the
  backup unless it is a cache or can be fetched again.
- A schema change needs a `Migration`, its exported `app/schemas/*.json` and a case in
  `MigrationTest`.

## Before committing

- `./gradlew :app:testDebugUnitTest :app:lintDebug`
- `./gradlew :app:connectedDebugAndroidTest` when storage, sync or a screen changed. Emulator only,
  never the owner's phone.
- After `:app:assembleRelease`: `./check-serializers.sh`, and `./smoke.sh <apk>` on the emulator.
  R8 problems show only there.
- Storage changes: a `bmgr` device-transfer backup and restore on the emulator.
- `ANDROID_HOME=~/Android/Sdk` when there is no `local.properties`.

On the owner's laptop every Gradle job runs through `~/code/android-apps/heavy.sh run yotsuba --
<cmd>` and every use of the shared emulator's screen through `~/code/android-apps/emu.sh run
yotsuba -- <cmd>`, the heavy slot first and the screen inside it.

## Gotchas

- Android 17 lets connections to a private address time out until the user grants
  `ACCESS_LOCAL_NETWORK`. `NextcloudLogin.isLocal` decides whether to ask.
- During a backup or restore the process runs a bare `Application`. Workers reach the container
  through `applicationContext as? YotsubaApp`.
- `ExtendedFloatingActionButton` hides its text from screen readers: put the label on the icon.
- `RateLimitInterceptor` lets one request a second through to 4chan's API. Nextcloud has its own
  client.
- `NextcloudFolder.parseListing` uses Android's XML parser, so its test runs on a device.

## todo.md

Open work sits at the top. Finished or rejected items move under `# Done` in the same commit that
finishes them.
