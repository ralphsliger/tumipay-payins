# TumiPay stablecoin pay-ins
Technical assessment for a stablecoin payment orchestrator that receives custody observations and recognizes merchant credit through a double-entry ledger.

**Status:** all six business endpoints and the background workers are implemented and tested on PostgreSQL: durable idempotent creation with exact response replay, crash-safe deposit-address allocation through a deterministic custody simulator, authenticated custody event ingestion folded into detected, confirmed or held orders, double-entry settlement with accounting reversal on reorganization, ledger-derived merchant balances and signed at-least-once merchant notifications with retries and operator redrive. Custody is simulated and data is synthetic; this is an assessment implementation, not a production payment service.
## Scope and technology
The foundation uses Java 21, Spring Boot 3.5.16/MVC, Bancolombia Clean Architecture scaffold 3.27.0, checksum-pinned Gradle Wrapper 8.14.3, PostgreSQL 17.12 and Flyway. Domain modules remain independent of HTTP, persistence and Spring. Runtime/test library versions are BOM-managed and Gradle dependency-locked.

Supported simulation scope is USDC and USDT on Ethereum and Polygon, using configurable token identifiers, decimals and confirmation thresholds. Merchants are preconfigured synthetic identities. Real custody, private keys, transaction signing, user authentication, fiat conversion, payouts and a UI are outside scope.
## Build and verify
Prerequisites: JDK 21, Node.js 22.20 or newer, and a running Docker-compatible runtime.

Run `./gradlew clean build integrationTest validateStructure spotlessCheck jacocoMergedReport`.
This compiles the modules and executes unit, standalone HTTP, architecture, Checkstyle and real PostgreSQL Testcontainers tests. `./gradlew spotlessApply` applies the pinned Java formatter.

Run `npm ci --ignore-scripts` and `npm run lint:api` for the pinned contract validator. Merged coverage is generated under `build/reports/jacoco/jacocoMergedReport/`; it covers implemented code, not distributed financial correctness.
## Run the foundation locally
Copy `.env.example` to `.env` and set distinct nonempty administrator, migration and runtime database passwords locally, plus `WEBHOOK_ALLOWED_HOSTS` (comma-separated exact HTTPS hosts accepted as `webhook_url`). `CUSTODY_SIMULATOR_MODE` (`SUCCESS`, `TEMPORARY_FAILURE` or `PERMANENT_FAILURE`) is an operator setting for exercising allocation failures. `CUSTODY_WEBHOOK_SECRET` (at least 32 bytes) authenticates custody events. Do not commit credentials. Build with `./gradlew :app-service:bootJar`, then run `docker compose up --build -d`.

The business API binds to localhost port 8080 and operational endpoints (`/actuator/health`, `/actuator/metrics`) to localhost port 8081; PostgreSQL binds to localhost port 5432. `HTTP_PORT`, `MANAGEMENT_HTTP_PORT` and `DATABASE_PORT` may override host ports. The contract is served at `/openapi.yaml`. `docker compose down` stops services without deleting the database volume. Initial role credentials are applied only to a fresh database volume; rotate existing credentials explicitly rather than deleting data.

Three database roles are used. The bootstrap superuser stays inside the database container. A non-superuser migration role owns the database and its objects and is used only by the one-shot pinned Flyway `migration` service, which must finish before the application starts. The application holds only the runtime role. The runtime role reads the registry, inserts immutable creation and event evidence and updates only order state, idempotency, allocation and event work; database triggers keep transfer facts immutable and confirmations monotonic; it cannot rewrite history or redrive exhausted allocation. It cannot disable triggers, truncate or alter tables. Container images are version-and-digest pinned; the application, migration and receiver containers run non-root with read-only root filesystems, no Linux capabilities and no privilege escalation; the build context is allowlisted to the executable JAR and Dockerfile. Every response carries `X-Correlation-Id`, which also appears in structured logs.
## Business API contract
The [OpenAPI 3 contract](api/openapi.yaml) defines these endpoints and their exact schemas, examples, headers and HTTP responses. All six endpoints are implemented:
- `POST /api/v1/pay-ins`: create or recover an order using a merchant-scoped `Idempotency-Key`.
- `GET /api/v1/pay-ins/{pay_in_id}`: current order with bounded transfer/history pages.
- `GET /api/v1/pay-ins/{pay_in_id}/transfers`: paginated associated transfers.
- `GET /api/v1/pay-ins/{pay_in_id}/state-history`: paginated lifecycle history.
- `GET /api/v1/merchants/{merchant_id}/balances/{asset_code}`: ledger-derived merchant liability.
- `POST /api/v1/custody/events`: authenticated durable event acceptance, not settlement acknowledgment.

