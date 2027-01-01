# Mobile Readiness — React Native

**Documentation only.** No mobile code, mobile endpoint or mobile setting exists yet, and none may be added until it is explicitly requested. This file lists what must be decided or changed on the server when a React Native app connects to it.

**Standing rule:** at the end of every feature stage, review what changed and add new considerations here (see [CLAUDE.md](../CLAUDE.md)).

Status: **Decide** = needs a team decision. **Change** = the server will need work. **App** = the app must handle it. **Ready** = works as it is.

## 1. Most important, in order

| # | Point | Status |
| --- | --- | --- |
| 1 | With reCAPTCHA active, a native app cannot log in or register, because v3 tokens come from a web page | Change |
| 2 | The session token exists only in an `HttpOnly` cookie; Bearer is not supported | Decide |
| 3 | A real phone needs a reachable address, and HTTPS before `AUTH_COOKIE_SECURE=true` | Change |
| 4 | Many phones share one mobile-network IPv4 address and therefore one login limit | Decide |
| 5 | `GET /proposals` returns everything, without pages (postponed on 2026-12-31) | Change |
| 6 | Live results and live delegations use `EventSource`, which React Native does not have | Decide |

## 2. Stage 1 — Auth and security

### Session: cookie or Bearer (`AuthController`, `AuthService`)

- **Today:** the raw token is sent only in `Set-Cookie`. `UserResponse` never contains it, and an `Authorization` header is ignored.
- **Option A, keep the cookie:** React Native's `fetch` uses the phone's native cookie storage, so it may work without server changes. The behavior differs between iOS, Android and library versions, so test it on real devices: after an app restart, after logout, and with `Max-Age`.
- **Option B, Bearer with secure storage:** the app stores the token in the Keychain / Keystore (for example Expo `SecureStore`), never in `AsyncStorage`. This needs a login response that contains the token. Use a separate mobile endpoint, so that the web login never exposes its token to JavaScript.
- **Must stay the same either way:** 32 random bytes, only the SHA-256 hash in `tokens`, a DB check on every request, and revocation on logout. `AuthService.resolveAuthenticatedUser(rawToken)` already takes only a raw token, so a Bearer reader can call it without changing it. Do not switch to JWT, which cannot be revoked the same way.
- If a request carries both a cookie and a Bearer token, reject it or define one order. Two identities in one request must never be possible.
- `SameSite=Lax` protects the web from CSRF. A Bearer header is not sent automatically, so it does not need this; the cookie still does.
- **Logout** must revoke the token on the server **and** delete it from the phone.
- **Session length:** 24 hours by default, at most 7 days, not extended by use. Mobile users expect longer. Decide between logging in again and a refresh token that is replaced on every use.
- **One session per browser:** login revokes the previous session only when the request carries its cookie. A Bearer app must revoke its old token explicitly.
- `401` with code `8` means: delete the stored token and show the login screen.

### reCAPTCHA (`GoogleRecaptchaVerifier`, `CaptchaVerifier`)

- reCAPTCHA v3 runs a script on a web page of a registered domain. A native screen cannot create such a token, so `strict`, or `auto` with a key, answers every mobile login with `403` and code `6`.
- Options: Google's mobile SDK (reCAPTCHA Enterprise, with other keys and another verification API), app attestation (Play Integrity and App Attest), or a small web page inside a WebView.
- Add it as another `CaptchaVerifier` implementation, and check current Google documentation first.
- **Never skip the check because the client says it is mobile** (`platform=mobile`, `User-Agent`, or a missing `Origin`). Anyone can send that, so it would switch off protection for the web too.
- Expected actions `login` and `register` and the minimum score of `0.7` were chosen for the web; a mobile provider may score differently.

### CORS and `Origin` (`WebConfig`)

- CORS is enforced by browsers. A native request normally has no `Origin`, and the server already accepts it, like `curl`. **Ready.**
- A missing `Origin` proves nothing about the caller, so never use it for permissions.
- Expo in a web browser, and WebViews, do send an `Origin`. Add the exact address to `CORS_ALLOWED_ORIGINS`; `*` is rejected at startup.
- Allowed request headers are only `Content-Type` and `Accept`. `Authorization` would be needed only for a Bearer client in a browser. `PATCH` is not an allowed method.
- A disallowed origin gets a plain-text `403`, not `BasicResponse`, so the app must not assume that every error is JSON.

### Addresses and HTTPS

| App runs on | Server address |
| --- | --- |
| iOS simulator | `http://localhost:8080` |
| Android emulator | `http://10.0.2.2:8080` (`localhost` is the emulator itself) |
| Real phone | `http://<computer's LAN address>:8080`, on the same Wi-Fi, with port 8080 allowed in the firewall |

- The server sets no `server.address`, so it already listens on all network interfaces.
- Release builds of iOS and Android block plain HTTP by default. Development exceptions must not reach a release build.
- With `AUTH_COOKIE_SECURE=true`, a cookie is not stored over plain HTTP. Use this setting only with HTTPS.
- A cookie belongs to one host: moving between `localhost`, `10.0.2.2` and a LAN address requires a new login.

