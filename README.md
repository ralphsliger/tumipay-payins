# TumiPay stablecoin pay-ins

A pay-in orchestration microservice for stablecoin payments (USDC and USDT on Ethereum and Polygon). A merchant creates a payment order. The service obtains a deposit address from a custody provider, follows the on-chain transfer through its confirmations and credits the merchant in a double-entry ledger. Merchants are notified of every state change through signed webhooks.

It is built as a technical assessment (IT-TEST-004) with Java 21, Spring Boot 3.5, PostgreSQL 17 and the Bancolombia clean-architecture scaffold. Custody is simulated, all data is synthetic and no real funds are involved. It is not a production payment service; see [Assumptions, risks and limitations](#17-assumptions-risks-and-limitations).

**Contents**
1. [Business context](#1-business-context)
2. [Technology stack](#2-technology-stack)
3. [Architecture](#3-architecture)
4. [Use cases](#4-use-cases)
5. [Pay-in state machine](#5-pay-in-state-machine)
6. [Critical execution flows](#6-critical-execution-flows)
7. [Database architecture](#7-database-architecture)
8. [Double-entry accounting](#8-double-entry-accounting)
9. [Walkthrough: a 100 USDC payment](#9-walkthrough-a-100-usdc-payment)
10. [Technical decisions](#10-technical-decisions)
11. [API overview](#11-api-overview)
12. [Running locally](#12-running-locally)
13. [Postman and Newman](#13-postman-and-newman)
14. [Testing strategy](#14-testing-strategy)
15. [CI and quality gates](#15-ci-and-quality-gates)
16. [Performance](#16-performance)
17. [Assumptions, risks and limitations](#17-assumptions-risks-and-limitations)
18. [Specification and AI assistance](#18-specification-and-ai-assistance)

---

## 1. Business context

### The problem
A TumiPay merchant wants to be paid in a stablecoin. The merchant creates a payment order for an exact amount of an asset on a network, such as 100 USDC on Ethereum. The payer sends the tokens to a deposit address. The blockchain then reports the transfer, possibly several times, out of order, with growing confirmations. Occasionally the transfer is later undone by a chain reorganization.

The service must turn that unreliable stream of observations into a correct financial outcome:
- Credit the merchant exactly once.
- Never credit a wrong, late or reversed payment.
- Keep a complete audit trail and an accounting record whose balances can always be explained.

### Actors and responsibilities
| Actor | Responsibility | How it interacts |
|---|---|---|
| Merchant (TumiPay client) | Creates pay-in orders, queries them, receives state notifications | REST API; receives signed webhooks at its HTTPS `webhook_url` |
| Payer | Sends the stablecoin transfer to the assigned deposit address | Off-system; only identified through the order's payer snapshot |
| Custody provider (simulated) | Allocates deposit addresses; observes the chain and reports transfer events | Outbound port `CustodyProvider`; inbound signed webhook `POST /api/v1/custody/events` |
| Blockchain network | Executes the transfer; confirmations accumulate; may reorganize | Only through custody events (no direct node access) |
| Pay-in service (this repository) | Orchestrates the lifecycle, owns the ledger and the outbox | Owns the PostgreSQL database |
| Operator | Investigates held orders; redrives exhausted work | Database owner functions such as `redrive_notification` |

### Functional scope
- Create a pay-in with an `Idempotency-Key` and store it before asking custody for an address.
- Validate presence and format of every field: amounts, asset and network codes, ISO country codes, e-mail, EVM addresses, HTTPS URLs.
- Receive custody events authenticated with HMAC-SHA256 and tolerate duplicates and out-of-order delivery.
- Track confirmations against a configurable per-network threshold.
- Settle into a double-entry ledger.
- Reverse a settlement when its transfer is reorganized.
- Quarantine underpayments, overpayments, late payments, extra transfers and conflicting provider facts in `ON_HOLD` with explicit reasons.
- Query an order with its transfers and state history, and a merchant balance derived only from the ledger.
- Notify the merchant of every state change through a transactional outbox, with signatures, retries and backoff.

**Out of scope, as the assessment defines it:**
- End-user authentication or authorization.
- Private keys, signing or broadcasting transactions.
- A real custody integration.
- Fiat conversion, payouts and user interfaces.

---

## 2. Technology stack
| Concern | Choice |
|---|---|
| Language / runtime | Java 21 (Gradle toolchain), Gradle Wrapper 8.14.3 |
| Framework | Spring Boot 3.5.16, Spring MVC (blocking, transactional workload), Spring Data JPA / Hibernate, Spring scheduling, Actuator; Lombok only for constructor generation outside the domain |
| Scaffold | Bancolombia clean-architecture plugin 3.27.0 (`validateStructure` enforced) |
| Database | PostgreSQL 17.12, Flyway 11.7.2 migrations, `hibernate.ddl-auto=validate` |
| HTTP egress | Spring `RestClient` over Apache HttpClient 5 with a vetted DNS resolver |
| Security primitives | JDK `javax.crypto.Mac` (HmacSHA256), `MessageDigest.isEqual` |
| Logging | Spring Boot structured logging (logstash JSON) with SLF4J key-value fields |
| Tests | JUnit 5, Mockito, AssertJ, ArchUnit, Testcontainers (real PostgreSQL), standalone MockMvc, JaCoCo |
| Quality | Checkstyle (explicit types, complexity at most 10, forbidden patterns), google-java-format (Spotless), Gradle dependency locking |
| Contract / spec tooling | OpenAPI 3.0.3 linted with Redocly 2.97.0; OpenSpec 2.4.1 strict validation |
| Delivery | Docker Compose with digest-pinned images; Postman collection with a Newman runner |

---

## 3. Architecture

### System context
```mermaid
flowchart LR
  merchant["Merchant system"]
  payer["Payer wallet"]
  chain[("Blockchain network")]
  custody["Custody provider (simulated)"]
  operator["Operator"]
  subgraph tumipay["TumiPay pay-in service"]
    api["REST API :8080"]
    workers["Background workers"]
    db[("PostgreSQL")]
  end
  merchant -- "create / query pay-ins, balances" --> api
  api -- "allocate deposit address" --> custody
  payer -- "stablecoin transfer" --> chain
  chain -. "observed by" .-> custody
  custody -- "signed custody events (HMAC)" --> api
  workers -- "signed state webhooks (HMAC)" --> merchant
  api --> db
  workers --> db
  operator -- "redrive functions, metrics :8081" --> db
```

### High-level components
```mermaid
flowchart TB
  subgraph inbound["Inbound HTTP (api-rest)"]
    filters["CorrelationIdFilter, SecurityHeadersFilter"]
    payinc["PayInController"]
    custc["CustodyEventController + CustodySignatureAdvice (HMAC before parsing)"]
    balc["MerchantBalanceController"]
    errors["ApiExceptionHandler, Envelope"]
  end
  subgraph core["Domain and use cases (model, usecase)"]
    create["CreatePayInUseCase, AllocateDepositAddressUseCase, RecoverDepositAllocationsUseCase, ExpireUnpaidPayInsUseCase"]
    query["QueryPayInUseCase, QueryMerchantBalanceUseCase"]
    ingest["IngestCustodyEventUseCase"]
    fold["ProcessCustodyEventsUseCase"]
    dispatch["DispatchNotificationsUseCase"]
    domain["PayIn, OnChainTransfer, JournalEntry, MerchantBalance"]
  end
  subgraph jobs["Schedulers (app-service), pool of 4"]
    rj["CreationRecoveryJob: allocation recovery, expiration"]
    cj["CustodyEventProcessingJob"]
    nj["NotificationDispatchJob"]
  end
  subgraph outbound["Driven adapters"]
    persistence["persistence: creation store, inbox, fold, journal, outbox"]
    sim["custody-simulator: DeterministicCustodyProvider"]
    notif["merchant-notification: RestClient sender, SSRF-safe resolver"]
  end
  pg[("PostgreSQL")]
  filters --> payinc & custc & balc
  payinc --> create & query
  custc --> ingest
  balc --> query
  rj --> create
  cj --> fold
  nj --> dispatch
  create & query & ingest & fold & dispatch --> domain
  create -. port .-> persistence
  create -. port .-> sim
  ingest -. port .-> persistence
  fold -. port .-> persistence
  dispatch -. port .-> persistence
  dispatch -. port .-> notif
  query -. port .-> persistence
  persistence --> pg
```

### Hexagonal modules and dependencies
The Bancolombia plugin generated the module layout. Dependencies point inwards only: adapters implement the ports defined by the domain (`gateways` packages). `validateStructure` and ArchUnit tests enforce this.

```mermaid
flowchart BT
  model["domain/model: entities, value objects, ports (gateways)"]
  usecase["domain/usecase: application orchestration"]
  api["entry-points/api-rest: Spring MVC"]
  persistence["driven-adapters/persistence: JPA, native SQL"]
  sim["driven-adapters/custody-simulator"]
  notif["driven-adapters/merchant-notification: RestClient, HttpClient 5"]
  app["applications/app-service: Spring Boot, explicit bean wiring, schedulers"]
  usecase --> model
  api --> usecase
  api --> model
  persistence --> model
  sim --> model
  notif --> model
  app --> api & persistence & sim & notif & usecase & model
```

```text
applications/app-service/          com.tumipay
  config/                          @Bean composition and typed properties
  scheduler/                       the three scheduled jobs (four schedules)
  adapter/                         JsonCreationPayloads (stored reply and notification bytes)
domain/model/                      PayIn aggregate, transfers, ledger, money, ports (*/gateways)
domain/usecase/                    one package per operation: createpayin, allocatedepositaddress,
                                   recoverdepositallocations, expireunpaidpayins, querypayin,
                                   ingestcustodyevent, processcustodyevents, querymerchantbalance,
                                   dispatchnotifications
infrastructure/entry-points/api-rest/                 com.tumipay.api
  controller/  request/  response/  mapper/           HTTP mapping, DTOs, static mappers
  exception/  security/  filter/  validation/  config/  error envelope, custody HMAC advice, filters
infrastructure/driven-adapters/persistence/           com.tumipay.persistence
  adapter/  repository/  entity/  mapper/             port implementations, SQL and locking, JPA entities
  projection/  payload/  exception/                   read models, payload contracts, lease exceptions
  src/main/resources/db/migration/                    Flyway migrations V1-V7
infrastructure/driven-adapters/custody-simulator/     adapter/: deterministic CustodyProvider
infrastructure/driven-adapters/merchant-notification/ adapter/ security/ exception/ config/: signed webhooks, SSRF-safe egress
deployment/                        Dockerfiles, PostgreSQL role bootstrap, local merchant receiver
api/openapi.yaml                   canonical wire contract
openspec/changes/stablecoin-payins/  canonical behavioral specification
postman/                           executable collection, synthetic environment, Newman runner
```

### Navigating the code
Every capability follows the same path, so a reader can go from an endpoint to its tests without searching. For example, `POST /api/v1/custody/events`:

| Step | Where |
|---|---|
| Endpoint and wire contract | `api/openapi.yaml` |
| HMAC, size and encoding checks before parsing | `api.security.CustodySignatureAdvice` |
| Controller (binding, `@Valid`, response) | `api.controller.CustodyEventController` |
| Request DTO and mapper | `api.request.CustodyEventRequest`, `api.mapper.CustodyEventRequestMapper` |
| Use case | `usecase.ingestcustodyevent.IngestCustodyEventUseCase` |
| Domain and port | `model.custodyevent` (`ReceivedCustodyEvent`, `gateways.CustodyEventRepository`) |
| Persistence adapter | `persistence.adapter.JpaCustodyEventRepository` |
| Wiring | `config.CustodyEventConfiguration` (app-service) |
| Tests | `CustodyEventHttpTest` (api-rest), `IngestCustodyEventUseCaseTest` (usecase), `CustodyEventIntegrationTest` (persistence) |

Pay-in creation follows `PayInController` → `CreatePayInUseCase` → `PayIn.create` → `JpaCreationStore`, and the background work follows `scheduler/*Job` → one use case → its port adapter.

### Internal component rules
- **Domain (`model`).**
  - Immutable aggregates and value objects without Spring, JPA or HTTP.
  - `PayIn` owns every lifecycle transition and returns a bounded `PayInChange` (snapshot plus at most four history transitions plus at most one journal entry).
  - `JournalEntry` owns double-entry conservation. `MerchantBalance` owns exact mixed-precision aggregation.
- **Use cases (`usecase`).** They orchestrate ports and read time from an injected `Clock`. They never open transactions themselves: a port method is one transaction boundary.
- **Adapters.**
  - JPA is used only in `persistence`. Concurrency-critical paths use native SQL with explicit row locks, `SKIP LOCKED` claims and fencing tokens.
  - HTTP egress is used only in `merchant-notification`.
  - Mappers are static utility classes.
  - Each infrastructure module is organized by responsibility (controller, request, response, mapper, adapter, repository, entity, security and so on), not by feature. ArchUnit keeps controllers, entities and adapters in their packages, and keeps callers outside `persistence` on its adapters and payload contracts.
- **Composition.** `app-service` wires every bean through constructors; there is no field injection or `@Autowired`.
  - Constructors that only assign dependencies are generated by Lombok `@RequiredArgsConstructor`, the scaffold's Lombok mode.
  - Constructors that validate or derive state are written by hand. `@Data` and `@Setter` are rejected by Checkstyle, and the domain model has no Lombok on its classpath.
- **Logging.** Logs are structured JSON.
  - Each HTTP request carries `correlation_id`. Creation logs `pay_in_id`. Custody intake logs `receipt_id` and `tx_hash`.
  - Each committed fold logs `receipt_id`, `pay_in_id`, `tx_hash`, `disposition` and the resulting `state`. The `receipt_id` ties a worker line to the request that delivered the event.
  - Payloads, payer data and secrets are never logged.

---

## 4. Use cases
| Use case | Trigger | What it does |
|---|---|---|
| `CreatePayInUseCase` | `POST /api/v1/pay-ins` | Validates merchant, deployment and allowlisted webhook. It resolves the idempotency key, then reserves the order, payer, metadata, first history entry, notification and allocation work in one transaction. Then it invokes allocation. |
| `AllocateDepositAddressUseCase` | Creation and recovery | Claims allocation work with a lease and fencing token, calls `CustodyProvider` outside any transaction, then binds the address or records the failure. |
| `RecoverDepositAllocationsUseCase` | Scheduler, every 5 s | Retries due allocations and recovers expired allocation leases (batches of 20). |
| `ExpireUnpaidPayInsUseCase` | Scheduler, every 5 s | Expires orders past their deadline without an eligible payment (batches of 20). |
| `QueryPayInUseCase` | `GET /api/v1/pay-ins/{id}` and its sub-resources | Bounded read-only snapshot: order, keyset-paginated transfers and history. |
| `IngestCustodyEventUseCase` | `POST /api/v1/custody/events` | Rejects events dated more than 60 s in the future. It resolves the deployment and stores the receipt durably, replaying identical bytes and recording conflicting ones. |
| `ProcessCustodyEventsUseCase` | Scheduler, every 1 s | Claims due receipts, then folds each into transfer, order, ledger and outbox in one transaction, including settlement and reversal. |
| `QueryMerchantBalanceUseCase` | `GET /api/v1/merchants/{id}/balances/{asset}` | Sums ledger postings grouped by precision and rescales them exactly. |
| `DispatchNotificationsUseCase` | Scheduler, every 1 s | Claims due notifications in order, sends signed webhooks outside transactions and records outcome, retry or stop. |

---

## 5. Pay-in state machine
The domain enum `PayInState` lists the allowed edges and `PayIn` rejects every other edge with `InvalidPayInTransition`; nothing partial is persisted. PostgreSQL also checks state values, the hold-reason/state consistency and that `SETTLED` references a settlement entry.

```mermaid
stateDiagram-v2
  [*] --> CREATED: order stored
  CREATED --> AWAITING_PAYMENT: deposit address assigned
  CREATED --> EXPIRED: deadline before allocation
  CREATED --> FAILED: permanent custody failure
  AWAITING_PAYMENT --> DETECTED: eligible transfer below threshold
  AWAITING_PAYMENT --> CONFIRMED: eligible transfer at threshold
  AWAITING_PAYMENT --> EXPIRED: deadline, no payment
  AWAITING_PAYMENT --> ON_HOLD: anomaly
  DETECTED --> CONFIRMED: threshold reached
  DETECTED --> AWAITING_PAYMENT: uncredited reorg
  DETECTED --> ON_HOLD: anomaly
  CONFIRMED --> SETTLED: balanced journal entry
  CONFIRMED --> AWAITING_PAYMENT: uncredited reorg
  CONFIRMED --> ON_HOLD: anomaly or conflict
  SETTLED --> ON_HOLD: reorg reversal, extra transfer or conflict
  EXPIRED --> DETECTED: late observation of on-time transfer
  EXPIRED --> CONFIRMED: late observation of on-time transfer
  EXPIRED --> AWAITING_PAYMENT: uncredited reorg, then EXPIRED again
  EXPIRED --> ON_HOLD: late or anomalous payment
  ON_HOLD --> AWAITING_PAYMENT: uncredited reorg clears the only reason
  FAILED --> ON_HOLD: payment to a failed order
```

The domain additionally permits `DETECTED`, `CONFIRMED`, `AWAITING_PAYMENT` or `EXPIRED` to `FAILED` for proven unrecoverable failures. The current workflows enter `FAILED` only when custody permanently refuses an address.

**Hold reasons** (an `ON_HOLD` order keeps them cumulatively and is never released automatically):

| Reason | Cause |
|---|---|
| `UNDERPAYMENT` / `OVERPAYMENT` | Amount differs from `expected_amount`; transfers are never aggregated or partially credited |
| `LATE_PAYMENT` | Transfer `occurred_at` is at or after `expires_at` |
| `BEFORE_CREATION` | Transfer `occurred_at` is before the order existed |
| `MULTIPLE_TRANSFERS` | A second distinct live transfer reached the same deposit address |
| `CONFLICTING_TRANSFER_FACTS` | The provider re-sent an event ID with different bytes, or the facts of one transfer changed |
| `INVALID_ASSET_NETWORK` | Unknown token contract or asset on the order's network |
| `REORGANIZED` | The credited transfer was reorganized; a reversal was posted |
| `PROCESSING_FAILED` | A payment arrived for an order whose allocation had permanently failed |

**Rules that shape the transitions:**
- **Timing.** Eligibility uses the immutable on-chain time `occurred_at`, not the arrival time: `created_at <= occurred_at < expires_at`. A transfer detected on time does not expire while waiting for confirmations, and a delayed observation of an on-time transfer can still settle an `EXPIRED` order.
- **Confirmations.** `DETECTED` becomes `CONFIRMED` only when confirmations reach the order's snapshot of the network threshold (Ethereum 12, Polygon 128, stored in `network.required_confirmations`). `CONFIRMED` becomes `SETTLED` only after a balanced journal entry. Both transitions are recorded as separate history entries even when committed together.
- **Reorganization.**
  - An uncredited reorg returns the order to `AWAITING_PAYMENT`. In the same transaction it continues to `EXPIRED` if the deadline has passed, or stays `ON_HOLD` if independent reasons remain.
  - A credited reorg appends one exact reversal and moves the order to `ON_HOLD/REORGANIZED`, even if the order was already on hold.
  - A reorganized transfer identity is terminal and is never re-credited automatically.

---

## 6. Critical execution flows
Shaded blocks are database transactions. Every transaction uses READ COMMITTED with a 5 s timeout and a 2 s lock timeout. No transaction ever spans an external HTTP call.

### Pay-in creation and deposit allocation
```mermaid
sequenceDiagram
  autonumber
  participant M as Merchant
  participant C as PayInController
  participant U as CreatePayInUseCase
  participant A as AllocateDepositAddressUseCase
  participant DB as PostgreSQL
  participant P as CustodyProvider (simulator)
  M->>C: POST /api/v1/pay-ins with Idempotency-Key
  C->>C: strict JSON binding and field validation (400 code 100)
  C->>U: execute(details, key)
  U->>DB: find (merchant_id, key), not found
  U->>U: validate merchant, active deployment, webhook allowlist, default expiration
  rect rgb(232, 242, 255)
    U->>DB: T1 insert payer, pay_in CREATED, metadata, history 1, outbox 1, api_idempotency PENDING, address_request PENDING
  end
  U->>A: execute(pay_in_id)
  rect rgb(232, 242, 255)
    A->>DB: T2 claim address_request (lease 30 s, token + 1)
  end
  A->>P: allocateDepositAddress(pay_in_id), outside any transaction
  P-->>A: Allocated(address) or RetryableFailure or PermanentFailure
  rect rgb(232, 242, 255)
    A->>DB: T3 lock address_guard then pay_in, verify token, bind deposit_address
    A->>DB: AWAITING_PAYMENT, history 2, outbox 2, store exact 201 reply bytes
  end
  C-->>M: 201 with deposit address, confirmations, expiration
  Note over A,DB: temporary failure: 503 code 109 with Retry-After and pay_in_id, recovery job retries with backoff up to 8 attempts
  Note over A,DB: permanent failure: FAILED and a replayable 502 code 110
```

### Idempotent creation replay
```mermaid
sequenceDiagram
  autonumber
  participant M as Merchant
  participant U as CreatePayInUseCase
  participant DB as PostgreSQL
  M->>U: POST again with the same Idempotency-Key
  U->>DB: find (merchant_id, key)
  DB-->>U: stored fingerprint, normalization version, original expiration default, status
  alt same normalized request and completed
    U-->>M: exact stored 201 or 502 bytes, no custody call, no allowlist re-check
  else same request, allocation still in flight
    U-->>M: 409 code 105 with Retry-After, or 503 code 109 while custody is unavailable
  else different request body for the key
    U-->>M: 409 code 103 idempotency conflict
  end
  Note over U,DB: a different key reusing client_order_id loses the unique (merchant_id, client_order_id) race, rolls back and returns 409 code 104
```

### Custody event ingestion (transactional inbox)
```mermaid
sequenceDiagram
  autonumber
  participant P as Custody provider
  participant C as CustodyEventController
  participant I as IngestCustodyEventUseCase
  participant DB as PostgreSQL
  P->>C: POST /api/v1/custody/events with X-Custody-Signature sha256=hex
  C->>C: read at most 32768 raw bytes
  C->>C: HMAC-SHA256 over the exact bytes, constant-time compare (401 code 107)
  C->>C: only now parse JSON and validate fields (400 code 100)
  C->>I: ingest(event, raw bytes)
  I->>I: reject event_at more than 60 s in the future, resolve active deployment
  rect rgb(232, 242, 255)
    I->>DB: lock transfer_guard and address_guard, insert custody_event PENDING, unique (provider_code, event_id)
  end
  alt first delivery
    C-->>P: 202 receipt_id, durably stored, not yet processed
  else identical bytes again
    C-->>P: 202 with the original receipt_id and accepted_at
  else same event_id, different bytes
    I->>DB: insert custody_event_conflict, mark transfer conflicting
    C-->>P: 409 code 108
  end
  C->>C: structured log with correlation_id, receipt_id, tx_hash, outcome
```
The response is fast because it only stores the receipt; a worker does the processing asynchronously. That way out-of-order delivery is not a problem: `CONFIRMATIONS_UPDATED` before `TRANSFER_DETECTED` simply creates the transfer projection, and an older observation never lowers the confirmation count. Observations that share one `event_at` keep the highest count: a lower one is stale and ignored, not a conflict. Only different transfer facts, or a newer observation with fewer confirmations, put the order on hold.

### Confirmation and settlement
```mermaid
sequenceDiagram
  autonumber
  participant J as CustodyEventProcessingJob
  participant W as ProcessCustodyEventsUseCase
  participant A as JpaCustodyEventWork
  participant DB as PostgreSQL
  J->>W: processDue() every 1 s
  rect rgb(232, 242, 255)
    W->>A: claimDue(20)
    A->>DB: set a new lease_token on due receipts, FOR UPDATE SKIP LOCKED
  end
  loop each claimed receipt
    rect rgb(232, 242, 255)
      A->>DB: lock transfer_guard, address_guard, pay_in, custody_event in a fixed order
      A->>DB: verify lease token, load transfer projection, accounts, prior settlement
      A->>DB: check other unresolved receipts for this address
      A->>W: decide(EventFold)
      W->>W: OnChainTransfer.observe, then PayIn.observe gives DETECTED or CONFIRMED
      W->>W: confirmed and safety CLEAR: JournalEntry.settle debits custody, credits merchant
      W->>W: PayIn.recordSettlement gives CONFIRMED then SETTLED
      W-->>A: FoldOutcome
      A->>DB: transfer projection, journal_entry, 2 ledger_posting, pay_in state and settlement_entry_id
      A->>DB: state_history with financial_effect SETTLEMENT, outbox_notification, receipt PROCESSED
      A->>DB: COMMIT, deferred verify_journal_entry validates balance and binding
    end
    A->>A: structured log with receipt_id, pay_in_id, tx_hash, disposition, state
  end
```
Settlement waits while another receipt for the same address is still pending, exhausted or quarantined. It never happens for a conflicting or reorganized transfer.

### Blockchain reorganization and accounting reversal
```mermaid
sequenceDiagram
  autonumber
  participant P as Custody provider
  participant DB as PostgreSQL
  participant W as ProcessCustodyEventsUseCase
  P->>DB: TRANSFER_REORGED stored as a receipt (ingestion flow)
  rect rgb(232, 242, 255)
    W->>DB: lock guards, pay_in and receipt
    W->>W: transfer marked reorganized, terminal
    alt transfer was credited
      W->>W: settlement.reverse() with the same amount and swapped accounts
      W->>DB: journal_entry REVERSAL with unique reverses_entry_id, 2 postings
      W->>DB: pay_in ON_HOLD REORGANIZED, reversal_entry_id, history with financial_effect REVERSAL, outbox
    else not yet credited
      W->>DB: pay_in AWAITING_PAYMENT, then EXPIRED if past the deadline, history, outbox
    end
    W->>DB: COMMIT, trigger verifies the reversal exactly inverts the original
  end
```

### Merchant webhook delivery and retry (transactional outbox)
```mermaid
sequenceDiagram
  autonumber
  participant J as NotificationDispatchJob
  participant DB as PostgreSQL
  participant S as RestClientMerchantWebhookSender
  participant M as Merchant endpoint
  Note over DB: outbox_notification rows were committed with the state change and a trigger created notification_delivery PENDING
  rect rgb(232, 242, 255)
    J->>DB: exhaust abandoned leases at the attempt limit
  end
  rect rgb(232, 242, 255)
    J->>DB: claim one row, an expired IN_FLIGHT lease first, else the earliest due PENDING whose earlier sequences are DELIVERED
    J->>DB: IN_FLIGHT, lease 30 s, token + 1, attempts + 1
  end
  J->>S: send(stored bytes) with no open transaction
  S->>S: exact HTTPS allowlist, resolve DNS, refuse non-public addresses
  S->>M: POST body with X-Notification-Id and X-TumiPay-Signature sha256=hex
  M-->>S: status code, body never read
  rect rgb(232, 242, 255)
    alt 2xx
      J->>DB: DELIVERED, only if still IN_FLIGHT with the same token
    else transport error, 408, 425, 429 or 5xx
      J->>DB: PENDING with next_attempt_at = now + random(0, min(300 s, 1 s x 2^n)), attempt audit
    else other 4xx, redirect, rejected destination, or 8 attempts used
      J->>DB: FAILED or EXHAUSTED, blocks later notifications of the order
    end
  end
  Note over J,DB: operator runs SELECT redrive_notification(id, 'incident-ref') to reset the row with an audit record
```
Delivery is at least once: merchants deduplicate by `X-Notification-Id` and ignore stale per-order `sequence`. A stale worker whose lease was taken over writes nothing. Delivery never changes orders, settlements or balances.

A worker cycle that fails rolls back completely: unclaimed work stays pending, claimed work returns when its lease expires, and the schedule keeps running. Transient database failures (a transaction or query timeout, a lock timeout, no available connection) are logged once at `WARN` without a stack trace; any other failure is logged at `ERROR` with its stack trace.

---

## 7. Database architecture
Flyway migrations `V1` to `V6` define 25 tables; `V7` gives the ledger, custody inbox and outbox immutability triggers error messages that name the record they protect. They live in `infrastructure/driven-adapters/persistence/src/main/resources/db/migration`.

```mermaid
erDiagram
  asset ||--o{ asset_network : "deployed as"
  network ||--o{ asset_network : "hosts"
  merchant ||--o{ pay_in : "owns"
  payer ||--|| pay_in : "snapshot of"
  asset_network ||--o{ pay_in : "agreed denomination"
  pay_in ||--o{ pay_in_metadata : "has"
  pay_in ||--o{ state_history : "history"
  state_history ||--o| outbox_notification : "notifies"
  outbox_notification ||--|| notification_delivery : "delivery work"
  notification_delivery ||--o{ notification_attempt : "attempt audit"
  notification_delivery ||--o{ notification_redrive : "operator audit"
  pay_in ||--o| api_idempotency : "created by key"
  pay_in ||--o| address_request : "allocation work"
  address_request ||--o{ address_request_redrive : "operator audit"
  network ||--o{ address_guard : "address space"
  address_guard ||--o| deposit_address : "binds"
  pay_in ||--o| deposit_address : "receives at"
  pay_in ||--o{ transfer : "observed transfers"
  asset_network ||--o{ transfer : "denominates"
  transfer_guard ||..o| transfer : "same identity"
  transfer_guard ||..o{ custody_event : "observations"
  custody_event ||--o{ custody_event_conflict : "changed bytes"
  custody_event ||--o{ custody_event_redrive : "operator audit"
  asset_network ||--o{ ledger_account : "per deployment"
  merchant ||--o{ ledger_account : "liability owner"
  pay_in ||--o{ journal_entry : "settlement or reversal"
  journal_entry ||--o| journal_entry : "reversed by"
  journal_entry ||--|{ ledger_posting : "exactly two legs"
  ledger_account ||--o{ ledger_posting : "posted to"

  pay_in {
    uuid id PK
    uuid merchant_id FK
    uuid deployment_id FK
    varchar client_order_id UK "unique per merchant"
    numeric expected_amount "minor units, at most uint256"
    int decimals "snapshot"
    int required_confirmations "snapshot"
    varchar state
    varchar hold_reasons "non-empty iff ON_HOLD"
    uuid settlement_entry_id FK "permanent once set"
    uuid reversal_entry_id FK "permanent once set"
    timestamptz expires_at
  }
  custody_event {
    uuid id PK "receipt_id"
    varchar event_id UK "unique per provider"
    bytea body "exact authenticated bytes"
    varchar transaction_hash
    int log_index
    varchar status "PENDING PROCESSED QUARANTINED EXHAUSTED"
    uuid lease_token "fencing"
  }
  transfer {
    uuid id PK
    uuid pay_in_id FK
    varchar transaction_hash UK "with network and log_index"
    numeric amount
    int confirmations "never decreases"
    boolean reorganized "terminal"
  }
  journal_entry {
    uuid id PK
    varchar kind "SETTLEMENT or REVERSAL"
    uuid pay_in_id FK
    numeric amount
    uuid reverses_entry_id FK "unique"
  }
  ledger_posting {
    uuid id PK
    uuid entry_id FK
    uuid account_id FK
    varchar side "DEBIT or CREDIT"
    numeric amount
  }
  ledger_account {
    uuid id PK
    varchar account_type "CUSTODY_ASSET or MERCHANT_LIABILITY"
    uuid deployment_id FK
    uuid merchant_id FK "liability only"
  }
  notification_delivery {
    uuid notification_id PK
    bigint sequence "per order"
    varchar status
    int attempts
    bigint lease_token "fencing"
    timestamptz next_attempt_at
  }
```
Dotted lines are relationships enforced by matching identity under shared row locks, not by foreign keys. A provider can report a transfer before any order owns the destination address, so no foreign key is possible.

### Tables
**Registry and parties**

| Table | Represents and why | Used by | Key constraints and indexes | Financial integrity role |
|---|---|---|---|---|
| `asset`, `network` | Supported stablecoins and chains. `network.required_confirmations` is the per-network finality policy (ETHEREUM 12, POLYGON 128). | `JpaAssetRegistry` | Code format checks, confirmations from 1 to 1,000,000 | The threshold is snapshotted into each order, so later policy changes do not alter agreed terms |
| `asset_network` | A deployment: token contract, decimals, maximum amount and version on one network | Registry, creation, ingestion, ledger | Unique (asset, network, version); unique (network, token, version); partial unique *active* pair; trigger freezes the denomination of a used deployment | Precision and token identity are part of the money's identity; retire rather than mutate |
| `merchant` | Configured merchant and a reference to its signing key (never the secret) | Creation, balance, dispatch | Triggers create its ledger accounts | No mutable balance column exists anywhere |
| `payer` | Immutable payer snapshot (document, name, e-mail, declared wallet) per order | Creation | `pay_in.payer_id` unique; immutable by trigger | Personal data stays out of notifications and logs |

**Orders and creation**

| Table | Represents and why | Used by | Key constraints and indexes | Financial integrity role |
|---|---|---|---|---|
| `pay_in` | The order: agreed terms, current state, hold reasons, candidate transfer, settlement and reversal references | All flows | Unique (merchant, client_order_id); composite FK to the agreed (deployment, decimals, max amount); checks for amount range, lifetime (1 min to 1 day), state/reason and state/candidate consistency; `SETTLED` requires `settlement_entry_id`; triggers make terms and accounting references immutable; partial index for expiration | The row is the serialization point: every state, accounting and expiration change locks it first |
| `pay_in_metadata` | Bounded merchant key/value metadata | Creation, queries | PK (pay_in_id, name); immutable | — |
| `api_idempotency` | Merchant-scoped `Idempotency-Key`, normalized request fingerprint, exact stored reply bytes | `CreatePayInUseCase` | PK (merchant_id, key); reply consistent with status; identity and completed reply immutable | Retries can never create a second order |
| `address_request` | Address allocation work: status, attempts, lease, fencing token, next attempt | Allocation, recovery | `provider_request_id = pay_in_id` (stable custody request identity); token and total attempts never decrease; exhausted rows change only through `redrive_address_allocation`; partial due, lease and exhausted indexes | Custody is retried with the same identity, so it cannot issue two addresses |
| `address_guard`, `deposit_address` | Permanent binding of (network, address) to one order | Allocation, ingestion, fold | PK (network, address); binding is permanent; `deposit_address` references the guard | An address is never reused, so a transfer can only credit its own order |
| `state_history` | Immutable ordered lifecycle history | All state changes, queries | Unique (pay_in_id, sequence); `financial_effect` SETTLEMENT only with SETTLED and REVERSAL only with ON_HOLD; at most one of each per order | Every journal entry requires its matching history row |

**Custody events and transfers**

| Table | Represents and why | Used by | Key constraints and indexes | Financial integrity role |
|---|---|---|---|---|
| `custody_event` | Transactional inbox: exact authenticated bytes, parsed facts and processing work (status, attempts, lease) | Ingestion, fold worker | Unique (provider_code, event_id); facts immutable by trigger; partial due, routing, identity, lease and stuck indexes | Duplicate deliveries return the original receipt and have no new effect |
| `custody_event_conflict` | Changed bytes received for a known event ID, with the claimed facts | Ingestion, reconciliation | Unique (original, body hash); immutable | A conflicting claim holds the order rather than being trusted |
| `transfer_guard` | Canonical transfer identity (network, tx hash, log index) with its first facts, a fingerprint and monotonic `reorganized` / `conflicting` flags | Ingestion and fold (locked first) | PK identity; facts immutable; flags only become true | Shared lock with ingestion, so a reorg or conflict accepted concurrently can never be missed by settlement |
| `transfer` | Projection of one transfer for its order: facts, confirmations, reorg state | Fold, queries, settlement trigger | Unique identity; facts immutable; confirmations never decrease; reorganized is terminal; keyset index (pay_in, recorded_at, id) | A settlement must reference a recorded transfer of the same order and amount (V6) |

**Ledger**

| Table | Represents and why | Used by | Key constraints and indexes | Financial integrity role |
|---|---|---|---|---|
| `ledger_account` | `CUSTODY_ASSET` per deployment and `MERCHANT_LIABILITY` per merchant and deployment | Fold, balance | Partial unique per type; immutable; auto-provisioned by triggers | Accounts cannot be repointed |
| `journal_entry` | One settlement or reversal, with order, transfer identity, deployment and amount | Fold, balance | Partial unique: one settlement per order and per transfer; `reverses_entry_id` unique; append-only | Uniqueness makes a double credit or double reversal impossible even if application logic failed |
| `ledger_posting` | The debit and credit legs | Fold, balance | Unique (entry, side); positive amount; append-only; covering index (account) INCLUDE (side, amount) | Deferred trigger checks two legs of equal amount on the right accounts at COMMIT |

**Notifications**

| Table | Represents and why | Used by | Key constraints and indexes | Financial integrity role |
|---|---|---|---|---|
| `outbox_notification` | Immutable notification intent: destination, exact payload, signing key reference and sequence | Every state change | Unique history_id; unique (pay_in, sequence); immutable | Committed atomically with the state change it reports |
| `notification_delivery` | Delivery work: status, attempts, lease and fencing token, next attempt | Dispatch worker | Created by trigger; identity immutable; token monotonic; DELIVERED final; FAILED/EXHAUSTED revived only by the owner; partial due, lease and stuck indexes | Delivery state is separate from financial state |
| `notification_attempt`, `*_redrive` | Immutable attempt and operator audit records | Dispatch, operators | Unique (notification, token) per attempt | Full audit of every retry and manual intervention |

### How the business tables relate
- **Order and address.** A `pay_in` gets exactly one permanent `deposit_address` through `address_guard`.
- **Custody events.** Each event becomes a `custody_event` receipt. It is routed to the order through its destination address and grouped by transfer identity in `transfer_guard`.
- **Transfers.** Folding a receipt projects the transfer into `transfer` for that order and drives the order's state.
- **Ledger.** When the transfer is confirmed and safe, the fold writes one `journal_entry` with two `ledger_posting` rows against the deployment's `ledger_account`s, and links it from `pay_in.settlement_entry_id`. A reorg writes the inverse entry, linked from `reversal_entry_id` and `reverses_entry_id`.
- **Notifications.** Every transition appends `state_history` and one `outbox_notification`, which a trigger turns into `notification_delivery` work.

### Source of truth
| Concept | Authoritative source | Not a source of truth |
|---|---|---|
| Order terms (amount, asset, network, decimals, confirmations, deadline) | `pay_in` agreed columns (immutable) | Current registry values |
| Current state and hold reasons | `pay_in.state`, `pay_in.hold_reasons` | Notifications |
| Lifecycle history | `state_history` | Logs |
| What the provider said | `custody_event.body` (exact signed bytes) | Parsed columns are derived for querying |
| Transfer facts | `transfer_guard` first accepted facts, `transfer` projection | Later conflicting claims (kept in `custody_event_conflict`) |
| Merchant balance | Sum of `ledger_posting` on `MERCHANT_LIABILITY` accounts | There is no balance column |
| Whether a payment was credited | `journal_entry` (and `pay_in.settlement_entry_id`) | The `SETTLED` state alone |
| Whether the merchant was told | `notification_delivery.status` and `notification_attempt` | — |

### How PostgreSQL protects accounting immutability and prevents duplicate effects
- **Append-only.** `UPDATE` or `DELETE` on `journal_entry`, `ledger_posting`, `ledger_account`, `state_history`, `payer`, `deposit_address`, `outbox_notification` and the audit tables raises SQLSTATE 55000.
- **Balanced at commit.** The deferred constraint trigger `verify_journal_entry` fires at COMMIT on both entries and postings. It requires:
  - exactly one debit and one credit of the entry amount on the entry's deployment;
  - for a settlement, a debit to custody and a credit to the order's merchant liability, matching the order's deployment and expected amount, referenced by the order and backed by a recorded transfer of the same order and amount;
  - for a reversal, the exact inverse of its original;
  - a matching history row.

  Any violation rolls back the whole transaction (SQLSTATE 23514).
- **No duplicate financial effect.** These unique indexes guarantee it:
  - one settlement per order;
  - one settlement per (network, tx_hash, log_index);
  - one reversal per settlement (`reverses_entry_id`);
  - one `SETTLEMENT` and one `REVERSAL` history effect per order;
  - permanent `settlement_entry_id` and `reversal_entry_id` on the order.
- **Duplicate inputs.** Unique (merchant_id, idempotency key), unique (merchant_id, client_order_id) and unique (provider_code, event_id).
- **Least privilege.** Migrations run as the non-superuser owner `tumipay_migration`. The application connects as `tumipay_runtime`, which can only `SELECT`/`INSERT` journal entries, postings and history, cannot run redrive functions and gets SQLSTATE 42501 for `DISABLE TRIGGER`, `TRUNCATE`, `UPDATE ledger_posting`, `DELETE state_history` and `DROP TABLE`. Integration tests assert all of this.

### Inspecting a complete payment lifecycle
Connect as the owner role, then set the order to inspect:
```bash
docker compose exec postgres psql -U tumipay_migration -d tumipay
```
```sql
\set pay_in_id '8d2ea199-8293-42ee-8a84-29cd6f9b5b86'

-- 1. Order: agreed terms, current state and permanent accounting references
SELECT id, state, hold_reasons, expected_amount, decimals, required_confirmations,
       settlement_entry_id IS NOT NULL AS settled_once, reversal_entry_id IS NOT NULL AS reversed
FROM pay_in WHERE id = :'pay_in_id';

-- 2. Immutable lifecycle history
SELECT sequence, previous_state, state, reason, hold_reasons, financial_effect
FROM state_history WHERE pay_in_id = :'pay_in_id' ORDER BY sequence;

-- 3. Custody inbox: every authenticated receipt routed to the order's deposit address
SELECT e.event_id, e.event_type, e.confirmations, e.status, e.disposition, e.attempts
FROM custody_event e
JOIN deposit_address d ON d.network_code = e.network_code AND d.address = e.routing_address
WHERE d.pay_in_id = :'pay_in_id' ORDER BY e.received_at;

-- 4. On-chain transfer projection
SELECT left(transaction_hash, 12) AS tx, log_index, amount, confirmations, reorganized, conflicting
FROM transfer WHERE pay_in_id = :'pay_in_id';

-- 5. Journal entries and their two postings
SELECT j.kind, j.amount, p.side, a.account_type
FROM journal_entry j
JOIN ledger_posting p ON p.entry_id = j.id
JOIN ledger_account a ON a.id = p.account_id
WHERE j.pay_in_id = :'pay_in_id'
ORDER BY j.recorded_at, p.side DESC;

-- 6. Merchant USDC liability derived from postings (what the balance API returns)
SELECT a.merchant_id, an.decimals,
       sum(CASE p.side WHEN 'CREDIT' THEN p.amount ELSE -p.amount END) AS liability
FROM ledger_posting p
JOIN ledger_account a ON a.id = p.account_id
JOIN asset_network an ON an.id = a.deployment_id
WHERE a.account_type = 'MERCHANT_LIABILITY' AND an.asset_code = 'USDC'
  AND a.merchant_id = (SELECT merchant_id FROM pay_in WHERE id = :'pay_in_id')
GROUP BY a.merchant_id, an.decimals;

-- 7. Outbox notifications and their delivery
SELECT d.sequence, h.state, d.status, d.attempts, d.delivered_at IS NOT NULL AS delivered
FROM notification_delivery d
JOIN outbox_notification o ON o.id = d.notification_id
JOIN state_history h ON h.id = o.history_id
WHERE d.pay_in_id = :'pay_in_id' ORDER BY d.sequence;
```

---

## 8. Double-entry accounting
The ledger is the only authority for money owed to merchants:
- **Accounts.** Each deployment (asset on a network at a given token version) has one `CUSTODY_ASSET` account. Each merchant has one `MERCHANT_LIABILITY` account per deployment.
- **Settlement.** Debit `CUSTODY_ASSET` and credit `MERCHANT_LIABILITY` for the exact transfer amount. The service now holds tokens in custody and owes them to the merchant.
- **Reversal.** The exact inverse entry. It is never an update or a delete of the original.
- **Balance.** `credits - debits` on the merchant's liability accounts for an asset.

| Entry | Account | Debit | Credit |
|---|---|---:|---:|
| SETTLEMENT | CUSTODY_ASSET (USDC on Ethereum) | 100000000 | |
| SETTLEMENT | MERCHANT_LIABILITY (merchant, USDC on Ethereum) | | 100000000 |
| REVERSAL | MERCHANT_LIABILITY (merchant, USDC on Ethereum) | 100000000 | |
| REVERSAL | CUSTODY_ASSET (USDC on Ethereum) | | 100000000 |

Debits always equal credits per entry, and the database checks this. Amounts are `BigInteger` minor units in Java and `NUMERIC(78,0)` in PostgreSQL, bounded to uint256. They are decimal strings on the wire; `double` and `float` are never used. An asset can exist with several precisions, for example a retired 6-decimal deployment and a newer 18-decimal one. In that case the balance query groups liabilities by precision, and `MerchantBalance` rescales each group by an exact power of ten to the largest registered precision before adding. It never rounds.

---

## 9. Walkthrough: a 100 USDC payment
Actual output from a fresh local stack (simulation profile); identifiers are synthetic. 100 USDC is `100000000` minor units with 6 decimals. The commands assume the stack from [Running locally](#12-running-locally), with `.env` loaded into the shell (`set -a; . ./.env; set +a`).

**1. The merchant creates the pay-in.** The order is stored (`CREATED`) before custody is asked for an address.
```bash
curl -s -X POST http://localhost:8080/api/v1/pay-ins \
  -H 'Content-Type: application/json' -H 'Idempotency-Key: walkthrough-001' \
  -d '{"merchant_id":"11111111-1111-4111-8111-111111111111","client_order_id":"walkthrough-001",
       "expected_amount":"100000000","asset_code":"USDC","network_code":"ETHEREUM","country_code":"CO",
       "webhook_url":"https://merchant.example.com/tumipay/events","expiration_minutes":30,
       "description":"Synthetic 100 USDC order",
       "payer":{"document_type":"SYNTHETIC","document_number":"TEST-0001",
                "full_name":"Synthetic Payer","email":"payer@example.com"}}'
```

**2. Custody assigns the deposit address.** The reply is `201` in state `AWAITING_PAYMENT`. Sending the same request again returns byte-identical output.
```json
{"response_code":"000","response_message":"Successful operation","payload":{
  "pay_in_id":"8d2ea199-8293-42ee-8a84-29cd6f9b5b86","merchant_id":"11111111-1111-4111-8111-111111111111",
  "client_order_id":"walkthrough-001","state":"AWAITING_PAYMENT","reasons":[],
  "deposit_address":"0x6452459b1e38984d71a1a6666404e23f8fa29c2e","network_code":"ETHEREUM","asset_code":"USDC",
  "expected_amount":"100000000","decimals":6,"required_confirmations":12,
  "created_at":"2026-12-19T03:59:16.381447Z","expires_at":"2026-12-19T04:29:16.381447Z",
  "payment_instructions":"Simulation only. Use synthetic test assets only. Never send real funds."}}
```
The merchant balance at this point: `GET /api/v1/merchants/11111111-1111-4111-8111-111111111111/balances/USDC` → `"balance":"0","decimals":6`.

**3. The provider sends a transfer event.** The body is signed with the shared secret over its exact bytes. The timestamps below are example values: use your own `deposit_address`, an `occurred_at` after `created_at`, and an `event_at` no later than now.
```bash
BODY='{"event_id":"walkthrough-evt-1","event_type":"TRANSFER_DETECTED","network_code":"ETHEREUM","tx_hash":"0x23d2c167f6a53ad9dfb9613009a6f145a38f87526c0f169de19b352190f87be4","log_index":0,"from_address":"0x1111111111111111111111111111111111111111","to_address":"0x6452459b1e38984d71a1a6666404e23f8fa29c2e","asset_code":"USDC","token_contract":"0x0000000000000000000000000000000000000001","amount":"100000000","block_number":"100","confirmations":2,"occurred_at":"2026-12-19T03:59:16.500Z","event_at":"2026-12-19T03:59:17.400Z"}'
SIG=$(printf '%s' "$BODY" | openssl dgst -sha256 -hmac "$CUSTODY_WEBHOOK_SECRET" -hex | sed 's/^.* //')
curl -s -X POST http://localhost:8080/api/v1/custody/events \
  -H 'Content-Type: application/json' -H "X-Custody-Signature: sha256=$SIG" --data-binary "$BODY"
```
The reply is `202` with a `receipt_id`. Posting the identical bytes again returns the same `receipt_id` and `accepted_at`. Within about a second the worker folds the event and the order becomes `DETECTED` (2 of 12 confirmations).

**4. Confirmations accumulate.** A `CONFIRMATIONS_UPDATED` event for the same `tx_hash` and `log_index`, with `"confirmations":12` and a later `event_at`, reaches the threshold. In one transaction the worker records `CONFIRMED`, then `SETTLED`.

**5. The ledger records the settlement,** and **6. the merchant balance increases:**
```text
 kind       |  amount   | side   | account_type
------------+-----------+--------+--------------------
 SETTLEMENT | 100000000 | DEBIT  | CUSTODY_ASSET
 SETTLEMENT | 100000000 | CREDIT | MERCHANT_LIABILITY
```
`GET .../balances/USDC` now returns `"balance":"100000000","decimals":6`, that is 100 USDC.

**7. The outbox delivers notifications.** Each transition produced one signed webhook, delivered in order with `X-Notification-Id` and `X-TumiPay-Signature`. The demo receiver lists them at `http://localhost:8090/notifications`. Example payload:
```json
{"notification_id":"...","pay_in_id":"8d2ea199-8293-42ee-8a84-29cd6f9b5b86","sequence":5,"state":"SETTLED",
 "reasons":[],"occurred_at":"...","asset_code":"USDC","expected_amount":"100000000","decimals":6,
 "financial_effect":"SETTLEMENT"}
```

**8. A blockchain reorganization occurs.** The provider sends `TRANSFER_REORGED` for the same `tx_hash` and `log_index`.

**9. The ledger records a compensating reversal,** and the order becomes `ON_HOLD` with reason `REORGANIZED`:
```text
 kind       |  amount   | side   | account_type
------------+-----------+--------+--------------------
 SETTLEMENT | 100000000 | DEBIT  | CUSTODY_ASSET
 SETTLEMENT | 100000000 | CREDIT | MERCHANT_LIABILITY
 REVERSAL   | 100000000 | DEBIT  | MERCHANT_LIABILITY
 REVERSAL   | 100000000 | CREDIT | CUSTODY_ASSET
```

**10. The merchant balance returns to its original value:** `"balance":"0"`. The complete record, from the inspection queries in [section 7](#inspecting-a-complete-payment-lifecycle):
```text
 sequence |  previous_state  |      state       |        reason         | hold_reasons | financial_effect
----------+------------------+------------------+-----------------------+--------------+------------------
        1 |                  | CREATED          | CREATED               |              | NONE
        2 | CREATED          | AWAITING_PAYMENT | ADDRESS_ASSIGNED      |              | NONE
        3 | AWAITING_PAYMENT | DETECTED         | TRANSFER_DETECTED     |              | NONE
        4 | DETECTED         | CONFIRMED        | CONFIRMATIONS_REACHED |              | NONE
        5 | CONFIRMED        | SETTLED          | SETTLEMENT_POSTED     |              | SETTLEMENT
        6 | SETTLED          | ON_HOLD          | SETTLEMENT_REVERSED   | REORGANIZED  | REVERSAL

     event_id      |      event_type       | confirmations |  status   | disposition
-------------------+-----------------------+---------------+-----------+-------------
 walkthrough-evt-1 | TRANSFER_DETECTED     |             2 | PROCESSED | APPLIED
 walkthrough-evt-2 | CONFIRMATIONS_UPDATED |            12 | PROCESSED | APPLIED
 walkthrough-evt-3 | TRANSFER_REORGED      |             0 | PROCESSED | APPLIED

 transfer: amount 100000000, confirmations 12, reorganized t, conflicting f
 liability (decimals 6): 0
 notifications 1-6 (CREATED ... ON_HOLD): DELIVERED, 1 attempt each
```
The duplicate `TRANSFER_DETECTED` delivery produced no second receipt, transfer, transition or notification. The order stays `ON_HOLD` for an operator; it is never re-credited automatically. Postman scenarios `01` and `08` run this lifecycle with assertions.

---

## 10. Technical decisions
**Hexagonal architecture and DDD.**
- **Decision.** `PayIn` is the aggregate that decides every transition and accounting effect. It returns a `PayInChange` instead of mutating storage. Ports (`CustodyProvider`, `CustodyEventWork`, `JournalQuery` and others) live in the model; adapters implement them.
- **Why.** The financial rules (eligibility, reorg compensation, multiple-transfer policy) are tested as plain Java (281 model tests) and are independent of Spring. A real custody provider replaces only `custody-simulator`.
- **Trade-off.** More types and explicit wiring than a layered Spring application, and fold orchestration has to assemble an `EventFold` snapshot for the domain.

**Persistent idempotency.**
- **Decision.**
  - Creation stores a normalized fingerprint, its version and the exact reply bytes under (merchant, key), so a replay returns identical bytes even after configuration changes.
  - Custody events are deduplicated by (provider, event_id) and exact bytes; a changed body is a recorded conflict, not an overwrite.
  - Notifications keep a stable ID.
- **Trade-off.** Keys and receipts are retained permanently and need a future retention policy.

**Transactional inbox and outbox.**
- **Decision.** A custody event is acknowledged only after it is durably stored. Each state change commits its outbox row in the same transaction. Workers claim with `FOR UPDATE SKIP LOCKED`, leases and fencing tokens.
- **Why.** This gives fast provider responses, crash safety and multi-instance processing with PostgreSQL alone; no broker is required.
- **Trade-off.** Polling latency (1 s) and a throughput ceiling set by batch size and interval (see [Performance](#16-performance)).

**Concurrency control.**
- **Decision.** Pessimistic row locks in a fixed order: `transfer_guard` → `address_guard` → `pay_in` → work row. Ingestion takes the same guard locks, so a reorg or conflict committed concurrently is always visible to settlement. Unique indexes are the last line of defence.
- **Why.** Optimistic retries would multiply work under contention on the same order. Serializing per order keeps concurrency across orders.
- **Trade-off.** Throughput on a single hot order is limited by design.
- **Verified.** Integration tests run concurrent settlement, concurrent reversals and settlement racing reorg ingestion, expiration and new observations, all with independent connections and barriers.

**Database transaction boundaries.**
- **Decision.** Each port method is one short transaction (5 s timeout, 2 s lock timeout). Custody calls and webhooks always happen between transactions. Allocation is reserve → call → fenced completion.
- **Why.** A stalled worker cannot overwrite a newer result, because its token no longer matches.

**Ledger immutability.**
- **Decision.** Corrections are new entries. Balances are always derived from postings, never stored.
- **Why.** Every balance is explainable from immutable rows, and the database rejects any attempt to rewrite them, even by a buggy application.
- **Trade-off.** Balance reads aggregate postings; the covering index keeps this bounded per merchant.

**Exact monetary precision.**
- **Decision.** `BigInteger` minor units, `NUMERIC(78,0)` bounded to uint256, and strings on the wire. Agreed decimals and maximum amount are snapshotted per order and enforced by a composite foreign key.
- **Why.** Token amounts exceed `long`, and floating point would lose units.

**Asynchronous processing.**
- **Decision.** HTTP threads only validate and store. Three schedulers (allocation recovery and expiration every 5 s, custody fold and dispatch every 1 s) share a pool of 4 threads, one per schedule.
- **Trade-off.** The optional Kafka/RabbitMQ variant was not built; a broker would add infrastructure without improving correctness here.

**Retry and backoff.**
- **Decision.** All retries are bounded at 8 attempts:
  - allocation: exponential, capped at 300 s;
  - custody events: exponential, capped at 300 s, and an event for an unknown address waits for the address to be allocated, then wakes;
  - webhooks: full jitter `random(0, min(300 s, 1 s x 2^n))` for transport errors, 408, 425, 429 and 5xx.

  Exhausted work stops and is visible in metrics. It continues only through audited owner functions (`redrive_address_allocation`, `redrive_custody_event`, `redrive_notification`).
- **Trade-off.** There is no circuit breaker. The bounded batches and the per-order blocking of notifications limit retry amplification.

**HMAC verification.**
- **Decision.** Inbound: `X-Custody-Signature: sha256=<hex>` is checked over the exact raw body before JSON parsing, with `MessageDigest.isEqual`.
  - A Spring `RequestBodyAdvice` scoped to the custody controller performs the check. It rejects non-identity encodings (415) and bodies over 32768 bytes (413), reads the stream once with that bound, verifies the bytes (401), and hands the same bytes both to Jackson and to durable ingestion.
  - An empty body is still authenticated before it is rejected. Outbound: `X-TumiPay-Signature` is computed over the exact stored bytes with the merchant's key. Secrets come only from environment configuration: at least 32 bytes, never logged, redacted in `toString`.
- **Trade-off.** No timestamp is signed. A captured body can be replayed, but replays are idempotent.

**SSRF protection.**
- **Decision.**
  - `webhook_url` must be HTTPS and its host must be in `WEBHOOK_ALLOWED_HOSTS`.
  - The HttpClient connection manager resolves the host itself and refuses loopback, private, link-local, shared, documentation, multicast and reserved addresses (including IPv4-mapped forms). The vetted address is the one connected to, which defeats DNS rebinding.
  - Redirects, proxies, automatic retries and response decompression are disabled, at most 100 response headers are accepted and the response body is never read.

**Framework reuse.**
- **Decision.** Spring and the JDK provide the infrastructure; nothing is custom:
  - request binding (`@RequestBody`, Jakarta Bean Validation with `@Valid`);
  - body interception (`RequestBodyAdvice`), filters (`OncePerRequestFilter`) and error mapping (`@RestControllerAdvice`);
  - JSON (Jackson, with `snake_case` configured once in `StrictJsonConfiguration`);
  - outbound HTTP (`RestClient`), transactions (`TransactionTemplate`), scheduling (`@Scheduled`, with worker failure logging installed through `ThreadPoolTaskSchedulerCustomizer`) and HMAC (`javax.crypto.Mac`).
- **Kept custom, deliberately.** `PublicAddressResolver` (HttpClient has no SSRF policy) and the strict JSON text module (rejects NUL and unpaired surrogates before PostgreSQL would).
- **Verified.** Golden tests prove that stored creation replies and notification bodies kept their exact bytes when naming was centralized.

**Database role separation.**
- **Decision.** The bootstrap superuser stays inside the database container. A one-shot Flyway container migrates as the non-superuser owner. The application only holds `tumipay_runtime`.
- **Why.** A compromised application process cannot disable the ledger triggers or rewrite history.

**Query optimization and indexing.**
- **Decision.**
  - Partial indexes match each worker query exactly (due, lease, stuck, expiration).
  - Keyset pagination with `limit + 1` and no `COUNT`.
  - A constant number of statements per order read.
  - The outbox claim was split into two index-driven queries after `EXPLAIN ANALYZE` showed a backlog scan.
  - A covering index on postings for balance.
  - Unused deployment indexes were dropped.

  See [Performance](#16-performance).

**Multiple transfers to the same address.** As the assessment requires, the policy is conservative:
- Distinct transfers are never aggregated.
- The first eligible on-time transfer of the exact amount is the candidate.
- Any second live transfer holds the order (`MULTIPLE_TRANSFERS`) and keeps every observation.
- A settlement that is already valid is kept, unless its own transfer reorgs.
- A reorg of the uncredited extra transfer never reverses the valid one.

An operator resolves held funds off-system, for example with a refund or manual reconciliation.

**Finality per network.** The required confirmations per network are a risk policy, not irreversible finality. That is why reorgs are handled even after settlement.

---

## 11. API overview
The [OpenAPI 3 contract](api/openapi.yaml) is the authoritative definition; the running service serves it at `GET /openapi.yaml`. Conventions:
- JSON uses `snake_case`.
- Amounts are integer strings in minor units.
- Paths are versioned under `/api/v1`.
- Every response is an envelope `{response_code, response_message, payload}`. Success is `000` with `Successful operation`.
- Every response carries `X-Correlation-Id`, the caller's valid value or a generated one, and the same ID appears in the structured logs.

| Method and path | Purpose | Success | Errors |
|---|---|---|---|
| `POST /api/v1/pay-ins` (header `Idempotency-Key`) | Create or replay a pay-in | 201 + `Location` | 400, 404, 409, 413, 415, 422, 500, 502, 503 |
| `GET /api/v1/pay-ins/{pay_in_id}` | Order with first pages of transfers and history | 200 | 400, 404, 500, 503 |
| `GET /api/v1/pay-ins/{pay_in_id}/transfers?limit&cursor` | Paginated on-chain transfers | 200 | 400, 404, 500, 503 |
| `GET /api/v1/pay-ins/{pay_in_id}/state-history?limit&cursor` | Paginated lifecycle history | 200 | 400, 404, 500, 503 |
| `GET /api/v1/merchants/{merchant_id}/balances/{asset_code}` | Ledger-derived balance | 200 | 400, 404, 500, 503 |
| `POST /api/v1/custody/events` (header `X-Custody-Signature`) | Authenticated custody event intake | 202 | 400, 401, 409, 413, 415, 500, 503 |

Management endpoints (`/actuator/health`, `/actuator/metrics`) live on a separate port, 8081. Metrics include `tumipay.notifications{status}`, `tumipay.notifications.oldest.pending.age` and `tumipay.custody.events{status}`.

### Error codes
| Code | Meaning | Code | Meaning |
|---|---|---|---|
| `000` | Successful operation | `108` | Provider event conflict |
| `100` | Invalid request | `109` | Custody temporarily unavailable |
| `101` | Unsupported asset or network | `110` | Custody permanent failure |
| `102` | Merchant not found | `111` | Storage unavailable |
| `103` | Idempotency key reused with another request | `112` | Resource not found |
| `104` | Client order ID already used | `113` | Request too large |
| `105` | Creation in progress | `114` | Internal error |
| `106` | Pay-in not found | | |
| `107` | Invalid signature | | |

Error payloads contain a stable `error` name, the `correlation_id` and the invalid `fields`. They never echo request values.

---

## 12. Running locally
**Prerequisites:**
- JDK 21.
- Node.js 22.20 or newer, only for contract tooling and Newman.
- Docker with Compose v2.
- `openssl` and `curl` for the manual examples.

**1. Configure.** Copy the template and fill in local values; never commit `.env`.
```bash
cp .env.example .env
```
| Variable | Value |
|---|---|
| `DATABASE_URL`, `DATABASE_USERNAME`, `DATABASE_MIGRATION_USERNAME` | Keep the template values (`tumipay_runtime`, `tumipay_migration`) |
| `DATABASE_ADMIN_PASSWORD`, `DATABASE_MIGRATION_PASSWORD`, `DATABASE_PASSWORD` | Three distinct random passwords |
| `WEBHOOK_ALLOWED_HOSTS` | Comma-separated exact hosts accepted as `webhook_url`, for example `merchant.example.com` |
| `CUSTODY_WEBHOOK_SECRET` | At least 32 random bytes; shared with the custody provider |
| `TUMIPAY_MERCHANT_DEMO_WEBHOOK_SECRET` | At least 32 random bytes; the demo merchant's webhook signing key |
| `CUSTODY_SIMULATOR_MODE` | `SUCCESS` (default), `TEMPORARY_FAILURE` or `PERMANENT_FAILURE` |
| `NOTIFICATION_EGRESS_MODE`, `MERCHANT_RECEIVER_URL` | `PUBLIC` (default, real HTTPS merchants), or for the local demo `SIMULATION` and `http://merchant-receiver:8090/notifications` |

For example, `openssl rand -base64 48` generates a suitable secret.

**2. Build and start.**
```bash
./gradlew :app-service:bootJar
docker compose up --build -d                          # application, PostgreSQL, one-shot migration
docker compose --profile simulation up --build -d     # plus the local merchant receiver (demo)
curl -s http://localhost:8081/actuator/health         # {"status":"UP",...}
```
| Service | Host binding |
|---|---|
| Business API | 127.0.0.1:8080 |
| Management (health, metrics) | 127.0.0.1:8081 |
| PostgreSQL | 127.0.0.1:5432 |
| Demo merchant receiver | 127.0.0.1:8090 |

`HTTP_PORT`, `MANAGEMENT_HTTP_PORT`, `DATABASE_PORT` and `RECEIVER_PORT` override the host ports.

The demo receiver verifies signatures, deduplicates notification IDs, lists them at `GET /notifications`, and can fail the next deliveries with `POST /control/failures?count=N&status=CODE`. In `SIMULATION` mode every delivery goes only to it.

**3. Operate.**
```bash
docker compose logs -f application        # JSON logs: correlation_id, pay_in_id, receipt_id, tx_hash
docker compose exec postgres psql -U tumipay_migration -d tumipay
#   SELECT redrive_notification('<notification_id>', 'incident-123');
#   SELECT redrive_custody_event('<receipt_id>', 'incident-123');
#   SELECT redrive_address_allocation('<pay_in_id>', 'incident-123');
docker compose down                       # keeps the database volume
```
Role passwords apply only when a volume is first created. To change them, rotate the credentials explicitly instead of deleting data.

**Container hardening:**
- Images are pinned by version and digest.
- The application, migration and receiver containers run as non-root with a read-only root filesystem, all Linux capabilities dropped and `no-new-privileges`.
- The Docker build context is allowlisted to the JAR and the Dockerfile.

---

## 13. Postman and Newman
`postman/` contains the executable deliverables:
- `tumipay-payins.postman_collection.json`: 14 folders and 98 requests with assertions.
- `local-synthetic.postman_environment.json`: synthetic values only; the secret is empty.
- `run-newman.sh`.

| Folder | Scenario |
|---|---|
| 00 | Setup and baseline balance |
| 01 | Successful lifecycle and settlement, notifications and balance |
| 02 | Idempotent creation replay and duplicate events |
| 03 | Validation errors; custody events with an invalid signature, a compressed, oversized or empty body, or an invalid field |
| 04 | Out-of-order events; confirmations sharing one `event_at` |
| 05 / 06 | Underpayment / overpayment |
| 07 | Multiple transfers to one address |
| 08 | Reorganization and accounting reversal |
| 09 | Conflicting provider event |
| 10 | Expiration and late payment |
| 11 | Notification retries after receiver failures |
| 12 | Permanent notification failure |
| 13 | Recovery after an operator redrive |

Every custody event is signed automatically: a collection pre-request script computes HMAC-SHA256 over the exact body with `custody_webhook_secret`. Requests that depend on the workers poll once per second until the expected state appears.

**Automated run (Newman).** Use a newly started stack, because the scenarios assert on receiver counters and metrics, with `NOTIFICATION_EGRESS_MODE=SIMULATION`:
```bash
docker compose --profile simulation up --build -d
postman/run-newman.sh
```
The script:
1. Reads `.env`.
2. Writes the secret only to a temporary `0600` environment file, deleted on exit.
3. Runs folders 00–12 with `npx newman@6.2.3`.
4. Redrives scenario 12's failed notification as the database owner.
5. Runs folder 13.

It exits non-zero on any failed assertion.

**Manual run (Postman).**
1. Import both JSON files.
2. In the environment, set `custody_webhook_secret` to your `CUSTODY_WEBHOOK_SECRET` (type *secret*, never shared), and set `webhook_host` to a host listed in `WEBHOOK_ALLOWED_HOSTS`.
3. Run folders 00–12 in order with the Collection Runner.
4. To run folder 13, first redrive as shown in its description and set `s12_id`.

**What Newman does not prove.** The collection is sequential, so concurrency guarantees are covered by the PostgreSQL integration tests: simultaneous settlement and reorganization, competing workers, lease fencing, and races between expiration and settlement.

---

## 14. Testing strategy
716 tests run: 608 unit, HTTP and architecture tests, and 108 integration tests against real PostgreSQL 17 through Testcontainers.

Every test lives under its module's `src/test`. The real-database classes carry `@PostgreSqlIntegrationTest`, a JUnit tag:
- `./gradlew test` runs everything except them, without Docker;
- `./gradlew integrationTest` runs only them;
- the full gate runs both, each test exactly once, and merges their coverage.
| Module | Tests | Focus |
|---|---:|---|
| `model` | 283 | Every allowed and rejected transition, eligibility, reorg compensation, journal conservation, exact rescaling, timestamp precision |
| `usecase` | 54 | Orchestration with real domain fixtures and exact-argument mocks, recovery and backoff |
| `api-rest` | 161 | Standalone MockMvc: contract shapes, validation, HMAC over raw bytes, size limits, error mapping, correlation, structured logs without personal data |
| `merchant-notification` | 67 | Signing, retry classification, SSRF resolver (private, mapped and reserved ranges), redirects, timeouts against a local HTTP server |
| `custody-simulator` | 16 | Deterministic allocation and failure modes |
| `app-service` | 27 | ArchUnit boundaries (no Spring or JPA in domain, no field injection, responsibility packages), wiring, worker failure classification and scheduling |
| `persistence` (integration) | 108 | Migrations, triggers and grants, runtime-role denials, inbox and outbox claims, fencing, transaction-deadline rollback and lease recovery, settlement and reversal, concurrency races |

The assessment's minimum scenarios, as integration tests:

| Scenario | Tests |
|---|---|
| Duplicate event | `identicalRedeliveryReusesTheOriginalReceipt`, `concurrentIdenticalDeliveriesStoreOneReceipt` |
| Out-of-order events | `confirmationsBeforeOlderDetectionDoNotRegress`, `confirmationsSharingOneEventAtKeepTheHighestCountAndSettleOnce`, `concurrentWorkersFoldingConfirmationsSharingOneEventAtSettleOnce` |
| Reorganization | `uncreditedReorganizationReturnsOrderToAwaitingPayment`, `reorganizationAfterSettlementAppendsOneExactReversal`, `concurrentReorganizationsReverseOnce` |
| Underpayment / overpayment | `underpaymentOverpaymentAndLateArrivalAreHeld`, `secondTransferToTheSameAddressHoldsWithoutAggregation` |
| Expiration | `reorganizedUnsettledOrderExpiresWhenDue`, `onTimeDetectedPaymentIsNotExpiredAtTheDeadline`, `expirationRacingAnOnTimeThresholdObservationSettlesExactlyOnce` |
| Concurrent crediting | `concurrentWorkersSettleOnceAcrossIndependentTransactions`, `settlementRacingReorganizationIngestionNeverLeavesUncompensatedCredit`, `settlementRacingNewObservationIngestionSettlesExactlyOnce` |

Ledger protections are tested with direct SQL, for example `unbalancedPostingsAreRejectedAtCommit`, `secondSettlementOfTheOrderIsRejected`, `settlementWithoutARecordedTransferIsRejectedAtCommit` and `committedAccountingIsImmutableForRuntimeAndOwner`.

**Conventions:**
- No `@SpringBootTest`, H2, wildcard matchers, lenient or deep stubs, mocked domain objects or `Thread.sleep`.
- Concurrency tests use independent connections, barriers and bounded futures.
- Time comes from an injected `Clock`.

Merged JaCoCo coverage is published in `build/reports/jacoco/jacocoMergedReport/`.

---

## 15. CI and quality gates
The local gate, the same command CI runs:
```bash
npm ci --ignore-scripts && npm run validate:spec && npm run lint:api
./gradlew clean build integrationTest validateStructure spotlessCheck jacocoMergedReport
```
It runs:
- compilation of all modules;
- unit, HTTP and architecture tests;
- PostgreSQL integration tests;
- the Bancolombia `validateStructure`;
- Checkstyle rules: explicit types (no `var`), no `@Autowired` or field injection, no Lombok `@Data` or `@Setter`, forbidden test patterns, cyclomatic complexity at most 10;
- `verifyQualityRules`, which proves the Checkstyle rules reject known-bad fixtures;
- google-java-format, strict OpenSpec, OpenAPI lint and merged JaCoCo coverage.

Dependencies are version-locked per module (`gradle.lockfile`). `./gradlew spotlessApply` formats the code.

**CI model.** `.github/workflows/ci.yaml` is a GitHub Actions workflow on `ubuntu-24.04`: actions pinned by commit SHA, read-only permissions and no persisted credentials. It:
1. Verifies that only the allowed Markdown files are tracked.
2. Installs the pinned npm tooling without lifecycle scripts.
3. Validates OpenSpec and OpenAPI.
4. Runs the full Gradle gate, with Docker available for Testcontainers.
5. Uploads test, Checkstyle and coverage reports.

**Status.** The workflow has not yet run on a hosted runner, because the repository has not been pushed. Its steps were executed locally and pass.

**Proposed production deployment (not implemented or exercised here):**
1. **Pull request.** Branch protection requires the gate above plus a dependency and image scan (for example Trivy) to pass.
2. **Build once.** Build the boot JAR and application image once per commit, sign it and promote the same digest through environments.
3. **Secrets.** Database credentials, `CUSTODY_WEBHOOK_SECRET` and per-merchant signing keys come from a secret manager; nothing is baked into images.
4. **Migrate first.** Run the Flyway image as the owner role before rolling out the application. Migrations follow expand/contract, so the previous application version keeps working; they are never edited after release.
5. **Roll out.** Use a rolling deployment with readiness on `/actuator/health`. Several instances are safe, because workers coordinate through `SKIP LOCKED`, leases and fencing tokens.
6. **Watch.** Monitor 5xx rates, `tumipay.custody.events{status}`, `tumipay.notifications{status}` and `tumipay.notifications.oldest.pending.age`. Alert on any `EXHAUSTED` or `QUARANTINED` count.
7. **Roll back.** Roll back the application image only. The schema stays forward-compatible, and the ledger is corrected only by new entries.

**Code quality is also maintained by:**
- specification-first changes with strict OpenSpec validation;
- owner review at every phase;
- independent review of the code;
- the static rules above;
- database constraints that turn financial bugs into failed commits;
- a final clean-checkout verification using only tracked files.

---

## 16. Performance
Measured locally, not in a production-like environment:
- **Hardware.** Apple M4 Max (14 cores, 36 GB) running macOS (Darwin 24.6, arm64).
- **Docker.** Docker Desktop 28.3.2 VM with 14 CPUs and 7.65 GiB.
- **Stack.** The Compose stack of this repository with default configuration: Hikari pool of 10, simulation egress, all containers on the same machine.
- **Client.** A Python load script on the same host.

These are single runs, without run-to-run variance analysis. They do not demonstrate production capacity.

**Bounded load test.** 1000 orders and 16 concurrent clients, at commit `855c971`, which includes the dependency patches and structured logging:

| Phase | Requests | Throughput | p50 | p95 | p99 | Statuses |
|---|---:|---:|---:|---:|---:|---|
| Create pay-in (with address allocation) | 1000 | 928 req/s | 15.6 ms | 29.9 ms | 37.8 ms | 1000 × 201 |
| Reads (detail, transfers, history) | 3000 | 4107 req/s | 3.5 ms | 6.7 ms | 9.5 ms | 3000 × 200 |
| Ingest `TRANSFER_DETECTED` | 1000 | 2279 req/s | 5.7 ms | 11.0 ms | 56.0 ms | 1000 × 202 |
| Ingest `CONFIRMATIONS_UPDATED` | 1000 | 2784 req/s | 5.2 ms | 8.9 ms | 17.7 ms | 1000 × 202 |
| Balance query | 500 | 4159 req/s | 3.4 ms | 6.2 ms | 8.2 ms | 500 × 200 |

**End to end.**
- All 1000 orders settled exactly once (1000 settlement entries), with a balance of exactly 100000000000.
- 0 rolled-back transactions, 0 deadlocks, 0 temporary files, 0 ERROR logs.
- Background drain: settlement in 53.4 s (about 19 folds/s) and 5100 notifications in 155 s (about 33/s).

Both drain rates are capped by configuration, a batch of 20 per 1 s interval with one claim per delivery, not by CPU or by the thread pool. Raising throughput means tuning those settings or running more instances.

**Query plans** (`EXPLAIN ANALYZE`, Phase 8) with about 21,000 orders, 20,000 pending custody receipts and 40,000 pending deliveries:

| Query | Time |
|---|---:|
| Pay-in lookup | 0.013 ms |
| History page | 0.054 ms |
| Transfer page | 0.024 ms |
| Settlement safety check | 0.008 ms |
| Expiration scan (index only) | 0.005 ms |
| Custody claim of 20 | 1.27 ms |
| Balance | 0.30 ms (sequential scan at 2000 postings; the covering index is not yet chosen at that size) |
| Outbox claim | 15.04 ms → 0.018 + 0.207 ms after splitting into two index-driven queries |

**Known hot spot.** The metric gauges count pending rows on each scrape (26 ms at 40,000 pending deliveries).

---

## 17. Assumptions, risks and limitations
**Assumptions:**
- **Custody.** The custody provider is trusted for the facts it signs, and simulated. Addresses are derived deterministically from the order ID; real wallets come only from a real adapter.
- **Network identity.** Ethereum and Polygon are EVM networks: a transfer is identified by (network, tx_hash, log_index). Stellar or other non-EVM networks need a new identity model.
- **Merchants.** Merchants are preconfigured and the API does not authenticate them (out of scope). `merchant_id` is not authorization, so deploy only in a private evaluation environment.
- **Deadline.** The default expiration is 30 minutes (allowed: 1–1440). Payment timing uses the immutable on-chain `occurred_at`. All timestamps are truncated to UTC microseconds.

**Risks and limitations:**
- **Finality.** The confirmation thresholds are policy, not finality. A reorganized identity is terminal, and re-inclusion of the same transaction is not modeled.
- **Held orders.** They require manual resolution; there is no automatic release or refund workflow.
- **Delivery.** At least once, by design. Merchants must deduplicate and verify signatures.
- **Signatures.** The custody signature has no timestamp, so a captured body replays idempotently but is not time-bounded.
- **Receiver.** The demo receiver's control endpoint is unauthenticated (local simulation only).
- **Throughput.** It is capped by worker configuration. A hot order serializes on its row lock. Inbox and outbox tables grow without a retention policy yet.
- **Dependency scan.** A local Trivy 0.77 scan (vulnerability database downloaded, matching done locally, nothing uploaded) found vulnerable Boot-managed libraries. Patch releases were applied: Jackson 2.21.7, Tomcat 10.1.59, PostgreSQL JDBC 42.7.12. In the executable JAR this left 2 critical, 2 high and 3 medium advisories:
  - HttpClient 5.5 / HttpCore 5.3 advisories, which need a minor upgrade. The webhook client uses HTTP/1.1, limits response headers, never reads the body and disables response decompression (the trigger of the HttpClient connection-leak advisory).
  - Spring Framework 6.2 advisories in XsltView, server-sent events and view rendering, which only Framework 7 (Spring Boot 4) fixes. This JSON-only service does not use those features.
  - A Log4j API JSON-encoding advisory. Logging goes through Logback, so it does not apply.
- **Optional extras not built.** The web3j on-chain reader, the message broker and a circuit breaker.

---

## 18. Specification and AI assistance
- **Specification.** [`openspec/changes/stablecoin-payins`](openspec/changes/stablecoin-payins) holds the proposal, design (decisions, provenance), requirement specs per capability and the task list. It covers the state machine, ledger invariants, idempotency rules, the custody provider contract, acceptance criteria and edge cases. It was written and validated before each phase's code.
- **Contract.** [`api/openapi.yaml`](api/openapi.yaml).
- **AI assistance.** The project was built with Claude Code under the persistent instructions in [`AGENTS.md`](AGENTS.md). [`AI-USAGE.md`](AI-USAGE.md) records what the agent generated, what was corrected and how results were validated.

**License.** None selected; all rights reserved by the owner.
