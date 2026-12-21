## ADDED Requirements
### Requirement: Atomic durable notification records
Every genuine lifecycle transition and financial compensation reason update SHALL atomically create one immutable outbox notification linked to history with stable notification_id, per-order sequence, destination, signing-key reference and exact UTF-8 payload. Source A19,U09,U13. The payload SHALL contain no payer PII.
#### Scenario: Business transaction rollback
- **WHEN** settlement or state change fails before commit
- **THEN** neither its history/financial effects nor its notification remain committed.
#### Scenario: Direct mutation of outbox records
- **WHEN** any role updates or deletes an outbox notification, delivery attempt or notification redrive audit row
- **THEN** PostgreSQL rejects it with SQLSTATE 55000 and a message naming the protected outbox record.
### Requirement: Bounded signed at-least-once delivery
Notifier SHALL sign the stored bytes using external per-merchant HMAC-SHA256, retain notification ID/bytes across retries, use finite connect and read timeouts, send sequentially per instance in bounded batches, use configurable capped full-jitter backoff/attempts, and persist an immutable audit of every finished attempt with its outcome and failure category. The contract SHALL explicitly be at least once, not HTTP exactly once.
#### Scenario: Lost successful response
- **WHEN** merchant received a notification but response or local completion is lost
- **THEN** a retry may redeliver the same notification ID and same signed body for merchant deduplication.
#### Scenario: Failure classification
- **WHEN** a destination returns transport failure/408/425/429/5xx
- **THEN** retry with capped jittered exponential backoff up to the configured total attempts; other 4xx/redirects become terminal failure; 2xx succeeds.
### Requirement: Safe multi-instance claims and recovery
Workers SHALL claim indexed bounded SKIP LOCKED batches with committed expiring leases and incrementing fencing tokens, perform HTTP outside transactions and conditionally complete only with their token. Only earliest unfinished per-order sequence SHALL be eligible. Exhausted work SHALL remain auditable and require controlled operator recovery.
#### Scenario: Two workers and an expired lease
- **WHEN** independent instances claim work or recover an abandoned attempt
- **THEN** valid leases are not concurrently owned, expired work is recoverable and stale-token completion cannot overwrite a newer attempt; duplicate external sends remain possible after lease expiry.
#### Scenario: Exhausted earlier notification
- **WHEN** an earlier sequence reaches terminal/exhausted status
- **THEN** preserve it and block later per-order delivery until an audited operator action, rather than retry forever or silently discard it.
### Requirement: Safe merchant egress
Merchant destinations SHALL be exact operator-allowlisted HTTPS hosts on port 443, without URL credentials/fragments/IP literals/redirects. Both IPv4/IPv6 nonpublic resolutions SHALL be blocked and actual connections SHALL be constrained by address pinning with TLS hostname validation or an enforced filtering proxy, eliminating independent-resolution rebinding bypass. A fixed isolated simulation receiver SHALL not enable arbitrary internal targets.
#### Scenario: SSRF or redirect attempt
- **WHEN** a URL targets loopback/private/link-local/metadata/mapped IPv6, resolves nonpublic, redirects or is absent from the exact allowlist
- **THEN** reject registration or dispatch safely without making an unsafe request and record no secret-bearing error.
### Requirement: Response bodies are never decoded
The sender SHALL NOT request or decode compressed responses, so an invalid or unsupported response Content-Encoding cannot leak a pooled connection.
#### Scenario: Merchant answers with an unsupported content encoding
- **WHEN** an allowlisted merchant answers more deliveries than the connection pool size with an invalid Content-Encoding
- **THEN** each delivery completes with its status classification and no later delivery waits for a leaked connection.
### Requirement: Delivery never changes committed accounting
Notification delivery SHALL run outside business transactions and its success, failure, exhaustion or redrive SHALL NOT modify pay-in state, history, transfers, journal entries or postings.
#### Scenario: Merchant unavailable after settlement
- **WHEN** every delivery attempt for a settlement notification fails until exhaustion
- **THEN** the settlement, its postings and the merchant balance stay exactly as committed.
### Requirement: Audited operational recovery
Only an operator role SHALL move FAILED or EXHAUSTED notifications back to processing, and only an operator SHALL redrive EXHAUSTED or QUARANTINED custody receipts outside the automatic wake-up of address-awaiting receipts on address attachment, through owner-only database functions that require a safe incident reference, write an immutable audit row and preserve identities and bytes. The runtime role SHALL be unable to execute them or to revive a stopped notification.
#### Scenario: Redrive after a fixed merchant endpoint
- **WHEN** an operator redrives an exhausted notification with an incident reference
- **THEN** it is delivered again with the same notification ID, bytes and signature, later sequences of the order become eligible after it, and the audit records the previous attempts and token.
### Requirement: Observable stuck work
The application SHALL expose counts of pending, in-flight, failed and exhausted notifications, the age of the oldest pending notification and counts of pending, exhausted and quarantined custody receipts as metrics, and SHALL log a warning without personal data when work becomes FAILED or EXHAUSTED.
#### Scenario: Notification exhausted
- **WHEN** a notification reaches its attempt limit
- **THEN** the exhausted gauge increases and a warning names only the notification and order identifiers.
### Requirement: Isolated simulation receiver
An explicit simulation egress mode SHALL send every delivery to one configured receiver URL only and SHALL be disabled by default; the default mode SHALL apply the full public egress policy.
#### Scenario: Local end-to-end run
- **WHEN** the Compose simulation profile runs the local merchant receiver
- **THEN** deliveries reach only that receiver, are signature-verified and deduplicated there, and no other private destination becomes reachable.
