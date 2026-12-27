# AI assistance log

This repository was built with an AI coding agent: Claude (Anthropic) through Claude Code, working under the persistent instructions in [AGENTS.md](AGENTS.md). A human owner defined the scope, approved every phase boundary and made the material business decisions. The agent wrote specifications, code, tests and documentation, and ran the verification commands. Commits carry the owner's identity without AI trailers. This log is the disclosure.

The summary below covers what the agent generated, what was corrected and how each result was validated. It contains no prompts, session transcripts or agent configuration.

## How the agent was used
- **Specification first.** Every phase started with an OpenSpec change (proposal, design, requirements and scenarios) and the OpenAPI contract. These were validated with `openspec validate --strict` and Redocly before code. Owner approval was required before the first code generation and at each phase boundary.
- **Generated, not imitated, scaffold.** The modules, models, use cases, entry points and driven adapters were created with the official Bancolombia plugin tasks, then adapted to the project standards. `validateStructure` stays in the quality gate.
- **Independent review.** Read-only reviewer agents audited the specification, the pure domain and the complete implementation. Each finding was checked against the actual code before acting. Some findings were rejected after verification, and the reasons were recorded.
- **Executable evidence only.** A step counted as done only after the full Gradle gate passed (unit, standalone HTTP, architecture and real PostgreSQL Testcontainers tests, formatting, Checkstyle and coverage) and was checked by its exit code. Compose smoke runs and Newman runs on freshly created stacks complemented the gate.

## What the agent produced, phase by phase
| Phase | Generated | Validated by |
|---|---|---|
| 1 Specification | Requirements analysis, OpenSpec change, OpenAPI contract, data model and conceptual diagrams | Strict OpenSpec and OpenAPI lint |
| 2 Foundation | Generated scaffold, Java 21 / Spring MVC / JPA / Flyway foundation, registry schema, CI workflow, quality gates | Full gate with PostgreSQL tests; Compose smoke |
| 3 Domain | Immutable money, transfer, pay-in lifecycle, journal and balance model with explicit transitions | 236 domain tests; independent review |
| 4 Creation | Idempotent creation, fenced address allocation, custody simulator, bounded queries | 434 tests |
| 5 Custody events | HMAC-authenticated inbox, transfer guards, out-of-order folding, quarantine | 508 tests, concurrency races |
| 6 Ledger | Database-enforced double-entry journal, settlement and reversal, ledger-derived balances | Direct-SQL and runtime-role constraint tests, concurrent settlement and reversal |
| 7 Notifications | Transactional outbox, signed webhooks, SSRF-safe egress, retries and redrive, local merchant receiver, Postman collection | 660 tests; Newman |
| 8 Quality | Independent code review fixes, least-privilege migration role, correlation, index tuning, load test | 678 tests; `EXPLAIN ANALYZE`; two consecutive Newman passes |
| 9 Delivery | Onboarding README, Postman and Newman runner, dependency patch releases, structured log fields | Clean-checkout verification (see README) |
| 10 Structure | Responsibility packages in every module, `persistence` module rename, custody HMAC moved into a scoped `RequestBodyAdvice`, centralized JSON naming, Lombok constructors, per-operation use cases, integration tests under `src/test` by tag, egress decompression disabled | 699 tests; golden payload bytes; ArchUnit package rules; clean checkout; Newman |
| Acceptance remediation | Independent end-to-end acceptance run over HTTP and SQL; fixes for its three findings: equal-time confirmations, worker failure logging, immutability messages (migration `V7`) | 716 tests; findings reproduced on the previous version and resolved after upgrading the same database; Newman |
| Pre-submission review | Dependency advisory review with compatible HttpClient, HttpCore and Log4j API upgrades; an architecture rule against server-rendered views and event streams; README corrected against the code and rewritten in Spanish; compliance check against the assessment | Trivy rescan of the application JAR (7 advisories down to 3); 717 tests; architecture rule probed with a violating class; clean checkout; Newman |
| Postman deliverables | A documented manual API collection with recorded example responses; the business-flow collection refactored into independent scenarios with per-scenario balance baselines, plus unsupported pair, reorganization before settlement and balance reconciliation scenarios; README walkthrough | OpenAPI operation coverage check; every scenario run alone; complete Newman run from a clean checkout |

