# Stablecoin pay-in orchestration
## Why
Assessment IT-TEST-004 requires consistent merchant credit from asynchronous on-chain observations. Duplicate, delayed and reorganized transfers make naive CRUD or a mutable balance financially unsafe. Specify behavior and failure recovery before generating application code.
## What Changes
- Create a Java 21 imperative application using the actual Bancolombia scaffold, Spring MVC/JPA, PostgreSQL and Flyway.
- Specify validated, idempotent merchant pay-in creation with recoverable custody address allocation and bounded queries.
- Persist authenticated custody events before acknowledgment; handle ordering, duplicate identities, exceptions and reorgs.
- Enforce a pure-domain state machine, immutable balanced settlement/reversal and ledger-derived merchant balances.
- Deliver signed merchant notifications through a bounded, recoverable transactional outbox.
- Establish architecture/security/test/CI gates, synthetic reproducibility and sanitized assessment disclosure of AI assistance.
## Capabilities
### New Capabilities
- `creation`: validated merchant orders, configured pairs, persistent idempotency and custody recovery.
- `custody-events`: raw-byte authenticity, durable inbox, transfer identities and observation consistency.
- `lifecycle`: allowed transitions, confirmation/expiry policy and exceptional transfers.
- `ledger`: balanced immutable settlement, compensation and merchant balances.
- `notifications`: atomic outbox, signed at-least-once delivery and concurrent recovery.
- `api`: versioned OpenAPI contract, envelope/errors and bounded read models.
- `platform`: actual scaffold, normalized persistence, resources, security, tests and delivery.
### Modified Capabilities
None. Greenfield repository; no prior behavior.
## Impact
No production implementation in this change until the initial specification has passed structural validation, been committed and received human approval. Proposed runtime dependencies are limited to the mandated stack; no broker, real custody, private keys, authentication, payouts, fiat or UI. The canonical wire contract is `api/openapi.yaml`.
