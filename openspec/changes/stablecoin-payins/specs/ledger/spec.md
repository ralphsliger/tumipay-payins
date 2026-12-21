## ADDED Requirements
### Requirement: Balanced immutable double-entry settlement
Settlement SHALL append exactly two equal positive same-deployment postings: debit custody asset, credit the correct merchant liability, matching the accepted order/transfer amount. PostgreSQL SHALL enforce balance, account kind/ownership/denomination, cardinality and immutable committed entries/postings. Merchant balance SHALL have no independently writable source. Source A16–A18,A20,A24,U06.
#### Scenario: Settle 100 USDC
- **WHEN** a valid 100 USDC payment settles with six deployment decimals
- **THEN** append debit custody "100000000" and credit merchant liability "100000000" and derive that merchant's increase from postings.
#### Scenario: Database invariant violation
- **WHEN** application or direct SQL attempts an unbalanced, header-only, wrong-account/asset/merchant, extra-legged or mutable journal
- **THEN** PostgreSQL rejects the write/commit and preserves prior financial facts.
#### Scenario: Direct mutation of ledger records
- **WHEN** any role updates or deletes a ledger account, journal entry or posting
- **THEN** PostgreSQL rejects it with SQLSTATE 55000 and a message naming the protected ledger record, and the original entry stays unchanged.
### Requirement: Unique settlement and inverse reversal
The database SHALL enforce at most one settlement per order and per transfer and one reversal per original settlement. Reversal SHALL append exact inverse original accounts/sides/amount/deployment and reference the original immutable entry, never update/delete it.
#### Scenario: Duplicate reorg
- **WHEN** repeated or concurrent reorg notifications target the credited transfer
- **THEN** one reversal exists and original settlement remains unchanged.
#### Scenario: Invalid reversal
- **WHEN** SQL or application attempts reversal-of-reversal, mismatched original/pay-in/amount/accounts or second reversal
- **THEN** fail atomically without changing merchant balance.
### Requirement: Financial transaction atomicity and serialization
Every state-affecting operation SHALL obey transfer-guard then address-guard then pay-in then work/journal lock order under READ COMMITTED; keys within each category SHALL be sorted. Order locks serialize its business effects. Financial effects, history, outbox and event disposition SHALL commit together. Claims SHALL lock work only and commit before business processing. No external HTTP call SHALL occur under financial locks.
#### Scenario: Concurrent settlement
- **WHEN** separate connections process sufficient confirmations for one order concurrently
- **THEN** only one settlement and its corresponding history/notifications commit.
#### Scenario: Reorg settlement race and rollback
- **WHEN** settlement and reorg race, or a failure occurs after postings but before transaction commit
- **THEN** final committed facts either exclude settlement or include exactly one settlement plus one compensating reversal, and forced rollback leaves no partial accounting/state/outbox.
#### Scenario: Routing changes while lock hints are resolved
- **WHEN** a preliminary unlocked identity/address lookup differs after guards are locked
- **THEN** revalidate canonical ownership and restart the entire transaction with the expanded sorted lock set; never upgrade backward from order/work to guards.
#### Scenario: Accepted safety facts versus genuinely later reorg
- **WHEN** settlement evaluates the order under guards
- **THEN** pending relevant accepted observations defer credit and terminal/conflict facts prevent eligibility; only a reorg accepted after the locked settlement commit uses post-settlement compensation.
### Requirement: Ledger-derived balances with exact precision
Merchant balance SHALL equal credits minus debits of merchant liability postings grouped by asset, with exact integer rescaling to the maximum configured deployment decimals when those differ. Account denomination/ownership SHALL be immutable after use. No float/double SHALL enter financial arithmetic.
#### Scenario: Balance after reversal and across networks
- **WHEN** USDC entries exist across two supported networks, including one reversed payment
- **THEN** return the exact remaining liability in documented output minor units, exclude USDT and other merchants, and return "0" for configured accounts with no entries.
#### Scenario: Bounded exact balance projection
- **WHEN** liability nets are read for one merchant/asset
- **THEN** aggregate by original decimal precision into at most78 distinct groups before exact domain rescaling; preserve zero and totals larger than one transfer's uint256 cap, reject foreign-scope or negative net evidence, and never round or clamp an accounting inconsistency.
### Requirement: Settlement uses the originally agreed deployment
An order SHALL settle only in the deployment, decimals and maximum amount snapshotted at creation. PostgreSQL SHALL keep a registered deployment's identity and denomination immutable and bind each order to it; rehydration SHALL reject a mismatch instead of settling.
#### Scenario: Registry denomination changed after creation
- **WHEN** a deployment's decimals or maximum amount differ from an order's snapshot
- **THEN** PostgreSQL rejects the change, and any inconsistent order fails rehydration without posting accounting.
### Requirement: Settlement bound to a recorded transfer
PostgreSQL SHALL accept a settlement entry only when its network, transaction hash and log index identify a recorded transfer of the same order with the same amount.
#### Scenario: Settlement naming a foreign transfer
- **WHEN** a settlement entry names a transfer identity that belongs to another order or carries another amount
- **THEN** PostgreSQL rejects the commit and no posting, reference or history survives.
