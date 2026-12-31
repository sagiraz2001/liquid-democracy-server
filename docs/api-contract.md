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
| `message` | string, optional | Hebrew explanation for the user. Present only where an endpoint documents it (currently a rejected password in `POST /auth/register`, and every HTTP 400 in `/proposals`), otherwise the field is absent. Base logic on `errorCode`, never on this text |

Payload fields sit at the top level beside these two; there is no `data` wrapper.

- **Errors:** `GlobalExceptionHandler` returns every failure as `BasicResponse`, never with SQL messages or stack traces. An address that Tomcat itself rejects, such as `/proposals/%zz`, gets the same JSON from `JsonErrorValve` (code `3`, with a general `message`). Failures use the HTTP statuses in section 3, so Axios rejects the promise: read `error.response.data.errorCode`. Exception: `GET /get-system-info` still reports codes `1` and `2` with HTTP 200.
- **CORS:** only the origins in `CORS_ALLOWED_ORIGINS` (default `http://localhost:5173`, comma-separated), with credentials. Methods: `GET`, `POST`, `PUT`, `DELETE`. Request headers: `Content-Type`, `Accept`. `*` is rejected at startup.
- **Security headers:** every response has `Cache-Control: no-store`, `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer` and a `Content-Security-Policy` that allows nothing. `Strict-Transport-Security` is added when `AUTH_COOKIE_SECURE=true`.

### Authentication `[IMPLEMENTED]`

- The session token travels only in this cookie. JavaScript cannot read it, and it never appears in a response body:

| Attribute | Value |
| --- | --- |
| Name | `session_token` |
| `HttpOnly` | Always |
| `SameSite` | `Lax` |
| `Path` | `/` |
| `Max-Age` | `AUTH_COOKIE_MAX_AGE_SECONDS`, default `86400` (24 hours), at most 7 days; same lifetime as the token in the DB |
| `Secure` | `AUTH_COOKIE_SECURE`, default `false` for local HTTP; must be `true` behind HTTPS |

- Axios must send `withCredentials: true` (client side not done yet).
- The server derives the user from the token. Requests never carry the acting user's ID or a vote weight.
- Cookie only. Bearer tokens are deferred to the mobile phase.

### Time `[IMPLEMENTED]`

- Responses use ISO-8601 in UTC, for example `2027-01-01T10:00:00Z` or, with milliseconds, `2027-01-01T10:00:00.123Z`.
- Requests use ISO-8601 with an offset or `Z`. A time without one, a date alone, or a number is rejected. Precision below a millisecond is dropped.
- The server clock is authoritative. Proposal responses include `serverTime`, the moment their statuses were computed for. Client countdowns are for display only.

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

Source: `com.college.utils.ErrorCodes`. Never reuse or renumber a published code.

| Code | Name | HTTP | Meaning |
| --- | --- | --- | --- |
| `1` | `ERROR_CODE_DATABASE` | 500 (200 in `/get-system-info`) | Database access failed |
| `2` | `ERROR_CODE_WRONG_SCHEMA` | 200 | The active schema is not the team schema |
| `3` | `ERROR_CODE_VALIDATION_FAILED` | 400, or another 4xx such as 405 / 411 / 413 / 415 | Input is missing or invalid, JSON is malformed, the method / content type is not supported, or the body is over 16 KB (413) or has no `Content-Length` (411) |
| `4` | `ERROR_CODE_EMAIL_TAKEN` | 409 | Email is already registered |
| `5` | `ERROR_CODE_INVALID_CREDENTIALS` | 401 | Login failed; does not reveal whether the email exists |
| `6` | `ERROR_CODE_CAPTCHA_FAILED` | 403 | CAPTCHA token is missing, invalid, expired or already used, or could not be verified |
| `7` | `ERROR_CODE_TOO_MANY_ATTEMPTS` | 429 | Temporary cooldown after repeated failed logins, or too many requests from one IP address or user; does not reveal whether the account exists |
| `8` | `ERROR_CODE_INVALID_TOKEN` | 401 | Session cookie is missing, unknown, expired or revoked |
| `9` | `ERROR_CODE_NOT_FOUND` | 404 | Path or resource does not exist or is not visible to the user |
| `10` | `ERROR_CODE_INTERNAL` | 500 | Unexpected server error |

A request from a disallowed CORS origin is rejected by Spring with a plain-text 403 before it reaches a controller.

### Planned `[PLANNED]`

Numbers are assigned on implementation.

