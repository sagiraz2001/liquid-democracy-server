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
| `message` | string, optional | Hebrew explanation for the user. Present only where an endpoint documents it (currently a rejected password in `POST /auth/register`, every HTTP 400 in `/proposals` and `/delegations`, and the errors in sections 6 and 7), otherwise the field is absent. Base logic on `errorCode`, never on this text |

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
| `11` | `ERROR_CODE_VOTING_NOT_STARTED` | 409 | The proposal is scheduled, so it cannot be voted on yet |
| `12` | `ERROR_CODE_VOTING_ENDED` | 409 | The proposal is closed, so votes can no longer change |
| `13` | `ERROR_CODE_TOO_MANY_VOTES` | 429 | Too many vote requests from one user or IP address in a minute |
| `14` | `ERROR_CODE_TOO_MANY_STREAMS` | 429 | The user already has the maximum number of live streams of this kind open |
| `15` | `ERROR_CODE_SELF_DELEGATION` | 400 | Members cannot choose themselves as delegate |
| `16` | `ERROR_CODE_DELEGATION_CYCLE` | 409 | The choice would close a cycle; the earlier delegate stays. The response also has `cyclePath` |
| `17` | `ERROR_CODE_DELEGATE_NOT_FOUND` | 404 | The chosen delegate does not exist or is not in the community |
| `18` | `ERROR_CODE_TOO_MANY_DELEGATIONS` | 429 | Too many delegation changes from one user or IP address in a minute |

A request from a disallowed CORS origin is rejected by Spring with a plain-text 403 before it reaches a controller.

### Planned `[PLANNED]`

Numbers are assigned on implementation.

| Name | Meaning |
| --- | --- |
| `ERROR_CODE_FORBIDDEN` | Authenticated, but not permitted |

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

**A published proposal never changes.** Nobody, including its creator, can edit it, change its times, close it early or delete it. `PUT`, `PATCH` and `DELETE` on `/proposals` and `/proposals/{id}` return HTTP 405 with code `3`. Voting has its own paths, in section 6.

Only community proposals are visible here. A proposal of the simulation or of the 4-member scenario returns 404, like an unknown ID.

