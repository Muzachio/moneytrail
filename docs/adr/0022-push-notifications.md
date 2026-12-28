# ADR-0022: Budget alerts as push notifications

- **Status:** Accepted
- **Date:** 2026-12-28
- **Supersedes:** in [ADR-0020](0020-budgets-and-alerts.md), "Sent through Resend" and "What the
  email says, and turning it off"; in [ADR-0008](0008-deployment.md), Resend as the email service
- **Related:** [ADR-0014](0014-activity-feed-through-the-outbox.md)

## Context
ADR-0020 sends the budget alerts by email, through Resend, and turned push notifications down: an
iPhone only gets them from an installed app, and they need keys and subscriptions of their own.
Before any of it was built (#143), the maintainer weighed it again. An alert is about money being
spent now, usually with the phone at hand, and an email may be read hours later. The app is already
a PWA that people install, with a service worker, and its users are a few invited friends. Email
has costs of its own too: an account, a domain with its DNS records and a key, at a company that
reads every message and keeps it for 30 days.

When a budget alerts, and at most once per threshold, stays as ADR-0020 decided.

## Decision

### Web Push, sent by the app itself
- Alerts are push notifications over the browsers' own standard, Web Push (RFC 8030). Each browser
  gives the app an address at its maker's push service (Google, Apple, Mozilla or Microsoft); the
  backend sends each message there, and the app's service worker shows it, with the app closed too.
  The app sends no email.
- Each message is encrypted for its device (RFC 8291) and signed with the app's own key pair
  (VAPID, RFC 8292). The push service knows which device gets a message, and when, never what it
  says. Java 25 has all the cryptography this needs, so there is no library: the code is tested
  against the RFC's own example.
- The pair is one Fly secret with both keys, so they can never come from different pairs. Browsers
  get the public one from the API. The setting has no default: without it the deploy stops in the
  release command, with the running version still serving. Locally and in tests, a sender that logs
  only that a notification was sent takes the place of the real one.

### Turned on for each device
- A new module, `notifications`, keeps the devices (`push_subscriptions`: person, address, the
  device's keys, language). A person turns notifications on in the app for the device in
  their hand, and off again there; signing out turns them off on that device.
- That switch is the only setting. Budget alerts are the only notifications, so the
  `budget_alert_settings` table and `/v1/budget-alerts` of ADR-0020 are not built.
- An address identifies a device, so it travels only in request bodies, never in a URL, a log line
  or a trace. The backend sends requests to it, so it must be an HTTPS address of one of the four
  push services, and redirects are not followed.

### Through the outbox, one publication per device
- `budgets` decides when to alert and, in the transaction that writes the alert's row, asks
  `notifications` to send. `notifications` publishes one event per device, and its own listener
  sends it after the commit. A failed send throws, and the hourly job (ADR-0014) retries that
  device alone; the others do not get the alert again. No request to another service runs inside
  the transaction of `budgets`.
- Web Push has no idempotency key. Each message carries a name made from the budget, the month and
  the threshold, both for the push service (`Topic`) and for the screen (`tag`): one sent twice
  replaces the first instead of showing a second time.
- A message is worth a day. The push service drops it if the device stays off longer, and the
  listener gives up on it after the same time, so a send that can never work is not retried
  forever. The progress is always in the app.
- A push service answers `404` or `410` for a device that turned notifications off or no longer
  exists; its row is deleted.

### What it says
- It names the category, the month and the threshold ("Food reached 80% of its budget for
  December") and opens the app when tapped. It **never shows an amount**: it appears on a locked
  screen.
- It is in the language the app has on that device. A known category's name is translated, a
  person's own name is as they typed it.
- With no device turned on, the alert's row is still written, so turning one on later sends no old
  alerts.

## Consequences
- Nothing to sign up for and no DNS records: the maintainer generates one key pair, once.
- That pair must be kept. With a new one, no device gets notifications until the app is opened on
  it again and registers it with the new key.
- On an iPhone or iPad, notifications need the app on the Home Screen (iOS 16.4 or later). Anyone
  who does not install it there, or refuses the permission, gets no alert and sees the progress
  only in the app.
- The browsers' makers deliver the alerts: they learn that a device gets a message from MoneyTrail,
  and the privacy page says so.
- Whether an alert was seen is unknown: a push service only says that it accepted it.
- `budgets` depends on `personal`, `reports` and `notifications`, and no longer on `identity`.
- Considered and rejected:
  - **Email through Resend (ADR-0020):** reaches everyone, but late, and through a company that
    reads it.
  - **Both:** twice the work, and two warnings about the same thing.
  - **Firebase Cloud Messaging or OneSignal:** their code in the app and an account with them, for
    what the browsers already do.
  - **The Java `web-push` library:** adds Bouncy Castle, jose4j and two HTTP clients.
