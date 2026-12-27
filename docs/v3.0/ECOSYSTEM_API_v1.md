# BT BIOS v3.0 — Ecosystem API v1

Companion to [`BT_BIOS_v3.0_Specification.md`](../BT_BIOS_v3.0_Specification.md) §13.
Authoritative for the local API contract between BT BIOS and BT applications.

- Transport: HTTP/1.1 subset over a local TCP socket bound to `127.0.0.1`.
- Default port: `7777` (configurable, persisted).
- Format: UTF-8 JSON (`application/json; charset=utf-8`).
- API version: **1** (`btbios.api.v1`), negotiated with `X-BT-BIOS-Version`.
- Auth: `Authorization: Bearer <token>`.
- No shell/exec endpoint exists, in any version.

---

## 1. Identity, registration, and permissions

### 1.1 Identity

An application is identified by **both**:

1. `package_name` (e.g., `com.btsoftware.assistant`), and
2. `cert_sha256` — SHA-256 of the app's signing certificate.

Both must match a row in `app_registration` with `is_active = 1`. A mismatch is `403 IDENTITY_MISMATCH`
and a security log entry.

Registration is **user-approved in the BIOS UI**, not self-service over the API. The user sees the
package, label, certificate fingerprint, and requested permissions, and approves or denies.

### 1.2 Permissions

| Permission | Allows |
|---|---|
| `health:read` | `GET /v1/health` |
| `event:read` | `GET /v1/events` |
| `event:write` | `POST /v1/events` |
| `commitment:read` | `GET /v1/commitments` |
| `commitment:write` | `POST /v1/commitments`, `PATCH /v1/commitments/{id}` |
| `ledger:summary` | `GET /v1/ledger/summary` (aggregates only) |
| `ledger:read` | `GET /v1/ledger/entries` (still redacted; never raw notification text) |
| `habit:read` | `GET /v1/habits` |
| `intent:write` | `POST /v1/intents` |

Rules:

- Least privilege: an app is granted only what the user approves.
- Permissions are checked **server-side on every request**, against the caller identity.
- Request parameters cannot widen scope (e.g., `ledger:summary` cannot request raw text).
- Revocation takes effect immediately.

### 1.3 Token

- 32 random bytes, base64url, encrypted at rest.
- Sent as `Authorization: Bearer <token>`.
- Rotation invalidates prior tokens.
- Tokens appear in no logs or exports.

---

## 2. Protocol

### 2.1 Request headers

| Header | Required | Meaning |
|---|---|---|
| `Authorization` | yes | `Bearer <token>` |
| `X-BT-BIOS-Version` | yes | Client's API version (integer) |
| `X-BT-Request-Id` | yes | Client UUID for idempotency |
| `X-BT-Timestamp` | yes (state-changing) | Epoch millis; ±5 min window |
| `X-BT-Nonce` | yes (state-changing) | Unique per request; replay cache |
| `Content-Type` | yes (body) | `application/json; charset=utf-8` |

Missing/invalid auth → `401`. Unsupported version → `409 API_VERSION_UNSUPPORTED`. Replayed nonce →
`409 REPLAY_DETECTED`. Stale timestamp → `400 TIMESTAMP_OUT_OF_WINDOW`.

### 2.2 Response envelope

Success:

```json
{
  "ok": true,
  "api_version": 1,
  "request_id": "b1c0...",
  "data": { }
}
```

Error:

```json
{
  "ok": false,
  "api_version": 1,
  "request_id": "b1c0...",
  "error": {
    "code": "PERMISSION_DENIED",
    "message": "Human-readable, non-sensitive message",
    "details": { }
  }
}
```

Error messages never contain SQL, file paths, raw notification text, or stack traces.

### 2.3 Error codes

