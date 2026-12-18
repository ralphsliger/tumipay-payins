# TumiPay stablecoin pay-ins
Technical assessment for a stablecoin payment orchestrator that receives custody observations and recognizes merchant credit through a double-entry ledger.

**Status:** API contract and technical design only. No application source, tests, migrations, generated scaffold or executable service exists yet. Build and Docker Compose instructions will be added with the implementation.
## Scope and technology
The design targets Java 21, Spring Boot/MVC, the official Bancolombia Clean Architecture scaffold, Gradle Wrapper, PostgreSQL and Flyway. Domain rules remain independent of HTTP, persistence and Spring; adapters implement custody, storage and notification integration.

Supported simulation scope is USDC and USDT on Ethereum and Polygon, using configurable token identifiers, decimals and confirmation thresholds. Merchants are preconfigured synthetic identities. Real custody, private keys, transaction signing, user authentication, fiat conversion, payouts and a UI are outside scope.
## API
The [OpenAPI 3 contract](api/openapi.yaml) defines exact schemas, examples, headers and HTTP responses:
- `POST /api/v1/pay-ins`: create or recover an order using a merchant-scoped `Idempotency-Key`.
- `GET /api/v1/pay-ins/{pay_in_id}`: current order with bounded transfer/history pages.
- `GET /api/v1/pay-ins/{pay_in_id}/transfers`: paginated associated transfers.
- `GET /api/v1/pay-ins/{pay_in_id}/state-history`: paginated lifecycle history.
- `GET /api/v1/merchants/{merchant_id}/balances/{asset_code}`: ledger-derived merchant liability.
- `POST /api/v1/custody/events`: authenticated durable event acceptance, not settlement acknowledgment.

JSON uses snake_case. Monetary amounts are integer strings in minor units with explicit precision. Success uses `response_code: "000"`, `response_message: "Successful operation"` and a variable `payload`.
## Financial and recovery model
- Commit the order before requesting its address. Custody calls run outside database transactions and reuse a stable request identity for recovery.
- Identify EVM transfers by network, transaction hash and log index, independently of provider event IDs.
- Separate detection, confirmation and settlement. Configured confirmation counts express risk policy, not irreversible blockchain finality.
- Settle one exact, on-time eligible transfer with equal custody-asset debit and merchant-liability credit. Derive balances only from immutable postings; rescale differing denominations exactly.
- Quarantine underpayments, overpayments, late payments and extra transfers without aggregation. Preserve valid existing credit unless its corresponding transfer reorgs.
- On credited-transfer reorg, append one inverse journal and hold the order. Never mutate the original entry or automatically resettle a terminal reorg identity.
- Serialize state changes, expiration and accounting on the order row; commit state, history, ledger and outbox effects atomically. Database constraints backstop idempotency.
- Deliver notifications at least once through bounded, leased outbox workers with fencing, finite retries and stable notification IDs.

Payment timing uses immutable transfer `occurred_at`, not notification arrival time. Delayed on-time observations remain eligible only when identity, quarantine and prior-settlement guards permit them.
## Security
Custody and merchant webhooks use HMAC-SHA256 over exact request bytes with external secrets. Merchant destinations require allowlisted HTTPS and connection-level SSRF/DNS-rebinding protection. No payer data or secrets belong in logs or error responses. Merchant UUIDs are not authorization; use a private evaluation environment.
## Error codes
- `100` invalid request; `101` unsupported asset/network; `102` merchant not found.
- `103` idempotency conflict; `104` client-order conflict; `105` creation in progress.
- `106` pay-in not found; `107` invalid signature; `108` provider-event conflict.
- `109` temporary custody failure; `110` permanent custody failure; `111` storage unavailable.
- `112` resource not found; `113` request too large; `114` internal error.

The OpenAPI contract specifies endpoint-specific statuses and retry behavior. No application build, financial integration test or production-readiness claim is made at this stage. Never send real funds to simulator addresses.

Contract lint retains two justified advisories: localhost is the private evaluation endpoint, and no license is declared because the owner has not selected one.
