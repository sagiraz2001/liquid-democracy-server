# PROJECT_CONTEXT.md — Liquid Democracy

Shared single source of truth for the **server and client**. Agent rules live in [CLAUDE.md](CLAUDE.md); endpoint details live in [docs/api-contract.md](docs/api-contract.md); React Native considerations live in [docs/mobile-readiness.md](docs/mobile-readiness.md).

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

**Proposal topics** (`ProposalTopic`): תנאי עבודה ושכר · רווחה ואירועי חברה · תפעול וטיסות · בטיחות ונהלים · טכנולוגיה ומערכות · כללי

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
| 2 | My Vote Path / המסלול של הקול שלי | Sagi | 2 | Visual delegation chain showing where the vote flowed and why it stops if an intermediate delegate votes personally. Privacy rules below | Server and client done (`myVote.path`, `VotePathDiagram`), waiting for manual testing |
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

Decided on 2027-01-01. It replaces the earlier rule, which hid the delegate's choice completely.

- Users see **only their own path**, identified from their session.
- It shows member names and departments in order, each step's role, and where and why it stops. Never an email.
- **The member who decides the user's vote is shown with their choice**, because users should know how their own vote counts. A member who delegates therefore learns how the deciding member voted, and the client should say so when somebody becomes a delegate.
- The choice of a skipped member (`BYPASSED`) is never returned, even if they voted.
- Somebody outside the chain sees only totals. In a very small community, totals alone can reveal a choice.

## 4. Incremental Build Roadmap

Each phase ends with passing tests, an updated API contract and a restart check.

- [ ] **Phase 0 — Prerequisite:** valid `TEAM_NAME` (set to `sagi_noa_team`); server starts; both boilerplate requests work from the client
- [ ] **Phase 1 — Auth:** register, login, logout, current user, tokens table, password hashing, CORS with credentials
  - [x] **1A — Server:** implemented and verified by automated tests against PostgreSQL 18; merged in PR #2. A successful check against the real Google reCAPTCHA service is still untested, because it needs real keys
  - [x] **1B — Client:** register and login screens, reCAPTCHA token, `withCredentials: true`
- [ ] **Phase 2 — Core Proposals & Voting:** create, list, server-clock states, personal vote and cancellation
  - [x] **2A — Proposals, server:** publish, list with filters and counts, view one; implemented and tested; merged in PR #6
  - [x] **2B — Proposals, client:** dashboard, proposal page and publishing form
  - [x] **2C — Voting and live results, server (Stage 3):** personal vote, change and cancellation, frozen final results, live updates; implemented, tested and checked manually; merged in PR #7
  - [x] **2D — Voting, client:** voting buttons, result bar and live updates
- [ ] **Phase 3 — Delegation & Counting Engine**
  - [x] **3A — Server (Stage 4):** one general delegate, transitive chains, cycle rejection with the exact cycle, frozen personal votes and paths, live delegations; implemented and tested on `feat/delegations`, waiting for manual testing
  - [x] **3B — Client (Stage 4):** the delegation page (choosing a delegate, cycle warnings, live incoming delegations), the vote path, direct and delegated votes in the results; implemented and tested on the client's `feat/delegations`, waiting for manual testing
- [ ] **Phase 4 — Live Board & 1,000+ Simulation:** seeding, repeatable launches. Live updates and late-joiner sync already exist for real votes
- [ ] **Phase 5 — 4-Member Test & Mandatory Tests:** isolated scenario and all five mandatory test groups
- [ ] **Phase 6 — Web Extensions:** extensions 2–6 in section 3
- [ ] **Phase 7 — Clean-Schema Verification:** first run on an empty schema, then restart without loss or duplication
- [ ] **Phase 8 — Future Mobile Phase:** React Native and its auth method, only after it is taught. What the server will need is collected in [docs/mobile-readiness.md](docs/mobile-readiness.md)

### Notes for the Auth phase

