# PROJECT_CONTEXT.md — Liquid Democracy

Shared single source of truth for the **server and client**. Agent rules live in [CLAUDE.md](CLAUDE.md); endpoint details live in [docs/api-contract.md](docs/api-contract.md).

This file is kept only in the server repo. The client repo should link to it rather than hold a copy.

## 1. Team & Repositories

| Item | Value |
| --- | --- |
| `TEAM_NAME` | `sagi_noa_team` |
| `TEAM_MEMBERS` | Sagi Raz, Noa Attali |
| Server repo | `liquid-democracy-server` — Spring Boot 3.5.16, Java 17, PostgreSQL, `JdbcTemplate` |
| Client repo | `liquid-democracy-client` — React 19, Vite 8, Axios, JavaScript |
| Local URLs | Server `http://localhost:8080`, client `http://localhost:5173` |

Source for the team values: `src/main/java/com/college/utils/Definitions.java`. If they differ, the Java file wins.

## 2. Community Profile — AirFlow

**AirFlow** היא חברת תעופה ישראלית בדיונית עם כ־1,200 עובדים: צוותי אוויר, צוותי קרקע, תחזוקה ומטה. Demo emails use `@airflow.co.il`; they are fictional and must never receive real mail.

**Why it fits:** flight crews and shift workers naturally rely on delegation while away, and step in to vote personally on issues that matter to them.

**Proposal topics:** משמרות ומנוחה · בטיחות וציוד · מטה ומשרדים · רווחה והטבות · הכשרות

### Three separate datasets

| # | Dataset | Purpose | Isolation rule |
| --- | --- | --- | --- |
| 1 | AirFlow real community | Normal login, proposals, delegation, voting | Vote choices are private |
| 2 | AirFlow simulated community (1,000+) | Live board and large-scale simulation | Never counted in real votes; names may appear beside choices in simulation mode only |
| 3 | 4-member course scenario | דני, נועה, עומר, יעל — "הוספת הסעה לקמפוס" | Only these 4 are eligible |

Every registered member of a community is eligible for all of its proposals. Votes and delegations never cross dataset boundaries. All three datasets use the same engine. Seeding is automatic and idempotent. The "~1,200 employees" figure is background story, not the size of dataset 1.

## 3. Planned Extensions — 18 points (threshold: 18)

Finalized split. Each extension requires a **full demo scenario and an edge case**.

| # | Extension | Owner | Pts | Scope | Status |
| --- | --- | --- | --- | --- | --- |
| 1 | Mobile App / אפליקציית מובייל | Sagi | 6 | React Native client | **DEFERRED** until React Native is taught; do not build yet |
| 2 | My Vote Path / המסלול של הקול שלי | Sagi | 2 | Visual delegation chain showing where the vote flowed and why it stops if an intermediate delegate votes personally. Privacy rules below | Planned |
| 3 | Personal Notification Hub / מרכז עדכונים אישי | Sagi | 3 | Updates grouped by topic, duplicate updates merged, topic muting | Planned |
| 4 | Influence Pyramid / פירמידת ההשפעה | Noa | 3 | Ranks delegates by the number of voters they represent, excluding their own vote | Planned |
| 5 | Voting Power Concentration / ריכוז כוח ההצבעה | Noa | 2 | Share of the votes held by the top 3 delegates, across proposals | Planned |
| 6 | Personal Onboarding / הדרכה אישית למשתמש חדש | Noa | 2 | Interactive practice: pick a delegate, predict the outcome, then vote directly and get an explanation | Planned |

**Totals:** Sagi 11 + Noa 7 = **18**.

**Scoring risk:** there is no margin. All six extensions, including the deferred mobile app, must be completed in full to reach the threshold.

**Out of scope:** only these six extensions are built. Uncounted Vote Alert and Saved Search were removed; do not implement them.

### Suggested demo and edge case

| Extension | Demo scenario | Edge case |
| --- | --- | --- |
| Mobile App | To be defined in the mobile phase | To be defined in the mobile phase |
| My Vote Path | A → B → C, C votes, A sees the full path | B votes personally, so A's path now stops at B, with an explanation |
| Personal Onboarding | New user completes every step | Wrong guess gets an explanation; the tutorial never affects real votes |
| Influence Pyramid | Several chains lead to different delegates, ranked by represented voters | A represented member votes personally, so the delegate's number drops; the delegate's own vote is never counted |
| Voting Power Concentration | The top 3 delegates' share is shown across several proposals | Fewer than 3 delegates, or no counted votes at all (no division by zero) |
| Personal Notification Hub | Several updates grouped under one topic | The same event fires twice but appears once; a muted topic stays silent |

