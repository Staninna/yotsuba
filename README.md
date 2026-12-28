# Yotsuba

A 4chan browser for Android with an encrypted vault.

Yotsuba reads boards, catalogs and threads, tells you about new replies in the threads you watch,
and keeps the pictures, videos and conversations you want in a private vault. It can hold an
encrypted copy of that vault on your own Nextcloud. You can reply and start threads with it. No
account, no ads, no analytics.

**Download:** the latest APK is on the
[releases page](https://github.com/Staninna/yotsuba/releases/latest). To get updates, add
`https://github.com/Staninna/yotsuba` to [Obtainium](https://obtainium.imranr.dev). It needs
Android 17.

## Three tabs

**Browse** shows your favourite boards side by side, a swipe apart. The full board list is one tap
away. A catalog comes as rows, a grid or a compact list, and each board remembers how you sorted it.

**Watching** has the threads you watch, unread first, and your history. Yotsuba checks watched
threads in the background and notifies you of new replies. Switch auto-save on for a thread and
every new file in it goes to your vault.

**Vault** is one searchable grid of everything you saved, newest first. The search also goes through
the text of every thread you watched or saved something from, by word, name, ID or file name. It
works offline, and those threads stay readable after 4chan drops them.

## In a thread

Quote previews, a reply tree, spoilers, search, a tree view, an unread-only view, and a gallery of
all files. The thread opens where you left off. Swipe sideways for the next thread in the catalog.
When 4chan no longer has a thread, Yotsuba asks the archives that cover the board, in this order:
desuarchive, arch.b4k.dev, 4plebs, fireden, palanq, archived.moe.

Hold a picture to save it. The viewer zooms, plays video and sound posts, and does
picture-in-picture.

Filters hide, stub or fade posts by text or regex, on subject, comment, name, tripcode, flag, poster
ID or file name, for one board or all of them.

App lock asks for your phone's own unlock when you open the app.

## Posting

Reply from the button in a thread, or tap a post's number to quote it. New threads start from the
button on a board. Attach a file from your phone or from your vault. A photo is sent without its
location and camera details, and a picture 4chan would refuse becomes a JPEG that fits.

4chan's own captcha sits at the bottom of the page and you solve it there. What you wrote is kept
until it is posted, also when you leave. A thread you post in is watched from then on, unless you
switch that off, and your posts read "You". There is no support for a 4chan Pass.

## The vault and Nextcloud

Files sit in the app's private storage. The gallery and other apps can't see them, and
**uninstalling Yotsuba deletes them**. Nextcloud is the copy that survives.

Connect it under Settings, Nextcloud. You log in through your browser, so the app never sees your
password. After that Yotsuba uploads over Wi-Fi by itself:

- It encrypts every file on the phone. The server gets files with random names in a folder called
  `yotsuba-vault` and can't tell what they are.
- It never changes a file it has uploaded, so there is nothing to conflict. Leave that folder alone,
  and keep other sync tools away from it.
- What you delete goes to the trash for a week and is then deleted. The copy on Nextcloud goes to
  Nextcloud's own trash at that moment.

Your vault doesn't have to fill your phone. Under Settings, Nextcloud, choose what stays: everything,
what you used lately, up to a limit, or as little as possible. The rest keeps a small preview, and
opening a file brings it back. You can also tell one file to stay, or to leave.

You get a recovery code once. Put it in your password manager. On a new phone, log in, type the code,
and everything comes back: files, saved threads, watched threads, history and settings. Without the
code nobody can open the vault.

With Seedvault, the backup carries your settings, history, login and key, but not the files. Those
download from Nextcloud after the restore.

### Coming from 2.x

2.x kept your files in `/sdcard/Yotsuba`. After the update the Vault tab offers to move them in. You
pick that folder once. Yotsuba copies each file, checks the copy, and then deletes the original. If
something goes wrong halfway, run it again and it carries on.

## Who receives your data

4chan, for everything ordinary. When you post, that includes its captcha page, which runs 4chan's own
script. That page can ask Cloudflare or hCaptcha to check that you are human. Beyond that:

- The archives listed above, when a thread is gone from 4chan and one of them covers its board.
- Your own Nextcloud, once you connect it. It sees encrypted files, their sizes and when they
  arrived.
- The page behind a link, when you tap Preview in the "Open this link?" question.
- The host of a sound post's audio, when you play it.

## Building

```sh
./gradlew assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

You need JDK 21 and the Android SDK with platform 37.2. Debug builds install as
`dev.stan.yotsuba.dev`, labelled "Yotsuba dev", beside the release build and with their own data.

```sh
./gradlew testDebugUnitTest lintDebug
./gradlew connectedDebugAndroidTest   # on an Android 17 emulator
```

`bin/` holds the scripts for driving a phone over USB or Tailscale.

Two checks exist only for the minified build. `check-serializers.sh` compares the serializers the
compiler generated with the ones R8 kept. `smoke.sh <apk>` installs an APK, launches it and fails if
it dies within ten seconds. The release workflow runs both on the APK it is about to publish.

## Cutting a release

`./bump.sh` raises the version, runs the tests and lint, writes the changelog, commits, pushes and
tags. The release workflow builds the APK, signs it, checks it and attaches it to a GitHub release.
The tag must match `versionName`, or the workflow fails.

## How it is put together

`domain/` holds the models and the rules as plain Kotlin. `data/` talks to 4chan, the database, the
vault and Nextcloud. `ui/` has a package per screen. `AppContainer` wires it by hand. See
[CONTEXT-MAP.md](CONTEXT-MAP.md) and [docs/adr/](docs/adr/).

## Disclaimer

Yotsuba is a hobby project, not affiliated with 4chan. It uses the public 4chan API. 4chan is a
registered trademark of 4chan LLC.

## License

MIT. See [LICENSE](LICENSE).
