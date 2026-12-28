# ADR-0006: Posting with 4chan's own captcha

**Status:** accepted for 3.2

## Context

Yotsuba only read. A post needs 4chan's captcha, which changes now and then: a slider, a row of
pictures, a wait before the first one, a check by Cloudflare or hCaptcha in front of it. Apps that
draw it themselves break with every change.

The other danger is a post that goes out twice, or one that is lost after someone typed it.

## Decision

- **The captcha is 4chan's own script in a small WebView**, in a page the app makes around it
  (`ui/post/Captchas`). The script's address has a version in it, so the app reads it from the
  board's page. The page looks for the answer in the two hidden fields that 4chan's form sends. The
  user presses its button, as asking for a captcha starts a clock.
- **The page belongs to the app, not to the reply screen** (since 3.2.1). 4chan can make someone wait
  a minute, and that wait runs in the page. Once its button was pressed, the page stays alive until
  it is used, dropped or the process ends, and a bar at the top of every other screen says how far it
  is. It can't be the activity's, as a notification or a link opens an activity of its own.
- **A challenge that takes 8 seconds to load is the user's turn.** Cloudflare then most likely wants
  its box ticked, in a frame that neither the page nor the app can look into.
- **The app sends the post itself**, with the WebView's cookies and its browser name, because a
  captcha belongs to the browser it was solved in. That is a third HTTP client next to the two of
  ADR-0003: it has other cookies, no rate limiter, time for an upload, and it never retries.
- **Nothing is ever sent twice by the app.** Only a failed connection counts as not sent. Any other
  failure is "no clear answer", and the user looks in the thread first.
- A draft is a row in `drafts`, so it is in the backup and survives the process. Its file is a copy
  in the cache, as a draft without its picture is still worth having.
- A photo is written again before it goes out when it names a camera, a time or a place. So is a
  picture of a kind or size that 4chan refuses. Videos and gifs go as they are.
- 4chan shows a post some seconds after it took it. The app waits for it, then marks it as the
  user's own and watches the thread. The mark is made first, in case the wait is cut short.

## Consequences

- When 4chan renames those fields or stops putting the script in the board's page, posting stops
  working until an update. Reading does not notice.
- Nothing here can be tested to the end by a machine. The tests use a stand-in for the script and
  for 4chan's answers.
- Left out: 4chan Pass, deleting own posts, flags and drawings. Add them when they are missed.
