# Agent instructions

These are the persistent instructions given to the AI coding agent (Claude Code) that assisted in building this repository, published as a sanitized extract. The engineering, specification, testing, security and Git rules below are the ones that were enforced. Private operational context is omitted: local note locations, tool settings, phase-by-phase owner authorizations and repository-history notes. How the agent was actually used is summarized in [AI-USAGE.md](AI-USAGE.md).

## Sources and gates
- The IT-TEST-004 assessment document is the requirement source. The OpenSpec change in `openspec/changes/stablecoin-payins` is the canonical behavioral specification. `api/openapi.yaml` is the canonical wire contract.
- Work in phases and stop for explicit human owner review at every phase boundary. Do not generate code before the initial specification is approved.
- Specification first: commit every specification or contract change before or together with its implementation, never after. Never backdate. Behavior found implemented before its specification is specified afterwards and recorded under "Specification provenance" in `design.md`.
- Never invent review, test or validation evidence. Something is VERIFIED only with executable evidence. Record blockers honestly.
- Start every session by reading these instructions, the local progress notes and the active OpenSpec change, and inspect Git before editing.

## Architecture
- Java 21, Spring MVC, PostgreSQL, Flyway and the Gradle Wrapper.
- Generate modules with the official Bancolombia clean-architecture plugin tasks (`generateModel`, `generateUseCase`, `generateEntryPoint`, `generateDrivenAdapter`, `generateHelper`) and never imitate its structure by hand. Keep `validateStructure` passing.
- The model module has no infrastructure dependencies. The usecase module depends only on model.
- Domain and use cases carry no Spring, JPA, HTTP or serialization annotations.
- Wire explicit constructors in app-service configuration.
- JPA belongs only to the persistence adapter. Flyway owns schema evolution.

## Code
- Use English, intention-revealing names, short focused methods, guard clauses, and immutable value objects and records where useful. Apply SOLID, KISS and YAGNI, and justify every abstraction and dependency.
- Use constructor injection only, with private final dependencies. No `@Autowired`, setter or field injection.
- Stateless mappers are final utility classes with static methods. No mapper beans, MapStruct or ModelMapper. Keep API and entity mappers separate.
- Declare explicit local variable types everywhere, including tests. Never use `var`.
- Use meaningful domain exceptions, narrow catches and consistent entry-point errors.
- No redundant comments, commented-out code, unresolved TODO/FIXME or floating-point money.
- Keep cyclomatic complexity at most 10 per operation. Never hide collection mutation inside a boolean validation. Avoid generic validation frameworks, speculative abstractions, and complex streams where simpler imperative code reads better.
- Domain objects own construction invariants and lifecycle behavior. Use cases own orchestration. Add a cross-aggregate service, factory or builder only for a demonstrated need.

## Framework reuse
- Before writing new functionality, check whether Java 21, Spring Boot, existing dependencies or the scaffold already provide it.
- Prefer Jackson, Jakarta Bean Validation, Spring MVC, Spring `RestClient`, Spring transactions, Spring Data JPA or `JdbcTemplate`, Spring scheduling, Actuator and JDK `javax.crypto.Mac`.
- Never hand-write JSON parsers, HTTP clients, serialization, transaction, validation or scheduling mechanisms.
- A genuinely necessary custom component needs a recorded justification of why the alternatives fall short.

## Financial and distributed correctness
- Represent money as `BigInteger` minor units, and as decimal strings at HTTP boundaries.
- The ledger is append-only and the only merchant balance authority. PostgreSQL must also enforce balanced postings, unique settlement and unique reversal.
- Serialize state mutations, expiration and accounting on the pay-in row.
- Commit state, history, accounting and outbox atomically. Never hold a transaction across an external call.
- Keep idempotency persistent at each boundary.
- Use raw-byte HMAC with constant-time comparison. Secrets come only from external configuration.
- Never log personal data, credentials or secrets.
- Bound work, retries, queries and timeouts. Never claim exactly-once HTTP delivery.

## Tests
- Use JUnit 5, Mockito, AssertJ and PostgreSQL Testcontainers.
- Never use `@SpringBootTest`, H2, wildcard Mockito matchers, lenient or deep stubs, mocked domain objects or reflection tests.
- Use exact arguments or captors, real readable fixtures, an injected `Clock` and standalone MockMvc.
- Concurrency tests use independent transactions and connections, latches or barriers, and bounded futures with propagated failures, never `Thread.sleep`.
- Cover distinct behaviors with deterministic business assertions. Never remove meaningful tests to lower counts or inflate counts artificially.

## Validation
- `npm ci --ignore-scripts`, `npm run validate:spec` (strict OpenSpec) and `npm run lint:api`.
- `./gradlew clean build integrationTest validateStructure spotlessCheck jacocoMergedReport`.
- Gate every commit on the command exit code, never on filtered output. Never skip failing tests or weaken quality gates to make a change pass.

## Git and privacy
- Make small, focused Conventional Commits with the owner's configured identity. Never change the identity, rewrite history, push or publish without explicit authorization.
- Add no AI co-author, "generated by" or attribution trailers. AI assistance is disclosed in AI-USAGE.md instead.
- Before each commit, inspect the exact staged paths and content. After each commit, inspect the actual author, committer, message and tree.
- Tracked content is limited to source, tests, build files, migrations, OpenAPI, OpenSpec, infrastructure, the Postman deliverables, README.md, AGENTS.md and AI-USAGE.md. Working notes, prompts, session transcripts, agent memory and tool configuration stay local and are excluded through `.git/info/exclude`.
- Use synthetic data only. No secrets, credentials, real personal data or local absolute paths in tracked files.

## Definition of done
- The acceptance criteria are implemented with readable, architecture-compliant code.
- Financial, security, error and concurrency invariants are protected.
- Compilation, unit, integration, formatting and architecture checks actually pass.
- Bounded performance has been considered.
- Specification and notes are synchronized, and the change is in a focused commit.
