# ADR-0023: A demo that runs in the browser

- **Status:** Accepted
- **Date:** 2026-12-29
- **Related:** [ADR-0004](0004-double-entry-ledger.md), [ADR-0008](0008-deployment.md)

## Context
Only invited people can sign in, so someone who finds the project through the README cannot see what
the app does. Showing it to someone usually means opening a real account, with real amounts. The app
needs a way in for anyone, with invented data.

The obvious way is a demo account on the server. Every visitor would share it, and what they record
could never be deleted, since the ledger is append-only. It would also need a way in without Google
or an invite, on the API that holds real people's data. An account for each visitor has both
problems too, and leaves more data behind.

The component tests already run the whole app on an in-memory API that knows every `/v1` path the
app asks for.

## Decision

### The real app, on an API in memory
- `/demo` opens the same pages and components as the app, with the same client. In a page load that
  starts there, the client hands each request to the in-memory API, in the browser, instead of
  sending it. Nothing reaches the server, and the demo works with it stopped.
- The demo and the component tests use the same in-memory API (`frontend/src/demo/api`). A feature
  that the tests cover is then nearly ready for the demo, and a mistake in one shows in the other.

### Another opening of the app, not another page of it
- `/demo` is chosen when the page loads, before there is a router: the demo has its own router, under
  `/demo`, and its own query cache. It is entered and left with a full page navigation, so nothing of
  it stays behind and a real session in the same browser goes on as it was. It has no sign-out.
- Its code and data are in a chunk of their own. The app does not download it, and the service worker
  leaves it out of what it keeps for offline use.

### Invented data that follows the day
- One invented person, with six months of transactions up to the current day and a weekend away with
  two friends. The 1st of each month has its salary and rent, so the Summary is never empty.
- The data starts again on every load. Only the chosen language is kept. The data is written in one
  language, so changing it starts the demo over in the other.

### What it leaves out
- Every page says that it is a demo and has a way out. The API's status and the offer to install the
  app are not shown. Invite links say why there is none to make.

## Consequences
- Anyone can try the app from the README, and showing it no longer means showing a real account.
- There is nothing to protect, clean up or pay for on the server.
- The demo shows the app, not the backend: the ledger, the idempotency and the locks are not in it.
  Those are in the code, its tests and these documents.
- The in-memory API is now code that visitors run. It follows the rules that the pages rely on, not
  all of the backend's, so it can differ from the real one where no page or test looks.
- A new feature needs its part of the in-memory API and some invented data before it shows in the
  demo. `CLAUDE.md` asks for it.
- An app left open through a deploy can look for a demo chunk that is gone. It then says so and
  offers the new version.
- Considered and rejected:
  - **A shared demo account on the server,** or one for each visitor: see the context.
  - **A second deployment with its own database, reset every night:** another server to run and keep
    up to date, still with a way in without Google.
  - **Screenshots or a video:** nothing to try, and out of date with the first change.
  - **Mock Service Worker:** a second service worker next to the app's own, for what a few lines in
    the client do.