JSON uses snake_case. Monetary amounts are integer strings in minor units with explicit precision. Success uses `response_code: "000"`, `response_message: "Successful operation"` and a variable `payload`.
## Creation and recovery
A new order is committed with its history, notification intent and idempotency record before the custody simulator is called; the call runs outside any database transaction. Completion re-checks a lease fencing token, so a stalled worker cannot overwrite a newer result. A temporary custody failure returns `503` (`109`) with `Retry-After` and the durable `pay_in_id`; a background job retries in bounded batches with capped backoff and stops after eight attempts, leaving the order queryable for an audited operator redrive instead of marking it failed. A permanent failure is stored as `FAILED` with a replayable `502` (`110`). Replays with the same key return the originally stored bytes.
## Custody events
The endpoint reads at most 32768 bytes, verifies `X-Custody-Signature` (`sha256=` and the lowercase hex HMAC-SHA256 of the exact body) in constant time and only then parses the JSON. A `202` means the event is durably stored in the inbox, not settled. Repeating the same bytes returns the original receipt; changed bytes for a known event ID return `409` (`108`) and mark the transfer as conflicting. Events for unknown networks, assets or addresses are accepted and quarantined. A background worker claims bounded batches with a fenced lease and folds each event into the transfer and order: first observations detect, confirmations confirm, anomalous or late amounts and reorganizations hold the order with explicit reasons. Events for an address that is not yet known are retried with capped backoff and woken when that address is allocated.
## Settlement and ledger
When the order's transfer reaches the network confirmation threshold, the same transaction that folds the event appends one settlement journal entry (custody asset debit, merchant liability credit, exact amount), marks the order `SETTLED` and records history and notification intent. Settlement waits while another receipt for the deposit address is still pending, exhausted or quarantined for an unknown address, and never happens for a conflicting or reorganized transfer. A reorganization of a credited transfer appends one exact inverse entry and holds the order with `REORGANIZED`. Orders keep the deployment and precision agreed at creation.

