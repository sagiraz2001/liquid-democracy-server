# CLAUDE.md — Server Agent Rules

Liquid Democracy server (`liquid-democracy-server`), Web Programming course project.
Read [PROJECT_CONTEXT.md](PROJECT_CONTEXT.md) for scope and roadmap, and [docs/api-contract.md](docs/api-contract.md) for the API.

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

## 3. Existing Code Map (`com.college`)

| Class | Role |
| --- | --- |
| `Main` | Entry point; `@EnableScheduling`; `HikariDataSource` bean that calls `Definitions.validateTeam()` and sets the connection schema to `TEAM_NAME` |
| `utils.Definitions` | `TEAM_NAME`, `TEAM_MEMBERS`, `validateTeam()` |
| `utils.DbUtils` | `ApplicationRunner`: creates the schema, verifies it, then calls `createTables()` (currently empty). SQL queries are centralized here |
| `controllers.GeneralController` | `/get-system-info`, `/get-team-members` |
| `responses.*` | `BasicResponse`, `SystemInfoResponse`, `TeamMembersResponse` |

The Maven `groupId` is `com.ashcollege`, but the Java base package is `com.college`. Use `com.college`.

## 4. Tech Stack & Hard Course Constraints

- Spring Boot 3.5.16, Java 17 language level, PostgreSQL. **`JdbcTemplate` ONLY — no JPA, no Hibernate.** Always use `?` parameters; never concatenate user input into SQL.
- Read `TEAM_NAME` and `TEAM_MEMBERS` from `Definitions.java`; never hard-code them elsewhere. The boilerplate creates the `TEAM_NAME` schema on startup.
- **All** table, constraint and index creation lives in `DbUtils.createTables()`. It must be 100% idempotent (`CREATE TABLE IF NOT EXISTS`, `CREATE INDEX IF NOT EXISTS`, ...) and preserve data across restarts. PostgreSQL has no `ADD CONSTRAINT IF NOT EXISTS`, so define constraints inside `CREATE TABLE` or guard them explicitly.
- **Never touch `public` or any other schema.** Do not schema-qualify names; the connection already uses the team schema.
- Seeding (real demo community, 1,000+ simulated community, isolated 4-member scenario) runs automatically on first start and is strictly idempotent: a restart never duplicates data. New demo/simulation votes can be launched repeatedly without deleting or duplicating existing data.
- Conventions: `@RestController`, `@RequestMapping`, `@PostConstruct`. Every API response inherits from `BasicResponse` and uses standardized `ErrorCodes` (integers; `1` and `2` are already taken).
- **Startup-order trap:** `DbUtils.run()` is an `ApplicationRunner`, so it executes *after* every `@PostConstruct`. On a clean database, a `@PostConstruct` method must not query tables, because they do not exist yet. Seed after `createTables()`. Requests and scheduled jobs may also start before the runner finishes, so guard anything that needs the tables.

## 5. Authentication & Security (Lectures #17 & #18)

- **Cookie-based authentication only.** Mobile/Bearer auth is deferred: do NOT add Bearer tokens or React Native code.
- Login is a POST with credentials in the body, never in the URL.
- Server-side tokens table (`token`, `user_id`, `expires_at`, `revoked`). Reject missing, expired and revoked tokens. Logout has two layers: clear the browser cookie **and** revoke the token in the DB.
- Generate tokens with a secure random source. Set the cookie `HttpOnly`, with explicit `SameSite` and `Path`, and `Secure` when served over HTTPS.
- Use dedicated password hashing (e.g. BCrypt), never plain text or a general-purpose hash. No BCrypt library is in `pom.xml` yet; propose the dependency and get approval.
- Never commit secrets and never log passwords or tokens. DB credentials come from environment variables.
- Always validate all input on the server before touching the DB, even if the client already validated it.
- Always identify the user from the token, never from a client-supplied user ID. Enforce permissions on every action. Compute vote weights server-side; ignore any client-supplied weight. Delegates can vote only from their own account.
- **Privacy:** voter names next to vote choices may ONLY be shown for simulated users in simulation mode. Never leak a real user's private choice through responses, errors, logs, live updates or the vote path.
- Cookies need CORS credentials with an explicit origin. The current `@CrossOrigin(origins = "http://localhost:5173")` does not allow credentials; add this in the Auth phase and never use a wildcard origin.

## 6. Core Domain Rules

**Proposals**
- States Scheduled / Open / Closed are governed strictly by the server clock. Open means `opensAt <= now < closesAt`.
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
- Freezing must reflect the state *at `closesAt`*, not when a scheduled job happens to run. Before applying any delegation change, finalize every proposal already past its close time, in the same transaction. On startup, finalize overdue proposals before accepting changes.
- Enforce one vote per member per proposal with a DB unique constraint. Use transactions and locking where votes, delegation changes and closing can race.

**Simulation**
- Uses the exact same voting, delegation, counting and closing engine as real votes. No parallel implementation.
- Simulation data is strictly isolated from real community votes and from the 4-member scenario.

## 7. Mandatory Automated Tests (`spring-boot-starter-test`)

1. **Full 4-member scenario** — Danny, Noa, Omer, Yael; "הוספת הסעה לקמפוס"; only these 4 are eligible. Follow the exact setup and actions in `PROJECT_CONTEXT.md` (section 4). Cycle rejection; step-by-step counts `0/1/3 -> 3/1/0 -> 1/3/0 -> 2/2/0 -> 1/3/0` (for/against/uncounted); auto-close; post-close undelegation succeeds; post-close vote change is rejected; the final 1-for/3-against persists after a server restart.
2. **Cycle prevention and self-delegation prevention.**
3. **Impersonation** — acting on behalf of another user is rejected.
4. **Concurrency** — two simultaneous vote requests from the same user cause no double count or race condition.
5. **Time boundaries by server clock** — before open (rejected), exact open moment (allowed), exact close moment (rejected).

Never weaken or skip a test to make it pass. Report failures with their real output. Tests must not alter demo data.

## 8. Quality Tooling

- Use `context7` for current Spring Boot 3.5 / `JdbcTemplate` docs when needed.
- Run `code-review` and `security-guidance` checks before finalizing a feature.
- A feature is done when its tests pass, a restart neither loses nor duplicates data, and the API contract is current.
