# CLAUDE.md — Server Agent Rules

Liquid Democracy server (`liquid-democracy-server`), Web Programming course project.
Read [PROJECT_CONTEXT.md](PROJECT_CONTEXT.md) for scope and roadmap, and [docs/api-contract.md](docs/api-contract.md) for the API.

## Team Agent Sync Rule (mandatory)

Applies to **every** agent working in this repo, Sagi's and Noa's alike. These files are how the agents stay in sync after `git pull`.

1. **Before coding:** read this whole file, `PROJECT_CONTEXT.md` and `docs/api-contract.md`.
2. **Before finishing any feature branch:** update all three in the same branch, so they are merged together with the code:
   - `CLAUDE.md`: the code map (section 3), and any rule or library that changed
   - `PROJECT_CONTEXT.md`: roadmap status, decisions and AI corrections
   - `docs/api-contract.md`: every endpoint, field, validation rule and error code that changed
3. List only what exists in the code. Correct or remove outdated lines instead of adding contradicting ones.

A feature branch is **not done** until these files match the code.

### Mobile Readiness Rule (mandatory)

At the end of EVERY feature stage (until React Native is implemented), review what changed and append any new React Native backend considerations to [docs/mobile-readiness.md](docs/mobile-readiness.md) — documentation only, do not build physical mobile infrastructure until explicitly instructed.

Main open points today: reCAPTCHA v3 works only on web pages, the session token exists only in an `HttpOnly` cookie, `GET /proposals` has no pages, and live updates need an `EventSource`, which React Native does not have.

## 1. Communication & Workflow

- Talk to the user in **English** (Windows/IDE terminals reverse RTL Hebrew). Code, identifiers, SQL and Git commits are also in **English**.
- All user-facing UI text is in **Hebrew, RTL**.
- One small task at a time. Plan first, explain architectural choices and trade-offs clearly (undergraduate learning project; every member must be able to defend the code), and **wait for approval before large changes**, new dependencies or schema redesigns.
- Never push directly to `main`, force-push, or rewrite Git history. Remind the team to use feature branches with small, clear commits.
- Any change to an endpoint, request/response field or error code **must update `docs/api-contract.md` in the same task**.
- Log significant decisions and AI corrections in the deliverables sections of `PROJECT_CONTEXT.md`.

## 2. Commands

Requires JDK 17+ and a running PostgreSQL. Configure through `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`.

```powershell
.\mvnw.cmd spring-boot:run   # run on http://localhost:8080
.\mvnw.cmd test              # run tests
```

`mvnw clean` deletes `target/classes`: stop a server that runs from the IDE first, or build in a copy of the repo.

## 3. Existing Code Map (`com.college`)