### My Vote Path privacy

- In real community proposals, users see **only their own chain**, identified from their token.
- The path shows member names in order, each step's status (delegated / voted / not voted yet) and where it stops.
- It never exposes a delegate's For/Against direction. Only the user's **own personal vote** shows For/Against. If a delegate's vote decides the outcome, the user sees that their vote was counted, but not in which direction.
- Names alongside For/Against choices are limited to simulation mode.

## 4. Incremental Build Roadmap

Each phase ends with passing tests, an updated API contract and a restart check.

- [ ] **Phase 0 — Prerequisite:** valid `TEAM_NAME` (set to `sagi_noa_team`); server starts; both boilerplate requests work from the client
- [ ] **Phase 1 — Auth:** register, login, logout, current user, tokens table, password hashing, CORS with credentials
  - [x] **1A — Server:** implemented and verified by automated tests against PostgreSQL 18; merged in PR #2. A successful check against the real Google reCAPTCHA service is still untested, because it needs real keys
  - [ ] **1B — Client:** register and login screens, reCAPTCHA token, `withCredentials: true`
- [ ] **Phase 2 — Core Proposals & Voting:** create, list, server-clock states, personal vote and cancellation
- [ ] **Phase 3 — Delegation & Counting Engine:** general delegate, transitive chains, cycle rejection, freeze at close
- [ ] **Phase 4 — Live Board & 1,000+ Simulation:** seeding, live updates, late-joiner sync, repeatable launches
- [ ] **Phase 5 — 4-Member Test & Mandatory Tests:** isolated scenario and all five mandatory test groups
- [ ] **Phase 6 — Web Extensions:** extensions 2–6 in section 3
- [ ] **Phase 7 — Clean-Schema Verification:** first run on an empty schema, then restart without loss or duplication
- [ ] **Phase 8 — Future Mobile Phase:** React Native and its auth method, only after it is taught

### Notes for the Auth phase

- **Startup order:** `@PostConstruct` runs before `DbUtils.createTables()`, so it must not query tables. Seed users after `createTables()`.
- **CORS:** configured in `WebConfig` for `CORS_ALLOWED_ORIGINS`, with credentials. The client must still set `withCredentials: true` in Axios (1B).
- **Password hashing:** `BCryptPasswordEncoder` from `spring-security-crypto` only, without the full Spring Security starter.
- **Password policy** (same on server and client): 8–128 printable ASCII characters without spaces, at least 1 uppercase `A-Z` and at least 1 special character; no Hebrew. Enforced by `PasswordPolicy` on the server and `src/utils/authValidation.js` on the client. Login does not repeat it. Details: [docs/api-contract.md](docs/api-contract.md), section 4.
- **Protected endpoints:** identify the user only through `AuthService.resolveAuthenticatedUser(rawCookieToken)`.
- **reCAPTCHA modes** (`RECAPTCHA_MODE`): `auto` (default) verifies fully when `RECAPTCHA_SECRET_KEY` is set, and otherwise logs a startup warning and skips Google, so a clean copy works for grading. `strict` always verifies and rejects everything without a key. `disabled` is for tests.
- **Running tests:** `AuthFlowIntegrationTest`, `AuthE2ETest` and the attack tests in `com.college.security` (real HTTP) need PostgreSQL through `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`. They create only `@auth-test.invalid` users and delete them after each test.

Write the tests for each rule in the phase that introduces it; Phase 5 completes and verifies the full set.

### DB master blueprint

Documentation only: a table is added to `DbUtils.createTables()` **in its own phase, not earlier**. Names carry no schema prefix. All times are `TIMESTAMPTZ`; every `*_id` that points to a row is a foreign key.

**Phase 1 — implemented**

| Table | Columns and constraints |
| --- | --- |
| `users` | `id`, `email` UNIQUE, `password_hash`, `full_name`, `department`, `dataset` CHECK IN (`REAL`, `SIMULATION`, `TEST_4`) and indexed, `created_at`. No `role`: every member can publish proposals |
| `tokens` | `id`, `token_hash` UNIQUE, `user_id` (cascade delete), `expires_at`, `revoked`, `created_at` |

**Phase 2 — proposals and votes**

| Table | Columns and constraints |
| --- | --- |
| `proposals` | `id`, `title`, `description`, `topic` NOT NULL, `created_by`, `dataset`, `is_simulation`, `opens_at`, `closes_at`, `status`; CHECK (`closes_at > opens_at`). Times are immutable after publication. See the open questions on `status` and `is_simulation` |
| `votes` | `id`, `proposal_id`, `user_id`, `choice` CHECK IN (`FOR`, `AGAINST`), `updated_at`; UNIQUE (`proposal_id`, `user_id`). Cancelling is a hard `DELETE`, so delegation resumes immediately |