| HTTP | Code | Meaning |
|---|---|---|
| 400 | `MALFORMED_REQUEST` | Body/JSON invalid |
| 400 | `SCHEMA_VIOLATION` | Failed schema validation |
| 400 | `TIMESTAMP_OUT_OF_WINDOW` | Stale/future timestamp |
| 401 | `AUTH_REQUIRED` | Missing/invalid token |
| 403 | `IDENTITY_MISMATCH` | Package/cert mismatch |
| 403 | `PERMISSION_DENIED` | Grant absent |
| 404 | `NOT_FOUND` | Unknown path or id |
| 405 | `METHOD_NOT_ALLOWED` | | 
| 409 | `API_VERSION_UNSUPPORTED` | Version mismatch |
| 409 | `REPLAY_DETECTED` | Nonce reused |
| 409 | `DUPLICATE_EVENT` | `event_id` already processed |
| 413 | `PAYLOAD_TOO_LARGE` | Over size cap |
| 429 | `RATE_LIMITED` | Back off |
| 500 | `INTERNAL_ERROR` | Generic; details logged, not returned |
| 503 | `BIOS_UNAVAILABLE` | Service disabled/degraded |

### 2.4 Limits

| Limit | Default |
|---|---|
| Request body | 64 KiB |
| Response body | 1 MiB |
| `GET /v1/events` page | 200 |
| `GET /v1/commitments` page | 200 |
| Rate limit | 120 requests/min/app, burst 20 |
| Auth failure throttle | exponential, max 120 s |
| Replay cache | 10 000 nonces / 10 min |

---

## 3. Endpoints

### 3.1 `GET /v1/health`

Permission: `health:read`.

```json
{
  "ok": true,
  "api_version": 1,
  "request_id": "…",
  "data": {
    "status": "OK",
    "listener_state": "ACTIVE",
    "service_state": "ACTIVE",
    "database_state": "OK",
    "ai_state": "UNAVAILABLE",
    "shizuku_state": "UNAVAILABLE",
    "queue_depth": 0,
    "last_heartbeat_utc_millis": 1760000000000,
    "rules_version": 7,
    "schema_version": 1
  }
}
```

### 3.2 `GET /v1/events`

Permission: `event:read`.

Query: `since_utc_millis` (exclusive), `source_type`, `limit` (≤ 200), `cursor`.

Returns normalised events only — never raw notification text. `RawNotification` is never exposed.

```json
{
  "ok": true,
  "api_version": 1,
  "request_id": "…",
  "data": {
    "events": [
      {
        "event_id": "…",
        "source_type": "notification",
        "source_package": "com.google.android.apps.messaging",
        "event_time_utc_millis": 1760000000000,
        "structured_summary": "sender_key_hash=…; category=financial; outcome=ACCEPTED"
      }
    ],
    "next_cursor": "…"
  }
}
```

### 3.3 `POST /v1/events`

Permission: `event:write`.

Body:

```json
{
  "event_id": "client-uuid",
  "schema_version": 1,
  "source_type": "bt_playback",
  "occurred_at_utc_millis": 1760000000000,
  "payload": { "app": "com.btsoftware.player", "state": "started", "track_id": "…" }
}
```

Rules: `event_id` is idempotent; duplicate → `409 DUPLICATE_EVENT` (or `200` with `duplicate: true`,
implementation choice, documented). Unknown `source_type` → `SCHEMA_VIOLATION`. BIOS never trusts a
client-supplied package name; the identity comes from the TLS-less socket peer only via token scope,
and the payload's `app` must match the caller's registered package.

### 3.4 `GET /v1/commitments`

Permission: `commitment:read`. Query: `state`, `due_before_utc_millis`, `limit`, `cursor`.

```json
{
  "data": {
    "commitments": [
      {
        "commitment_id": "…",
        "who": "…",
        "what": "…",
        "due_at_utc_millis": 1760000000000,
        "due_at_zone": "Africa/Harare",
        "state": "CONFIRMED",
        "source_type": "rule"
      }
    ]
  }
}
```

Pending (unconfirmed) commitments are marked `state: "PENDING"`; clients must not treat them as facts.

### 3.5 `POST /v1/commitments`

Permission: `commitment:write`.

```json
{
  "who": "…",
  "what": "…",
  "due_at_utc_millis": 1760000000000,
  "due_at_zone": "Africa/Harare",
  "source_type": "bt_app",
  "source_id": "com.btsoftware.learning"
}
```

Validation: `who` ≤ 80, `what` ≤ 280, zone valid, due date ≤ 1 year future, source app = caller.
Creates `PENDING` or `CONFIRMED` according to the user's default; a client can never create a
`USER_CONFIRMED` financial fact.

