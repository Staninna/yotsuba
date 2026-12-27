# ADR-0003: One HTTP client for the web, one for Nextcloud

**Status:** accepted, updated for 3.0

## Context

Coil and the 4chan API each default to their own HTTP stack, with separate connection pools and
timeouts, and a cookie jar that only one of them sees.

## Decision

One `OkHttpClient` serves 4chan, the archives and Coil. It carries the cookie jar, the rate limiter
and the cache policy. Its own cache is 10 MB and holds API JSON only; pictures have theirs.

Media3 streams video over its own stack, through one shared `VideoCache`. A video needs neither the
cookies nor the limiter, so a third dependency to join them would buy nothing.

Nextcloud gets a client of its own. Uploads need timeouts of minutes, and neither the cookies nor
the rate limiter have any business there.

## Consequences

- The rate limiter is a network interceptor, so a cached answer never waits.
- Anything new that talks to another host should ask whether the shared client's interceptors make
  sense for it. Usually they do not.
