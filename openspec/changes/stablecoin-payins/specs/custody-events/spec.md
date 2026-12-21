## ADDED Requirements
### Requirement: Authenticated durable ingestion
The application SHALL accept TRANSFER_DETECTED, CONFIRMATIONS_UPDATED and TRANSFER_REORGED with all PDF fields and immutable occurred_at, authenticate bounded original uncompressed request bytes with external-secret HMAC-SHA256 and fixed-length constant-time comparison, and commit authenticated valid events before returning 202. Source A08–A10,U03,U07.
#### Scenario: Invalid signature
- **WHEN** signature is missing, malformed, incorrect or computed over different bytes
- **THEN** return 401 code107, trust/persist no event and expose no secret, payer detail or signature comparison internals.
#### Scenario: Storage unavailable
- **WHEN** the durable inbox transaction fails
- **THEN** return 503 code111, never successful acceptance.
### Requirement: Provider replay separate from transfer replay
The application SHALL enforce unique(provider,event_id) with raw-byte hash, and independent unique(network,normalized_tx_hash,log_index) for EVM transfers. Same receipt duplicates SHALL reuse original receipt identity. Authenticated changed-byte duplicate IDs SHALL record conflict durably and return 409 without replacing original facts or duplicating accounting.
#### Scenario: Event repeated byte-for-byte
- **WHEN** the same signed event is delivered repeatedly or concurrently
- **THEN** only one canonical receipt is stored and all accepted responses reference it without duplicate financial effects.
#### Scenario: Different event IDs for one transfer
- **WHEN** different provider IDs describe the same network/hash/log index and facts
- **THEN** they update one transfer and cannot produce another settlement.
### Requirement: Consistent out-of-order transfer facts
All event types SHALL carry complete immutable transfer facts. Confirmations-before-detection SHALL be processable. Older matching observations SHALL not lower confirmation state; a genuinely newer unexplained decrease or any immutable fact conflict SHALL quarantine for review. Reorg SHALL be terminal for that transfer identity regardless of delivery order.
#### Scenario: Confirmation precedes detection
- **WHEN** a sufficient confirmation update arrives before an older detection for the same exact on-time transfer
- **THEN** the update may settle once, and the older matching detection does not regress state or quarantine merely for a lower older count.
#### Scenario: Reorg arrives before detection
- **WHEN** a reorg is recorded before any detection and later high-confirmation events arrive for that identity
- **THEN** persist a terminal tombstone and never automatically settle that identity.
#### Scenario: Conflicting transfer facts
- **WHEN** the same identity claims another amount/token/destination/sender/occurred_at or a newer observation decreases confirmations without reorg
- **THEN** preserve original facts, record conflict and quarantine the associated order/observation without creating extra credit.
### Requirement: Equal-time confirmations keep the highest count
Matching observations of one transfer that share one event_at SHALL keep the highest confirmation count: a higher count is progress, a lower count is stale and ignored, and neither SHALL quarantine. Differing immutable facts, newer decreases and reorganization SHALL keep their existing semantics.
#### Scenario: Confirmation updates sharing one event_at
- **WHEN** matching confirmation observations of one transfer carry the same event_at with different counts, in any arrival order or concurrently
- **THEN** the transfer keeps the highest count, lower counts are ignored as stale, the order is not quarantined, settlement happens at most once when the threshold is reached, and a reorganized transfer stays terminal.
### Requirement: Immutable inbox audit records name what they protect
Recorded custody event conflicts and redrive audits SHALL be immutable in PostgreSQL, and a rejected mutation SHALL name the protected custody inbox record.
#### Scenario: Direct mutation of inbox audit records
- **WHEN** any role updates or deletes a recorded custody event conflict or custody event redrive audit row
- **THEN** PostgreSQL rejects it with SQLSTATE 55000 and a message naming the protected custody inbox record.
### Requirement: Reliable bounded inbox processing
Workers SHALL claim bounded batches using database leases/tokens, apply business effects and event completion atomically, fence stale claims, retry transient failures boundedly and retain quarantined/retry-exhausted work. No in-memory deduplication SHALL be the final defense.
#### Scenario: Unknown address and delayed allocation
- **WHEN** a valid event refers to an unresolved address
- **THEN** retain it durably, retry boundedly, wake matching work after address attachment and finally quarantine unresolved work without mutating an unrelated order.
#### Scenario: Invalid deployment
- **WHEN** token/asset/network cannot consistently match the destination order
- **THEN** retain the authenticated observation and quarantine with an explicit reason, never credit a symbol-only or cross-network match.
#### Scenario: Crash or stale worker
- **WHEN** a worker crashes or loses its lease before committing effects
- **THEN** recovery reclaims work and old-token processing cannot commit partial or duplicate financial changes.
### Requirement: Accepted safety facts precede settlement eligibility
Ingestion SHALL atomically register matching terminal reorgs, immutable-fact conflicts and relevant pending observations with durable transfer/address safety guards before acknowledgment. Worker completion, quarantine, exhaustion or redrive SHALL NOT itself clear safety flags. Settlement SHALL use the same guards and defer until relevant accepted observations are semantically resolved.
#### Scenario: Persisted reorg with paused worker
- **WHEN** a matching reorg commits to the inbox but its worker is paused or exhausted before a confirmation worker runs
- **THEN** neither confirmation nor settlement can ignore the accepted terminal fact or credit that identity.
#### Scenario: Extra transfer pending processing
- **WHEN** a distinct transfer to the same address is durably accepted but not folded
- **THEN** settlement waits for semantic evaluation and cannot bypass the no-aggregation/multiple-transfer policy.
### Requirement: Canonical identity owns routing and conflict handling
Original transfer ownership SHALL be immutable and resolved before trusting a later claimed destination. Same-provider-event-ID changed bytes SHALL guard the original identity/owner, durably block the original owner, retain conflict work and store the duplicate's exact bytes with its normalized claimed facts for reconciliation. First-receipt uniqueness losers SHALL roll back all tentative effects and retry from the immutable winning receipt.
#### Scenario: Changed destination during settlement
- **WHEN** an accepted identity originally routed to order A is reasserted with destination B while A attempts to settle
- **THEN** A is protected by the conflict barrier, B is not falsely assigned ownership and no reversed lock acquisition or partial tentative effects survive.
### Requirement: Unknown-address reconciliation cannot lose a wakeup
Address attachment SHALL serialize with observation acceptance via the permanent address guard, bind its order immutably and durably reconcile unresolved matching observations across pending, processing, quarantined and exhausted states with original IDs. Canonical routing SHALL be rechecked under guards before declaring UNKNOWN_ADDRESS.
#### Scenario: Last unknown-address attempt races attachment
- **WHEN** a final unresolved attempt and address attachment acquire locks in either order
- **THEN** the event is requeued or resolves the new association; no completed wakeup can strand it permanently, and terminal/conflict blockers remain intact.
### Requirement: Claimed destinations in conflicts are evidence only
A changed duplicate's claimed destination SHALL NOT be trusted or assigned the identity, and SHALL NOT change the eligibility of that destination's order, which settles only its own distinct identity.
#### Scenario: Conflict claims another order's address
- **WHEN** a changed duplicate of an identity owned by order A claims order B's address
- **THEN** A stays blocked, the claim is stored for reconciliation and B's own payment remains evaluated on its own identity.
### Requirement: Unresolved receipts block settlement
Settlement SHALL be evaluated under the transfer and address guards that ingestion also holds, and SHALL be deferred while any other receipt routed to the order address is PENDING, EXHAUSTED or QUARANTINED UNKNOWN_ADDRESS.
#### Scenario: Unresolved receipts defer settlement
- **WHEN** an order reaches its confirmation threshold while another receipt routed to its address is unresolved
- **THEN** the order may become CONFIRMED but no settlement is posted until the fold of a later receipt finds none unresolved, and exhaustion alone never enables it.
### Requirement: Conflicts never reverse valid settlement
A conflicting duplicate SHALL NOT reverse or invalidate an existing settlement. It SHALL hold the original owner with CONFLICTING_TRANSFER_FACTS, and only a reorganization of the credited identity SHALL append a reversal.
#### Scenario: Conflict after settlement
- **WHEN** changed bytes for an already settled transfer's event arrive
- **THEN** the order is held with CONFLICTING_TRANSFER_FACTS, its settlement and the merchant balance are unchanged, and the claimed destination's order is unaffected.
### Requirement: Repeated conflicts do not revive work
Repeating an already recorded conflicting duplicate SHALL return the conflict again without requeuing the original receipt or resetting its attempts; only a newly recorded conflict SHALL requeue it.
#### Scenario: Provider resends the same conflicting bytes
- **WHEN** identical conflicting bytes for a known event id arrive again after the first conflict was recorded
- **THEN** respond 409 code108 and leave the original receipt status and attempts unchanged.
