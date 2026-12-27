## ADDED Requirements
### Requirement: Validated merchant pay-in creation
The application SHALL require the assessment's creation/payer fields plus a configured synthetic merchant_id UUID, validate every required/optional field and registered asset/network, and use bounded canonical positive integer-string minor units. It SHALL expose no user authentication. Source A03–A07,A11,U04,U05,U10; exact fields/limits in api/openapi.yaml.
#### Scenario: Valid 100 USDC instruction
- **WHEN** a valid configured merchant requests "100000000" USDC on ETHEREUM with a new Idempotency-Key
- **THEN** the order is durably CREATED before CustodyProvider is called and a completed 201 includes the stable address, selected network, decimals, threshold and timestamps.
#### Scenario: Invalid input or unsupported pair
- **WHEN** a required payer field is absent, amount is noncanonical/out of uint256 range, country is not ISO alpha-2, URL unsafe or pair unsupported
- **THEN** the API returns the documented 400/422 envelope without creating an order or calling custody.
### Requirement: Persistent merchant-scoped idempotency
The application SHALL enforce unique(merchant,key) and unique(merchant,client_order_id) in PostgreSQL. The key maps permanently to a normalized all-field request hash and one order. Completed responses SHALL replay exact stored status/body, independent of later order state. Omitted optional defaults and explicit equivalent defaults SHALL hash equivalently.
#### Scenario: Same key same validated payload
- **WHEN** creation repeats for the same merchant/key and normalized payload, including reordered metadata keys
- **THEN** no second order/address effect is created and the completed response replays or the same pending creation resumes.
#### Scenario: Changed payload or client order collision
- **WHEN** a key is reused with a different normalized payload or a client order is reused with another key
- **THEN** the API returns 409 code103 or code104 respectively and preserves the original order.
#### Scenario: Concurrent creation
- **WHEN** two independent instances create the same merchant/key simultaneously
- **THEN** database uniqueness permits one order/work row and the competing request replays completion or returns 409 code105 with Retry-After.
### Requirement: Stable replay normalization context
The application SHALL persist normalization version and resolved defaults with the original key reservation. After bounded structural parsing it SHALL look up an existing merchant/key before current mutable registry/default validation, and compare retries under the original normalization context. Later configuration changes SHALL NOT invalidate original replay.
#### Scenario: Expiration default changes
- **WHEN** original omitted expiration resolved to 30 minutes, the default later becomes 60, and the same key is retried
- **THEN** omitted expiration or explicit 30 replays; explicit 60 conflicts; the deadline and original response remain unchanged.
#### Scenario: Original deployment becomes disabled
- **WHEN** a completed key is retried after its deployment is disabled for new orders
- **THEN** an equivalent original request still replays, while a new key is validated against current policy.
#### Scenario: Unambiguous normalization
- **WHEN** requests are hashed under normalization version 1
- **THEN** reject unknown/duplicate JSON keys and explicit nulls; preserve string values without implicit trimming except lowercase EVM hex, sort metadata keys, and treat omitted description/metadata as empty string/object using originally resolved expiration.
### Requirement: Bounded storable creation representation
Creation SHALL accept only a single application/json document of at most 32768 bytes and nesting depth 8, bound fields by name without numeric or textual coercion, and require every string value and metadata key to be valid Unicode text storable by PostgreSQL. Validation SHALL complete before any reservation, order, key or custody effect.
#### Scenario: Unstorable text
- **WHEN** a string value or metadata key contains U+0000 or an unpaired UTF-16 surrogate
- **THEN** return 400 code100 naming only the documented field that contains it, such as metadata for a key, without echoing its value or creating any record.
#### Scenario: Wrong representation or oversized body
- **WHEN** the body is not declared as application/json, exceeds 32768 bytes, or nests structures where the schema expects a value
- **THEN** return 415 code100, 413 code113 or 400 code100 respectively, without creating any record or calling custody; the 8-level parser bound is defense in depth behind schema binding.
### Requirement: Recoverable custody allocation
CustodyProvider SHALL be a pure output contract accepting stable pay_in_id request identity and deployment and returning a unique permanent destination or typed transient/permanent failure. The simulated adapter SHALL return the same destination across retries/restarts, never use real keys and perform no external financial operation. No database transaction SHALL span allocation.
#### Scenario: Timeout after durable creation
- **WHEN** custody fails transiently or its successful response is lost
- **THEN** the API returns 503 code109 with pay_in_id, durable address work remains retryable and same-key recovery allocates/attaches only the original stable destination.
#### Scenario: Irrecoverable provider failure
- **WHEN** custody reports a permanent failure
- **THEN** the order becomes FAILED with history/outbox and persisted 502 code110 replay, without ledger effects.
#### Scenario: Expiration during allocation
- **WHEN** allocation completes after the order has expired
- **THEN** the address attaches for reconciliation without resetting expiry, and any successful creation response truthfully indicates EXPIRED and instructions not to pay.
### Requirement: Selectable simulated custody behavior
The simulated adapter SHALL answer according to an operator-selected mode: SUCCESS (default), TEMPORARY_FAILURE, PERMANENT_FAILURE or MIXED. MIXED SHALL derive one behavior per pay-in and network from its identity: approximately 80% allocate, 10% fail once and then allocate, and 10% fail permanently. The mode SHALL never change the destination of a pay-in.
#### Scenario: Mixed demonstration
- **WHEN** the simulator runs in MIXED mode and several pay-ins are created
- **THEN** each pay-in follows one derived behavior, transient ones recover through ordinary allocation retries and every allocated destination equals the one SUCCESS returns.
#### Scenario: Restart during a simulated transient failure
- **WHEN** the application restarts after a MIXED transient failure and before its retry
- **THEN** the next request may fail transiently once more and the following one allocates the same destination.
### Requirement: Observable bounded allocation recovery
Address allocation SHALL use bounded attempts and leases. Exhaustion SHALL persist RETRY_EXHAUSTED with lifetime/cycle attempts and safe failure evidence, without marking the pay-in FAILED. Ordinary retries SHALL not reset the budget. An operator-only audited redrive SHALL preserve pay-in/key/provider identity and history while advancing fencing and resetting only the cycle budget.
#### Scenario: Provider outage exhausts recovery
- **WHEN** eight claimed allocation attempts fail or their leases expire
- **THEN** retain the original order and key, record exhausted work durably, expose safe operational evidence and stop automatic allocation attempts until an authorized redrive.
#### Scenario: Operator redrives the same allocation
- **WHEN** an operator explicitly redrives exhausted work after fixing the provider
- **THEN** audit the operation, preserve lifetime attempts and immutable identities, invalidate older leases and recover the same destination without duplicate creation/history.
### Requirement: Explicit network deployment registry
The application SHALL configure supported deployments with asset, network, token identifier, decimals, amount limit and network confirmation threshold; snapshot denomination/threshold on creation; initially simulate USDC and USDT on Ethereum and Polygon only. Adding another network SHALL not require changing core money/state/ledger rules, but SHALL require network-specific routing/identity adapters.
#### Scenario: Registry precision and policy change
- **WHEN** an operator changes future-order confirmations or registers a different deployment precision
- **THEN** old orders and postings retain their original denomination/policy and unsupported combinations remain rejected.
