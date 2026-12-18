## ADDED Requirements
### Requirement: Atomic durable notification records
Every genuine lifecycle transition and financial compensation reason update SHALL atomically create one immutable outbox notification linked to history with stable notification_id, per-order sequence, destination, signing-key reference and exact UTF-8 payload. Source A19,U09,U13. The payload SHALL contain no payer PII.
#### Scenario: Business transaction rollback
- **WHEN** settlement or state change fails before commit
- **THEN** neither its history/financial effects nor its notification remain committed.
### Requirement: Bounded signed at-least-once delivery
Notifier SHALL sign the stored bytes using external per-merchant HMAC-SHA256, retain notification ID/bytes across retries, use finite timeouts/concurrency and configurable capped backoff/attempts, and persist delivery failure categories. The contract SHALL explicitly be at least once, not HTTP exactly once.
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