### Request rules (`SecurityFilter`)

- A JSON string sent with `fetch` has a `Content-Length`. **Ready.**
- Streamed or chunked bodies are rejected with `411`, and bodies over 16 KB with `413`. Uploading images would need a separate, larger limit for that endpoint only.
- `Content-Type: application/json` is required, otherwise `415`.
- `Cache-Control: no-store` also applies to the app: do not keep responses in unencrypted storage. The other security headers matter only to browsers and do no harm.

### Rate limits (`IpRateLimiter`, `LoginAttemptService`)

- Mobile networks often put many customers behind one IPv4 address. They would share 60 logins and 30 registrations a minute. Measure this before raising the limits, or add a limit per device that a client cannot simply change.
- On IPv6, a /64 network counts as one client. A phone usually has its own.
- When a phone moves between Wi-Fi and mobile data, its address changes. Sessions are not tied to an address, so the user stays logged in. **Ready.**
- `429` has no `Retry-After` header. The app should wait (the login cooldown is 60 seconds) and never retry in a loop.
- Behind a proxy, configure the trusted proxy first (see [PROJECT_CONTEXT.md](../PROJECT_CONTEXT.md), "Public deployment checklist"), or all phones share one limit.

### Error codes and DTOs

- Base logic on `errorCode`, not on `message` or on the HTTP status alone. Copy the codes from `ErrorCodes`; they are never renumbered.
- Handle an unknown code as a general error, because an installed app can be older than the server.
- Every `400` in `/proposals` has a Hebrew `message` that can be shown as it is. Other endpoints mostly send only the code.
- `GET /get-system-info` reports codes `1` and `2` with HTTP `200`.
- Responses never contain password hashes, tokens or SQL. `UserDto` contains only the user's own email. **Ready.**
- Fields may be added later, so the app must ignore unknown ones. Installed apps cannot be updated at once: removing or renaming a field needs a transition period or a versioned path.

### Input on a phone

- Turn off auto-capitalization, auto-correct and smart punctuation in the email and password fields. A curly quote or a Hebrew letter in a password is rejected as non-ASCII.
- The password rules must match `PasswordPolicy`, like `authValidation.js` on the web. Share that file instead of writing a third copy.

## 3. Stage 2 — Proposals

- **Times:** always ISO-8601 in UTC with `Z`. Milliseconds appear only when they are not zero (`10:00:00Z` or `10:00:00.123Z`), so parse them as dates and never compare them as text. Convert to local time only for display.
- **Sending times:** `opensAt` and `closesAt` need an offset or `Z`. `Date.toISOString()` is correct; a date picker's local text without an offset is rejected.
- **`serverTime`:** phone clocks can be wrong. Keep `offset = serverTime - phoneTime` from each response and use it for countdowns. When a countdown ends, or the app returns from the background, load the data again instead of changing the status locally.
- **Publishing:** "open now" should send `openNow: true`, not the phone's time. Otherwise a clock more than 60 seconds slow makes the request fail.
- **Lost connection while publishing:** the proposal may already be stored, and it cannot be deleted. The app must reload the list before offering "try again". A repeated-request key (idempotency key) is worth considering on the server. **Decide.**
- **Topics:** the six values are defined once, in `ProposalTopic`. The Hebrew names are in [api-contract.md](api-contract.md), section 5. Share one constants file between web and mobile. Show a new, unknown topic as text instead of crashing.
- **Payload size:** `GET /proposals` returns every proposal with its full description, up to about 4 KB of Hebrew each, so 500 long proposals are about 2 MB. Before the community grows, add pages (cursor-based, because the order changes with time) and shorten descriptions in the list. Render with `FlatList`. Decided on 2026-12-31: no pages for now.
- **Counts** cover the whole community, not the filtered list, so they stay correct with pages.
- **Immutable:** there is no edit or delete, so title, description and times can be cached in memory. `status` cannot, because it depends on the time.
- **Text length** is counted in UTF-16 units, exactly like JavaScript's `length`. Descriptions can contain `\n`.
- **Right-to-left:** direction marks are removed on the server, so the app must set the text direction itself.
- **Rate limit:** 5 new proposals a minute per user, on all devices together. Disable the button while sending.

## 4. Stage 3 — Voting and live results

### Live results (`GET /proposals/{id}/stream`)