- **Startup order:** `@PostConstruct` runs before `DbUtils.createTables()`, so it must not query tables. Seed users after `createTables()`.
- **CORS:** configured in `WebConfig` for `CORS_ALLOWED_ORIGINS`, with credentials. The client must still set `withCredentials: true` in Axios (1B).
- **Password hashing:** `BCryptPasswordEncoder` from `spring-security-crypto` only, without the full Spring Security starter.
- **Password policy** (same on server and client): 8–128 printable ASCII characters without spaces, at least 1 uppercase `A-Z` and at least 1 special character; no Hebrew. Enforced by `PasswordPolicy` on the server and `src/utils/authValidation.js` on the client. Login does not repeat it. Details: [docs/api-contract.md](docs/api-contract.md), section 4.
- **Protected endpoints:** identify the user only through `AuthService.resolveAuthenticatedUser(rawCookieToken)`.
- **reCAPTCHA modes** (`RECAPTCHA_MODE`): `auto` (default) verifies fully when `RECAPTCHA_SECRET_KEY` is set, and otherwise logs a startup warning and skips Google, so a clean copy works for grading. `strict` always verifies and rejects everything without a key. `disabled` is for tests.
- **Running tests:** `AuthFlowIntegrationTest`, `AuthE2ETest` and the tests in `com.college.security` (real HTTP, including `Proposal*Test`) need PostgreSQL through `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`. They create only `@auth-test.invalid` users and delete them, with their proposals, after each test.

Write the tests for each rule in the phase that introduces it; Phase 5 completes and verifies the full set.

### Public deployment checklist

The defaults are for `localhost`. Before the server is reachable from the internet:

1. **HTTPS**, with `AUTH_COOKIE_SECURE=true`.
2. **`RECAPTCHA_MODE=strict`** with real keys.
3. **`CORS_ALLOWED_ORIGINS`** set to the real client address.
4. **Trusted proxy, if there is one** (Nginx, a cloud load balancer, and so on). The server counts limits by the address that connects to it and ignores `X-Forwarded-For`, because any client can forge it. Behind a proxy, that address is the proxy's for everyone: all users would share 60 logins a minute, and one attacker could block them all.
   - Set `SERVER_FORWARD_HEADERS_STRATEGY=native`, and `SERVER_TOMCAT_REMOTEIP_INTERNAL_PROXIES` to a regular expression that matches **only** the proxy's address. Its default trusts every private address.
   - The proxy must be the only way to reach the server, and it must set `X-Forwarded-For` itself.
   - Live results are long responses: the proxy must not buffer them (Nginx follows the `X-Accel-Buffering: no` header) and must allow at least 60 seconds without data.
   - Check it: log in from two networks and confirm that each has its own limit, and that a forged `X-Forwarded-For` does not avoid the limit.
   - This has not been tested in this project, because there is no public deployment yet.
5. **One server instance.** Rate limits are in memory, so several instances would each count separately. Live updates also reach only viewers who are connected to the instance that stored the vote.

### DB master blueprint

Documentation only: a table is added to `DbUtils.createTables()` **in its own phase, not earlier**. Names carry no schema prefix. All times are `TIMESTAMPTZ`; every `*_id` that points to a row is a foreign key.

**Phase 1 — implemented**

| Table | Columns and constraints |
| --- | --- |
| `users` | `id`, `email` UNIQUE, `password_hash`, `full_name`, `department`, `dataset` CHECK IN (`REAL`, `SIMULATION`, `TEST_4`) and indexed, `scope` CHECK IN (`COMMUNITY`, `SIMULATION`, `DEMO_FOUR`), `created_at`. No `role`: every member can publish proposals |
| `tokens` | `id`, `token_hash` UNIQUE, `user_id` (cascade delete), `expires_at`, `revoked`, `created_at` |

**Phase 2 — implemented**