| Name | Meaning |
| --- | --- |
| `ERROR_CODE_FORBIDDEN` | Authenticated, but not permitted |
| `ERROR_CODE_NOT_ELIGIBLE` | Member belongs to a different dataset than the proposal |
| `ERROR_CODE_PROPOSAL_NOT_OPEN` | Proposal is scheduled or closed |
| `ERROR_CODE_PROPOSAL_IMMUTABLE` | Attempt to change published open/close times |
| `ERROR_CODE_SELF_DELEGATION` | Member chose themselves as delegate |
| `ERROR_CODE_DELEGATION_CYCLE` | Delegation would create a cycle; the previous delegate is preserved |

## 4. Auth `[IMPLEMENTED]`

Source: `com.college.controllers.AuthController`. Request bodies are JSON (`Content-Type: application/json`).

| Method | Path | Purpose |
| --- | --- | --- |
| POST | `/auth/register` | Create an account and log in; sets the session cookie |
| POST | `/auth/login` | Log in; sets a new session cookie |
| POST | `/auth/logout` | Revokes the token in the DB **and** clears the cookie |
| GET | `/auth/me` | Current user, identified from the cookie |

Success for `register`, `login` and `me` is HTTP 200 with `UserResponse`:

```json
{
  "success": true,
  "errorCode": null,
  "user": { "id": 1, "email": "dana@airflow.co.il", "fullName": "דנה לוי", "department": "תחזוקה" }
}
```

`department` is `null` when not provided. Every failure is `BasicResponse`, for example `{ "success": false, "errorCode": 5 }`. Passwords, password hashes and tokens never appear in a response body.

### `POST /auth/register`

```json
{ "email": "dana@airflow.co.il", "password": "********", "fullName": "דנה לוי", "department": "תחזוקה", "captchaToken": "<one-time token>" }
```

| Field | Rules |
| --- | --- |
| `email` | Required, up to 255 characters, same format as the client: no leading, trailing or doubled dots, and a domain with a TLD of at least 2 characters. Trimmed and lowercased by the server |
| `password` | Required, must meet the password policy below. Not trimmed |
| `fullName` | Required, up to 120 characters after trimming, no control characters. Invisible and direction-changing characters are removed |
| `department` | Optional, up to 100 characters; cleaned like `fullName` |
| `captchaToken` | Required when reCAPTCHA is active, otherwise ignored (see "CAPTCHA" below). One-time reCAPTCHA v3 token for action `register` |

The dataset is always `REAL`; it cannot be chosen by the client; unknown fields are ignored. Errors, in the order checked: `3`, `7`, `6`, `4`.

**Limit per IP:** 30 valid registration requests per minute (`AUTH_REGISTER_PER_MINUTE`), then code `7`.

**Password policy** (server: `PasswordPolicy`; client: `src/utils/authValidation.js`; change both together):

- 8–128 characters, inclusive
- Only printable ASCII without spaces (`[\x21-\x7E]`): no Hebrew, other non-English letters, emoji, spaces, tabs or newlines
- At least 1 uppercase English letter (`A-Z`)
- At least 1 special character: any allowed character that is not `A-Z`, `a-z` or `0-9`

Lowercase letters and digits are not required. A violation returns HTTP 400 before CAPTCHA, hashing or any DB access, with the first reason found in `message`:

```json
{ "success": false, "errorCode": 3, "message": "חסרה בסיסמה אות גדולה באנגלית (A-Z)." }
```

### `POST /auth/login`

```json
{ "email": "dana@airflow.co.il", "password": "********", "captchaToken": "<one-time token>" }
```

`email` follows the rules above. `password` must not be blank, must be ASCII and have up to 128 characters, otherwise code `3`; this check runs before the cooldown and any DB access, so it is the same for every email. Login does not repeat the registration policy: a short or weak password is simply wrong (code `5`) and counts towards the cooldown. `captchaToken` is required when reCAPTCHA is active and must be for action `login`. Errors, in the order checked: `3`, `7`, `6`, `5`.

**How addresses are counted:** all limits count an IPv4 address as one client and a whole IPv6 /64 network as one client.

**Cooldown:** 5 consecutive failed logins within 5 minutes for the same email and IP block further attempts for 60 seconds, even with the correct password. A successful login resets the counter. The counter is in memory, so a server restart clears it.

**Limit per IP:** 60 login requests per minute (`AUTH_LOGIN_PER_MINUTE`), then code `7`, whichever emails are used.

