## ADDED Requirements
### Requirement: Specification-first synchronization gate
OpenSpec in openspec/ and the wire contract in api/openapi.yaml SHALL be versioned in Git. A behavioral or contract change SHALL be committed to the specification before, or in the same commit as, its implementation, never after it. Each phase SHALL close only when strict OpenSpec validation and contract lint pass, its tasks reflect actual status and any behavior found implemented before specification is recorded as such rather than backdated.
#### Scenario: Behavior without specification
- **WHEN** a commit introduces observable behavior absent from the specification or contract
- **THEN** review rejects the phase closure until the specification is synchronized and the gap is recorded under specification provenance.
#### Scenario: Continuous validation
- **WHEN** continuous integration or the local phase gate runs
- **THEN** strict validation of the stablecoin-payins change runs with pinned tooling and its failure fails the gate.
### Requirement: Readable explicit Java and permanent engineering gates
Handwritten production, unit and integration Java SHALL use explicit local types and appropriate collection interfaces, never var in locals, loops, resources or lambda parameters. Unnecessary comments/JavaDocs and decorative test comments SHALL be avoided; architectural rationale SHALL remain local.
#### Scenario: Forbidden construct is introduced
- **WHEN** a source change introduces var, Autowired, SpringBootTest or a Mockito wildcard matcher
- **THEN** the standard quality gate rejects it, with negative regression probes proving the rule and a positive explicit-type fixture remaining accepted.
#### Scenario: Complexity and dependency regression
- **WHEN** handwritten Java exceeds cyclomatic complexity10 per operation or domain/usecase imports framework or adapter code
- **THEN** Checkstyle or architecture validation fails without suppressions or weakening existing scaffold/format gates; direct lifecycle tables count a switch as one decision.
#### Scenario: Behavior-preserving refactoring handoff
- **WHEN** Phase3 engineering refactoring completes
- **THEN** meaningful tests and financial invariants remain intact, fresh PostgreSQL integration runs in the full gate, and Phase4 remains blocked until explicit owner approval.
### Requirement: Focused domain responsibilities
Domain objects SHALL protect construction invariants and meaningful business behavior without taking application orchestration, persistence or external integration responsibilities. Abstractions SHALL serve concrete current requirements rather than speculative patterns.
#### Scenario: Lifecycle or accounting refactoring
- **WHEN** a domain operation is simplified
- **THEN** its business rules remain with the appropriate aggregate or value object, while application orchestration remains a usecase responsibility.
### Requirement: Canonical financial timestamp precision
Domain occurrence, observation, order, journal and history times SHALL be truncated to UTC microsecond precision before validation, comparison and persistence. Raw authenticated receipt bytes SHALL remain unchanged for audit. Canonical occurrence time SHALL remain immutable; microsecond round trips SHALL NOT create false conflicting facts.
#### Scenario: Submicrosecond provider timestamp replay
- **WHEN** an authenticated observation with nanosecond precision is reconstructed from microsecond storage and then replayed
- **THEN** canonical facts/times match without a new conflict or history effect, and deadline comparisons use the same documented precision.
### Requirement: Authentic generated clean architecture
The project SHALL use Java 21, Spring Boot/MVC, Gradle Wrapper and actual official Bancolombia generation for base and adapters. Domain/usecase SHALL remain framework-independent and architecture validation SHALL remain enabled. Flyway SHALL own normalized PostgreSQL schema. Source A01,A22,U01,U02.
#### Scenario: Foundation verification
- **WHEN** the approved foundation is generated
- **THEN** preserve command/version provenance and execute compilation, migration tests and scaffold architecture validation without relaxing dependency rules.
### Requirement: Persistent design and honest evidence
The repository SHALL preserve specification-before-implementation history, source/test traceability and sanitized assessment disclosure of AI assistance. OpenSpec SHALL be updated before behavioral changes. Private agent instructions, configurations, prompts and working memory SHALL remain local and untracked. Credentials/real payer data SHALL never enter source or documentation.
#### Scenario: Resume or delivery review
- **WHEN** a reviewer evaluates the assessment deliverables
- **THEN** public specifications and verification records are self-contained, contain actual evidence and do not depend on private files or transcripts.
### Requirement: Deterministic meaningful testing and gates
Tests SHALL use JUnit5/Mockito/AssertJ, real PostgreSQL Testcontainers for transactions/concurrency and standalone/focused HTTP wiring. They SHALL cover all T01–T28 and additional DB/security/recovery scenarios defined by this change. No SpringBootTest/H2/wildcard Mockito/lenient/deep stubs/reflection-private tests/mocked domain/sleep synchronization SHALL be used.
#### Scenario: Concurrent financial validation
- **WHEN** race tests run
- **THEN** use independent transactions/connections with deterministic synchronization, finite waits and propagated worker errors, asserting persisted accounting/history/outbox rather than mocked calls alone.
### Requirement: Bounded scalable and secure operation
Instances SHALL be stateless for financial correctness, bound payloads/batches/threads/connections/retries/timeouts/results, avoid N+1/unnecessary HTTP-in-transaction and log structured correlation/pay-in/tx identifiers without PII/secrets. External secrets and safe egress SHALL be required configuration. Optional infrastructure SHALL wait until mandatory verification.
#### Scenario: Backlog or dependency outage
- **WHEN** incoming work outpaces processing or a dependency fails
- **THEN** durable backlog and bounded workers provide recovery without unbounded memory/executors/retry amplification or false successful financial acceptance.
### Requirement: Reproducible delivery and continuous integration
Delivery SHALL include wrapper, Docker Compose, blank environment template, runnable README, curl/HMAC examples, component/state diagrams, migrations and GitHub Actions compiling/running unit/PostgreSQL integration/architecture/format/static/coverage gates. Final review SHALL inspect actual code and report implemented versus verified requirements, commands/results and limitations.
#### Scenario: Clean evaluation environment
- **WHEN** a reviewer follows the delivered documented setup
- **THEN** the application and required tests reproduce with synthetic data only; unavailable prerequisites/failing gates are reported honestly instead of skipped as success.
### Requirement: Least-privilege runtime process
The application process SHALL hold only the runtime database role. Schema migration SHALL run as a separate step with a non-superuser owner role, and the database superuser credential SHALL stay inside the database container. Operational endpoints SHALL be served on a management port separate from the business API.
#### Scenario: Compromised application process
- **WHEN** an attacker controls the application process and its environment
- **THEN** it holds only runtime credentials and cannot disable triggers, truncate tables or rewrite journal, posting or history rows.
### Requirement: Correlated and observable failures
Every HTTP response SHALL carry the resolved X-Correlation-Id header, the same identifier SHALL be present in log entries for the request, and unexpected failures SHALL be logged once with it and without request data. Only request parsing and domain validation SHALL produce 400 code100; server defects SHALL produce 500 code114.
#### Scenario: Unexpected server failure
- **WHEN** a request fails because of a server defect
- **THEN** the client receives 500 code114 with the correlation id in the body and response header, and the same id and failure are logged.
### Requirement: Recoverable background worker failures
A background worker cycle that fails SHALL roll back completely, leave its work recoverable and keep its schedule running. Transient infrastructure failures SHALL be logged at WARN without a stack trace; any other worker failure SHALL be logged at ERROR with its stack trace.
#### Scenario: Transient failure in a background worker
- **WHEN** a worker cycle fails because its transaction times out, a lock or query times out, or no database connection is available
- **THEN** its transaction rolls back completely, pending work stays claimable and leased work is recovered after its lease expires, the schedule keeps running, no notification or financial effect is lost, and the failure is logged once at WARN without a stack trace.
