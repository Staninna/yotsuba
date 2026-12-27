# Yotsuba TODO

Open work first; everything finished lives under `# Done` at the bottom.

## Ideas

- [ ] Posting: replies and new threads, the slider captcha, 4chan Pass. Own posts land in
  `claimed_posts`, so they read "You" without marking them
- [ ] Tablet and foldable layout with two panes: catalog beside thread, thread beside viewer
- [ ] Keep files only on Nextcloud to free space on the phone. The `media` table already records phone
  and server apart, and the grid already shows a file that is not on the phone. Missing: a way to
  let go of the local copy, and streaming from the server
- [ ] Playback speed and frame stepping for video
- [ ] A sound post's audio does not go through `VideoCache`, so it is fetched again on every open
- [ ] A restore with only the recovery code brings back files that were still in the trash. The server
  does not know they were deleted

## Testing

- [ ] The app lock is tested up to the phone's own prompt. The emulator has no screen lock set
- [ ] Picture-in-picture, the share sheet, the file pickers and the browser login leave the app and
  are checked by hand only

## Repo

- [ ] The third-party actions in the workflows are pinned to major tags while the release job may
  write to the repo. Pinning by SHA is a judgement call
- [ ] The scripts need GNU `sed`, `grep` and `readlink`

# Done

The list for 2.x, with everything finished and dropped up to 2.4.0, is in
[docs/todo-2.x.md](docs/todo-2.x.md).

## 3.0, 2026-12-27

- [x] Rewritten: three tabs, private vault, encrypted sync with Nextcloud, no Hilt, no repository
  interfaces. Decisions in [ADR-0004](docs/adr/0004-private-vault-encrypted-copy-on-nextcloud.md) and
  [ADR-0002](docs/adr/0002-domain-boundary-keeps-tests-on-the-jvm.md)
- [x] Full-text search through saved threads (Room FTS4)
- [x] Auto-save per watched thread
- [x] Favourites in the user's own order
- [x] Dropped with their features: reverse image search, translation, image text, stats and roulette,
  duplicate finder, video extras, board profiles, widget, in-app updater, JSON backup
