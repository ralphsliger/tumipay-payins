## ADDED Requirements
### Requirement: Versioned contract and standardized envelopes
All endpoints SHALL use the canonical OpenAPI 3 contract at api/openapi.yaml, snake_case JSON, integer-string monetary fields and envelope response_code/response_message/payload. Success SHALL use "000"/"Successful operation"; errors SHALL use the documented dictionary and safe correlation references. Source A02,A05,A06,U10.
#### Scenario: Consistent success or error
- **WHEN** any public endpoint succeeds or rejects a request
- **THEN** status/body match its documented envelope/schema and no persistence entity, stack, signature or payer value leaks in errors.
### Requirement: Bounded order queries
GET by pay_in_id SHALL include order and bounded first transfer/history pages plus independent continuation cursors. Dedicated transfer/history endpoints SHALL use bounded keyset pagination with default 20, max100, validated cursors and order association. Read snapshots SHALL not expose partial financial transaction state.
#### Scenario: Many observations
- **WHEN** an order has more than one page of transfers/history
- **THEN** the first read remains bounded and cursors retrieve subsequent associated pages without an unbounded JPA collection.
### Requirement: Merchant balance query
GET merchant/asset balance SHALL validate configured merchant and asset and derive an exact ledger-only aggregate with explicit asset and output decimals, no authentication functionality.
#### Scenario: No settled funds
- **WHEN** a configured merchant requests a supported asset without postings
- **THEN** return 200 success with balance "0", not a fabricated mutable account balance.
### Requirement: Request and signature contract
The API SHALL document required Idempotency-Key, HMAC headers, exact byte signing, all PDF fields, added merchant_id/occurred_at, partial creation statuses, retry guidance and complete synthetic examples. Inbound events SHALL return 202 only after durable recording.
#### Scenario: Accepted unknown-address observation
- **WHEN** a structurally valid authenticated event cannot yet resolve an address
- **THEN** return documented durable acceptance and retain processing/quarantine responsibility rather than treating the transfer as successfully settled.
