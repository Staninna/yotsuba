# Yotsuba TODO

Open work first; everything finished lives under `# Done` at the bottom.

## Later

- [ ] Playback speed and frame stepping for video
- [ ] Albums in the vault, carried by the sync
- [ ] Search old threads in the archives
- [ ] Saved searches that watch a board for new threads
- [ ] Read a PDF in the viewer. It says the picture can't be loaded; the vault shows the first page

## Ideas

- [ ] Tablet and foldable layout with two panes: catalog beside thread, thread beside viewer

## Testing

- [ ] The app lock is tested up to the phone's own prompt. The emulator has no screen lock set
- [ ] Picture-in-picture, the share sheet, the file pickers and the browser login leave the app and
  are checked by hand only
- [ ] A real post. The tests go up to a solved captcha, which only a person can do

## Repo

- [ ] The third-party actions in the workflows are pinned to major tags while the release job may
  write to the repo. Pinning by SHA is a judgement call
- [ ] The scripts need GNU `sed`, `grep` and `readlink`

# Done

The list for 2.x, with everything finished and dropped up to 2.4.0, is in
[docs/todo-2.x.md](docs/todo-2.x.md).

## 3.3, 2026-12-29

- [x] Web addresses in posts are links, made when a post is drawn so saved threads have them too
- [x] YouTube links go to LibreTube by its package name, before the question and before the browser

## 3.2, 2026-12-28

- [x] A captcha outlives the reply screen, with a bar that counts down on the other screens (3.2.1)
- [x] Posting: replies and new threads, with 4chan's own captcha in a WebView. Decisions in
  [ADR-0006](docs/adr/0006-posting-with-4chans-own-captcha.md)
- [x] A thread that opens like a page: the first post as a header, softer cards, and a button for
  what is new
- [x] Dropped: 4chan Pass, deleting own posts, board flags and drawings. Nobody here uses them

## 3.1, 2026-12-28

- [x] Files that live only on Nextcloud, with four modes and a choice per file. Decisions in
  [ADR-0005](docs/adr/0005-files-that-live-only-on-nextcloud.md)
- [x] The server knows what is in the trash, so a restore with only the recovery code leaves it there
- [x] A sound post's audio goes through `VideoCache`
- [x] A swipe near the edge of the viewer goes back instead of opening the replies
- [x] More expressive screens: board shapes, favourite tiles, large titles, button groups, a floating
  bar for selections
- [x] Dropped: streaming from the server. Whole files are small enough

## 3.0, 2026-12-27

- [x] Rewritten: three tabs, private vault, encrypted sync with Nextcloud, no Hilt, no repository
  interfaces. Decisions in [ADR-0004](docs/adr/0004-private-vault-encrypted-copy-on-nextcloud.md) and
  [ADR-0002](docs/adr/0002-domain-boundary-keeps-tests-on-the-jvm.md)
- [x] Full-text search through saved threads (Room FTS4)
- [x] Auto-save per watched thread
- [x] Favourites in the user's own order
- [x] Dropped with their features: reverse image search, translation, image text, stats and roulette,
  duplicate finder, video extras, board profiles, widget, in-app updater, JSON backup
