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

## 3. Planned Extensions — 19 points (threshold: 18)

Each extension requires a **full demo scenario and an edge case**.

| # | Extension | Pts | Scope | Status |
| --- | --- | --- | --- | --- |
| 1 | Mobile App in React Native | 6 | Mobile client | **DEFERRED** until React Native is taught; do not build yet |
| 2 | My Vote Path / המסלול של הקול שלי | 2 | Visual delegation chain showing where the vote flowed and why it stops if an intermediate delegate votes personally. Privacy rules below | Planned |
| 3 | Uncounted Vote Alert / התראה על קול שלא נספר | 3 | Time-based alert before close when nobody in the chain has voted, with a direct vote action inside the alert | Planned |
| 4 | Personal New User Tutorial / הדרכה אישית למשתמש חדש | 2 | Interactive: choose a delegate, guess how the vote will count, vote personally, get an explanation | Planned |
| 5 | Saved Search in Proposals / חיפוש שמור בהצעות | 3 | Text search plus topic/date/status filters; save and reopen dynamically, including newly added matches | Planned |
| 6 | Personal Update Center / מרכז עדכונים אישי | 3 | Updates grouped by topic, duplicate alerts merged, topic muting | Planned |

**Scoring risk:** the margin is 1 point. Without the mobile app the total is 13, so the threshold depends on completing it (or adding other extensions).

### Suggested demo and edge case

| Extension | Demo scenario | Edge case |
| --- | --- | --- |
| Mobile App | To be defined in the mobile phase | To be defined in the mobile phase |
| My Vote Path | A → B → C, C votes, A sees the full path | B votes personally, so A's path now stops at B, with an explanation |
| Uncounted Vote Alert | Close is near, nobody in the chain voted, user votes from the alert | A delegate votes just before the user acts, or the proposal closes first |
| Tutorial | New user completes every step | Wrong guess gets an explanation; the tutorial never affects real votes |
| Saved Search | Save filters, add a matching proposal, reopen and see it | A proposal's status changes, so it enters or leaves the results |
| Update Center | Several updates grouped under one topic | The same event fires twice but appears once; a muted topic stays silent |

### Update Center vs. Uncounted Vote Alert

| | Personal Update Center | Uncounted Vote Alert |
| --- | --- | --- |
| Purpose | Routine information | Urgent: the user's vote is about to be lost |
| Trigger | Events | Remaining time reaches the alert threshold (below) and nobody in the chain has voted |
| Topic muting | Silences updates | **Does not silence the alert** |
| Action | Read, mute | Vote directly inside the alert |

### Uncounted Vote Alert timing

The alert fires when the remaining time reaches **the last 25% of the proposal's total duration, capped at 2 hours before close**: `threshold = min(25% of (closesAt - opensAt), 2 hours)`.

| Proposal duration | 25% | Alert fires before close |
| --- | --- | --- |
| 24 hours | 6 hours | 2 hours (capped) |
| 4 minutes (live demo) | 1 minute | 1 minute |

### My Vote Path privacy

- In real community proposals, users see **only their own chain**, identified from their token.
- The path shows member names in order, each step's status (delegated / voted / not voted yet) and where it stops.
- It never exposes a delegate's For/Against direction. Only the user's **own personal vote** shows For/Against. If a delegate's vote decides the outcome, the user sees that their vote was counted, but not in which direction.
- Names alongside For/Against choices are limited to simulation mode.

## 4. Incremental Build Roadmap

Each phase ends with passing tests, an updated API contract and a restart check.

- [ ] **Phase 0 — Prerequisite:** valid `TEAM_NAME` (set to `sagi_noa_team`); server starts; both boilerplate requests work from the client
- [ ] **Phase 1 — Auth:** register, login, logout, current user, tokens table, password hashing, CORS with credentials
- [ ] **Phase 2 — Core Proposals & Voting:** create, list, server-clock states, personal vote and cancellation
- [ ] **Phase 3 — Delegation & Counting Engine:** general delegate, transitive chains, cycle rejection, freeze at close
- [ ] **Phase 4 — Live Board & 1,000+ Simulation:** seeding, live updates, late-joiner sync, repeatable launches
- [ ] **Phase 5 — 4-Member Test & Mandatory Tests:** isolated scenario and all five mandatory test groups
- [ ] **Phase 6 — Web Extensions:** extensions 2–6
- [ ] **Phase 7 — Clean-Schema Verification:** first run on an empty schema, then restart without loss or duplication
- [ ] **Phase 8 — Future Mobile Phase:** React Native and its auth method, only after it is taught

### Notes for the Auth phase

- **Startup order:** `@PostConstruct` runs before `DbUtils.createTables()`, so it must not query tables. Seed users after `createTables()`.
- **CORS:** the current `@CrossOrigin` does not allow credentials. Enable them for the explicit client origin, and set `withCredentials: true` in Axios.
- **Password hashing:** no BCrypt library is in `pom.xml` yet. Choose and approve the dependency first.

Write the tests for each rule in the phase that introduces it; Phase 5 completes and verifies the full set.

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
- [x] When does the Uncounted Vote Alert fire? **At the last 25% of the duration, capped at 2 hours before close**; see section 3.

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
| — | Cookie session with server-side tokens table | Stateless JWT, Bearer token | Real revocation on logout, at the cost of a DB lookup per request | Planned |
| — | Freeze results at close | Recalculate on every read | Later delegation changes cannot alter outcomes; requires careful close handling | Planned |
| | | | | |

### 5.3 AI Agent Critique Log

Record real events only, including cases where the AI was wrong.

| Date | Task | What the AI proposed | How we verified it | What we changed and why |
| --- | --- | --- | --- | --- |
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
