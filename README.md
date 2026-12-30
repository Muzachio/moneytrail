# MoneyTrail

**Personal and shared expense tracking on top of a real double-entry ledger.**

Record your income and expenses through the month and see where the money goes, split
costs with friends in groups, and log a purchase by scanning the QR code on any
Portuguese receipt. Under the hood it is built like a payments system: immutable journal
entries, integer money, idempotent APIs, safe concurrency and a transactional outbox.

**[Try the demo](https://moneytrail.muzachio.dev/demo)**: the app with invented data, no account
needed. It runs in your browser alone ([ADR-0023](docs/adr/0023-demo-in-the-browser.md)), so
nothing you do in it is sent or saved.

> **Status:** v0.2 is live at [moneytrail.muzachio.dev](https://moneytrail.muzachio.dev), for a few
> invited people. v0.3 is in progress: see the [roadmap](docs/roadmap.md).

## Features

**Today**
- **Personal finance:** accounts, income, expenses, transfers and categories, with a monthly
  summary. An edit never erases the earlier version
- **Groups:** shared expenses with flexible splits, balances, and settling up in a short list of
  payments. Your share can go into your own accounts
- **Receipt scan:** reads the fiscal QR code (ATCUD) of a Portuguese receipt and fills in the
  transaction
- **Recurring transactions:** rent, salary and subscriptions record themselves on their day
- **Budgets:** a monthly limit for each category, with an alert on your phone at 80% and 100%
- **Bank statements:** import your bank's CSV file into an account, after checking every row. Rows
  imported before are skipped, and likely duplicates are left for you to decide
- **CSV export**, in English or Portuguese, and an app you can install on a phone

**Next**
- **Multi-currency** with ECB reference rates (v0.4)

## Engineering highlights

| | |
|---|---|
| **Double-entry ledger** | Every movement is a balanced journal entry. Invariants are enforced in code *and* in Postgres (deferred constraint triggers, append-only tables) → [ADR-0004](docs/adr/0004-double-entry-ledger.md) |
| **Idempotent writes** | `Idempotency-Key` on every money-moving request, with responses replayed safely |
| **Concurrency** | Pessimistic row locks in a deterministic order, covered by parallel integration tests |
| **Modular monolith** | Spring Modulith boundaries verified in CI → [ADR-0002](docs/adr/0002-modular-monolith.md) |
| **Transactional outbox** | Domain events persisted atomically with business data → [ADR-0005](docs/adr/0005-events-and-outbox.md) |
| **Spec-first API** | OpenAPI 3.1 generates both the Spring interfaces and the TypeScript client → [ADR-0006](docs/adr/0006-spec-first-openapi.md) |
| **Testing** | Property-based tests (jqwik), Testcontainers, module tests, k6 load tests |
| **Observability** | OpenTelemetry traces, Micrometer metrics, structured logs → Grafana |
| **Automated review** | Every pull request is reviewed against the project's rules (money, privacy, tests) and its issue's acceptance criteria. Read-only and advisory: it comments, the maintainer decides → [instructions](.github/pr-review.md) |

## Tech stack

**Backend:** Java 25 · Spring Boot 4 · Spring Modulith · Spring Security (OAuth2) · Spring Data JPA · Flyway · PostgreSQL
**Frontend:** React · TypeScript · Vite · TanStack Query · Tailwind CSS · shadcn/ui · PWA
**Infra:** Docker · GitHub Actions · Fly.io · Neon · Cloudflare Pages · Grafana Cloud

## Repository layout

```
moneytrail/
├── api/openapi.yaml      # API contract (source of truth)
├── backend/              # Spring Boot application (Gradle)
├── frontend/             # React SPA (Vite)
├── deploy/               # fly.toml and deployment config
├── docs/
│   ├── product.md        # what and why
│   ├── architecture.md   # how
│   ├── roadmap.md        # milestones
│   ├── setup.md          # dev environment
│   └── adr/              # architecture decision records
└── .github/workflows/    # CI/CD
```

## Running locally

See [docs/setup.md](docs/setup.md).

## License

MIT
