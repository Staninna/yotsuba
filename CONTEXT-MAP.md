# Yotsuba context map

The packages are layered (`domain`, `data`, `ui`), so most subjects cut across them. `ui/theme` and
`ui/components` are shared by every screen.

| Subject | Lives in | Owns |
|---|---|---|
| **Browsing** | `ui/browse`, `ui/thread`, `data/Imageboard`, `data/net`, `domain/text` | Boards, catalogs, threads, posts, post HTML becoming something to draw, and the archives that step in when 4chan drops a thread (`ArchiveHosts`) |
| **Posting** | `ui/post`, `data/Drafts`, `data/net/Posting`, `data/media/Postable`, `domain/model/Draft` | Writing a reply or a thread, the captcha, sending it, and what 4chan answered |
| **Filters** | `domain/model/Filter*`, `ui/settings/FiltersScreen` | Rules that hide, stub or fade posts before a screen gets them |
| **Watching** | `data/Library`, `ui/watching`, `data/work/RefreshWorker` | Watched threads, history, hidden threads, claimed posts, the background refresh and its notification |
| **Viewer** | `ui/viewer`, `data/media` | One file full screen, for threads and the vault alike |
| **Vault** | `data/vault`, `ui/vault` | Kept files and kept threads, search, the trash, and the import of 2.x's folder |
| **Nextcloud** | `data/cloud`, `domain/model/PhoneStorage`, `ui/settings/NextcloudScreen` | Login, encryption, the sync, and which files stay on the phone |
| **Lock** | `data/lock`, `ui/LockScreen` | The phone's own unlock in front of the app |

Why things are the way they are: [`docs/adr/`](docs/adr/).

## Words that mean something specific here

- **Board**: a `/x/` section. **Catalog**: its threads. **Thread**: an opening post plus replies.
- **File**: something the user kept, a row in `media`. It may be on the phone, on the server, on
  both, or on neither while it waits to be fetched.
- **Away**: a file that left the phone on purpose. Nextcloud has it, its preview is here, and opening
  it brings it back. A file that is missing without being away is waiting for its download.
- **Mark**: what the server hears about one file besides its contents: that it is in the trash, or
  told to stay on the phone or to leave it.
- **Kept thread**: the text of a whole thread in `threads`, kept because it is watched or something
  was saved from it. Its files are separate.
- **Draft**: what the user wrote and has not sent, one for each thread and one new thread for each
  board. Its file is a copy in the cache, which Android may take.
- **Captcha bar**: what the other screens show of a captcha that was asked for: the wait that 4chan
  sets, or that it is the user's turn. The captcha belongs to the app, not to the reply screen.
- **Unclear**: 4chan gave no answer that says yes or no, so the post may be there. The app never
  sends it again by itself.
- **Claimed post**: one that reads "You", because it was posted here or marked by hand.
- **Read mark**: the highest post number that has been on screen. The scroll position is where the
  user happened to stop.
- **Object**: one encrypted file on the server, in `m/` (files), `t/` (kept threads) or `s/`
  (bookmarks, history and settings).
- **Adopt**: take in an object the phone does not know, which is how a restore works.
- **Recovery code**: the vault's key as typed text. Whoever has it can open the vault.
- **Old folder**: `/sdcard/Yotsuba`, where 2.x kept its files. `LegacyImport` empties it.
- **Smoke launch**: installing the release APK and starting it. The one check that sees the
  minified build.