| Table | Columns and constraints |
| --- | --- |
| `proposals` | `id`, `title`, `description`, `topic` NOT NULL, `created_by`, `opens_at`, `closes_at`, `scope` CHECK IN (`COMMUNITY`, `SIMULATION`, `DEMO_FOUR`), `created_at`; CHECK (`closes_at > opens_at`); indexes on (`scope`, `opens_at`, `closes_at`) and (`created_by`). No `status` column, and nothing updates or deletes a row |
| `proposal_snapshots` | `proposal_id` PK/FK, `for_direct`, `for_total`, `against_direct`, `against_total`, `not_counted`, `eligible_voters`, `finalized_at`. One row per closed proposal, written once |
| `votes` | `proposal_id`, `user_id`, `choice` CHECK IN (`FOR`, `AGAINST`), `updated_at`; PRIMARY KEY (`proposal_id`, `user_id`); index on (`proposal_id`, `choice`). Cancelling is a hard `DELETE`, so delegation resumes immediately |

**Phase 3 — implemented**

| Table | Columns and constraints |
| --- | --- |
| `delegations` | General delegate only: `delegator_id` PRIMARY KEY, `delegate_id` (indexed), `updated_at`; CHECK (`delegator_id <> delegate_id`). Cycles are checked in `DelegationService`, under a lock |
| `proposal_vote_resolutions` | `proposal_id`, `user_id`, `status` CHECK IN (`VOTED_DIRECT`, `VOTED_DELEGATED`, `NOT_COUNTED`), `choice`, `overrode_delegation`, `path_json`, `finalized_at`; PRIMARY KEY (`proposal_id`, `user_id`). One row per eligible member of a closed proposal, written once, together with `proposal_snapshots`. Proposals that closed before Stage 4 have none |

`path_json` is the list of steps exactly as `myVote.path` returns it, with names, so My Vote Path, Influence Pyramid and Voting Power Concentration stay accurate after the close. Return a row only to its own user.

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
- [x] What may real users see in My Vote Path? **Their own chain only**, with names, roles and the choice of the member who decides their vote; see section 3.
- [x] `proposals.status`: **not stored.** It is computed from the server clock on every read. A row in `proposal_snapshots` marks a finalized proposal.
- [x] `proposals.is_simulation`: **removed.** `scope` alone says which community a proposal belongs to.
- [ ] `GET /proposals` returns the full list. **Decided on 2026-12-31: no pages for now**, because the course community is small. Add them before a public deployment: proposals cannot be deleted, so one user could make the list very long.
- [ ] `users` now names its dataset twice: the older `dataset` (`REAL`, `SIMULATION`, `TEST_4`) and `scope` (`COMMUNITY`, `SIMULATION`, `DEMO_FOUR`), which matches `proposals.scope` and is the one the code uses. Suggested: remove `dataset` before simulated users are seeded.
- [ ] Members of another scope cannot vote on community proposals or use delegations, but they could still read them and open their live results. Before simulation or scenario users are seeded, decide what they may see. Today registration creates only community members.

## 5. Grading Deliverables Log

### 5.1 End-to-End Vote Flow Diagram (Client → Server → DB)

Implemented on the server (Stage 3). The client side is planned.

```mermaid
sequenceDiagram
    actor User
    participant Client as React Client
    participant Controller as ProposalController
    participant Votes as VoteService
    participant Tally as TallyService
    participant Streams as ProposalStreamService
    participant DB as PostgreSQL
    User->>Client: Choose for / against
    Client->>Controller: PUT /proposals/{id}/vote + session cookie
    Controller->>Votes: limitRequests (in memory, before any query)
    Controller->>DB: AuthService: look up the token hash (tokens, users)
    Controller->>Votes: vote(user, id, choice)
    Votes->>DB: BEGIN, lock the proposal (FOR SHARE)
    Votes->>Votes: Check that the proposal is open by the server clock
    Votes->>DB: INSERT INTO votes ... ON CONFLICT DO UPDATE, COMMIT
    Votes->>Streams: publish(proposalId)
    Votes->>Tally: Read the new result
    Tally->>DB: Read votes, members and delegations (or the frozen result)
    Tally->>Tally: LiquidTallyEngine: follow the chains and count
    Votes-->>Client: VoteResponse: tally, myVote, serverTime
    Client-->>User: Updated result
    Streams->>Tally: Read the latest result
    Streams-->>Client: Event "tally" to everyone who is watching, each with their own myVote
```

