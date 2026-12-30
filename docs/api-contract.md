# API Contract — Liquid Democracy

Living contract between `liquid-democracy-server` and `liquid-democracy-client`. Update it in the same task as any change to an endpoint, field or error code.

**Status markers**
- `[IMPLEMENTED]` — exists in the code
- `[PLANNED]` — agreed direction, not in the code
- `[PLANNED — to be finalized per feature]` — placeholder; paths, methods and fields may change. Do not build a client against it.

## 1. General Conventions

- **Base URL:** `http://localhost:8080`
- **Format:** JSON. Every response extends `BasicResponse`:

| Field | Type | Meaning |
| --- | --- | --- |
| `success` | boolean | Whether the request succeeded |
| `errorCode` | integer or `null` | `null` on success, otherwise a code from section 3 |

Payload fields sit at the top level beside these two; there is no `data` wrapper.

- **Errors today:** handled failures return HTTP 200 with `success: false`, so clients must check `success`. Unhandled errors (such as an unknown path) still use Spring Boot's default error format. `[PLANNED]` a global handler that returns `BasicResponse`.
- **CORS today:** `GeneralController` allows origin `http://localhost:5173`, without credentials.

### Authentication `[PLANNED]`

- Session token in an `HttpOnly` cookie, validated against the server-side tokens table. Cookie name to be decided.
- Axios must send `withCredentials: true`. The server must also allow credentials for the explicit client origin; neither is configured yet.
- The server derives the user from the token. Requests never carry the acting user's ID or a vote weight.
- Cookie only. Bearer tokens are deferred to the mobile phase.

### Time `[PLANNED]`

Timestamps are ISO-8601 with an offset or `Z`. The server clock is authoritative: a proposal is open when `opensAt <= now < closesAt`. Client countdowns are for display only.

## 2. Existing Endpoints `[IMPLEMENTED]`

Source: `com.college.controllers.GeneralController`. Neither endpoint requires authentication or parameters.

### `GET /get-system-info`

Checks that the team schema is active and returns the team name. Success returns `SystemInfoResponse`:

```json
{ "success": true, "errorCode": null, "teamName": "<Definitions.TEAM_NAME>" }
```

Failure returns `BasicResponse` with `errorCode` `1` or `2`:

```json
{ "success": false, "errorCode": 1 }
```

### `GET /get-team-members`

Returns `TeamMembersResponse`, in the order defined in `Definitions.TEAM_MEMBERS`. No error code is defined.

```json
{ "success": true, "errorCode": null, "teamMembers": ["Sagi Raz", "Noa Attali"] }
```

## 3. Error Codes

### In use `[IMPLEMENTED]`

These are literals in `GeneralController`; there is no `ErrorCodes` class yet.

| Code | Meaning |
| --- | --- |
| `1` | Database access failed |
| `2` | The active schema is not the team schema |

### Planned `[PLANNED]`

Numbers are assigned on implementation. Never reuse or renumber a published code.

| Name | Meaning |
| --- | --- |
| `ERROR_CODE_INVALID_TOKEN` | Token is missing, unknown, expired or revoked |
| `ERROR_CODE_INVALID_CREDENTIALS` | Login failed; does not reveal whether the email exists |
| `ERROR_CODE_CAPTCHA_FAILED` | CAPTCHA token is missing, invalid, expired or already used, or could not be verified |
| `ERROR_CODE_TOO_MANY_ATTEMPTS` | Temporary cooldown after repeated attempts; does not reveal whether the account exists |
| `ERROR_CODE_EMAIL_TAKEN` | Email is already registered |
| `ERROR_CODE_VALIDATION_FAILED` | Input is missing or invalid |
| `ERROR_CODE_FORBIDDEN` | Authenticated, but not permitted |
| `ERROR_CODE_NOT_FOUND` | Resource does not exist or is not visible to the user |
| `ERROR_CODE_NOT_ELIGIBLE` | Member belongs to a different dataset than the proposal |
| `ERROR_CODE_PROPOSAL_NOT_OPEN` | Proposal is scheduled or closed |
| `ERROR_CODE_PROPOSAL_IMMUTABLE` | Attempt to change published open/close times |
| `ERROR_CODE_SELF_DELEGATION` | Member chose themselves as delegate |
| `ERROR_CODE_DELEGATION_CYCLE` | Delegation would create a cycle; the previous delegate is preserved |

## 4. Auth `[PLANNED — to be finalized per feature]`