- **No built-in `EventSource`:** React Native does not include it, and its `fetch` does not normally give access to a response while it is still arriving. Options: a library such as `react-native-sse` (check that it is maintained and works with our cookie), Expo's streaming `fetch`, or polling. **Decide.**
- **Cookie or Bearer:** a browser's `EventSource` can send only cookies, not an `Authorization` header. Mobile libraries usually allow headers. If Bearer is chosen, this endpoint must accept it in the header. Never put the token in the URL, where logs and proxies would keep it.
- **Polling as a fallback:** `GET /proposals/{id}` returns the same `tally`, so an app can load it every 5–10 seconds while the page is visible. This needs no server change. **Ready.** Stop when `isFinal` is `true`. Many phones behind one address are not a problem, because reading is not limited.
- **Background:** iOS and Android suspend an app in the background, and its connection dies without a message. Close the stream when `AppState` leaves `active`, and open a new one on return. The first event is always the complete current result, so nothing has to be caught up. **Ready.**
- **Forgotten connections:** if the app does not close the stream, the server notices only when it next writes, at most 25 seconds later, or longer when the phone lost its network without closing the connection. Until then it counts towards the limit of 5 streams per user, on all devices together.
- **Battery and mobile data:** a heartbeat every 25 seconds keeps the radio awake. Open a stream only on the proposal page, never for the list.
- **Reconnecting:** wait longer after every failure, with a random part, so that thousands of phones do not return in the same second after a server restart. A stream also ends by itself every 30 minutes.
- **Results after closing** should reach people who do not have the app open. That needs push notifications, which are not planned yet.

### Voting (`PUT` and `DELETE /proposals/{id}/vote`)

- **Lost connection:** both requests are safe to repeat. `PUT` sets the choice and does not add a vote, and `DELETE` succeeds also without a vote. The app can send the same request again without asking the user. **Ready.**
- **An old request that arrives late:** if a repeated `FOR` arrives after a newer `AGAINST`, the last one to arrive wins. Send one request at a time, and cancel the waiting one before sending a new choice.
- **Do not keep votes for later:** a vote stored offline may arrive after the closing time and gets `409` with code `12`. Show the vote as counted only after the server's answer.
- `409` with code `11` or `12` means that the phone's clock or data is old: load the proposal again.
- **Limits:** 30 vote requests a minute per user and 120 per address, then `429` with code `13`. Phones on one mobile network can share an IPv4 address, so check the second number before a large release.
- `myVote.status` got another value in stage 4. An installed app must show an unknown one as a general text.

## 5. Stage 4 — Delegations

### Live delegations (`GET /delegations/stream`)

- Everything in section 4 about `EventSource`, cookies, batteries and reconnecting applies here too.
- **Polling as a fallback:** `GET /delegations/me` returns the same data as an event. Loading it when the screen opens, after every change and every 15–30 seconds while it is visible is enough. This needs no server change. **Ready.**
- **Background:** close the stream when `AppState` leaves `active`. After returning, the first event is the complete current state. **Ready.**
- **Never ends by itself:** unlike live results, there is no final event, so the app must close the stream when the screen closes and after a logout.
- **Many events:** every viewer gets an event after every change in the community, also when nothing changed for them. Compare before drawing again. For thousands of phones, the server should send only real changes. **Change**, before a large release.
- **Becoming a delegate** is worth a push notification, because the member is probably not looking at the screen. Not planned yet.

### Choosing a delegate (`/delegations/me`, `/delegations/candidates`)

- **Lost connection:** `PUT` and `DELETE` are safe to repeat. **Ready.** Send one at a time: if an old request arrives late, the last one to arrive wins.
- **The warning can be old:** `wouldCreateCycle` was true when the list was loaded. The app must handle `409` with code `16` also for a member without a warning.
- **Cycle explanation:** the `409` response has `cyclePath`, in order, starting and ending with the caller. Draw it in the app's own dialog; there is no need to load anything else. It contains no emails.
- **The lock:** simultaneous changes wait for each other on the server, usually for a few milliseconds. A normal request timeout (10 seconds or more) is enough. If it expires, the change may still have been stored: load `GET /delegations/me` before showing an error.
- **Payload size:** the candidate list returns the whole community, about 200 bytes for each member (1,200 members are about 250 KB). Search with `q` instead of loading everything, wait about 300 ms after the last key, and use `FlatList`. Pages will be needed for larger communities. **Change.**
- **Search:** a phone keyboard may add a space at the end; the server removes it.

### Privacy on a phone

- The names and emails of incoming delegators belong only to the logged-in member. Keep them in memory, not in `AsyncStorage`, in logs, in analytics or in crash reports, and delete them at logout.
- Push notifications appear on a locked screen: never write who delegated or how somebody voted in their text.
- `myVote.path` shows how the deciding member voted. Hide it in the app switcher preview, as banking apps do. **App.**

### Vote path

- `myVote` has new fields, and the path can be as long as the longest chain. Show the first and last steps and let the user open the rest.
- The diagram must read from right to left, and the direction of the arrows must not depend on the phone's language.
- An unknown `role` or `notCountedReason` must be shown as a general step, not crash the app.

## 6. History

| Stage | Date | Reviewed |
| --- | --- | --- |
| 1 — Auth and security | 2026-12-31 | Retrospective review of `AuthController`, `AuthService`, `SecurityFilter`, `WebConfig`, `GoogleRecaptchaVerifier`, rate limits, error codes and DTOs |
| 2 — Proposals | 2026-12-31 | `/proposals` endpoints, times, topics, payload size |
| 3 — Voting and live results | 2026-12-31 | Vote endpoints, `tally` and `myVote`, the event stream, new limits and error codes |
| 4 — Delegations | 2027-01-01 | `/delegations` endpoints, live delegations, `cyclePath`, the new `myVote` fields, privacy of incoming delegators |