## What was corrected
These are mistakes made by the agent or found in its output, all corrected forward without rewriting history:
- **Over-built code.** The owner rejected a hand-written request reader and an unnecessary custom HTTP approach. They were replaced with Spring MVC binding, strict Jackson settings and Spring `RestClient`. Framework reuse then became a permanent rule.
- **Gate misread.** Commit `2b46a1c` was recorded after the agent read filtered build output instead of the exit code, so its quality gates had actually failed. It was fixed in `0ef7028`, and commits have been gated on exit codes ever since.
- **Specification order.** A few behaviors were implemented before they were specified, for example rejecting text PostgreSQL cannot store, the 415 response and two simulation-receiver details. They were specified afterwards and recorded under "Specification provenance" in `design.md`, never backdated. A specification statement about deeply nested bodies was disproved by a new test and corrected.
- **Review findings (Phase 8).**
  - The application held the migration superuser credentials. Migrations now run as a separate non-superuser owner.
  - Settlements were not bound to a recorded transfer. Migration V6 now requires it.
  - Unexpected errors were not logged, and expected constraint conflicts leaked key values into logs. Both are fixed.
  - Other medium findings, each fixed with tests.
- **Missing structured log fields (Phase 9).** The compliance audit found that the specified structured identifiers (order and transaction) were not yet logged. They were added with tests.
- **Collection and script defects.** Wrong JSON paths, redeclared sandbox variables and transfers timed before their order were defects in test scripts and the Postman collection, not in the product. They were fixed and the runs repeated.
- **Phase 10 refactoring slips.**
  - A package-moving script wrote invalid package declarations for classes at the root package. javac accepted them, and the ArchUnit sentinel test caught it before any commit.
  - An over-broad architecture rule and a premature controller rewrite were narrowed or checked again against the committed code before commit.
  - The two `usecase` and `custody-simulator` lockfiles had never locked their classpaths. This was found while adding Lombok and fixed in its own commit.
  - A JSON error handler that the new binding made unreachable was found through coverage and removed.
  - The regression test for the HttpClient advisory could not reproduce the leak through the sender. The design records that the change is defense in depth, not a reproduced bug.
- **Pre-submission review.**
  - The README misdescribed three behaviors. It said HTTP threads only store data, but creation calls the custody provider synchronously. It showed held orders returning to `AWAITING_PAYMENT`, but they return to `ON_HOLD` in the same transaction. And it implied a resolution mechanism for held orders that does not exist. All three were corrected against the code.
  - A first lockfile regeneration also locked unrelated build-tool classpaths, and a manual correction then left one partially locked. The locked gate caught both, and the final lockfiles change only the upgraded artifacts.
- **Postman deliverables review.**
  - The generated unsupported-pair scenario first assumed USDT on Polygon was disabled, and that an unknown network failed schema validation with 400. Against the running service, all four local pairs are registered and an unknown network is answered 422/101. The scenarios were corrected to the observed behavior.
  - A quoting error in one generated test name broke a script; the folder run exposed it and it was fixed before commit.
- **Acceptance findings.** The final end-to-end run, by the agent, found three issues that earlier tests had not:
  - confirmation updates sharing one `event_at` with different counts held valid payments as conflicting (the earlier specified rule, now replaced);
  - transient worker failures were logged as unexpected errors;
  - ledger, inbox and outbox immutability errors named "creation evidence".

  Each was specified first, fixed with regression tests, and checked by reproducing it on the previous version. The agent's own acceptance harness also had defects (wrong response fields, a grouping error in SQL); they were fixed and the scenarios rerun.
- **Incorrect claims.** The agent wrongly attributed notification drain throughput to the scheduler pool size. It also cited a query timing that was absent from the saved evidence. Both claims were withdrawn.

## Human decisions
The owner decided the following:
- Simulated Ethereum and Polygon USDC/USDT scope.
- Treating a reorganized transfer identity as terminal.
- The conservative multiple-transfer policy that preserves valid settled credit.
- Atomic awaiting-to-expired history after an uncredited reorganization past the deadline.
- Least-privilege deployment.
- Patch-level dependency updates, with no minor or major upgrade without separate evaluation; at the pre-submission review, compatible minor upgrades of HttpClient, HttpCore and Log4j API, but no move to Spring Boot 4.
- A Spanish README for reviewers.
- The Phase 10 structural refactoring, including adopting Lombok for constructor generation.
- Resolving the acceptance findings, including replacing the equal-time quarantine rule.
- Publishing this log, the sanitized instructions and the Postman deliverables.

## Limits of this disclosure
- No hosted CI result is claimed: the workflow's runs on GitHub were not inspected by the agent.
- Performance figures are single local runs, not production capacity.
- AI review supplemented, but did not replace, owner review.
