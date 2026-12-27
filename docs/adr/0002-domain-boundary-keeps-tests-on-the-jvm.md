# ADR-0002: Rules in plain functions, real parts in device tests

**Status:** accepted, rewritten for 3.0

## Context

2.x put an interface in `domain` in front of every repository, so view models could be tested on the
JVM against hand-written fakes. By 2.4.0 that was 1,020 tests, and the fakes were a second app to
maintain. They could not catch what went wrong in practice, because Room, the sync and the files
were always the fake ones.

## Decision

No repository interfaces and no Hilt. `AppContainer` builds the parts by hand.

- What the app decides goes in plain functions over plain data: `planSync`, `threadRows`,
  `boardsContent`, `vaultContent`, `StoredThread.mergedWith`. Those run on the JVM.
- What the app does is tested on a device with the real parts: a real database, real files, the real
  sync. Only what lies outside the app is scripted: 4chan (`FakeWeb`), the server (`MemoryServer`)
  and the clock.
- An interface exists where a second implementation does: `RemoteFolder`, `OldFolder`,
  `Connectivity`.

`domain` still imports nothing from the rest of the app or from Android, and `data` nothing from
`ui`. `LayersTest` checks both.

## Consequences

- Far fewer tests, and the ones that matter for the user's files run against the code that ships.
- A database rule can only be tested on an emulator. The whole device suite takes about a minute
  there.
