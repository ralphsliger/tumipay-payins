## 1. Discovery and specification
- [x] 1.1 Read all eight PDF pages; inspect workspace, tools and official compatibility sources (P00).
- [x] 1.2 Resolve material merchant/network/timing/multiple-transfer/reorg-expiration ambiguities.
- [x] 1.3 Initialize official OpenSpec 2.4.1 and specify domain/architecture/data/state/ledger/security/test design (P01).
- [x] 1.4 Complete OpenAPI examples/schemas and run strict specification/contract validation; record actual evidence and commit baseline.
- [x] 1.5 Obtain explicit human review approval before any scaffold/application generation (G01); owner authorized Phase 2 after critical review on 2026-12-18.
## 2. Foundation — dependent on 1.5
- [x] 2.1 Bootstrap checksum-pinned Wrapper and actual scaffold 3.27.0 imperative Java21 base/MVC/JPA/generic adapters; record exact generation commands.
- [x] 2.2 Pin Boot3.5.16 BOM, locks and compatible tools; remove forbidden sample conventions without disabling validateStructure. Dev-tool audit ran; JVM/container advisory scan remains a separate quality-phase gate.
- [x] 2.3 Configure Flyway/PostgreSQL runtime and migration roles, registry/synthetic merchants, focused Testcontainers infrastructure.
- [x] 2.4 Establish formatting/static/source-rule/coverage/architecture tasks; aggregate gates, 14 tests and actual Compose foundation smoke pass; commit foundation and CI and synchronize local evidence (P02).
## 3. Pure domain — dependent on 2
- [x] 3.1 Implement immutable money/transfer/deployment identity and bounded validation without framework annotations.
- [x] 3.2 Implement explicit lifecycle/hold-reasons/arrival/finality/reorg rules and pure ports.
- [x] 3.3 Implement balanced journal/reversal invariants and deterministic fixtures/unit scenarios; update requirement/test traceability (P03).220 model tests plus14 foundation tests pass in forced uncached aggregate gate; STOP for owner review before Phase4.
- [x] 3.4 Complete owner-requested Phase3 engineering review/refactoring: explicit types, cohesive invariant checks, justified naming/abstractions, exact precision rationale, max10 complexity and16 negative quality-rule probes;251 tests including5 fresh PostgreSQL pass in the uncached full gate. Commits e48b234,71cfdf5,2769867. Phase3 owner approval remains withheld; STOP before Phase4.
## 4. Creation and queries — dependent on 3
- [x] 4.1 Implement normalized persistent creation/idempotency/history/address work and unique constraints. Commits 8fb3600, 8e9e62b.
- [x] 4.2 Implement deterministic custody simulator and recoverable leased allocation, no DB transaction across provider calls. Commit 1d9c4ee; exhaustion and redrive in 8e9e62b.
- [x] 4.3 Implement contract-faithful REST creation/errors/queries and T01–T05/partial crash/pagination tests; synchronize assessment documentation (P04). Commits c40b1bf, 93adcd1, 0c7b3ca, af3b31d, ee54a5d, 4efe1a7.
- [x] 4.4 Version OpenSpec in Git, synchronize Phase 4 specification and contract, record specification provenance and enforce strict OpenSpec validation as a phase and CI gate. STOP for owner review before Phase 5.
## 5. Custody events — dependent on 4
- [x] 5.1 Implement bounded raw-byte HMAC validation and authenticated durable inbox/replay/conflict recording. Specified in 778179c; commits af089c4, 81d9e39, f3f2bac, ab3c3db.
- [x] 5.2 Implement safe leased inbox claims, transfer dedup/fact folding/out-of-order updates and terminal reorg tombstones. Commits af089c4, f3f2bac, ab3c3db.
- [x] 5.3 Implement unknown-address reconciliation, anomalous amounts/multiple/late/conflicting observations and deterministic expiration races; execute T06,T07,T09–T12,T15–T19,T23, the confirmation part of T08 and extra scenarios and record verification evidence (P05). Settlement parts of T08 and T13/T14 belong to Phase 6. Commits f3f2bac, d6e2ca4; uncached full gate at d6e2ca4: 507 tests including 43 PostgreSQL, 0 failures. STOP for owner review before Phase 6.
## 6. Financial settlement — dependent on 5
- [x] 6.0 Resolve Phase 5 financial-safety prerequisites: immutable agreed deployment bound to orders, normalized conflict claims, unresolved-receipt settlement barrier under the shared guards.
- [x] 6.1 Implement DB-enforced append-only two-legged journals, constrained posting path, typed/asset/merchant/inverse and unique financial checks.
- [x] 6.2 Atomically persist eligible settlement/reversal with order/transfer/event/history/outbox under the common order lock.
- [x] 6.3 Implement exact ledger-derived per-asset balance including mixed-denomination rescaling.
- [x] 6.4 Execute direct SQL/runtime-role integrity, rollback and independent-connection T20–T24,T27/concurrent reversal tests; synchronize verification evidence (P06).
## 7. Merchant outbox — dependent on 6
- [x] 7.0 Review the conflicting-destination limitation: prove that conflicts never settle, block or reverse another destination's order and never reverse a valid settlement.
- [x] 7.1 Implement immutable notification payload/sequence/key references and bounded fenced multi-instance claiming.
- [x] 7.2 Implement exact-byte HMAC sender with concrete rebinding-safe egress, HTTPS allowlist, no redirects and finite HTTP timeouts.
- [x] 7.3 Implement retry classification/capped jitter/backoff/lease recovery/exhaustion and audited operational redrive.
- [x] 7.4 Execute T25,T28, signature/SSRF/redirect/fencing/lost-response tests; update public runbook and verification evidence (P07).
- [x] 7.5 Provide the isolated local merchant receiver, simulation egress mode and an executable lifecycle Postman collection; expose stuck-work metrics.
## 8. Quality and delivery — dependent on 7
- [x] 8.1 Execute all mandatory/extra unit and real PostgreSQL tests, architecture/format/static/security/coverage gates and measured query/resource review (P08).
- [x] 8.2 Perform independent actual-code Principal review and fix findings with tests, preserving spec consistency.
- [x] 8.3 Deliver runnable Compose/blank env template/README/curl-HMAC/diagrams/GitHub Actions and proposed production deployment runbook.
- [x] 8.5 Apply the Phase 8 corrections: separate least-privilege migration, management port, correlation and error logging, independent workers, measured claim/index improvements, V6 settlement-transfer binding and repeated-conflict handling, each with tests.
- [x] 8.4 Execute clean-environment verification, final requirement/test audit and public defense/AI-disclosure/quality reports (P09).
## 9. Delivery — dependent on 8
- [x] 9.1 Apply patch-level security updates for vulnerable Boot-managed runtime libraries found by a local dependency scan; record remaining advisories.
- [x] 9.2 Publish the executable Postman collection, synthetic environment and Newman runner under postman/.
- [x] 9.3 Publish the onboarding README, sanitized persistent agent instructions and AI usage log; align the CI artifact check.
## 10. Structure and developer experience — dependent on 9
- [x] 10.1 Mitigate the reachable outbound HTTP client advisory and record the reviewed dependency findings.
- [x] 10.2 Rename the persistence adapter module and organize its packages by responsibility.
- [x] 10.3 Move integration tests into src/test, selected by a JUnit tag, keeping integrationTest and merged coverage.
- [x] 10.4 Adopt the scaffold Lombok mode for dependency-only constructors.
- [x] 10.5 Thin the custody controller with a scoped RequestBodyAdvice and centralize JSON naming, preserving every status and error code.
- [x] 10.6 Organize the REST entry point, use cases, application and remaining adapters by responsibility with intention-revealing names.
- [x] 10.7 Synchronize README, agent instructions and AI usage log; verify from a clean checkout with two fresh Newman runs.
## 11. Acceptance remediation — dependent on 10
- [x] 11.1 Keep the highest confirmation count for matching observations that share one event_at, with unit, PostgreSQL and Newman regression tests.
- [x] 11.2 Log transient worker failures at WARN through the scheduler error handler and prove rollback, continued scheduling and lease recovery deterministically.
- [x] 11.3 Name the protected ledger, custody inbox and outbox records in immutability errors through migration V7.
- [x] 11.4 Run the full regression from a clean checkout, reproduce the acceptance findings and synchronize README and AI usage log.
## 12. Pre-submission review — dependent on 11
- [x] 12.1 Upgrade HttpClient, HttpCore and Log4j API to compatible patched releases, guard the remaining Spring Framework advisory preconditions with an architecture rule and rescan.
- [x] 12.2 Correct the README against the implementation (synchronous address allocation, ON_HOLD semantics, held-order resolution, delivery guarantees, signature scope) and publish it in Spanish.
- [x] 12.3 Run the full gate, Newman and a clean-checkout verification.
## 13. Postman deliverables review — dependent on 12
- [x] 13.1 Split the Postman deliverables into a manual API collection covering every OpenAPI operation with grounded descriptions and recorded examples, and independent business-flow scenarios with per-scenario balance baselines, generated identifiers and bounded polling; keep every previous assertion; no business behavior change.
- [x] 13.2 Document both collections, the runner and a first-time walkthrough in the README.
- [x] 13.3 Verify OpenAPI coverage, individual scenario runs and the complete Newman run from a clean checkout.
## 14. Mixed custody simulation — dependent on 13
- [x] 14.1 Add the MIXED simulator mode with one derived behavior per pay-in and unchanged destinations, covered by unit tests.
- [x] 14.2 Document the mode in the README and verify the full gate, Newman in SUCCESS mode and a local MIXED run.