PostgreSQL is the final protection: journal entries and postings are append-only, a deferred constraint trigger checks that each entry has exactly one debit and one credit of equal amount on the expected accounts, and unique indexes allow one settlement per order and per transfer and one reversal per settlement. `GET /api/v1/merchants/{merchant_id}/balances/{asset_code}` sums liability credits minus debits per denomination and rescales them exactly to the largest registered precision of the asset.
## Merchant notifications
Every order change commits one notification in the same transaction. A scheduled worker claims due notifications one at a time with `SKIP LOCKED`, a 30-second fenced lease and per-order sequence ordering, then posts the stored bytes with `X-Notification-Id` and `X-TumiPay-Signature` (`sha256=` and the lowercase hex HMAC-SHA256 of the body, keyed by the merchant's signing key reference). Delivery is at least once: merchants must deduplicate by `X-Notification-Id` and verify the signature in constant time. `2xx` delivers; transport errors, `408`, `425`, `429` and `5xx` retry with full-jitter exponential backoff (1 s base, 300 s cap, 8 attempts); other statuses, redirects, rejected destinations and missing keys fail. A failed or exhausted notification blocks later ones for that order until an operator calls `redrive_notification(notification_id, incident_reference)` as the database owner (locally: `docker compose exec postgres psql -U tumipay_migration -d tumipay`); `redrive_custody_event` does the same for stuck custody events. Delivery never changes orders, settlements or balances.

Egress uses Spring `RestClient` over Apache HttpClient 5 with redirects, automatic retries and proxies disabled, 2 s connect and 5 s read timeouts and bounded response headers; the body is never read. The connection manager resolves the host itself and refuses any loopback, private, link-local, shared, documentation, multicast or reserved address, so the vetted address is the one connected to. `/actuator/metrics` on the management port exposes `tumipay.notifications{status}`, `tumipay.notifications.oldest.pending.age` and `tumipay.custody.events{status}`.

For local demonstrations set `TUMIPAY_MERCHANT_DEMO_WEBHOOK_SECRET` (at least 32 bytes), `NOTIFICATION_EGRESS_MODE=SIMULATION` and `MERCHANT_RECEIVER_URL=http://merchant-receiver:8090/notifications`, then run `docker compose --profile simulation up --build -d`. Every delivery then goes only to the bundled receiver, which verifies signatures, deduplicates IDs, lists accepted notifications at `GET /notifications` on port `8090` and can fail the next deliveries with `POST /control/failures?count=N&status=CODE`. The default `PUBLIC` mode never allows this.
## Financial rules
- Commit the order before requesting its address. Custody calls run outside database transactions and reuse a stable request identity for recovery.
- Identify EVM transfers by network, transaction hash and log index, independently of provider event IDs.
- Separate detection, confirmation and settlement. Configured confirmation counts express risk policy, not irreversible blockchain finality.
- Settle one exact, on-time eligible transfer with equal custody-asset debit and merchant-liability credit. Derive balances only from immutable postings; rescale differing denominations exactly.
- Quarantine underpayments, overpayments, late payments and extra transfers without aggregation. Preserve valid existing credit unless its corresponding transfer reorgs.
- On credited-transfer reorg, append one inverse journal and hold the order. Never mutate the original entry or automatically resettle a terminal reorg identity.
- Serialize state changes, expiration and accounting with safety guards and the order row; already accepted reorg/conflict facts block eligibility even before worker processing. Commit state, history, ledger and outbox effects atomically.
- Deliver notifications at least once through bounded, leased outbox workers with fencing, finite retries and stable notification IDs.

Payment timing uses immutable transfer `occurred_at`, not notification arrival time. Domain timestamps are truncated to UTC microseconds before comparison and persistence; authenticated raw receipt bytes remain unchanged. Delayed on-time observations remain eligible only when identity, quarantine and prior-settlement guards permit them.
## Security
Custody events and merchant webhooks use HMAC-SHA256 over exact request bytes with external secrets. Merchant destinations require allowlisted HTTPS and connection-level SSRF/DNS-rebinding protection. No payer data or secrets belong in logs or error responses. Merchant UUIDs are not authorization; use a private evaluation environment.
## Error codes
- `100` invalid request; `101` unsupported asset/network; `102` merchant not found.
- `103` idempotency conflict; `104` client-order conflict; `105` creation in progress.
- `106` pay-in not found; `107` invalid signature; `108` provider-event conflict.
- `109` temporary custody failure; `110` permanent custody failure; `111` storage unavailable.
- `112` resource not found; `113` request too large; `114` internal error.

The OpenAPI contract specifies endpoint-specific statuses and retry behavior. Domain tests verify in-memory financial rules; pay-in creation, recovery and queries are verified against PostgreSQL. Event ingestion and folding are verified against PostgreSQL, including concurrency, replay and reorganization ordering. Database-enforced accounting and notification dispatch, including concurrent workers, lease recovery, retries and redrive, are verified against PostgreSQL; the webhook sender is verified against a local HTTP server. Never send real funds to simulator addresses.

Contract lint retains two justified advisories: localhost is the private evaluation endpoint, and no license is declared because the owner has not selected one.