**Choosing a delegate** follows the same layers. Everything between BEGIN and COMMIT happens under one lock:

```mermaid
sequenceDiagram
    participant Client as React Client
    participant Service as DelegationService
    participant Engine as DelegationGraphEngine
    participant Tally as TallyService
    participant DB as PostgreSQL
    participant Streams as Both stream services
    Client->>Service: PUT /delegations/me (limits and session checked first)
    Service->>DB: BEGIN, pg_advisory_xact_lock
    Service->>DB: Read members and delegations
    Service->>Engine: detectCycle
    Engine-->>Service: The exact cycle, or nothing
    Note over Service: A cycle ends here: ROLLBACK and 409 with cyclePath
    Service->>Tally: freezeClosed: store results of proposals that are already closed
    Service->>DB: INSERT INTO delegations ... ON CONFLICT DO UPDATE, COMMIT
    Service->>Streams: publishAll, publish
    Service-->>Client: The member's new state
    Streams-->>Client: Events "tally" and "delegation"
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
| 2026-12-31 | Compute the proposal status from the server clock on every read | A `status` column updated by a scheduled job | A stored status is wrong until the job runs. The rule exists in Java (`ProposalStatus`) and in SQL (filter, order, counts), and a test compares them at every boundary | Implemented |
| 2026-12-31 | Proposals have no update or delete, in the API or in the repository | Allow edits before opening | Course rule: a published proposal is final. A mistake can only be corrected by publishing another proposal | Implemented |
| 2026-12-31 | An opening time up to 60 seconds in the past is stored as "now" | Reject it; store it as sent | A small clock difference does not fail the request, and no proposal opens before it was published | Implemented |
| 2026-12-31 | Limit new proposals to 5 a minute per user and 30 per IP | Per IP only | One user cannot flood the board, or use up the quota of a shared office | Implemented |
| 2026-12-31 | Count an IPv6 /64 network as one client in every limit | Each address separately | One customer controls a whole /64, so changing addresses avoided the limits and the login cooldown. Neighbors in the same network share a limit | Implemented |
| 2026-12-31 | Freeze the result of a closed proposal in `proposal_snapshots`, when it is first needed | Recalculate on every read; a job that closes proposals | Later members and delegations cannot alter an outcome. No job has to run on time, because the result depends only on votes and members from before `closesAt`, so it is the same whenever it is frozen | Implemented |
| 2026-12-31 | A vote takes a shared lock on the proposal and then reads the clock; freezing takes an exclusive lock and then counts | Only the primary key and a check of the time | Without the lock, a vote accepted a moment before the close could be stored just after the count, and be missing from the final result | Implemented |
| 2026-12-31 | Live results with Server-Sent Events | WebSocket; polling | Updates flow only to the viewer, so SSE is enough, works over plain HTTP with our cookie, and needs no new library. Every event holds the complete result, so a missed one does no harm | Implemented |
| 2026-12-31 | After a vote, live updates read the result again, one read at a time per proposal, and send it from other threads | Send the voter's own result to all viewers | Two simultaneous votes could otherwise send their results in the wrong order and leave old numbers on the screen. A slow viewer cannot delay a voter | Implemented |
| 2026-12-31 | Count vote requests by session and address before the database, and by user after the session is known | Only by user | A flood is refused without a query, and opening more sessions does not raise the limit | Implemented |
| 2027-01-01 | Count in pure Java (`LiquidTallyEngine`) from one read of members, delegations and votes | A recursive SQL query for each proposal | The rules can be explained and tested without a database, and the simulation can use the same code. The server loads all members for every result, which is fine for thousands and not for millions | Implemented |
| 2027-01-01 | One PostgreSQL advisory lock for all delegation changes and for freezing | `SERIALIZABLE` transactions with retries; locking rows | A cycle consists of several rows, so no constraint or row lock sees it. Changes wait for each other for a few milliseconds, and voting never waits for this lock | Implemented |
| 2027-01-01 | Every delegation change first freezes the proposals that are already closed | A job at closing time | Results stay exact even if the server was down at the closing time | Implemented |
| 2027-01-01 | Store the finished path of every eligible member at the close | Store only the delegations and calculate the path again | A later change of the code or of a name cannot rewrite history. It costs one row per member and proposal | Implemented |
| 2027-01-01 | The vote path shows how the deciding member voted | Hide it, as planned on 2026-12-30 | Members should see how their own vote counts. The delegate's choice is then not secret from those who delegate to them | Implemented |
| 2027-01-01 | After a delegation change, every open delegation page gets its own fresh state | Find out who is affected | A distant change can alter chains, power and cycle warnings. One read serves everybody, and nothing can be forgotten | Implemented |
| | | | | |

### 5.3 AI Agent Critique Log

Record real events only, including cases where the AI was wrong.

| Date | Task | What the AI proposed | How we verified it | What we changed and why |
| --- | --- | --- | --- | --- |
| 2026-12-31 | Auth endpoints | Read the session cookie as `@CookieValue String` | Test plan case BE-18 sent `%u0041` and got an error 500 | Read it as a `Cookie`, which is not URL-decoded, so junk is simply an invalid token (401) |
| 2026-12-31 | Email validation | A server pattern looser than the client's | Test plan case BE-09 registered `test..1@a.com` | Use the client's rule on the server too |
| 2026-12-31 | Proposal errors | A Hebrew message for "most" invalid input | Test plan case PBE-11 found 400 answers without a message, and Tomcat's English HTML page for a malformed address | Every 400 in `/proposals` has a message, and `JsonErrorValve` replaces the HTML page |
| 2026-12-31 | Proposal filters | Read `topic` as an ordinary parameter | Test plan case PBE-11 sent `?topic=%zz`; Tomcat dropped it and the whole list was returned | Answer 400 when Tomcat reports a dropped parameter |
| 2026-12-31 | Eligible voters | Count all community members when the result is frozen | Test plan case VBE-09, in a version where nobody reads the proposal between the close and the registration | Count only members who registered before `closesAt`; the registration time now comes from the server clock |
| 2026-12-31 | Live results | Keep a stream until the next heartbeat finds that its viewer has left | A test that opens one page after another | A member who opened six pages in 25 seconds was refused. The server now looks for closed connections before it refuses |
| 2026-12-31 | Live results | Remember the status that the newest viewer received | An automatic code review, then a test that failed | If someone joined just after the close, the earlier viewers never got the final result. They now get it together |
| 2026-12-31 | Publishing | Store the proposal, then read its tally separately | An automatic code review, then a test that failed | An error in between told the user that publishing failed, although the proposal existed and could not be deleted. Both are now one transaction |
| 2026-12-31 | Live results | Leave broken connections to the general error handler | The log of the stream tests | Every viewer who left was logged as an ERROR. A broken connection is no longer treated as one |
| 2026-12-31 | Rate limits | Count every IPv6 address separately | An automatic security review of PR #5 | Count by /64 network, and document the trusted proxy setting |
| 2027-01-01 | Closing | Freeze closed proposals once before a delegation change | An automatic code review, then a test that failed | A second proposal could close while the first was being frozen, and then include a delegation made after its close. The server now looks again until nothing is left |
| 2027-01-01 | Live delegations | Turn the delegation graph around again for every viewer | An automatic code review, then a test that failed | 20,000 viewers took more than 3 seconds after one change. The graph is now turned around once for all of them |
| 2027-01-01 | Live results | Retry every failed update | The log of the full test run, then a test that failed | After demo data was deleted with SQL, an open page made the server look for the missing proposal every 2 seconds. Such a stream now ends |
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