**Every HTTP 400 has the same form:** code `3` and a Hebrew `message` that can be shown to the user. Other errors of these three endpoints have only the code. If several fields are invalid, the first problem found is returned.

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
  "createdAt": "2027-01-01T10:00:00Z",
  "tally": { "forDirect": 5, "forTotal": 5, "againstDirect": 2, "againstTotal": 2, "notCounted": 13, "eligibleVoters": 20, "isFinal": false },
  "myVote": {
    "status": "VOTED_DIRECT", "choice": "FOR", "wasEligible": true, "overrodeDelegation": false,
    "notCountedReason": null, "stoppedByOverride": false,
    "path": [{ "userId": 1, "fullName": "דנה לוי", "department": "תחזוקה", "role": "YOU", "choice": "FOR" }]
  }
}
```

`createdByDepartment` can be `null`. `isMine` tells whether the logged-in user published it. The creator's email and user ID are never returned. `tally` and `myVote` are described in section 6.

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

## 6. Voting & Live Results `[IMPLEMENTED]`

Source: `com.college.controllers.ProposalController`. Every endpoint requires the session cookie, otherwise HTTP 401 with code `8`.

| Method | Path | Purpose |
| --- | --- | --- |
| PUT | `/proposals/{id}/vote` | Vote, or change the vote |
| DELETE | `/proposals/{id}/vote` | Cancel the vote |
| GET | `/proposals/{id}/stream` | Live results (Server-Sent Events) |

- Voting, changing and cancelling are possible only while the status is `OPEN`: from `opensAt`, inclusive, until `closesAt`, exclusive, by the server clock.
- One member has at most one vote per proposal, also when several requests arrive together. The last one stored wins.
- **The voter is always the logged-in user.** `userId`, `scope`, `isFinal`, `status` and any other field are ignored.
- **Privacy:** responses hold only totals and the caller's own vote. The one exception is the path of that vote, which shows how the member who decides it voted.

### Tally object

Returned as `tally` in every proposal, vote response and live update.

| Field | Meaning |
| --- | --- |
| `forDirect`, `againstDirect` | Members who voted personally |
| `forTotal`, `againstTotal` | Direct votes plus votes that arrive through delegates. Never smaller than the direct numbers |
| `notCounted` | Eligible members whose vote does not count for either side |
| `eligibleVoters` | Community members who registered before `closesAt` |
| `isFinal` | `true` once the proposal is closed. The numbers then never change, also when members register later |

In every status, `forTotal + againstTotal + notCounted = eligibleVoters`, and no number is negative.

### `myVote` object

How the caller's own vote counts, and the path it takes ("המסלול של הקול שלי"). Here Noa chose Omer, Omer chose Yael, and Omer voted personally:

```json
{
  "status": "VOTED_DELEGATED",
  "choice": "AGAINST",
  "wasEligible": true,
  "overrodeDelegation": false,
  "notCountedReason": null,
  "stoppedByOverride": true,
  "path": [
    { "userId": 1, "fullName": "נועה לוי", "department": "מוצר ועיצוב", "role": "YOU", "choice": null },
    { "userId": 2, "fullName": "עומר כהן", "department": "הנדסה", "role": "DECIDED", "choice": "AGAINST" },
    { "userId": 3, "fullName": "יעל ישראלי", "department": "מטה והנהלה", "role": "BYPASSED", "choice": null }
  ]
}
```

| `status` | Meaning | `choice` |
| --- | --- | --- |
| `VOTED_DIRECT` | The caller voted personally | The caller's choice |
| `VOTED_DELEGATED` | The vote counts through the first member of the chain who voted personally | That member's choice |
| `NOT_COUNTED` | The vote does not count for either side; see `notCountedReason` | `null` |

| Field | Meaning |
| --- | --- |
| `wasEligible` | `false` for a member who registered after the proposal closed, and for a member of another community. `path` is then empty |
| `overrodeDelegation` | `true` when the caller voted personally although they have a delegate. The delegation itself stays |
| `notCountedReason` | `NO_DELEGATE`: no personal vote and no delegate. `CHAIN_NOT_VOTED`: nobody in the chain has voted. `REGISTERED_AFTER_CLOSE`. Otherwise `null` (also for a member of another community) |
| `stoppedByOverride` | `true` when the deciding member has a delegate too, whom their personal vote skipped. That delegate is the last step |
| `path` | The caller first, then the chain in order |

| `role` | Who | `choice` in the step |
| --- | --- | --- |
| `YOU` | The caller, always the first step | The caller's personal choice, or `null` |
| `FORWARDED` | Did not vote, so the vote moved on to their delegate | `null` |
| `DECIDED` | Voted personally, and decides for everybody before them | Their choice |
| `NOT_VOTED` | In a chain where nobody has voted yet | `null` |
| `BYPASSED` | Skipped by a personal vote: the caller's whole chain when the caller voted, or only the next delegate after `DECIDED` | Always `null`, also if they voted: it is private and has no effect here |

- **Closed proposals** return the stored path. Later changes of delegations, and later members, never alter it.
- A proposal that closed **before delegation existed** (stage 3) has only totals. `myVote` then shows the personal vote with an empty `path`; without one it is `NOT_COUNTED` with `NO_DELEGATE`.

### `PUT /proposals/{id}/vote`

```json
{ "choice": "FOR" }
```

`choice` is `FOR` or `AGAINST`, exactly. Repeating the same request changes nothing. Returns HTTP 200:

```json
{
  "success": true,
  "errorCode": null,
  "proposalId": 12,
  "status": "OPEN",
  "tally": { "forDirect": 5, "forTotal": 5, "againstDirect": 2, "againstTotal": 2, "notCounted": 13, "eligibleVoters": 20, "isFinal": false },
  "myVote": {
    "status": "VOTED_DIRECT", "choice": "FOR", "wasEligible": true, "overrodeDelegation": false,
    "notCountedReason": null, "stoppedByOverride": false,
    "path": [{ "userId": 1, "fullName": "דנה לוי", "department": "תחזוקה", "role": "YOU", "choice": "FOR" }]
  },
  "serverTime": "2027-01-01T10:00:00Z"
}
```

### `DELETE /proposals/{id}/vote`

No body. Returns the same response as `PUT`. `myVote` is then `VOTED_DELEGATED` or `NOT_COUNTED`: a delegation counts again at once. Succeeds also when there was no vote.

### Errors

Every error in this table has a Hebrew `message` that can be shown to the user. `401` and `404` have only the code.

| Problem | HTTP | Code | `message` |
| --- | --- | --- | --- |
| `choice` missing or invalid | 400 | `3` | יש לבחור בעד או נגד. |
| ID | 400 | `3` | מזהה ההצעה אינו תקין. |
| Malformed JSON, body or address | 400 | `3` | הבקשה אינה תקינה. |
| Voting before `opensAt` | 409 | `11` | ההצבעה טרם נפתחה. |
| Voting from `closesAt` | 409 | `12` | מועד ההצבעה הסתיים ולא ניתן לשנות את הקול. |
| Too many vote requests | 429 | `13` | יותר מדי שינויי הצבעה. נסו שוב בעוד דקה. |
| Too many open streams | 429 | `14` | יותר מדי חלונות פתוחים. סגרו חלון ונסו שוב. |

- **Order for voting:** `13`, `8`, `3`, `9`, `11` or `12`. Malformed JSON returns `3` before everything else.
- An unknown proposal, one of another community, and a member of another community all get 404 with code `9`.
- **Limit:** 30 vote requests per minute for one user (`VOTES_PER_USER_PER_MINUTE`), `PUT` and `DELETE` together, and 120 for one IP address (`VOTES_PER_IP_PER_MINUTE`). Every request counts, also an invalid one. A session or an address over its limit is refused without using the database. Requests with an invalid session also count for the address, so somebody at the same address can use up its limit, as with logins.

### `GET /proposals/{id}/stream`

Server-Sent Events (`text/event-stream`). In the browser:

```js
const source = new EventSource(`${baseUrl}/proposals/${id}/stream`, { withCredentials: true });
source.addEventListener("tally", (event) => {
  const data = JSON.parse(event.data);
  if (data.tally.isFinal) source.close(); // Otherwise the browser reconnects every few seconds, forever
});
```

Every event is named `tally`. Its data is the complete current result and the viewer's own vote:

```json
{
  "proposalId": 12,
  "status": "OPEN",
  "tally": { "forDirect": 5, "forTotal": 5, "againstDirect": 2, "againstTotal": 2, "notCounted": 13, "eligibleVoters": 20, "isFinal": false },
  "myVote": {
    "status": "VOTED_DIRECT", "choice": "FOR", "wasEligible": true, "overrodeDelegation": false,
    "notCountedReason": null, "stoppedByOverride": false,
    "path": [{ "userId": 1, "fullName": "דנה לוי", "department": "תחזוקה", "role": "YOU", "choice": "FOR" }]
  },
  "serverTime": "2027-01-01T10:00:00Z"
}
```

- **First event:** the current result, immediately after connecting, so a late viewer is up to date. After that, one event for each vote in this proposal, and for each delegation change in the community. Quick changes may be combined into one event with the latest result, so always replace the old numbers.
- **Opening and closing** are announced without a request, within about 2 seconds. At closing time, the last event has `status` `CLOSED` and `isFinal` `true`, and the server ends the stream. A proposal that is already closed sends only that event.
- **The client must call `source.close()` when `isFinal` is `true`**, and when the user leaves the page.
- **`myVote` is only the viewer's own**, so it also changes live when a delegate votes, switches or cancels, or when the chain changes.
- A new registration changes `eligibleVoters`, but does not send an event by itself.
- **Errors** (`8`, `3`, `14`, `9`, in this order) are ordinary JSON responses. `EventSource` cannot read them and does not retry, so load the proposal with `GET /proposals/{id}` to find out the reason.
- **At most 5 open streams per user** (`STREAMS_PER_USER`), so open one only on the proposal page and not for every card of the list. Browsers also allow only 6 connections to one server over HTTP/1.1.
- The server sends a comment every 25 seconds to keep the connection alive, and ends each stream after 30 minutes (`STREAM_MAX_SECONDS`). The browser then reconnects by itself, and its session is checked again. Until then, a stream that is already open continues after a logout, so close it when the user logs out.

## 7. Delegation `[IMPLEMENTED]`

Source: `com.college.controllers.DelegationController`. Every endpoint requires the session cookie, otherwise HTTP 401 with code `8`. Every response has `Cache-Control: no-store`.

| Method | Path | Purpose |
| --- | --- | --- |
| GET | `/delegations/me` | My delegate, the chain behind them, and who delegates to me |
| PUT | `/delegations/me` | Choose a delegate, or replace the earlier one |
| DELETE | `/delegations/me` | Cancel the delegation |
| GET | `/delegations/candidates` | Everybody I could choose, with search |
| GET | `/delegations/stream` | My live delegations (Server-Sent Events) |

- **One general delegate per member**, for all proposals. A personal vote overrides it for one proposal only, and cancelling that vote brings it back.
- Delegations are transitive: if Noa chose Omer and Omer chose Yael, Yael's vote also counts for Noa.
- A change counts at once in every proposal that is not closed, and **never** in a closed one: its result and every member's `myVote` are frozen.
- **The delegator is always the logged-in user.** `delegatorId`, `userId`, `email`, `scope` and any other field or parameter are ignored.

### Privacy

- **Who delegates to me** is returned only to me. No path or parameter asks about another member. Only direct delegators are named; the members behind them are only counted (`transitiveBehindCount`).
- **Emails** are returned only in `/delegations/*`, to logged-in community members, so that two people with the same name and department can be told apart. They never appear in `myVote.path`, `cyclePath`, votes, proposals or logs.
- **Vote choices** of other members stay private, with one exception: `myVote.path` shows how the member who decides *my* vote voted (section 6).
- `wouldCreateCycle` and `cyclePath` unavoidably tell me that somebody delegates to me indirectly.
- Members of the simulation or of the 4-member scenario get 404 with code `9` from every endpoint here. They are never candidates and cannot be chosen.

### `GET /delegations/me`

```json
{
  "success": true,
  "errorCode": null,
  "delegate": { "id": 2, "fullName": "עומר כהן", "department": "הנדסה", "email": "omer@airflow.co.il" },
  "outgoingChain": [
    { "id": 2, "fullName": "עומר כהן", "department": "הנדסה", "email": "omer@airflow.co.il" },
    { "id": 3, "fullName": "יעל ישראלי", "department": "מטה והנהלה", "email": "yael@airflow.co.il" }
  ],
  "incoming": {
    "directCount": 1,
    "totalDelegatedCount": 3,
    "effectiveVotingPower": 4,
    "directDelegators": [
      { "id": 9, "fullName": "דן לוי", "department": null, "email": "dan@airflow.co.il", "transitiveBehindCount": 2 }
    ]
  },
  "serverTime": "2027-01-01T10:00:00Z"
}
```

| Field | Meaning |
| --- | --- |
| `delegate` | The chosen delegate, or `null` |
| `outgoingChain` | The delegate, the delegate's delegate, and so on, in order. Empty without a delegate |
| `directCount` | Members who chose me |
| `totalDelegatedCount` | Members who chose me, directly or through others |
| `effectiveVotingPower` | `1 + totalDelegatedCount`: how many votes my personal vote decides, if none of them votes personally |
| `directDelegators` | Sorted by name. `transitiveBehindCount` is how many more members come through this one |

`department` can be `null` everywhere.

### `GET /delegations/candidates`

Optional query parameters, both up to 255 characters after trimming. An empty one means "all".

- `q`: part of a name, department or email, in upper or lower case. `%` and `_` are ordinary characters.
- `department`: an exact department name.

```json
{
  "success": true,
  "errorCode": null,
  "candidates": [
    { "id": 2, "fullName": "עומר כהן", "department": "הנדסה", "email": "omer@airflow.co.il", "isCurrentDelegate": true, "wouldCreateCycle": false }
  ],
  "departments": ["הנדסה", "מטה והנהלה"],
  "serverTime": "2027-01-01T10:00:00Z"
}
```

- Everybody in the community except the caller, sorted by name and then by email. There are no pages.
- `departments` lists the departments of all candidates, whatever the filters are.
- `wouldCreateCycle` is a warning to show before the click: this member already delegates to the caller, directly or not. The server checks again on every `PUT`.

### `PUT /delegations/me`

```json
{ "delegateId": 2 }
```

Returns HTTP 200 with the same body as `GET /delegations/me`. Choosing the current delegate again changes nothing. A refused choice leaves the earlier delegate as it was.

A choice that would close a cycle returns HTTP 409 with the exact cycle, in order, starting and ending with the caller:

```json
{
  "success": false,
  "errorCode": 16,
  "message": "בחירה זו יוצרת מעגל האצלה ולכן אינה אפשרית",
  "cyclePath": [
    { "id": 3, "fullName": "יעל ישראלי", "department": "מטה והנהלה" },
    { "id": 1, "fullName": "נועה לוי", "department": "מוצר ועיצוב" },
    { "id": 2, "fullName": "עומר כהן", "department": "הנדסה" },
    { "id": 3, "fullName": "יעל ישראלי", "department": "מטה והנהלה" }
  ]
}
```

### `DELETE /delegations/me`

No body. Returns the same as `PUT`, with `delegate` `null`. Succeeds also when there was no delegate.

### Errors of delegation

| Problem | HTTP | Code | `message` |
| --- | --- | --- | --- |
| `delegateId` missing, or not a positive whole JSON number | 400 | `3` | יש לבחור נציג מהרשימה. |
| Search text or department too long | 400 | `3` | טקסט החיפוש ארוך מדי. |
| Malformed JSON, body or address | 400 | `3` | הבקשה אינה תקינה. |
| Choosing yourself | 400 | `15` | לא ניתן לבחור בעצמך כנציג |
| The choice would close a cycle | 409 | `16` | בחירה זו יוצרת מעגל האצלה ולכן אינה אפשרית |
| Unknown member, or not in the community | 404 | `17` | העובד שנבחר לא נמצא בקהילת AirFlow |
| Too many changes | 429 | `18` | בוצעו יותר מדי שינויי נציג בדקה האחרונה, נסו שוב בעוד רגע |
| Too many open streams | 429 | `14` | יותר מדי חלונות פתוחים. סגרו חלון ונסו שוב. |

- **Order for `PUT`:** `18`, `8`, `3`, `9`, `15`, `17`, `16`. Malformed JSON returns `3` before everything else.
- **Limit:** 30 changes per minute for one user (`DELEGATIONS_PER_USER_PER_MINUTE`), `PUT` and `DELETE` together, and 120 for one IP address (`DELEGATIONS_PER_IP_PER_MINUTE`). It works like the limit for votes, and is counted separately from it.

### `GET /delegations/stream`

```js
const source = new EventSource(`${baseUrl}/delegations/stream`, { withCredentials: true });
source.addEventListener("delegation", (event) => setDelegation(JSON.parse(event.data)));
```

Every event is named `delegation`. Its data is the viewer's own state: the body of `GET /delegations/me` without `success` and `errorCode`.

- **First event:** the current state, immediately after connecting. Then one event after **every** delegation change in the community, also when the viewer's own state is the same, because a distant change can alter `wouldCreateCycle`. If the list of candidates is open, load it again on every event. Quick changes may be combined into one event.
- There is no last event: call `source.close()` when the user leaves the page or logs out.
- Heartbeats, the 30-minute limit and reconnecting work as in section 6. **At most 5 open streams per user**, counted separately from live results.
- **Browsers allow only 6 connections to one server over HTTP/1.1, for all tabs together.** A tab with both streams open uses two of them, so open each stream only where it is shown.

## 8. Simulation `[PLANNED — to be finalized per feature]`

Launch a new simulated vote repeatedly, using the same engine and the same live results (section 6) as real votes. Data stays separate from the real community and the 4-member scenario. Only simulation responses may pair voter names with choices, and only for simulated users.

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
| 2026-12-31 | Stage 3: `PUT` and `DELETE /proposals/{id}/vote`, `GET /proposals/{id}/stream`; `tally` and `myVote` in every proposal; error codes 11–14. The planned `ERROR_CODE_PROPOSAL_NOT_OPEN` became 11 and 12, `ERROR_CODE_NOT_ELIGIBLE` is code 9, and `ERROR_CODE_PROPOSAL_IMMUTABLE` is not needed, because no such endpoint exists |
| 2027-01-01 | Stage 4: `/delegations/*`; error codes 15–18; totals include delegated votes. `myVote` has five new fields and the status `VOTED_DELEGATED`, and `tally` events now have `myVote`. The earlier plan to hide a delegate's choice was replaced: the path shows the choice of the member who decides the caller's vote |