| Class | Role |
| --- | --- |
| `Main` | Entry point; `@EnableScheduling`; `HikariDataSource` bean that calls `Definitions.validateTeam()` and sets the connection schema to `TEAM_NAME` |
| `utils.Definitions` | `TEAM_NAME`, `TEAM_MEMBERS`, `validateTeam()` |
| `utils.DbUtils` | `ApplicationRunner`: creates the schema, verifies it, then calls `createTables()` (currently `users`, `tokens`, `proposals`, `votes`, `proposal_snapshots`, `delegations` and `proposal_vote_resolutions`; later tables are added only in their own phase, see the DB blueprint in `PROJECT_CONTEXT.md`) |
| `utils.ErrorCodes` | All `ERROR_CODE_*` integers; must match `docs/api-contract.md` |
| `config.WebConfig` | The only CORS configuration; the shared `Clock` bean |
| `config.SecurityFilter` | Security headers on every response; rejects bodies over 16 KB or without `Content-Length` |
| `config.JsonErrorValve` | Turns Tomcat's own HTML error page (malformed address) into our JSON |
| `controllers.GeneralController` | `/get-system-info`, `/get-team-members` |
| `controllers.AuthController` | `POST /auth/register`, `/auth/login`, `/auth/logout`; `GET /auth/me`; writes the `session_token` cookie |
| `controllers.ProposalController` | `GET /proposals`, `GET /proposals/{id}`, `POST /proposals`; `PUT` and `DELETE /proposals/{id}/vote`; `GET /proposals/{id}/stream`. A proposal itself has no `PUT`, `PATCH` or `DELETE`, on purpose. Every 400 has a Hebrew `message` |
| `controllers.DelegationController` | `GET`, `PUT` and `DELETE /delegations/me`; `GET /delegations/candidates`; `GET /delegations/stream`. Always the logged-in member: never add a path or parameter that names another one |
| `controllers.MalformedRequestAdvice` | The Hebrew message of a malformed body or address in `/proposals` and `/delegations`. Add a new controller to its list |
| `controllers.GlobalExceptionHandler` | Maps `ApiException` and all other errors to `BasicResponse` with an HTTP status |
| `services.AuthService` | Register, login, logout and `resolveAuthenticatedUser`; hourly deletion of expired tokens |
| `services.ProposalService` | Validates and publishes proposals; filters and counts. Truncates the clock to milliseconds |
| `engine.LiquidTallyEngine`, `engine.LiquidResult` | **The only place that counts votes**: personal votes, chains and every member's path. Pure Java without Spring or SQL, and O(V) loops instead of recursion. The simulation and the 4-member scenario must use it too |
| `engine.DelegationGraphEngine` | Cycle detection with the exact cycle, outgoing chain, incoming power. Also pure Java |
| `services.TallyService` | **The only source of results.** Loads the data, calls the engine for open proposals, and freezes closed ones in `proposal_snapshots` and `proposal_vote_resolutions`, in one transaction. Never ask it for closed proposals inside a transaction |
| `services.DelegationService` | Choose and cancel a delegate. Inside one transaction: `DelegationRepository.lock()`, read, cycle check, `TallyService.freezeClosed`, save. **Any other code that changes delegations must do the same** |
| `services.DelegationViewService` | What a member may see: own state and candidates |
| `services.VoteService` | Vote and cancel. Locks the proposal, then reads the clock, so a vote and the closing cannot cross |
| `services.LiveStreams` | Everything about open SSE connections that both streams share: limit per user, heartbeats, sending threads, cleanup. Never reads the database |
| `services.ProposalStreamService` | Live results, with each viewer's own `myVote`. Once a change is committed, call `publish(proposalId)` after a vote, or `publishAll()` after a delegation change |
| `services.DelegationStreamService` | Live delegations, each viewer's own state. Call `publish()` after a committed delegation change |
| `services.TextCleaner` | Cleans text that other members will see (names, proposals) |
| `services.PasswordPolicy` | The only password rules: strict for registration, minimal for login; must match the client's `src/utils/authValidation.js` |
| `services.CaptchaVerifier`, `GoogleRecaptchaVerifier`, `CaptchaMode` | reCAPTCHA v3 and its modes |
| `services.LoginAttemptService` | In-memory login cooldown per email + IP. `tryStartAttempt` must run before the password check, so parallel guesses are counted |
| `services.IpRateLimiter` | Loose in-memory limit per IP for login, register, new proposals, votes and delegations, and a stricter one per user for the last three (`AUTH_LOGIN_PER_MINUTE`, `AUTH_REGISTER_PER_MINUTE`, `PROPOSALS_PER_IP_PER_MINUTE`, `PROPOSALS_PER_USER_PER_MINUTE`, `VOTES_PER_IP_PER_MINUTE`, `VOTES_PER_USER_PER_MINUTE`, `DELEGATIONS_PER_IP_PER_MINUTE`, `DELEGATIONS_PER_USER_PER_MINUTE`) |
| `services.ClientNetwork` | The address key of every limit: IPv4 as is, IPv6 by its /64 network. Use it for any new limit |
| `repositories.*` | `UserRepository`, `TokenRepository`, `ProposalRepository` (scope `COMMUNITY` only), `VoteRepository` (stores), `TallyRepository` (votes to count, frozen results), `DelegationRepository` (the community, its delegations and their lock) |
| `models.ProposalStatus`, `models.ProposalTopic` | The only status rule in Java (its SQL twin is in `ProposalRepository`; change both) and the only list of topics |
| `models.*`, `requests.*`, `exceptions.ApiException` | Internal records, request bodies, expected failures |
| `responses.*` | `BasicResponse`, `SystemInfoResponse`, `TeamMembersResponse`, `UserResponse`, `UserDto`, `ProposalResponse`, `ProposalListResponse`, `ProposalDto` (never the creator's email), `VoteResponse`, `DelegationResponse`, `CandidateListResponse`, `DelegationCycleResponse`; `TallyEvent` and `DelegationState` are the data of live updates. Emails of other members only in `ContactDto`, `CandidateDto` and `DirectDelegator` |

The Maven `groupId` is `com.ashcollege`, but the Java base package is `com.college`. Use `com.college`.

### Layered architecture (mandatory for new code)

`@RestController` → `Service` → pure `engine` and `Repository/DAO`, called only in that direction.

- **Controller:** thin; HTTP and response mapping only.
- **Service:** business logic, validation, permissions and transactions.
- **Engine:** calculations on data that the service loaded. No Spring, no SQL, no clock.
- **Repository/DAO:** the only layer with SQL. Zero SQL in controllers or services. `DbUtils` keeps schema and table setup.

## 4. Tech Stack & Hard Course Constraints

- Spring Boot 3.5.16, Java 17 language level, PostgreSQL. **`JdbcTemplate` ONLY — no JPA, no Hibernate.** SQL safety rules are in section 5.
- Read `TEAM_NAME` and `TEAM_MEMBERS` from `Definitions.java`; never hard-code them elsewhere. The boilerplate creates the `TEAM_NAME` schema on startup.
- **All** table, constraint and index creation lives in `DbUtils.createTables()`. It must be 100% idempotent (`CREATE TABLE IF NOT EXISTS`, `CREATE INDEX IF NOT EXISTS`, ...) and preserve data across restarts. PostgreSQL has no `ADD CONSTRAINT IF NOT EXISTS`, so define constraints inside `CREATE TABLE` or guard them explicitly.
- **Never touch `public` or any other schema.** Do not schema-qualify names; the connection already uses the team schema.
- Seeding (real demo community, 1,000+ simulated community, isolated 4-member scenario) runs automatically on first start and is strictly idempotent: a restart never duplicates data. New demo/simulation votes can be launched repeatedly without deleting or duplicating existing data.
- Conventions: `@RestController`, `@RequestMapping`, `@PostConstruct`. Every API response inherits from `BasicResponse` and uses standardized `ErrorCodes` (integers; `1` and `2` are already taken).
- **Startup-order trap:** `DbUtils.run()` is an `ApplicationRunner`, so it executes *after* every `@PostConstruct`. On a clean database, a `@PostConstruct` method must not query tables, because they do not exist yet. Seed after `createTables()`. `users.scope` decides which community a member belongs to; `users.dataset` is its older name, kept in agreement by `DbUtils`. Requests and scheduled jobs may also start before the runner finishes, so guard anything that needs the tables.

## 5. Authentication & Security (Lectures #17 & #18)

**SQL injection**
- Parameterize **every** query (`?` or `NamedParameterJdbcTemplate`), including `LIKE`: bind the whole pattern as a value and escape `%` and `_` in user text.
- **Never concatenate user input into SQL.** Dynamic `ORDER BY` or column names must come from a strict hard-coded allowlist; reject anything else.

**Sessions, cookies & CORS**
- **Cookie-based authentication only.** Mobile/Bearer auth is deferred: do NOT add Bearer tokens or React Native code.
- Login is a POST with credentials in the body, never in the URL.
- Auth endpoints live under `/auth/*`. Group the endpoints of a new feature under one resource prefix in the same way.
- **Single source of truth for identity:** every protected endpoint reads the `session_token` cookie as a `Cookie` parameter (Spring URL-decodes a `String` and fails with 500 on bad encoding) and calls `AuthService.resolveAuthenticatedUser(rawCookieToken)`. Never query `tokens` or parse the cookie value anywhere else.
- Server-side `tokens` table (`token_hash`, `user_id`, `expires_at`, `revoked`); only the SHA-256 hash is stored, never the raw token. Reject missing, expired and revoked tokens. Logout has two layers: clear the browser cookie **and** revoke the token in the DB.
- Generate tokens with `java.security.SecureRandom`: at least 32 random bytes, Base64URL or hex encoded. Never `java.util.Random` or predictable values.
- Session cookie: `HttpOnly`, `SameSite=Lax`, `Path=/`, `Max-Age` matching `expires_at`, and `Secure` behind HTTPS. Clear it with the same attributes and `Max-Age=0`.
- CORS: configured once, in `WebConfig`, from `CORS_ALLOWED_ORIGINS`, with `allowCredentials(true)` and explicit origins, **never `*`**. Do not add `@CrossOrigin` to controllers; new request headers or methods are allowed there.
- Passwords: `BCryptPasswordEncoder` from `spring-security-crypto` (do not add the full Spring Security starter), applied to Base64(SHA-256(password)) because BCrypt accepts at most 72 bytes. Go through `AuthService`; never pass raw digest bytes, which may contain null bytes. Never store plain text or a general-purpose hash.

**Access control (IDOR) & HTTP methods**
- Derive the acting user only from the validated session token. **Never trust `userId`, `voterId`, `role`, `weight` or action timestamps from the client**; compute them on the server. The only client-supplied times are a new proposal's requested open/close times, which must be validated.
- Enforce permissions on every action and ownership on every user-scoped resource: notifications, muted topics, vote path, vote cancellation, delegation. Include the owner in the query (`WHERE id = ? AND user_id = ?`).
- Delegates can vote only from their own account.
- State-changing operations use `POST`, `PUT` or `DELETE`, **never `GET`**.

**Validation & information leakage**
- Validate all input on the server before any DB call, even if the client already did: required fields, maximum lengths, email format, date ranges.
- Never expose password hashes, raw SQL errors or stack traces in responses or logs. A global exception handler returns clean `BasicResponse` errors; log a sanitized message and exception type.
- Login failure returns one generic error, never revealing whether the email exists or the password was wrong.
- Never commit secrets and never log passwords or tokens. DB credentials come from environment variables.
- **Privacy:** voter names next to vote choices may ONLY be shown for simulated users in simulation mode. Never leak a real user's private choice through responses, errors, logs or live updates. The one exception: `myVote.path` shows its owner the choice of the member who decides their vote, and never the choice of a `BYPASSED` member. Emails never appear in paths, cycles, votes, proposals or logs.

**Bot & brute-force protection (`/register`, `/login`)**
- Layered defense, in this order: input validation → rate limit → CAPTCHA → credentials query.
- **Never trust a client flag** such as `passed=true`. When reCAPTCHA is active, the client sends a one-time `captchaToken`, and the server verifies it with the provider **before querying the DB for credentials**. A missing, invalid, expired or reused token is rejected; if the provider is unreachable, reject rather than skip the check.
- `RECAPTCHA_MODE`: `auto` (default) is active when `RECAPTCHA_SECRET_KEY` is set. Without a key it logs a startup warning and skips Google, so a clean copy works for grading. `strict` always verifies and rejects without a key; use it for any public deployment. `disabled` is for tests. Never add another way to skip verification.
- Keep verification behind an interface (e.g. `CaptchaVerifier`). Keys come only from environment variables or ignored local config, never from code or Git.
- Behind a reverse proxy, limits work only with a trusted proxy configured; see "Public deployment checklist" in `PROJECT_CONTEXT.md`. Never read `X-Forwarded-For` in code.
- Tests use `recaptcha.mode=disabled` from the test profile (`application-test.properties`, no real keys) or a mocked `CaptchaVerifier`. Never use `disabled` in a normal run.
- Apply a short, automatically expiring cooldown after repeated failed logins, keyed by account and IP together, with only a looser limit per IP. Never permanently lock out a shared IP. The response must not reveal whether the account exists.

**Transactions & race conditions**
- Use `@Transactional` on service methods **together with** DB constraints (`UNIQUE`, `FOREIGN KEY`, `CHECK`). At minimum: one vote per member per proposal, one delegate per member, no self-delegation.
- Constraints cannot detect multi-member cycles, and two simultaneous changes can each look valid. Take a per-dataset lock before the cycle check, and hold it until commit (`DelegationRepository.lock()`, a PostgreSQL advisory lock).
- Lock wherever votes, delegation changes and closing can race. Map constraint violations to a clean error code.

## 6. Core Domain Rules

**Proposals**
- The server clock is the sole source of truth for status (Scheduled / Open / Closed). Open means `opensAt <= now < closesAt`.
- Open/close timestamps cannot be modified after publication, and nobody can close a proposal manually.
- Use one injectable `java.time.Clock` for all time decisions, so boundaries are testable.

**Delegation & voting**
- One general delegate per member; chains resolve transitively.
- A personal vote overrides delegation for that proposal only. Cancelling it reverts to the active delegate.
- Reject self-delegation and cycles with a clear explanation, preserving the previous delegate.

**Eligibility & dataset isolation**
- Every registered member of a community is eligible for all of that community's proposals.
- The three datasets (real, 1,000+ simulation, 4-member scenario) are strictly isolated. Votes and delegations never cross dataset boundaries; the server rejects any attempt.

**Counting & closing**
- Count each eligible member at most once. A chain with no personal vote at its end is uncounted.
- Freeze final results at close. Later delegation changes never alter closed outcomes, later vote changes are rejected, and results survive restarts.
- Freezing must reflect the state *at `closesAt`*, not when a scheduled job happens to run. This holds without a job, also after the server was down: votes are refused from `closesAt`, only members who registered before it are eligible (`users.created_at` comes from the server clock), and every delegation change first finalizes all proposals past their close time, in the same transaction and under the same lock.

**Simulation**
- **Single source of truth:** one delegation, counting and closing engine serves real votes, the 1,000+ simulation and the 4-member scenario. Never duplicate counting logic.
- Simulation data is strictly isolated from real community votes and from the 4-member scenario.

## 7. Mandatory Automated Tests (`spring-boot-starter-test`)

1. **Full 4-member scenario** — Danny, Noa, Omer, Yael; "הוספת הסעה לקמפוס"; only these 4 are eligible. Follow the exact setup and actions in `PROJECT_CONTEXT.md` (section 4). Cycle rejection; step-by-step counts `0/1/3 -> 3/1/0 -> 1/3/0 -> 2/2/0 -> 1/3/0` (for/against/uncounted); auto-close; post-close undelegation succeeds; post-close vote change is rejected; the final 1-for/3-against persists after a server restart.
2. **Cycle prevention and self-delegation prevention.**
3. **Impersonation** — acting on behalf of another user is rejected.
4. **Concurrency** — two simultaneous vote requests from the same user cause no double count or race condition.
5. **Time boundaries by server clock** — before open (rejected), exact open moment (allowed), exact close moment (rejected).

Never weaken or skip a test to make it pass. Report failures with their real output. Tests must not alter demo data: `SecurityTestBase` removes every snapshot that a test's moved clock created.

## 8. Quality Tooling

- Use `context7` for current Spring Boot 3.5 / `JdbcTemplate` docs when needed.
- Run `code-review` and `security-guidance` checks before finalizing a feature.
- A feature is done when its tests pass, a restart neither loses nor duplicates data, and the API contract is current.
