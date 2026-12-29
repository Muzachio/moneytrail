# Roadmap — MoneyTrail

Each milestone ends **deployed and usable**. Tasks become GitHub issues under a
milestone with the same name. One PR per issue, Conventional Commits.

Priority order: a person's income and expenses through the month (M1), then groups
(M2), then automation (M3): receipt QR scanning, recurring transactions, budgets and CSV
import and export.

## M0 — Foundations ("walking skeleton")
Goal: an empty app deployed end to end, so every later feature ships on a working pipeline.

- [x] Repository on GitHub: README, license (MIT), branch protection on `main`, Renovate
- [x] `backend/`: Spring Boot 4 + Java 25, Gradle Kotlin DSL, version catalog, Spotless, Error Prone/NullAway
- [x] Spring Modulith skeleton with `ModularityTests`
- [x] Postgres via `compose.yaml` + Spring Boot docker-compose support. Flyway `V1__baseline.sql`
- [x] Testcontainers base test class (`@ServiceConnection`)
- [x] `api/openapi.yaml` with `GET /v1/health` and `GET /v1/me`. Server interfaces generated
- [x] `frontend/`: Vite + React + TS, Tailwind + shadcn/ui, generated client, layout shell
- [x] Google login end to end (Spring Security OAuth2 + Spring Session JDBC)
- [x] CI (GitHub Actions): build, test, spec lint, frontend lint/test, image build and scan
- [x] CD: Fly.io app (api + worker process groups), Neon database, Cloudflare Pages, custom domain
- [x] Structured logs, Actuator health, OTLP export to Grafana Cloud

## M1 — Personal finance MVP (v0.1)
- [x] `ledger`: `Money`, accounts, journal entries, postings, `LedgerService.post()` with validation
- [x] DB guarantees: deferred balance trigger, immutability triggers, composite currency FK
- [x] `account_balances` projection with ordered `FOR UPDATE` locking
- [x] jqwik property tests + concurrency test for the ledger
- [x] Idempotency-Key interceptor and storage
- [x] Default categories created on sign-up (as EXPENSE/INCOME accounts)
- [x] Accounts API + UI (create, rename, archive, balance)
- [x] Transactions API + UI: expense, income, transfer, reverse/edit. Cursor-paginated list with filters
- [x] Reports: spend by category (month), 6-month trend, dashboard UI
- [x] PWA manifest and install prompt, PT/EN translations
- [x] Invite the first friends 🎉

## M2 — Groups (v0.2)
- [x] Design: groups on the ledger (ADR-0012) and group invites (ADR-0013)
- [x] Groups, members, invite links (hashed tokens, expiry)
- [x] Shared expense with equal / exact / percentage / shares splits, largest-remainder rounding
- [x] Group balances and settle-up suggestions (greedy, at most n − 1 payments)
- [x] Settlements
- [x] Optional mirror of my share into my personal ledger
- [x] `GroupExpenseAdded` event → in-app activity feed
- [x] Cross-tenant authorization test suite
- [x] Groups UI: groups list, invite and join, group page with expenses and the split dialog,
  balances, settle-up and activity, on desktop and phone
- [x] First 3 friends using it, and their feedback as issues (#99)
- Moved to M3: a real group using it for at least two weeks with a settlement (#95 closed with
  shorter real use, the goal continues in #149)

## M3 — Automation (v0.3)
- [x] Design: automated transactions (ADR-0018), receipts from the fiscal QR code (ADR-0019),
  budgets and alerts (ADR-0020) and CSV imports (ADR-0021)
- [x] `personal`: transactions recorded by other modules, with their origin, and
  `TransactionRecorded` / `TransactionReversed` through the outbox (#137)
- [x] Receipt QR parser, unit-tested against invented samples (tax IDs, dates and amounts) (#138)
- [x] Receipts API: read a receipt, record it, merchant memory, duplicates (#139)
- [x] Recurring rules + daily job at 03:00 UTC (ShedLock) (#141)
- [x] Push notifications to a person's devices, instead of the email of ADR-0020 (ADR-0022) (#143)
- [ ] Budgets + `TransactionRecorded` / `TransactionReversed` listener → alerts at 80% / 100% (#144)
- [x] CSV export of transactions, moved from M4 (#146)
- [x] CSV import: upload, column mapping, duplicate detection, confirmed asynchronously, report (#147)
- [ ] Automation UI: receipt scanning, recurring transactions, budgets and CSV import, on desktop
  and phone (#140, #142, #145, #148)
- [x] Demo: the app without an account, on invented data, in the browser alone (ADR-0023) (#186)
- [ ] The maintainer and at least one friend using the automation for a month, and their feedback
  as issues (#149)
- [ ] A real group (a trip, a shared house or dinners) using it for at least two weeks, with a
  settlement (moved from M2 on 2026-12-16, #149)

## M4 — Depth (v0.4, future)
- [ ] Multi-currency accounts, daily ECB rates, FX postings via a trading account
- [ ] Nightly ledger invariant job + alert
- [ ] Export of all a person's data (JSON) and account deletion (GDPR); the CSV export moved to M3
- [ ] Grafana dashboard: RED metrics, incomplete event publications, job health
- [ ] k6 load test in CI (on demand). Results published in the README
- [ ] Optional: externalise events to Kafka (Redpanda) behind a compose profile

## M5 — Platform (optional)
- [ ] ADR: move to Hetzner with Terraform + k3s + Helm + Argo CD
- [ ] Backups with pgBackRest to object storage, plus a documented restore drill
- [ ] GraalVM native image experiment, with startup and memory numbers in an ADR