**One session per browser:** if a login or registration succeeds while the request carries an older session cookie, that older session is revoked. Sessions in other browsers stay open.

### `POST /auth/logout`

No body. Returns `{ "success": true, "errorCode": null }` and an expired cookie (`Max-Age=0`), also when there was no valid session.

### `GET /auth/me`

Returns `UserResponse`, or HTTP 401 with code `8`.

### CAPTCHA

When reCAPTCHA is active, the server verifies the token with Google before any DB access: `success` is true, `action` matches and `score` is at least `RECAPTCHA_MIN_SCORE` (default `0.7`). It fails closed: a missing token, or an unreachable Google, returns code `6`.

`RECAPTCHA_MODE` decides whether it is active:

| Mode | `RECAPTCHA_SECRET_KEY` set | Key not set |
| --- | --- | --- |
| `auto` (default) | Active | Fallback: Google is skipped, `captchaToken` is ignored, and a warning is logged at startup |
| `strict` | Active | Every `register` and `login` returns code `6` |
| `disabled` (tests) | Skipped | Skipped |

**`captchaToken` is required whenever reCAPTCHA is active, and ignored in fallback or disabled mode**, where it may be omitted or `null`. A client without `VITE_RECAPTCHA_SITE_KEY` should skip loading reCAPTCHA and send the request without a token. The server does not announce its mode: if it is active and the client has no site key, requests fail with code `6`, so set both keys or neither.

## 5. Proposals `[IMPLEMENTED]`

Source: `com.college.controllers.ProposalController`. Every endpoint requires the session cookie, otherwise HTTP 401 with code `8`. The session is checked before the ID, the filters and the field rules.

| Method | Path | Purpose |
| --- | --- | --- |
| GET | `/proposals` | All community proposals, with optional filters, and counts |
| GET | `/proposals/{id}` | One proposal |
| POST | `/proposals` | Publish a proposal |

**A published proposal never changes.** Nobody, including its creator, can edit it, change its times, close it early or delete it. `PUT`, `PATCH` and `DELETE` return HTTP 405 with code `3`.

Only community proposals are visible here. A proposal of the simulation or of the 4-member scenario returns 404, like an unknown ID.

**Every HTTP 400 has the same form:** code `3` and a Hebrew `message` that can be shown to the user. Other errors have only the code. If several fields are invalid, the first problem found is returned.

```json
{ "success": false, "errorCode": 3, "message": "הכותרת חייבת להכיל 5 עד 120 תווים." }
```

| Problem | `message` |
| --- | --- |
| Title length | הכותרת חייבת להכיל 5 עד 120 תווים. |
| Title characters | הכותרת מכילה תווים שאינם מותרים, או יותר משורה אחת. |
| Description length | התיאור חייב להכיל 10 עד 2,000 תווים. |
| Description characters | התיאור מכיל תווים שאינם מותרים. |
| Topic (field or filter) | הנושא חסר או אינו מוכר. |
| Status filter | הסטטוס חסר או אינו מוכר. |
| `opensAt` missing or malformed | מועד הפתיחה חסר או אינו תקין. |
| `opensAt` more than 60 seconds ago | מועד הפתיחה כבר עבר. |
| `closesAt` missing or malformed | מועד הסגירה חסר או אינו תקין. |
| Open for less than a minute | מועד הסגירה חייב להיות לפחות דקה אחרי מועד הפתיחה. |
| Open for more than 365 days | הצעה יכולה להיות פתוחה עד 365 ימים. |
| ID | מזהה ההצעה אינו תקין. |
| Malformed JSON, body or address | הבקשה אינה תקינה. |

The texts may be improved later, so do not compare them in code.

### Proposal object

```json
{
  "id": 12,
  "title": "הארכת המנוחה בין טיסות",
  "description": "הצעה להאריך את זמן המנוחה בין טיסות לילה.",
  "topic": "SAFETY",
  "status": "OPEN",
  "createdByName": "דנה לוי",
  "createdByDepartment": "תחזוקה",
  "isMine": true,
  "opensAt": "2027-01-01T10:00:00Z",
  "closesAt": "2027-01-08T10:00:00Z",
  "createdAt": "2027-01-01T10:00:00Z"
}
```

`createdByDepartment` can be `null`. `isMine` tells whether the logged-in user published it. The creator's email and user ID are never returned.

**Status**, computed from the server clock on every request and never stored:

| Status | When |
| --- | --- |
| `SCHEDULED` | `now < opensAt` |
| `OPEN` | `opensAt <= now < closesAt` |
| `CLOSED` | `now >= closesAt` |

**Topics** (server: `ProposalTopic`; case-sensitive):

| Value | Hebrew name |
| --- | --- |
| `COMPENSATION` | תנאי עבודה ושכר |
| `WELFARE` | רווחה ואירועי חברה |
| `OPERATIONS` | תפעול וטיסות |
| `SAFETY` | בטיחות ונהלים |
| `TECHNOLOGY` | טכנולוגיה ומערכות |
| `GENERAL` | כללי |

### `GET /proposals`

Optional query parameters: `status` (`OPEN`, `SCHEDULED`, `CLOSED`) and `topic`. To see everything, leave the parameter out: an empty, repeated, unknown or badly encoded value returns HTTP 400 with code `3`. Other parameters are ignored.

```json
{
  "success": true,
  "errorCode": null,
  "proposals": [],
  "counts": { "open": 3, "scheduled": 1, "closed": 7, "total": 11 },
  "serverTime": "2027-01-01T10:00:00Z"
}
```

- **Order:** open first (closing soonest first), then scheduled (opening soonest first), then closed (most recently closed first).
- **`counts`** always cover all community proposals, whatever the filters are.
- There are no pages yet: the full list is returned.

### `GET /proposals/{id}`

Returns `ProposalResponse`: `{ "success": true, "errorCode": null, "proposal": { ... }, "serverTime": "..." }`. An ID that is not a positive whole number returns 400 with code `3`; an unknown one returns 404 with code `9`.

### `POST /proposals`

```json
{ "title": "הארכת המנוחה בין טיסות", "description": "הצעה להאריך את זמן המנוחה בין טיסות לילה.", "topic": "SAFETY", "openNow": false, "opensAt": "2027-01-02T08:00:00Z", "closesAt": "2027-01-09T08:00:00Z" }
```

Returns HTTP **201** with `ProposalResponse`.

| Field | Rules |
| --- | --- |
| `title` | Required, 5–120 characters after cleaning, one line |
| `description` | Required, 10–2,000 characters after cleaning. Line breaks are kept, as `\n` |
| `topic` | Required, exactly one of the values above |
| `openNow` | Optional boolean, default `false`. When `true`, the server sets `opensAt` to its current time and ignores the client's value |
| `opensAt` | Required unless `openNow` is `true`. Not in the past, with a tolerance of 60 seconds for clock differences: a time up to 60 seconds ago is stored as the current time. At most `9998-01-01T00:00:00Z` |
| `closesAt` | Required. From 1 minute to 365 days after `opensAt`, inclusive. When `opensAt` was replaced by the current time, the minute is counted from it |

- **Text cleaning:** spaces at the ends and invisible or direction-changing characters are removed. Special spaces, and characters drawn as nothing, become regular spaces. Other control characters are rejected. Length is counted like JavaScript's `length`; combining marks do not count towards the minimum.
- **The creator is always the logged-in user.** `id`, `createdBy`, `userId`, `scope`, `status`, `createdAt` and any other unknown field are ignored.
- **Errors, in the order checked:** `8`, `3`, `7`. Malformed JSON returns `3` before the session is checked.

**Limit:** 5 valid proposals per minute for one user (`PROPOSALS_PER_USER_PER_MINUTE`) and 30 for one IP address (`PROPOSALS_PER_IP_PER_MINUTE`), then HTTP 429 with code `7`. Requests with invalid input are not counted.

### Search `[PLANNED]`

Search by text and date.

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

**Personal Notification Hub:** routine updates grouped by topic, with duplicates merged. Users can mute and unmute topics.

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
| 2026-12-30 | Phase 1A: `/auth/*` endpoints, session cookie, credentialed CORS, `ErrorCodes` 3–10, `BasicResponse` for all errors with HTTP statuses. Paths use the `/auth` prefix instead of the earlier placeholder `/register`, `/login`, `/logout`, `/me` |
| 2026-12-30 | `RECAPTCHA_MODE` (`auto` / `strict` / `disabled`): `captchaToken` is required only when reCAPTCHA is active. Saved Search and Uncounted Vote Alert removed from scope |
| 2026-12-31 | Stage 2: `GET /proposals`, `GET /proposals/{id}`, `POST /proposals`; `serverTime`; the "Time" section is implemented. No new error codes |
| 2026-12-31 | All rate limits and the login cooldown count an IPv6 /64 network as one client |