**Phase 3 — delegation and frozen results**

| Table | Columns and constraints |
| --- | --- |
| `delegations` | General delegate only: `id`, `delegator_id` UNIQUE, `delegate_id`, `updated_at`; CHECK (`delegator_id <> delegate_id`). Cycles are checked in the service, under a lock |
| `proposal_snapshots` | `proposal_id` PK/FK, `for_votes`, `against_votes`, `direct_votes`, `delegated_votes`, `uncounted_votes`, `total_eligible`, `winner`, `closed_at` |
| `proposal_snapshot_votes` | `proposal_id`, `user_id`, `vote_source`, `effective_choice`, `direct_delegate_id`, `terminal_voter_id`, `chain_path` (JSON array), `chain_depth` |

`proposal_snapshot_votes` freezes the full chain and representation at close, so My Vote Path, Influence Pyramid and Voting Power Concentration stay accurate afterwards. **Privacy:** for a delegated vote, `effective_choice` is the delegate's direction. Never return it for real proposals; see "My Vote Path privacy".

**Phase 4 — simulation**

| Table | Columns and constraints |
| --- | --- |
| `simulation_events` | Persisted, ordered event log per simulation proposal, so late joiners and restarts get the full chronological feed. Columns are defined in Phase 4 |

**Phase 6 — extensions**

| Table | Columns and constraints |
| --- | --- |
| `notifications` | `id`, `user_id`, `proposal_id`, `topic`, `type`, `dedup_key`, `message`, `is_read`, `created_at`; UNIQUE (`user_id`, `dedup_key`) |
| `notification_mutes` | `id`, `user_id`, `topic`, `created_at`; UNIQUE (`user_id`, `topic`) |
| Onboarding progress | Defined by Noa with Personal Onboarding |

### 4-member scenario reference

Isolated to Danny, Noa, Omer and Yael. Proposal: "הוספת הסעה לקמפוס".

**Setup:** Noa → Omer and Omer → Yael. Danny and Yael have no delegate. Yael → Noa must be rejected as a cycle, leaving Yael without a delegate.

| # | Action | For | Against | Uncounted | Why |
| --- | --- | --- | --- | --- | --- |
| 1 | Danny votes Against | 0 | 1 | 3 | Nobody in the Noa → Omer → Yael chain has voted |
| 2 | Yael votes For | 3 | 1 | 0 | Yael's vote also carries Omer and Noa |
| 3 | Omer votes Against | 1 | 3 | 0 | Omer's personal vote overrides delegation and carries Noa |
| 4 | Noa votes For | 2 | 2 | 0 | Noa's personal vote overrides delegation |
| 5 | Noa cancels the personal vote | 1 | 3 | 0 | Noa reverts to Omer |

**At close time:**
1. The proposal closes automatically.
2. Noa removes the delegation to Omer: succeeds, and the closed result does not change.
3. Yael tries to change their vote: rejected.
4. The final result remains **1 For / 3 Against**, including after a server restart.

**Repeat runs:** a dedicated action starts a new 4-member demo proposal. In one transaction it:
1. Finalizes any 4-member proposal already past its close time.
2. Restores only the initial delegations of this dataset: Noa → Omer and Omer → Yael; Danny and Yael have no delegate.
3. Creates a new open proposal.

It never deletes closed proposals or duplicates the 4 users. Earlier results stay intact because closed proposals store a frozen snapshot.

### Open questions

- [x] Can a delegation chain pass through an ineligible member? **No such case exists:** every registered member of a community is eligible, and delegations never cross dataset boundaries.
- [x] How does a repeated 4-member run start cleanly? **A dedicated action** restores the initial delegations and creates a new open proposal; see "Repeat runs" above.
- [ ] What happens if a new 4-member run is requested while an earlier one is still open? Restoring delegations would change the open run's counts. Suggested: reject the request until it closes.
- [x] What may real users see in My Vote Path? **Their own chain only**, with names and step statuses but no delegate's direction; see section 3.
- [ ] `proposals.status` in the blueprint: is it only a "finalized" marker? Open/Scheduled/Closed must be computed from the server clock, because a stored value is wrong between `closes_at` and the next job run. Decide in Phase 2.
- [ ] `proposals.is_simulation` repeats what `dataset = 'SIMULATION'` already says and the two could disagree. Keep both only if they mean different things. Decide in Phase 2.

## 5. Grading Deliverables Log