| Method | Path | Purpose |
| --- | --- | --- |
| POST | `/register` | Create an account |
| POST | `/login` | Credentials in the body; sets the session cookie |
| POST | `/logout` | Clears the cookie **and** revokes the token in the DB |
| GET | `/me` | Current user, identified from the token |

`/register` and `/login` require a one-time `captchaToken` in the request body, verified on the server before credentials are checked. Repeated failed logins trigger a temporary cooldown.

Passwords, password hashes and tokens never appear in a response body.

## 5. Proposals & Saved Searches `[PLANNED — to be finalized per feature]`

- Create, list and view proposals. State (Scheduled / Open / Closed) is computed by the server.
- No endpoint edits published open/close times or closes a proposal manually.
- Search by text, topic, date and status.
- Save, list, reopen and delete searches. The server stores the **criteria**, not the results, so reopening includes newly added matches. Users can access only their own saved searches.

Endpoints: _TBD_

## 6. Voting & My Vote Path `[PLANNED — to be finalized per feature]`

- Cast, change or cancel the logged-in user's personal vote while the proposal is open. Cancelling reverts to the active delegate.
- One vote per member per proposal, including under simultaneous requests.
- My Vote Path returns the user's ordered delegation chain, where it stopped and why (personal vote, or nobody voted).
- In real community proposals, the path is available only to the authenticated user, for their own chain. No request parameter selects another user.
- Each step carries a member name and status: delegated, voted or not voted yet.
- **Privacy:** For/Against appears only for the user's own personal vote. A delegate's direction is omitted from the response entirely, not merely hidden by the client, including when that delegate decides how the user's vote counts.

Endpoints: _TBD_

## 7. Delegation `[PLANNED — to be finalized per feature]`

- Get, set, replace or remove the logged-in user's single general delegate.
- A delegate must belong to the same dataset (real, simulation or 4-member scenario) as the member.
- Self-delegation and cycles are rejected with a clear explanation, and the previous delegate remains.
- Changes affect open proposals, never closed results.

Endpoints: _TBD_

## 8. Live Results & Simulation `[PLANNED — to be finalized per feature]`

**Results:** for, against and uncounted totals, computed by the server. After close, the frozen result is returned.

**Live updates and late-joiner sync — proposed design, pending team approval:**
1. The client opens a Server-Sent Events (SSE) stream for a proposal, authenticated by the session cookie.
2. The first event is a **full snapshot** of the current state, so someone joining late sees the correct totals immediately.
3. Each change sends the complete new totals with an increasing version. The client ignores versions older than the one it holds, so a missed event corrects itself on the next one.
4. On disconnect, the client reconnects and receives a new snapshot.
5. At close, a final event carries the frozen result.

Alternative: periodic polling, which is simpler but slower to update and creates more requests.

**Simulation:** launch a new simulated vote repeatedly, using the same engine as real votes. Data stays separate from the real community and the 4-member scenario. Only simulation responses may pair voter names with choices, and only for simulated users.

Endpoints: _TBD_

## 9. Notifications `[PLANNED — to be finalized per feature]`

**Uncounted Vote Alert:** returned when nobody in the user's chain has voted and the remaining time, by the server clock, is at most `min(25% of (closesAt - opensAt), 2 hours)`. For example: 2 hours before close for a 24-hour proposal, 1 minute for a 4-minute one. Includes what the client needs to vote directly; the vote itself goes through the normal voting endpoint and its checks. Topic muting does not affect it.

**Personal Update Center:** routine updates grouped by topic, with duplicates merged. Users can mute and unmute topics.

The two are returned as distinct types so the client can present them differently.

Endpoints: _TBD_

## 10. 4-Member Test Scenario `[PLANNED — to be finalized per feature]`

- Launch and view the isolated scenario: Danny, Noa, Omer, Yael; "הוספת הסעה לקמפוס". Only these 4 are eligible.
- Expected for/against/uncounted: `0/1/3 -> 3/1/0 -> 1/3/0 -> 2/2/0 -> 1/3/0`, then automatic close at 1 for / 3 against. The exact setup and actions are in [PROJECT_CONTEXT.md](../PROJECT_CONTEXT.md), section 4.
- A dedicated action starts a new run: it restores only the initial delegations (Noa → Omer, Omer → Yael) and creates a new open proposal. It never deletes closed proposals, duplicates users or changes frozen results.
- Actions go through the regular voting and delegation endpoints, with no way to act on behalf of another user.

Endpoints: _TBD_

## 11. Change Log

| Date | Change |
| --- | --- |
| 2026-12-30 | Initial baseline: two existing endpoints documented; all other sections planned |
