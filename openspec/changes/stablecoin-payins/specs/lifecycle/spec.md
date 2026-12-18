## ADDED Requirements
### Requirement: Domain-owned explicit state transitions
The domain SHALL represent CREATED, AWAITING_PAYMENT, DETECTED, CONFIRMED, SETTLED, EXPIRED, ON_HOLD and FAILED and reject every transition not explicitly allowed below, without framework dependencies. Source A12–A15,U08.

#### Scenario: Creation and detection edges
- **WHEN** an address is attached, an unpaid deadline passes, or a first eligible transfer is observed
- **THEN** permit CREATED→AWAITING_PAYMENT, CREATED/AWAITING_PAYMENT→EXPIRED, AWAITING_PAYMENT→DETECTED/CONFIRMED, DETECTED→CONFIRMED at threshold, and CONFIRMED→SETTLED only with balanced unique accounting.
#### Scenario: Exceptional and delayed edges
- **WHEN** a financial anomaly or delayed eligible on-time transfer is observed
- **THEN** permit AWAITING_PAYMENT/DETECTED/CONFIRMED/EXPIRED/FAILED→ON_HOLD, SETTLED→ON_HOLD, and EXPIRED→DETECTED/CONFIRMED respectively; never release ON_HOLD arbitrarily.
#### Scenario: Reorg reset edges
- **WHEN** an uncredited identity reorgs
- **THEN** permit AWAITING_PAYMENT/DETECTED/CONFIRMED/EXPIRED/ON_HOLD→AWAITING_PAYMENT followed atomically by EXPIRED if due or ON_HOLD if independent reasons persist; same-state resets are no-ops.
#### Scenario: Permanent internal failure edge
- **WHEN** proven unrecoverable internal failure occurs without credit or independent quarantine
- **THEN** permit CREATED/AWAITING_PAYMENT/DETECTED/CONFIRMED/EXPIRED→FAILED; exhausted transient retries alone do not prove permanent financial failure.
#### Scenario: Invalid transition
- **WHEN** a caller attempts SETTLED→EXPIRED, EXPIRED→SETTLED directly, arbitrary ON_HOLD release or another unlisted edge
- **THEN** domain rejects it and no partial history/accounting/outbox is persisted.
#### Scenario: Auditable confirmed settlement
- **WHEN** an eligible transfer reaches policy threshold
- **THEN** record CONFIRMED then SETTLED as separate ordered history/outbox effects, possibly committed in one transaction.
#### Scenario: Snapshot-only update
- **WHEN** an expired order gains its permanent reconciliation address or an already held order gains another independent reason
- **THEN** persist the changed snapshot even with no new transition; preserve history sequence and emit no fake state notification for the nonfinancial update.
#### Scenario: Last benign fold enables settlement
- **WHEN** a threshold-satisfying nonterminal nonconflicting transfer is confirmed while other accepted observations are pending
- **THEN** confirmation may be recorded but settlement waits for CLEAR address/order-scoped safety; re-evaluate settlement after every relevant financial disposition even when that fold changes no transfer or pay-in snapshot.
### Requirement: Confirmation and arrival policy
Confirmation SHALL require the order's snapshotted network threshold. Eligibility SHALL require created_at <= occurred_at < expires_at, matching deployment/amount, no terminal identity, no independent hold and no prior settlement. occurred_at SHALL be immutable and distinct from event_at/received_at. Thresholds SHALL NOT be represented as irreversible consensus finality.
#### Scenario: Insufficient confirmations
- **WHEN** an exact on-time transfer is observed below its required threshold
- **THEN** state remains DETECTED and merchant balance does not increase.
#### Scenario: Expiration and delayed on-time observation
- **WHEN** an unpaid order expires and later receives an otherwise eligible observation whose occurred_at was before expiry
- **THEN** it may transition through DETECTED/CONFIRMED and settle once under unchanged guards; a detected on-time transfer does not expire merely while awaiting confirmations.
#### Scenario: Late boundary
- **WHEN** transfer occurred_at is equal to or later than expires_at
- **THEN** record ON_HOLD/LATE_PAYMENT and no settlement.
### Requirement: Conservative exceptional payments
Under/overpayments SHALL be ON_HOLD with explicit reason and no partial/excess credit. Distinct transfers SHALL NOT aggregate. Multiple non-reorged candidates or an extra transfer after settlement SHALL quarantine and persist all observations. A valid existing settlement SHALL remain unless its own transfer reorgs. Earlier terminal reorged candidates alone SHALL not prevent one new eligible replacement before any settlement.
#### Scenario: Underpayment or overpayment
- **WHEN** 99 or 101 USDC is received for a 100 USDC order
- **THEN** the order is ON_HOLD with UNDERPAYMENT or OVERPAYMENT and no journal settlement.
#### Scenario: Additional transfer after valid settlement
- **WHEN** a second distinct transfer arrives after the first correctly settled
- **THEN** store it, mark ON_HOLD/MULTIPLE_TRANSFERS, retain the valid original credit and prohibit further automatic settlement.
### Requirement: Reorganization and exceptional-state interaction
Uncredited reorg SHALL mark the affected identity terminal and return to AWAITING_PAYMENT, preserving independent quarantine causes. If original expiry has passed, record AWAITING_PAYMENT then EXPIRED atomically unless independent holds require ON_HOLD. A credited identity reorg SHALL cause one exact reversal and ON_HOLD even when already quarantined. Source A14 and approved H04–H06.
#### Scenario: Uncredited reorg after expiration
- **WHEN** an uncredited transfer reorgs after the deadline without independent hold
- **THEN** atomically record the awaiting/expired history sequence, no ledger change and no revived payment instruction.
#### Scenario: Credited reorg while already on hold
- **WHEN** an order held for an extra transfer later receives reorg of its originally credited transfer
- **THEN** reverse that original journal once, retain ON_HOLD and append explicit compensation history/outbox.
#### Scenario: Unrelated extra transfer reorg
- **WHEN** only the uncredited extra transfer is reorganized
- **THEN** never reverse a different valid credited transfer or clear independent multiple-transfer review.