### 5.1 End-to-End Vote Flow Diagram (Client → Server → DB)

_Planned flow. Replace with real component, method and table names once implemented._

```mermaid
sequenceDiagram
    actor User
    participant Client as React Client
    participant Server as Spring Boot Server
    participant DB as PostgreSQL
    User->>Client: Choose for / against
    Client->>Server: Vote request + session cookie
    Server->>DB: Look up token
    DB-->>Server: User, expiry, revoked
    Server->>Server: Validate input, eligibility and server time
    Server->>DB: Save vote (transaction, one per member)
    Server->>DB: Read votes and delegations
    Server->>Server: Resolve chains and count
    Server-->>Client: BasicResponse + payload
    Client-->>User: Updated status
```

### 5.2 Architectural Decisions Log

| Date | Decision | Alternatives | Trade-offs / why | Status |
| --- | --- | --- | --- | --- |
| — | `JdbcTemplate` only | JPA / Hibernate | Course constraint; explicit SQL, more manual mapping | Fixed |
| 2026-12-30 | Cookie session with server-side tokens table; only a SHA-256 hash of the token is stored | Stateless JWT, Bearer token | Real revocation on logout, and a DB leak exposes no usable sessions, at the cost of a DB lookup per request | Implemented |
| 2026-12-30 | `spring-security-crypto` only | Full Spring Security starter | The auth flow stays explicit and explainable; we are responsible for the checks ourselves | Implemented |
| 2026-12-30 | SHA-256 + Base64 before BCrypt | BCrypt directly; shorter password limit | BCrypt accepts at most 72 bytes, while the policy allows 128 characters. Every allowed password (up to 128 characters) now counts in full | Implemented |
| 2026-12-30 | Strong password policy: printable ASCII only, 8–128, with an uppercase letter and a special character | Length only (8–128, Hebrew allowed) | Prevents passwords typed by mistake with a Hebrew keyboard and very simple ones, at the cost of rejecting Hebrew passphrases. An account created earlier with a Hebrew password can no longer log in | Implemented |
| 2026-12-30 | `recaptcha.mode=auto`: full verification with a key, logged fallback without one | Always fail closed (`strict`); committing a key | Grading runs a clean copy without keys, and secrets must not be in Git. The cost: a deployment that forgets the key has no bot protection, only the login cooldown, so public deployments must use `strict` | Implemented |
| 2026-12-30 | Login cooldown in memory, per email + IP | DB table, per-IP lock | Simple and does not lock out shared IPs; resets on restart, works for one server instance | Implemented |
| 2026-12-31 | Count a login attempt before checking the password, not after | Check the cooldown first and record failures afterwards | An attack test showed that 30 simultaneous guesses all passed the 5-attempt limit, because none was counted before BCrypt finished | Implemented |
| 2026-12-31 | Loose limit per IP: 60 logins and 30 registrations a minute | None; a strict limit | Stops password spraying and mass registration, while a shared office or classroom address still works. In memory, like the cooldown | Implemented |
| 2026-12-31 | A new login revokes the session it replaces in the same browser | Leave it valid until it expires | A replaced cookie could otherwise be reused for up to 24 hours; other devices stay logged in | Implemented |
| 2026-12-31 | Reject bodies over 16 KB before reading them | Tomcat's default | Tomcat limits only form bodies, so a huge JSON body could fill the memory | Implemented |
| — | Freeze results at close | Recalculate on every read | Later delegation changes cannot alter outcomes; requires careful close handling | Planned |
| | | | | |

### 5.3 AI Agent Critique Log

Record real events only, including cases where the AI was wrong.

| Date | Task | What the AI proposed | How we verified it | What we changed and why |
| --- | --- | --- | --- | --- |
| 2026-12-31 | Auth endpoints | Read the session cookie as `@CookieValue String` | Test plan case BE-18 sent `%u0041` and got an error 500 | Read it as a `Cookie`, which is not URL-decoded, so junk is simply an invalid token (401) |
| 2026-12-31 | Email validation | A server pattern looser than the client's | Test plan case BE-09 registered `test..1@a.com` | Use the client's rule on the server too |
| | | | | |

## 6. Installed Tooling Summary

| Tool | Where | Use |
| --- | --- | --- |
| `frontend-design` | Client | UI design guidance |
| `playwright` MCP | Client | Browser checks of user flows |
| `context7` | Both | Current library documentation |
| `code-review` | Both | Review before finalizing a feature |
| `security-guidance` | Both | Security checks, especially auth and voting |

Tooling is configured per machine and is not committed (`.mcp.json` and `.claude/settings.local.json` are ignored by the server repo), so each team member installs it separately.