### 3.6 `PATCH /v1/commitments/{id}`

Permission: `commitment:write`. Actions: `confirm`, `done`, `skip`, `snooze` (`until_utc_millis`),
`reschedule` (`due_at_utc_millis`, `due_at_zone`), `edit` (`who`, `what`).

All actions are recorded in `ReminderHistory`. Unknown id → `404`.

### 3.7 `GET /v1/ledger/summary`

Permission: `ledger:summary`. Aggregates only; no raw text, no references unless the user has enabled
reference visibility.

```json
{
  "data": {
    "window_start_utc_millis": 1759300000000,
    "window_end_utc_millis": 1760000000000,
    "by_currency": [
      { "currency_code": "USD", "credits_minor": 12500, "debits_minor": 8000, "entry_count": 12 }
    ],
    "unverified_count": 2,
    "pending_review_count": 3
  }
}
```

### 3.8 `GET /v1/ledger/entries`

Permission: `ledger:read`. Returns entries with state badges; never raw notification text, never the
raw extras. References are masked unless explicitly enabled.

### 3.9 `GET /v1/habits`

Permission: `habit:read`. Returns habits with `display_confidence`, `state`, `explanation`; never raw
contact identifiers.

### 3.10 `POST /v1/intents`

Permission: `intent:write`. Triggers an approved, allowlisted action (e.g., "nudge now", "start
focus"). Body:

```json
{
  "intent": "nudge_now",
  "params": { "category": "study" }
}
```

Unknown intents are rejected. Intents are allowlisted in BIOS configuration; a client cannot invent
one. `shizuku_exec` is never reachable through this endpoint.

---

## 4. Schemas

JSON Schemas live in `schemas/api/api.schema.json` (definitions for the health, event, commitment,
ledger-summary, habit, intent, and error envelopes). The server validates every request and response
against these definitions.

Validation is server-side before any side effect. Unknown fields are rejected in strict mode.

---

## 5. Versioning and compatibility

- The API version is an integer in the path (`/v1/...`) and in `X-BT-BIOS-Version`.
- Additive changes (new optional field, new endpoint) → minor documentation bump, still `v1`.
- Breaking changes → `v2`; `v1` remains supported for a documented migration window.
- A client sending a higher version than the server supports gets `409 API_VERSION_UNSUPPORTED`.
- A client sending a lower version gets a `Deprecation` warning header; the server continues to serve
  it during the window.

---

## 6. Security invariants (tested)

1. Bind `127.0.0.1` only.
2. Every request authenticated; no anonymous endpoint except `404` for unknown paths.
3. Permission checked per request, server-side.
4. Identity = package + certificate.
5. Body/response size caps enforced.
6. Rate limit and auth throttling enforced.
7. Replay cache enforced for state-changing endpoints.
8. No shell endpoint; no endpoint returns raw notification text.
9. Errors redacted.
10. All requests logged with redacted metadata.
11. API can be disabled by the user; disabled → no socket bound.

Threat model honesty: loopback is reachable by other apps on the device. The token + least-privilege
grants + audit are the controls; this is not isolation. Apps with the token can do anything their grants
allow. Token storage is encrypted; the user is told to keep the device physically secure.

---

## 7. Example session

```http
GET /v1/health HTTP/1.1
Host: 127.0.0.1:7777
Authorization: Bearer 3f9a…
X-BT-BIOS-Version: 1
X-BT-Request-Id: 8f21…
```

```json
{"ok":true,"api_version":1,"request_id":"8f21…","data":{"status":"OK","queue_depth":0}}
```

```http
POST /v1/commitments HTTP/1.1
Host: 127.0.0.1:7777
Authorization: Bearer 3f9a…
X-BT-BIOS-Version: 1
X-BT-Request-Id: 8f22…
X-BT-Timestamp: 1760000000000
X-BT-Nonce: 1f0c…
Content-Type: application/json; charset=utf-8

{"who":"Pat","what":"Submit assignment","due_at_utc_millis":1760086400000,"due_at_zone":"Africa/Harare","source_type":"bt_app","source_id":"com.btsoftware.learning"}
```

```json
{"ok":true,"api_version":1,"request_id":"8f22…","data":{"commitment_id":"…","state":"PENDING","requires_confirmation":true}}
```
