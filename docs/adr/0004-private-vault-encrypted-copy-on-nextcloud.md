# ADR-0004: A private vault with an encrypted copy on Nextcloud

**Status:** accepted for 3.0. Supersedes ADR-0001.

## Context

2.x kept its files in `/sdcard/Yotsuba`, each folder described by a `meta.json` and a `posts.json`.
Backing that up with the Nextcloud app's own folder sync gave a stream of conflicts: Yotsuba rewrote
those files while Nextcloud already had them, and neither side knew about the other. It also needed
the all-files permission, and the gallery and every other app could see the folder.

Backup on this phone is Seedvault. It carries an app's private storage, up to 3 GiB per app, but no
keys from the Android Keystore.

## Decision

Files live in the app's private storage under random names. The database says what they are. Yotsuba
talks to Nextcloud itself over WebDAV, with an app password from the browser login.

- Everything is encrypted on the phone (AES-256-GCM in segments, Tink). The server holds
  `yotsuba-vault/{m,t,s}/<32 hex digits>` and learns only sizes and times.
- **An object is written once and never changed.** A thread that grew, or newer settings, become a
  new object, and the old one is deleted. With nothing to overwrite there is nothing to conflict.
- A file's object starts with an encrypted description of it, so a new phone rebuilds the whole
  vault from the server and the recovery code alone.
- The login and the key are stored in the clear in private storage. The Keystore would tie them to
  one phone, and the backup has to bring them to the next.
- Seedvault carries the database, settings, login and key. Media is excluded, and the sync downloads
  whatever the database lists and the phone lacks.
- Deleting puts a file in the trash for a week. Only then does it go, here and on the server, where
  it passes through Nextcloud's own trash: one more place to find it, should a bug delete too much.
  Superseded texts and settings skip that trash.
- A key the phone has is kept when the server looks empty. It may be the wrong server, and the vault
  on the right one still needs that key. It goes when the user logs out, or logs in to a server with
  another vault, whose code then takes its place.
- The newest library on the server wins over a phone that did not write it. That is a new phone, or
  one restored from a backup older than its last sync.

## Consequences

- No conflicts, no storage permission, nothing in the gallery.
- Uninstalling deletes the files on the phone. What brings them back is Nextcloud, or nothing.
- Losing both the phone and the recovery code loses the vault.
- The files are no use without the app: names and contents mean nothing on the server.
- Two phones on one vault are not supported. The sync takes what is new but does not merge
  bookmarks or read marks between two phones in use.
- `media` records phone and server separately, so keeping a file only on the server is possible
  later without a new design.
