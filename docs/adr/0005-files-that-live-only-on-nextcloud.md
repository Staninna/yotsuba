# ADR-0005: Files that live only on Nextcloud

**Status:** accepted for 3.1. Builds on ADR-0004.

## Context

Every saved file stayed on the phone, so the vault only grew. ADR-0004 left room for keeping a file
on the server alone. The danger is deleting the last copy.

A restore with only the recovery code had a second gap: the server did not know what was in the
trash, so files the user had thrown away came back.

## Decision

The user picks what stays: everything, what was used lately, up to a limit, or as little as
possible. Everything is the default. One file can be told to stay or to leave, and that beats the
setting.

- `domain/model/PhoneStorage.kt` decides which files stay, as pure Kotlin. The sync carries it out,
  so a file leaves only in a run that has just listed the server. It then reads the beginning of the
  object, which shows that this phone's key opens it and how long all of it has to be. Only the
  exact size will do. An object that is missing, cut short or does not open is uploaded again.
- **Nothing leaves before the user says the recovery code is written down.** Until then this phone
  is the only thing that can open the server's copy.
- The file goes first, then the row is marked `away`. A crash in between leaves a row that says the
  file is here while it is not, and every sync starts by looking for those.
- **`away` is a third state.** It means left on purpose, with a preview on the phone. A file that is
  missing without that mark is one to download, as after a restore.
- Some files stay whatever the setting is: those not uploaded yet, those told to stay, and those
  opened in the last hour, which may still be on screen.
- The preview is made on the phone and travels in the encrypted header of the object, so a restore
  in a space-saving mode shows the grid without downloading every file. Objects from 3.0 have no
  preview. Such a file is fetched once and gets its preview here.
- Opening a file that is away downloads the whole file, and the next few when the settings allow
  loading ahead.
- What is in the trash and which files were told to stay or leave goes into the state object, as
  `marks`. A change there does not wait for the hourly upload.
- **A phone that takes over a library from the server may itself be older than it**, as after a
  Seedvault restore. Its trash marks from before that library was written give way to the server's,
  also where the server has none: the file was taken out of the trash since. A file that is neither
  on the server nor here was deleted for good since, and its row goes.
- Such a phone may also have been used before its first sync, and 3.0 wrote no marks at all. So
  everything in the trash gets a new week, and nothing the user just took out is deleted in that
  same run.
- Only a library newer than any this phone wrote or read (`libraryAt`) says what was deleted. An
  older one is on another server, or on one that was itself put back, and knows nothing of it.
- With a Nextcloud only the sync empties the trash, after that comparison. Emptying it at the start
  of the app deleted files that the server knew had been taken out again.

## Consequences

- Without a connection an away file shows its preview and a way to try again.
- With Nextcloud logged out nothing leaves the phone.
- An away file whose object is lost has nothing to upload. It goes back in line for the address it
  was saved from, which works for as long as 4chan has it.
- While the sync can't reach the server, the trash keeps files for longer than a week.
- No range requests: the objects are encrypted in segments and could be streamed, but a whole
  download is simpler and 4chan's files are small.
- Files deleted on a phone that never reached the server again still come back after a restore.
