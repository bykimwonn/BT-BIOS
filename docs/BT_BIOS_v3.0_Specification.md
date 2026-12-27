# BT BIOS v3.0 — Production-Ready Implementation Specification

> **Master specification.** This document is the implementation contract for BT BIOS v3.0. Companion
> documents carry the detailed schemas and plans; where they elaborate this document, this document
> remains authoritative on scope, principles, and acceptance.

---

## Document control

| Field | Value |
|---|---|
| Project | BT BIOS |
| Android package | `com.btsoftware.bios` |
| Specification version | 3.0.0 |
| Status | Engineering baseline, pre-implementation |
| Target device | Xiaomi Redmi 14C · Android 14 / HyperOS · MediaTek Helio G81 · 4 GB RAM class |
| Primary language | Kotlin |
| Persistence | Room + SQLCipher |
| Governing input | "MASTER ENGINEERING DIRECTIVE: BT BIOS v3.0" |
| Date | 2026-12-26 |
| Supersedes | v2.1 (not present in the repository; reconstructed from the directive's preservation list) |
| Audience | Android systems architects, Kotlin engineers, ML engineers, security reviewers, QA |
| Distribution | Private / side-loaded; not a Google Play title |

**Provenance and truncation note.** The governing directive was received truncated inside §14 (Performance
Requirements), mid-sentence: *"Never perform AI inference or expensive database work on…"*. Sections 14
onward are therefore an explicit engineering completion of that directive, not a transcription. Every
completed or interpreted item is marked `[Interpretation]`. All material before §14 is traceable to the
directive; Appendix E maps each directive requirement to a section of this document.

---

## 0. Executive summary

BT BIOS v3.0 is a private, local-first intelligence service that observes a small, user-approved set of
device signals (notifications, call state, application usage), classifies them with a deterministic rules
engine, records financial evidence in a conservative ledger, learns a small set of opt-in habits, manages
user-confirmed commitments, and exposes a strictly permissioned local API to other BT applications.

The defining engineering property of v3.0 is **epistemic discipline**: the system distinguishes what it
*detected*, what it *parsed*, what the *user confirmed*, and what remains *unverified*. A notification is
evidence that a message was displayed, never proof that money moved. Every uncertain output becomes a
review item, not a fact.

The architecture is intentionally boring where boredom is safe: a single serialized event pipeline, an
append-only queue, transactional persistence, deterministic rules, and an AI engine that is invoked only
when rules decline and only through a bounded background worker. Android's background restrictions are
treated as a design input, not an obstacle to be bypassed. Where the platform cannot guarantee behaviour,
the system degrades to a safe state and tells the user.

---

## 1. Purpose, scope, and principles

### 1.1 Purpose

Produce a technically accurate, implementation-ready specification for BT BIOS v3.0 that:

1. Preserves the v2.1 vision, functionality, and development philosophy.
2. Corrects technical weaknesses, unrealistic assumptions, missing security controls, performance risks,
   and incomplete implementation details.
3. Documents every platform dependency explicitly (Android version, permission, manufacturer behaviour,
   hardware capability).
4. Is precise enough that an implementation team can build it without re-deriving architectural decisions.

### 1.2 In scope

- The complete Android application: sensors, rules engine, ledger, AI gateway, learning engine,
  commitment manager, background reliability, security, UI, ecosystem API, backup/restore.
- The default rule set and validated configuration contracts.
- Build, packaging, testing, and verification protocol.
- Migration from v2.1 behaviour.

### 1.3 Out of scope (unless explicitly stated)

- Any cloud service, account system, or server-side component.
- Any paid API or mandatory third-party AI.
- Root-only capabilities.
- Launcher, keyboard, or accessibility-service functionality.
- A conventional conversational chatbot.
- Cross-device sync.
- Google Play distribution (the app is private/side-loaded; Play policy is referenced only where it
  constrains design choices such as exact alarms and `USE_EXACT_ALARM`).

### 1.4 Non-negotiable principles

The fourteen principles from the directive are binding and are repeated here because they constrain every
later section. The implementation must enforce them structurally, not merely document them.

| # | Principle | Structural consequence |
|---|---|---|
| 1 | Rules first, AI second | AI is unreachable unless `RuleEngine` returns `DEFERRED_TO_AI`. No sensor writes to AI directly. |
| 2 | Local processing by default | No code path sends notification text, ledger data, or commitment data off-device. |
| 3 | No continuous AI inference | AI runs only in a single-in-flight `AiWorker` triggered by an explicit queue item. |
| 4 | No mandatory cloud AI or paid API | All features work with AI absent. `NoOpRuntime` is a supported configuration. |
| 5 | No root dependency | Shizuku is an optional enhancement; no feature blocks on it. |
| 6 | Shizuku optional | Every Shizuku action has a deterministic degraded response. |
| 7 | Deterministic fallback | Every probabilistic or privileged path has an explicit fallback. |
| 8 | Privacy protected | Retention, redaction, encryption, and least-privilege API are mandatory. |
| 9 | Low RAM and battery | Bounded buffers, no polling loops, adaptive polling, AI gated on memory/thermal/battery state. |
| 10 | Graceful degradation | Feature matrix (§3.8) defines the safe state for every missing permission/service. |
| 11 | No arbitrary shell execution | Shizuku execution is allowlisted, argument-validated, timeout-bounded. |
| 12 | Never silently discard events | Every ingest outcome is `ACCEPTED`, `DUPLICATE`, `REJECTED`, or `DEFERRED`, and is logged. |
| 13 | Never present uncertain finance as verified | Four-state transaction model (§6.3); uncertain states are visually distinct. |
| 14 | Observable and testable | Event console, structured logs, idempotency keys, rule fixtures, instrumentation hooks. |

### 1.5 Engineering interpretation rules

- **"Guarantee" is banned.** No requirement or design statement may assert guaranteed background survival,
  guaranteed model output, guaranteed notification delivery, or guaranteed manufacturer behaviour.
- **Every platform-dependent statement carries a status** (`VERIFIED`, `ASSUMED`, `UNVERIFIED`,
  `NOT_GUARANTEED`) per the README legend, with evidence or a validation step.
- **Uncertain input produces review items, never facts.**
- **Privilege is never assumed.** A capability check is performed immediately before use and the result is
  cached only for the duration of that operation.
- **Consent is per-source, per-purpose, revocable, and auditable.**

---

## 2. Platform, dependencies, and truthfulness rules

### 2.1 Target device profile

| Attribute | Value | Status |
|---|---|---|
| Device | Xiaomi Redmi 14C | `VERIFIED` (directive) |
| OS | Android 14 (API 34) / HyperOS | `VERIFIED` (directive) |
| SoC | MediaTek Helio G81 | `VERIFIED` (directive) |
| RAM class | 4 GB | `VERIFIED` (directive) |
| ABI | `arm64-v8a` (expected; confirm with `adb shell getprop ro.product.cpu.abi`) | `ASSUMED` |
| HyperOS background policy | Vendor-specific autostart/battery restrictions | `UNVERIFIED` — must be measured on-device |
| Shizuku availability | User-installed Shizuku app + ADB or root activation | `UNVERIFIED` — optional |
| LiteRT-LM runtime support | Runtime + model compatibility | `UNVERIFIED` — gated (§7.2) |
| FunctionGemma 270M availability/licence | Model distribution | `UNVERIFIED` — gated (§7.2) |

The specification targets `minSdk 26`, `targetSdk 34`, `compileSdk 34` as the engineering baseline
`[Interpretation]`. If the device ships Android 14, `targetSdk 34` is the natural ceiling; raising
`compileSdk`/`targetSdk` requires re-validating every API-level-dependent behaviour in §2.2.

### 2.2 Feature → API-level dependency table

| Capability | API | Fallback | Status |
|---|---|---|---|
| `NotificationListenerService` callbacks | 18 | none (core feature; permission must be granted) | `VERIFIED` |
| `NotificationListenerService.requestRebind` | 24 | none; rely on system rebind + watchdog | `ASSUMED` — verify signature against compileSdk |
| `NotificationChannel` | 26 | no channels below 26; notifications still posted | `VERIFIED` |
| `UsageStatsManager.queryEvents` | 21 | none | `VERIFIED` |
| `UsageEvents.Event.MOVE_TO_FOREGROUND/BACKGROUND` | 29 | `TYPE_WINDOW_STATE_CHANGED` inspection on older APIs | `ASSUMED` — verify constants |
| `TelephonyCallback` | 30 | `PhoneStateListener` on older APIs | `ASSUMED` — verify API level |
| `Notification.Action` + `RemoteInput` | 16 / 20 | none | `VERIFIED` |
| `POST_NOTIFICATIONS` runtime grant | 33 | notifications silently absent below grant | `VERIFIED` |
| `startForeground(id, notification, type)` | 29 | two-arg overload below 29 | `VERIFIED` |
| `specialUse` FGS type + subtype property | 34 | `dataSync`/`specialUse` re-evaluation on older APIs | `ASSUMED` — verify against API 34 reference |
| `SCHEDULE_EXACT_ALARM` / `canScheduleExactAlarms` | 31 | inexact `setAndAllowWhileIdle` | `VERIFIED` |
| `USE_EXACT_ALARM` | 33 | not used (policy-restricted) | `VERIFIED` |
| `getCurrentThermalStatus` | 29 | no thermal gating below 29 | `VERIFIED` |
| `NotificationManager.getCurrentInterruptionFilter` | 23 | skip DND check below 23 | `ASSUMED` |
| `PackageManager.GET_SIGNING_CERTIFICATES` | 28 | `GET_SIGNATURES` on older APIs | `VERIFIED` |
| Package visibility (`<queries>`) | 30 | no visibility filtering below 30 | `VERIFIED` |
| `RECEIVER_EXPORTED` / `RECEIVER_NOT_EXPORTED` | 33 | manifest-declared exported flag below 33 | `VERIFIED` |
| `PendingIntent.FLAG_IMMUTABLE` | 23 | mutable PI with explicit component below 23 | `VERIFIED` |
| Android Keystore AES-GCM | 23 | none; encryption is non-optional | `VERIFIED` |
| `PBKDF2WithHmacSHA256` | 26 | PBKDF2WithHmacSHA1 below 26 (weaker; document) | `VERIFIED` |
| `dataExtractionRules` backup exclusion | 31 | `fullBackupContent` below 31 | `VERIFIED` |
| WorkManager expedited work | 23+ (library) | ordinary work | `VERIFIED` |

Any `ASSUMED` row must be resolved during implementation by reading the pinned `compileSdk` reference; a
mismatch is a spec defect and must be corrected here.

### 2.3 Permission inventory

| Permission | Type | Required for | User justification shown in UI | Revocable |
|---|---|---|---|---|
| `BIND_NOTIFICATION_LISTENER_SERVICE` | System/signature, granted via Settings | Notification sensor | "Read notifications from approved apps" | Yes |
| `POST_NOTIFICATIONS` | Runtime (33+) | HUD nudges, FGS notification, reminders | "Show reminders and status" | Yes |
| `FOREGROUND_SERVICE` | Normal | Persistent service | "Keep the intelligence service alive" | No |
| `FOREGROUND_SERVICE_SPECIAL_USE` | Normal (34) | FGS type declaration | as above | No |
| `WAKE_LOCK` | Normal | Short processing windows | "Process queued events promptly" | No |
| `RECEIVE_BOOT_COMPLETED` | Normal | Reschedule after reboot | "Restore commitments after restart" | No |
| `SCHEDULE_EXACT_ALARM` | Normal (31), user-revocable | Time-critical reminders only | "Deliver reminders at the right time" | Yes |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Normal | Optional battery whitelist | "Reduce delays on this device" | Yes |
| `PACKAGE_USAGE_STATS` | App-op, granted via Settings | Usage sensor | "Detect which apps you use" | Yes |
| `READ_PHONE_STATE` | Runtime, dangerous | Call-state sensor | "Detect incoming calls" | Yes |
| `READ_CALL_LOG` | Runtime, dangerous | **Optional**, only if a rule needs call-log history | "Read call history (optional, off by default)" | Yes |
| `INTERNET` | Normal | Loopback sockets only (`127.0.0.1`) | "Local communication with BT apps" | No |
| Shizuku client permission | as defined by pinned Shizuku artifact | Shizuku gateway | "Optional privileged automation" | Yes |

Rules for permissions:

- `READ_CALL_LOG` is **off by default** and must never be requested unless the user enables a feature that
  explicitly requires it. It is not needed for `TelephonyCallback` call-state monitoring.
- `INTERNET` is declared solely for loopback sockets. The app performs no external network I/O; §11.9
  defines the egress verification protocol.
- Package visibility uses an explicit `<queries>` list built from `notification_sources.json`; the app
  never requests `QUERY_ALL_PACKAGES`.

### 2.4 Hardware and capability dependencies

| Dependency | Required | Consequence if absent |
|---|---|---|
| Notification listener grant | Notification sensor | Sensor disabled; all notification-derived rules, ledger entries, and commitment extraction from notifications unavailable. |
| Usage access | Usage sensor | Habit learning from app usage unavailable; rules unaffected. |
| Telephony hardware | Call sensor | No call signals; rules referencing call state are skipped. |
| Shizuku running + authorised | Privileged actions | `shizuku_exec` rules return `DEGRADED`; UI shows clear reason. |
| ≥ 40 MB free private storage | AI model | AI disabled; deterministic path unaffected. |
| Sufficient free RAM at runtime | AI inference | AI worker defers/aborts; deterministic path unaffected. |
| Thermal headroom | AI inference | AI worker defers; deterministic path unaffected. |

### 2.5 Explicitly `NOT_GUARANTEED` list

These are constraints, not defects. No design may depend on them.

1. **Permanent background execution.** HyperOS and Android can kill the process; force-stop disables
   receivers until the user manually relaunches the app.
2. **Exact timing during Doze.** `setExactAndAllowWhileIdle` is still subject to Doze maintenance windows
   and vendor policy; it is never used for correctness-critical state.
3. **Notification listener persistence.** The listener can be rebound, temporarily disconnected, or
   disabled by the user or system.
4. **Shizuku availability.** Shizuku may be stopped, unauthorised, or absent.
5. **Model output correctness.** The model may hallucinate, omit fields, or emit malformed JSON.
6. **Access to message body or call content.** SMS body is not accessible to a notification listener; call
   audio/content is never accessible.
7. **Guaranteed broadcast delivery.** Ordered broadcasts are not a durable transport; they are hints, and
   the authoritative state lives in Room.
8. **Manufacturer setting stability.** Xiaomi/HyperOS settings deep links and menu labels vary by version.
9. **Zero battery cost.** The design minimises but cannot eliminate cost.
10. **Zero RAM cost.** The design bounds but cannot eliminate memory use.

---

## 3. Architecture

### 3.1 Design goals

| Goal | Measurable target |
|---|---|
| Deterministic fast path | < 5 ms median rule evaluation for a single event (§16) |
| Notification callback cost | < 20 ms median `onNotificationPosted` return (§16) |
| Event loss | Zero unlogged outcomes; every ingest has a terminal state |
| Idempotency | Re-delivery of the same event is a no-op |
| AI containment | Zero AI calls without an explicit `DEFERRED_TO_AI` queue item |
| Memory | AI worker is the only large allocation; no other subsystem holds large buffers |
| Cold start | UI interactive without waiting on AI or database decryption of the whole store |

### 3.2 Four layers

```
┌──────────────────────────────────────────────────────────────────────┐
│ L1 SENSORS                                                           │
│  NotificationMonitorService · CallMonitor · UsageMonitor             │
│  LocalApiServer (127.0.0.1:7777) · BtLink · ShizukuGateway           │
└───────────────┬──────────────────────────────────────────────────────┘
                │ RawSensorEvent (immutable, timestamped, source-tagged)
                ▼
┌──────────────────────────────────────────────────────────────────────┐
│ L2 INGEST & PIPELINE                                                 │
│  IngestController → IdempotencyFilter → EventQueue → RuleEngine      │
│  (terminal states: ACCEPTED / DUPLICATE / REJECTED / DEFERRED)       │
└───────────────┬──────────────────────────────────────────────────────┘
                │ RuleDecision
                ▼
┌──────────────────────────────────────────────────────────────────────┐
│ L3 CORE BRAIN                                                        │
│  RulesEngine · LedgerService · AiGateway · HabitEngine ·             │
│  CommitmentService · NudgeDispatcher                                 │
└───────────────┬──────────────────────────────────────────────────────┘
                │ Actions / facts / review items
                ▼
┌──────────────────────────────────────────────────────────────────────┐
│ L4 PERSISTENCE, API, UI                                              │
│  Room+SQLCipher · LocalApiServer · BackupService · Compose UI        │
└──────────────────────────────────────────────────────────────────────┘
```

The layers are logical, not process boundaries. Everything runs in one process by design: a second
process would double memory cost and complicate encryption. Inter-layer communication is through
Kotlin interfaces and coroutine flows; no layer reaches into another layer's storage directly.

### 3.3 Module layout

| Gradle module | Responsibility |
|---|---|
| `:app` | Manifest, Application, UI (Compose), services, receivers, onboarding |
| `:core:event` | Event model, `EventQueue`, idempotency, ingest controller |
| `:core:rules` | Rule parser, evaluator, action executor, rule store, hot reload |
| `:core:ledger` | Transaction classification, duplicates, reversals, audit, review items |
| `:core:ai` | `LlmRuntime` abstraction, worker, JSON extraction, validation |
| `:core:learning` | Wilson scoring, windows, feedback, habit store |
| `:core:commitment` | Lifecycle, scheduling, reminders, dedupe |
| `:core:security` | Keystore, DB passphrase, API token, crypto helpers |
| `:core:data` | Room entities, DAOs, database, migrations |
| `:core:sensors` | Notification, call, usage sensors |
| `:core:api` | Localhost API server |
| `:core:btlink` | BT broadcast protocol, signature verification |
| `:core:shizuku` | Shizuku gateway |
| `:core:backup` | Encrypted export/import, recovery secret |
| `:core:testing` | Shared fixtures, fakes, anonymised message corpus |

Package root: `com.btsoftware.bios`. Each module owns its namespace subtree. `:core:*` modules must not
depend on `:app`. `:app` depends on all.

### 3.4 Concurrency model

- **One ingest dispatcher.** `IngestController` owns a single-threaded `CoroutineDispatcher`
  (`Dispatchers.IO.limitedParallelism(1)`) so events are serialised and ordering is deterministic. This
  is a deliberate simplicity choice; throughput is far above the expected event rate.
- **Rules are pure.** `RuleEvaluator` is a pure function `(RuleSet, RawSensorEvent, ContextSnapshot) →
  RuleDecision`. No I/O inside evaluation. This makes the 5 ms target measurable and testable on JVM.
- **Side effects through executors.** `RuleActionExecutor` performs I/O on `Dispatchers.IO` and is
  idempotent.
- **AI is single-in-flight.** `AiWorker` uses a `Mutex` and a bounded channel; concurrent requests queue,
  never run in parallel.
- **Room on `Dispatchers.IO`; UI state via `Flow`.** No database access on `Dispatchers.Main`.
- **No busy loops.** All periodic work uses `WorkManager`, `AlarmManager`, or sensor callbacks. There is
  no polling thread.

### 3.5 Event lifecycle state machine

```
INGESTED
  ├─ duplicate key known ──────────────► DUPLICATE (logged, no side effects)
  ├─ schema invalid / source unknown ──► REJECTED (logged, optional review item)
  └─ accepted ─────────────────────────► QUEUED
QUEUED
  └─ RuleEngine
       ├─ RESOLVED (action executed) ──► DONE
       ├─ NO_MATCH (noop_learn?) ──────► DONE
       ├─ NEEDS_REVIEW ────────────────► REVIEW_ITEM_CREATED
       └─ DEFERRED_TO_AI ──────────────► AI_QUEUED → AI_DONE / AI_FAILED → REVIEW_ITEM_CREATED
```

Every terminal state writes a `DebugLog` row and an `EventOutcome` record. `DUPLICATE` is not an error.
`REJECTED` must record a reason code.

### 3.6 Idempotency model

Each `RawSensorEvent` carries an `IdempotencyKey`:

| Sensor | Key derivation |
|---|---|
| Notification posted | `notif:<package>:<key>:<id>` (the `StatusBarNotification` key, stable across updates) |
| Notification removed | `notif-removed:<package>:<key>:<id>:<eventTime>` |
| Notification update | same as posted; the pipeline compares `versionTag`/`updateSequence` and skips if unchanged |
| Usage transition | `usage:<package>:<transition>:<bucketStartMillis>` where bucket = 60 s |
| Call state | `call:<state>:<slot>:<bucketStartMillis>` |
| Local API event | client-supplied `event_id`; duplicates rejected |
| BT broadcast event | client-supplied `event_id`; duplicates rejected |

The key is stored in `ProcessingQueue.dedupe_key` with a **unique index**. Insertion of a duplicate key
fails with a constraint error that the pipeline converts to `DUPLICATE`. This makes idempotency
database-enforced, not merely application-enforced.

### 3.7 Degradation model

For each privilege tier, the following table defines the safe state. "Disabled" means the UI shows the
reason and a repair action; no feature pretends to work.

| Capability | Full | Notification access only | Nothing granted | Force-stopped |
|---|---|---|---|---|
| Notification sensor | ✅ | ✅ | ❌ | ❌ |
| Call sensor | ✅ | ⚠️ needs `READ_PHONE_STATE` | ❌ | ❌ |
| Usage sensor | ✅ | ⚠️ needs usage access | ❌ | ❌ |
| Rules on notifications | ✅ | ✅ | ❌ | ❌ |
| Ledger | ✅ | ✅ | ⚠️ manual entry only | ⚠️ manual entry only |
| Commitments (manual + rules) | ✅ | ✅ | ✅ manual only | ✅ manual only |
| AI extraction | ✅ if model present | ⚠️ only from non-notification sources | ⚠️ manual/endpoint only | ⚠️ |
| Habit learning | ✅ | ⚠️ reduced | ⚠️ reduced | ❌ |
| Local API | ✅ | ✅ | ✅ | ❌ |
| Shizuku actions | ✅ | ✅ | ⚠️ degraded responses | ⚠️ degraded |
| Foreground service | ✅ | ✅ | ⚠️ runs only while UI visible / restarted | ❌ |

"Force-stopped" is terminal until the user manually launches the app; no amount of `AlarmManager` or
`WorkManager` overcomes it on stock Android/HyperOS. The UI must state this plainly (§10.6).

---

## 4. Layer 1 — Sensors

Sensors are passive observers. They must never perform AI inference, database transactions, or network
I/O in a callback. A callback's job is to normalise and enqueue, then return.

### 4.1 Notification monitoring

**Component:** `NotificationMonitorService : NotificationListenerService`.

**Manifest requirements:**

```xml
<service
    android:name=".sensor.notification.NotificationMonitorService"
    android:label="@string/service_notification_monitor"
    android:permission="android.permission.BIND_NOTIFICATION_LISTENER_SERVICE"
    android:exported="true">
    <intent-filter>
        <action android:name="android.service.notification.NotificationListenerService" />
    </intent-filter>
</service>
```

**Behaviour:**

| Requirement | Implementation |
|---|---|
| Approved apps only | The service filters against `notification_sources.json`; unlisted packages are ignored at ingest (and never persisted as raw text). |
| Posted / updated / removed | Implement `onNotificationPosted`, `onNotificationRemoved`. Treat a re-post with the same key as an update only if the normalised payload changed. |
| Truncated notifications | Detect `Notification.extras` indicators (e.g., `bigText` vs `text`, `EXTRA_TEXT` null with `EXTRA_BIG_TEXT` present) and message-length heuristics; emit `TruncatedFlag` and route to review instead of parsing financial fields. |
| Timestamps | Preserve `postTime` and `when` from `StatusBarNotification`; also record ingest time. Never substitute reception time for event time. |
| Source information | Record package, key, id, tag, `opPkg`, channel id, and app label. |
| De-duplication | Use the notification key plus a payload hash. A payload change with the same key is an update; an identical payload is a duplicate. |
| Callback cost | Callback must return in < 20 ms. It performs: extraction of a fixed set of `extras` strings, key computation, and an enqueue into a bounded in-memory channel. No DB, no regex, no crypto, no IPC. |
| Reconnection | On `onListenerDisconnected`, schedule a rebind attempt via `requestRebind` (if available) and record a health event. Exponential backoff with jitter; capped attempts per day. Never loop tightly. |
| Permission changes | Listen for package changes; re-evaluate the approved list. |
| Updates after removal | Handle the posted-then-removed race: a removal for an unknown key is recorded, not discarded. |

**Data extracted (fixed, minimal):** package, key, id, tag, postTime, when, title (`EXTRA_TITLE`), text
(`EXTRA_TEXT`), bigText (`EXTRA_BIG_TEXT`), subText, infoText, summaryText, channel id, `isClearable`,
`isOngoing`, actions labels (labels only, never action intents), and a payload hash.

**Explicitly not extracted:** remote views, content intents, action pending intents, EXTRA_PICTURE
image data, and any key not in the fixed list. This is both a privacy and a stability requirement.

**Approved source set:** `notification_sources.json` (§4.7). The service does not hardcode package names.

### 4.2 Call monitoring

**Component:** `CallMonitor`.

- Use `TelephonyCallback` where supported; fall back to `PhoneStateListener` on older APIs.
- Observe **call state only**: `CALL_STATE_IDLE`, `RINGING`, `OFFHOOK`. For multi-SIM, observe per
  subscription where the API exposes it.
- **No call content is accessed.** No recording, no transcription, no `READ_CALL_LOG` read, no contact
  lookup beyond what the telephony API already exposes.
- `READ_CALL_LOG` is optional and off by default. It may be enabled only to support a user-specified
  rule that needs call-log history (e.g., "call back missed numbers"). The UI must explain exactly why.
- Call events feed rules (`call_*` rules) and learning; they never create financial entries.
- Respect `READ_PHONE_STATE`; without it the sensor reports `UNAVAILABLE` and rules are skipped.

### 4.3 Application usage monitoring

**Component:** `UsageMonitor`.

- Use `UsageStatsManager.queryEvents(start, end)` with a **persistent `lastProcessedTime`**, never a full
  history re-query.
- Detect foreground/background transitions using `MOVE_TO_FOREGROUND` / `MOVE_TO_BACKGROUND` (API 29+)
  or `TYPE_WINDOW_STATE_CHANGED` fallback.
- Persist `lastProcessedTime` transactionally with the processed events so a crash cannot cause reprocessing
  or loss.
- Bucket events to 60 s for idempotency keys.
- **Adaptive polling:** poll at a base interval only while the screen is interactive; suspend or
  double the interval when the screen is off; back off further when the device is idle (`isDeviceIdleMode`)
  or battery is low. The exact schedule is configurable and must be benchmarked (§16, §18).
- Do not query usage stats in the notification callback.
- `PACKAGE_USAGE_STATS` is a special app-op; the UI must guide the user to grant it and detect its loss.

### 4.4 Localhost API

**Component:** `LocalApiServer` (`:core:api`).

| Property | Requirement |
|---|---|
| Bind address | `127.0.0.1` only. Never `0.0.0.0`. |
| Default port | `7777` (configurable; persisted). |
| Transport | Local TCP socket with a minimal HTTP/1.1 subset. No TLS (loopback only) — see threat model note. |
| Authentication | `Authorization: Bearer <token>`; 32 random bytes, base64url, stored encrypted (§11.4). |
| Endpoints | Strict allowlist, versioned (`/v1/...`). See `ECOSYSTEM_API_v1.md`. |
| Request size | Hard cap (default 64 KiB); larger requests are rejected and logged. |
| Rate limiting | Token bucket per caller; burst and refill configurable. |
| Auth throttling | Exponential delay after repeated failures; no lockout that bricks legitimate callers. |
| Validation | Schema validation before any side effect; unknown fields rejected in strict mode. |
| Errors | Structured JSON; no stack traces, no internal paths, no raw notification text. |
| Logging | `ApiRequestLog` rows (caller, endpoint, status, bytes, latency) with redaction. |
| Replay protection | Monotonic `X-BT-Nonce` + timestamp window where the schema requires it. |
| Shell | **No shell/exec endpoint exists.** This is a hard architectural invariant, verified by test. |
| Thread model | Small bounded thread pool; blocking I/O off the main thread. |

**Threat model note (be honest):** loopback is reachable by other apps on the same device. A bearer token
in app-private storage is the primary control; the server cannot reliably obtain the caller's UID from a
Java `ServerSocket`. Therefore: (a) the token is high-entropy and encrypted at rest; (b) endpoints are
least-privilege and scoped to explicit permissions; (c) no endpoint returns raw notification text or
financial detail without a specific permission; (d) all requests are logged; (e) the API can be disabled
entirely by the user. This is defence in depth, not a claim of isolation.

### 4.5 BT application communication

**Component:** `BtLink` (`:core:btlink`).

- **Explicit broadcasts only.** Implicit broadcasts to the app are not accepted (Android 8+ background
  limits make them unreliable anyway).
- **Signature-level permission.** BIOS defines a custom permission with `protectionLevel="signature"` and
  sends/requires it. Only apps signed with the same key can interact.
- **Identity verification.** For inbound broadcasts, verify the sender's package and signing certificate
  SHA-256 against a pinned allowlist (`bt_apps.json`, user-visible). A legitimate action string is not
  sufficient.
- **Structured payloads.** Events and commands use versioned JSON with `event_id`, `schema_version`,
  `source_app`, and `timestamp`. Unknown schema versions are rejected.
- **No trust by action name.** An action named `com.btsoftware.bios.EVENT` from an unverified package is
  dropped and logged.
- **Outbound calls** (BIOS → BT apps) use explicit intents and verify the target's signature before
  sending any non-public data. BIOS never sends raw notification text to a BT app unless that app holds
  the specific permission for it.
- **No circular dependencies.** BIOS is the hub; BT apps never bind to each other through BIOS.

### 4.6 Shizuku

**Component:** `ShizukuGateway` (`:core:shizuku`).

- Integrate `dev.rikka.shizuku:api` and the provider artifact, pinned to a specific version. The provider
  manifest entry must match the pinned library's documented configuration exactly; verify against the
  library's own sample manifest during implementation (do not copy from memory).
- **State checks before every operation:** binder received, binder alive, permission granted, Shizuku
  service running, API version compatible. Any failure returns a structured `DegradedResult` with a
  reason code and a user-actionable message.
- **Allowlist.** Only the exact commands in the user-visible allowlist can run. Commands are predefined
  templates; free-form shell input from notifications or AI is **never** concatenated into a command.
  Placeholders are validated against a strict grammar (e.g., numeric ID, package name matching
  `[a-zA-Z][a-zA-Z0-9_.]*`).
- **Execution controls:** per-command timeout (default 10 s), output size cap, exit code capture, no
  interactive shells, no stdin.
- **Audit:** every execution attempt (allowed/denied/timed out/failed) is logged with a hash of the
  arguments, never the raw notification text.
- **Degraded mode:** if Shizuku is unavailable, `shizuku_exec` rules are skipped and the UI shows why.
  No feature requires Shizuku.

### 4.7 `notification_sources.json`

Editable, validated, user-visible configuration. The app ships a default; the user can add or remove
sources, and modifications survive updates.

```json
{
  "config_version": 1,
  "schema": "btbios.notification_sources.v1",
  "sources": [
    {
      "id": "whatsapp",
      "label": "WhatsApp",
      "package_candidates": [],
      "verified": false,
      "verification_method": "adb-shell-dumpsys-notification",
      "enabled": false,
      "purposes": ["rules", "learning"],
      "sender_allowlist": [],
      "retention_days": 30
    }
  ]
}
```

Rules:

- `package_candidates` starts empty in the bundled configuration. A source with `verified: true` or
  `enabled: true` must contain at least one exact package candidate. The user (or a verified setup
  flow) confirms the actual package via ADB; the app then pins it. Package names appearing in other
  documentation examples are illustrative, not bundled candidates or verification evidence.
- `verified: true` requires an ADB-verified package name and a recorded evidence string. Unverified
  sources are **disabled by default** and clearly labelled; `enabled: true` always requires
  `verified: true`.
- Adding a source requires the user to acknowledge that its notification content will be processed.
- The file is validated against `notification_sources.schema.json` before load; invalid files are
  rejected with a clear error, never partially applied.
- The `<queries>` element in the manifest is generated from the enabled packages at build time **or**
  maintained in sync manually; drift between the two is a build error in CI.

**Required sources:** WhatsApp, WhatsApp Business, Google Messages, Gmail, EcoCash, EcoCash SuperApp,
InnBucks, O'mari, NMBConnect. Appendix B gives the ADB verification procedure. All bundled package
candidate lists are empty until exact packages are verified; no provider package is assumed.

### 4.8 Sensor health and metrics

Each sensor exposes a `SensorHealth` state: `ACTIVE`, `DEGRADED`, `UNAVAILABLE`, `PERMISSION_REVOKED`,
`UNKNOWN`. The dashboard reads these. Health transitions are logged and produce a review item only when
user action is required. Metrics (callback latency, event counts, rejection reasons) feed the debug
console and the on-device benchmark harness; none leave the device.

---

## 5. Core brain — deterministic rules engine

The rules engine is the primary intelligence mechanism. It must be deterministic, testable, and
independently executable without AI. "Deterministic" means: for the same rule set, event, and context
snapshot, the output is always identical, including ordering, action selection, and side-effect
parameters.

### 5.1 Rule schema

Rules are JSON documents validated against `schemas/rule.schema.json`. A rule is:

| Field | Type | Required | Meaning |
|---|---|---|---|
| `rule_id` | string | yes | Stable identifier, unique across all rule sets. |
| `schema_version` | int | yes | Rule schema version. |
| `ruleset` | string | yes | Namespace: `default`, `user`, `bt:<app>`, `experimental`. |
| `priority` | int | yes | Lower runs first. Ties broken by `rule_id` ascending. |
| `enabled` | bool | yes | Disabled rules are skipped and reported in diagnostics. |
| `source_refs` | string[] | no | References into `notification_sources.json` (`@ecocash`). Resolved to verified packages at load; unresolved refs make the rule inactive. Union with `source_packages`. |
| `source_packages` | string[] | no | Literal verified package names. Empty (with no refs) = any source. |
| `sender_match` | matcher | no | Title/sender/address regex or exact match. |
| `title_match` | matcher | no | Title regex. |
| `body_match` | matcher | no | Body regex, anchored where it matters. |
| `match_logic` | `all` \| `any` | yes (default `all`) | How matchers combine. |
| `direction` | `credit` \| `debit` \| `any` | no | Financial direction constraint. |
| `currency_hints` | string[] | no | Allowed currencies; empty = any. |
| `amount_class` | `any` \| `exact` \| `range` | no | Optional amount constraint. |
| `actions` | action[] | yes | Executed in order; each action is idempotent. |
| `stop_on_match` | bool | yes (default `true`) | Whether later rules are skipped. |
| `requires_confirmation` | bool | yes (default `true` for financial) | If true, the action creates a review item instead of committing. |
| `min_android_api` | int | no | Rule is skipped below this API. |
| `required_permission` | string | no | Rule is skipped without it. |
| `version` | int | yes | Rule content version for hot reload diffing. |
| `description` | string | yes | User-visible rationale. |

`matcher` = `{ "kind": "regex"|"exact"|"prefix"|"suffix"|"contains", "value": string, "case_sensitive": bool }`.
Regexes are compiled once at load, validated against a timeout-bounded matcher, and never built from user
input at evaluation time (user-supplied regex is allowed only in `user` rulesets and must pass a
catastrophic-backtracking review; the default is RE2-style linear matching if available, otherwise a
guarded `java.util.regex` with a match budget).

### 5.2 Evaluation pipeline

1. **Normalise** the event: package, verified sender, title, body, timestamp, currency hints, flags.
2. **Candidate selection** by resolved source refs/`source_packages` (indexed lookup, not a full scan).
3. **Short-circuit** on first `stop_on_match` rule that matches; otherwise evaluate all matching rules in
   priority order.
4. **Context snapshot** is read once per event: enabled overrides, time, permissions, feature flags.
   No I/O inside evaluation.
5. **Decision** is a `RuleDecision`: `RESOLVED(actions)`, `NO_MATCH`, `NEEDS_REVIEW(reason)`, or
   `DEFERRED_TO_AI(task)`.
6. **Execution** happens outside evaluation and is idempotent per action.

Determinism rules: no clock reads inside evaluation except the event timestamp; no randomness; no map
iteration order dependence; no floating-point comparisons in matching.

### 5.3 Actions

| Action | Effect | Idempotency | Confirmation |
|---|---|---|---|
| `ledger_entry` | Create/update a ledger entry | key = event idempotency key | financial → review unless rule says otherwise |
| `commitment_create` | Create a `Pending` commitment | key = event idempotency key | always creates `Pending`; never confirmed |
| `habit_signal` | Emit a habit observation | key = event idempotency key | n/a |
| `bt_intent` | **Disabled / rejected by the rule validator**; no arbitrary intent execution | n/a | n/a |
| `notification_hud` | Show a bounded HUD notification | dedupe by `hud:<category>:<day>` | n/a |
| `shizuku_exec` | Run an allowlisted command | dedupe by `shizuku:<template>:<hash(args)>` | must be user-enabled |
| `noop_learn` | Record a learning signal only | key = event idempotency key | n/a |

Action parameters are strongly typed and validated before execution. Unknown actions are a schema error,
not a silent no-op.

### 5.4 Versioning, hot reload, and overrides

- Default rules ship in `assets/rules/` and are copied into internal storage on first launch.
- **User modifications survive app updates.** User rules live in a separate file/namespace; an update may
  replace `default` rules only when `rules_version` increases, and must never overwrite `user` rules.
- `rules_version` is a single monotonic integer. A higher version may update defaults; a same/lower
  version is a no-op. The update diff is shown to the user before applying (summary of added/changed/
  removed rule IDs) `[Interpretation]`.
- **Hot reload:** the rule store watches a file or receives a reload broadcast; it recompiles rules,
  validates the whole set, and only swaps in the new set atomically. A failed validation leaves the old
  set active and surfaces an error. Partial application is forbidden.
- **Duplicate prevention:** rule IDs are unique across `default + user`; a duplicate ID is rejected at
  load. Priority ties are resolved by ID.
- **User overrides:** a user rule with the same ID as a default rule overrides it; otherwise user rules
  are merged by priority. Overrides are explicit and listed in the UI.

### 5.5 Financial rules

A financial transaction rule must match, at minimum:

1. **Source package** — an approved, verified financial or messaging package.
2. **Sender identity or title** — the expected sender/title pattern (e.g., an EcoCash sender ID), matched
   against the *verified* sender, not free text.
3. **Transaction wording** — a transaction-specific phrase pattern, not a generic money word.
4. **Currency** — an explicit currency token or a documented, evidence-based mapping. An ambiguous `$`
   is **never** auto-converted to USD; it produces a review item with the raw token preserved.
5. **Amount** — parsed with `BigDecimal` from the raw string; scale validated against the currency
   exponent; no `Double`/`Float` anywhere in the path.
6. **Direction** — credit/debit determined by wording and sender context.

Example (illustrative, see `RULES_AND_AI.md` for the full contract): an EcoCash credit arriving via Google
Messages must match the Google Messages package **and** an EcoCash sender identity **and** credit wording
**and** a currency token **and** an amount. A generic SMS that says "I owe you $20" matches nothing.

**Never create a successful payment entry from:** promotional messages, OTPs, balance enquiries, failed
or declined transactions, pending/processing notices, or truncated messages. These map to explicit
non-transaction outcomes or review items.

**Spoof resistance:** sender names in notifications are display strings and can be spoofed. Where the
provider exposes a stable identifier (phone number, sender ID), match that. Display-name-only matching is
weaker and must be labelled as such in the rule description and in the ledger's confidence field.

### 5.6 Rule-level testing

Every default financial rule has at least these fixtures (real, anonymised, stored in `:core:testing`):

- genuine credit (creates a review item),
- genuine debit,
- repeated identical notification (duplicate),
- updated notification with changed amount (update, no double entry),
- similar amount, different reference (no false duplicate),
- reversal,
- failed payment,
- ambiguous currency,
- truncated message,
- spoofed sender display name,
- promotional message with a dollar amount,
- OTP containing digits.

A rule test asserts the `RuleDecision` and the resulting ledger/commitment state. Tests run on the JVM;
no Android runtime required.

---

## 6. Financial ledger

The ledger is a critical subsystem. Its governing rule: **a notification is evidence of a message, not
proof that a payment settled.**

### 6.1 Money representation

- All amounts are **integer minor units** (`amount_minor: Long`) plus an explicit `currency_code`
  (ISO 4217 string) and `currency_exponent` (int).
- No `Double`/`Float` in any financial type, parser, or database column.
- Parsing: `BigDecimal(raw, MathContext)` → validate scale → `movePointRight(exponent).setScale(0,
  RoundingMode.UNNECESSARY)` → `Long`. Reject negative amounts unless the rule explicitly allows refunds.
- The **raw amount string and raw currency token are preserved** verbatim.
- Currencies: explicit and never silently converted. Supported set is configurable; each currency has an
  exponent and a display format. ZiG/ZWG, USD, ZWL and any other relevant currency must be verified
  against the current provider representation before enabling (§23).
- `'$'` is ambiguous until evidence (provider, message wording, prior pattern confirmed by the user)
  establishes the currency. Ambiguity → review item.

### 6.2 Ledger entry fields

`LedgerEntry` (detailed DDL in `DATA_MODEL.md`): `entry_id`, `source_package`, `sender_id`,
`sender_display`, `provider`, `currency_code`, `currency_exponent`, `amount_minor`, `direction`,
`raw_amount`, `raw_currency`, `reference`, `transaction_time`, `status`, `confidence`, `state`,
`review_reason`, `audit_id`, timestamps.

### 6.3 Transaction states (four-state model)

| State | Meaning | UI |
|---|---|---|
| `DETECTED` | A message matched a financial rule; no parsing completed. | Neutral, "needs review" |
| `PARSED` | Amount/currency/direction parsed; not confirmed. | Caution styling |
| `UNVERIFIED` | Parsed but source/reference weak (display-name match, ambiguous currency, no reference). | Warning, explicit "unverified" |
| `USER_CONFIRMED` | User confirmed the entry. | Confirmed styling |
| `REJECTED` | Rule/test determined it is not a transaction (promo, OTP, failed). | Muted, retained for audit |
| `REVERSED` | A reversal was detected and linked. | Reversed styling |
| `FAILED` | Provider said failed/declined. | Failed styling |

`PENDING`/`PROCESSING` provider notices create a `PARSED` entry with `status=PENDING` and a review item;
they never silently become completed.

### 6.4 Duplicate detection

Order of preference:

1. **Provider reference** (transaction ID): exact match on `(provider, reference)` → duplicate, unless
   the new event explicitly is a reversal or status change.
2. **Hash + time window** when no reference: hash of
   `(source_package, sender_key, amount_minor, currency_code, direction, normalised_wording)` within a
   configurable window (default ±15 minutes). A match is a **candidate duplicate**, surfaced for review
   if the amount is large or the wording differs.
3. **Legitimate repeats are preserved.** Recurring payments of the same amount on different days are not
   duplicates because the time window and the date differ. Rent, salaries, and subscriptions are first
   class cases; the window is a default, not a universal truth.

### 6.5 Reversal and failure detection

- Reversal keywords are provider-specific and configurable; a reversal must link to the original entry by
  reference or by `(amount, currency, counterparty, window)`.
- A reversal creates a new entry with `direction` opposite and `status=REVERSED`, and marks the original
  `REVERSED`; it never deletes data.
- Failed/declined wording creates `FAILED` (or a review item if ambiguous). It never creates a success.

### 6.6 Manual corrections and audit

- Every state change is written to `TransactionAudit` (append-only): before/after, actor (`user`,
  `rule:<id>`, `system`), reason, timestamp.
- Manual correction creates a new state; it never mutates history.
- Bulk editing is supported through review items, one at a time; no silent batch reclassification.

### 6.7 Retention and redaction

Ledger entries follow the structured-event retention (60 days default) but financial records may be
retained longer by explicit user setting. All exports and logs redact raw message text and references
according to §11.8.

---

## 7. AI engine

The AI engine is supplementary. Its job is to extract structure that deterministic rules could not, under
strict containment, and to **never** create a confirmed financial or commitment fact on its own.

### 7.1 Containment model

- AI is reachable only via `AiWorker`, triggered by a `DEFERRED_TO_AI` decision from the rules engine.
- Single in-flight task (`Mutex` + bounded queue). No continuous inference.
- Every request is bounded: max input tokens, max output tokens, wall-clock timeout, schema-constrained
  output.
- The worker checks, before each run: model present and hash-verified, memory headroom, thermal status,
  battery/charging state, and screen state. If any check fails, the task is deferred or dropped to a
  review item.
- All model files live in app-private storage; no model data leaves the device.
- AI is never invoked from a sensor callback, never on the main thread, never for a `RESOLVED` event.

### 7.2 Model runtime (gated, `UNVERIFIED`)

Preferred candidate: **FunctionGemma 270M via LiteRT-LM**, subject to validation. The specification does
**not** assume this runtime works. The implementation defines an abstraction:

```kotlin
interface LlmRuntime {
    val metadata: ModelMetadata
    suspend fun generateJson(prompt: String, schema: JsonSchema, budget: InferenceBudget): LlmResult
    fun unload()
}
```

Implementations: `LitertLmRuntime` (feature-flagged), `OllamaEndpointRuntime` (user-configured loopback
endpoint, no internet), `NoOpRuntime` (always available; returns `UNAVAILABLE`).

**Validation gate (all eight steps must pass before the runtime is enabled):**

1. Verify current LiteRT-LM compatibility with the target ABI and Android 14.
2. Verify model availability and licence.
3. Verify Android runtime compatibility (Android 14 / HyperOS / Helio G81).
4. Benchmark memory consumption (peak RSS during load and inference).
5. Benchmark inference latency (time-to-first-token and total).
6. Test on the actual target hardware, not an emulator.
7. Test structured JSON output reliability (≥ 1000 fixture tasks, measure schema-valid rate).
8. Measure battery and thermal impact (§16, §18).

If any step fails, the runtime stays disabled and the app runs deterministic-only. A model that is "small"
is not thereby adequate; performance is measured, not assumed.

### 7.3 Validation pipeline

```
bounded task → restricted prompt → first-valid-JSON extraction (string-aware brace parser)
   → kotlinx.serialization parse → schema validation → type/range validation
   → known-source-package validation → timestamp validation
   → reject malformed/uncertain → retry once (stricter prompt)
   → deterministic fallback if retry fails → review item if no fallback
```

Details:

- **String-aware brace parser:** tracks `"`/`'` quoting, escape state, and nesting; finds the first
  balanced `{...}` that parses. Naive `indexOf('{')`/`lastIndexOf('}')` is forbidden.
- **Schema validation** is manual and explicit (no reflection over model output).
- **Known source packages** come from the verified `notification_sources.json` set; anything else is
  rejected.
- **Timestamp validation:** must be a valid local date/time, in the past or near-present, and ≤ 1 year in
  the future for due dates.
- **Retry:** exactly once, with a stricter prompt and a smaller max-output budget. A second failure is
  terminal: fallback or review item.
- **No silent truncation:** if the output exceeds the budget, it is rejected, not partially used.

### 7.4 Commitment extraction contract

Output schema (validated against `schemas/ai_commitment.schema.json`):

| Field | Constraint |
|---|---|
| `who` | string, ≤ 80 chars, non-empty after trim |
| `what` | string, ≤ 280 chars, non-empty after trim |
| `due_at` | valid local date-time; not more than 1 year in the future |
| `source` | approved package from the verified set |
| `confidence` | number in `[0, 1]` |
| `requires_review` | boolean; **always true unless the user has enabled auto-accept for this source** |

**Hard rule:** AI never creates a confirmed commitment. Every extracted commitment is `Pending` and
requires explicit user confirmation, regardless of confidence. High confidence only sorts the review
queue.

### 7.5 Fallback matrix

| Condition | Behaviour |
|---|---|
| Model not installed | Deterministic path; AI section shows "not installed"; extraction unavailable. |
| Model fails hash check | Model disabled; security event logged; user notified. |
| Out of memory | Worker aborts; task deferred; no retry storm. |
| Too slow (timeout) | Task aborted; review item created; user can retry manually. |
| Thermally restricted | Worker defers to a later maintenance window. |
| Runtime unavailable | `NoOpRuntime`; deterministic path unaffected. |
| JSON invalid twice | Deterministic fallback (rule-based extraction or manual entry); review item. |
| Endpoint unreachable (Ollama) | Task deferred; UI shows endpoint status; no internet fallback. |

### 7.6 Model metadata

`ModelMetadata` stores: model id, version, SHA-256, licence identifier, file size, context window,
runtime name, load timestamp, last benchmark results, and schema-valid rate. The UI shows this under
"AI Engine Status". A model whose hash does not match its metadata is refused.

---

## 8. Private learning engine

The learning engine preserves the v2.1 statistical method and improves its reliability. It learns from
application usage, repeated notification events, approved contact interactions, call signals where
available, user feedback, and confirmed commitments.

**Privacy rule:** the engine does not infer sensitive personal information. It does not read message
bodies for learning; it uses event metadata (source, time, coarse category) and explicit user feedback.
It never interprets silence as proof that a habit stopped.

### 8.1 Wilson lower-bound confidence

Initial method: Wilson score interval lower bound with `z = 1.96`:

```
p̂ = hits / n
denominator = 1 + z²/n
centre = p̂ + z²/(2n)
margin = z * sqrt( p̂(1-p̂)/n + z²/(4n²) )
lower = (centre - margin) / denominator
```

`n` = number of observation windows; `hits` = windows in which the behaviour occurred. This is a
starting statistical method, **not a scientifically established guarantee** (directive wording).

### 8.2 Observation windows

| Window | Length | Minimum observation before promotion |
|---|---|---|
| Daily | 30 days | 7 days |
| Weekly | 8 weeks | 4 weeks |

**Starting thresholds (tunable, not guaranteed):**

- Daily: ≥ 4 hits in the last 7 days, confidence ≥ 0.55, ≥ 7 days of observation.
- Weekly: ≥ 4 hits in the observation window, confidence ≥ 0.50, ≥ 4 weeks of observation.

Cold-start protection: no habit is promoted before the minimum observation period. A single unusual day
cannot promote a habit: require hits on **distinct days** (daily) or **distinct weeks** (weekly).

Cross-midnight handling: a behaviour that spans midnight is attributed to the window containing its
**start** and, where relevant, split by a configurable "day boundary" (default 04:00 local) so that late
events are not scattered. Time-of-day distribution is tracked (histogram / circular mean) and used to
suppress habits that are merely coincidental time clusters.

False-positive suppression: a habit must also pass a minimum distinct-day count and a stability check
(e.g., not all hits in a single 24-hour burst). Repeated identical notifications count once.

### 8.3 Feedback

| User action | Adjustment |
|---|---|
| Done | +0.08 |
| Later | +0.08 |
| Swipe away | −0.05 |
| Skip Today | 0 |
| No response in 6 hours | 0 |

- Adjustments are stored **separately** from base confidence and summed into a `feedback_adjustment`.
- Clamp the adjustment to `[−0.30, +0.30]`.
- Final displayed confidence = `clamp(base + adjustment, 0, 1)`.
- Promotion decisions use base confidence and the structural thresholds; feedback adjusts display and
  nudge urgency, not the statistical estimate.
- **Stop Tracking** deletes the habit and writes a permanent tombstone (`blocked=true`, `blocked_at`).
  Relearning is blocked until the user explicitly re-enables tracking for that habit. A tombstone
  survives updates and backups.

### 8.4 Controls and explanations

- Habit explanation: every habit shows *why* it was detected (window, hit count, distinct days,
  confidence, last observed).
- Confidence history: per-habit time series (rolling), visible in the UI.
- False-positive reporting: one-tap "this is not a habit" → negative feedback and optional suppression.
- Per-habit mute; per-contact exclusion; permanent stop-tracking.
- User-controlled observation windows (daily/weekly lengths) within safe bounds.
- Learning from unusual one-day activity is blocked by the distinct-day rule.

---

## 9. Commitment management

### 9.1 Sources

Commitments can originate from: deterministic rules, AI extraction, manual entry, Quick Command, and
approved BT application integrations. Every source sets `source_type` and `source_id`; every commitment
carries `source_attribution`.

### 9.2 Lifecycle

```
PENDING → CONFIRMED → DONE
   │           │
   │           └─→ SKIPPED
   └─→ EXPIRED
```

- `PENDING`: created by AI or unconfirmed rules; requires explicit user confirmation.
- `CONFIRMED`: scheduled and reminder-armed.
- `DONE` / `SKIPPED`: terminal, retained in archive.
- `EXPIRED`: past due and not actioned; user may reschedule instead of delete.

### 9.3 Operations

Editing, rescheduling, snoozing, user confirmation, duplicate detection, source attribution, reminder
history, and time-zone handling are all first-class. Snooze creates a new reminder time and records the
snooze in `ReminderHistory`. Rescheduling preserves history.

### 9.4 Duplicate detection

Key: normalized `(who, what, due_at, source_type)`. A duplicate is suggested, not silently merged; the
user chooses. Recurring commitments are explicitly marked so they are not treated as duplicates.

### 9.5 Time zones

Store `due_at_utc_millis` and `due_at_zone` (`ZoneId` string). Display in the device zone. On time-zone
change, re-evaluate wall-clock schedules; on DST transitions, recompute and record a `ScheduleChangeEvent`.
Never store a bare local date-time without a zone.

### 9.6 Reminder scheduling and recovery

- Reminders use `AlarmManager` only for legitimate, user-facing time-critical functionality, with
  `SCHEDULE_EXACT_ALARM` checked and `canScheduleExactAlarms()` respected. If exact alarms are
  unavailable, use `setAndAllowWhileIdle` and display a clear "reminder may be delayed" state.
- Non-urgent work (nightly learning, retention cleanup, backups) uses `WorkManager`.
- Recovery: `BOOT_COMPLETED` receiver reschedules all `CONFIRMED` commitments; `MY_PACKAGE_REPLACED`
  re-arms after update; process death is survived because commitments live in Room, not memory.
- A failed scheduling attempt never deletes a commitment. It records a `ScheduleFailure` and retries with
  backoff; the commitment remains visible with a warning.

### 9.7 Durability requirements

A commitment must survive reboot, process death, app update, and temporary permission loss. "Survive"
means the record persists and the reminder is re-armed; it does **not** mean the reminder fires at an
exact instant during Doze (`NOT_GUARANTEED`, §2.5).

---

## 10. Android background reliability

This is a highest-priority engineering challenge. The specification's stance: **implement the most
reliable supported architecture, then tell the user the truth about its limits.**

### 10.1 Foreground service

Use a foreground service only for genuinely continuous, user-visible functionality that qualifies under
Android's service-type requirements.

Implementation checklist (all must be satisfied and evidenced):

| Check | Requirement |
|---|---|
| Android version | API 34 target; runtime behaviour verified on the target device. |
| Target SDK | 34; FGS type declared in manifest and passed to `startForeground`. |
| Valid FGS type | `specialUse` with `ForegroundServiceType="specialUse"` and a `PROPERTY_SPECIAL_USE_FGS_SUBTYPE` declaration. Verify eligibility wording against the API 34 reference; if `specialUse` is judged inappropriate, use the least-privileged valid type and document the change. |
| Permissions | `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `POST_NOTIFICATIONS`. |
| Play policy | Not applicable (private distribution), but the declaration must still be truthful; `specialUse` must not be used merely to bypass background restrictions. |
| Notification | Low-importance, persistent, user-dismissible where the platform allows; shows real status, not a fake one. |
| Lifecycle | Started only when there is continuous work; stop when work ends. |

### 10.2 Process survival

- **Notification listener reconnection:** handle `onListenerDisconnected`, attempt rebind with backoff,
  and record health transitions.
- **Service health monitoring:** a lightweight heartbeat (timestamp in Room + `AlarmManager` check) with a
  `HealthHeartbeat` entity. Missing heartbeats are detected by the watchdog.
- **Persistent event queues:** events are persisted before processing; a crash mid-processing is
  recovered by idempotent replay.
- **Recovery after process death:** `WorkManager` + `BOOT_COMPLETED` + `MY_PACKAGE_REPLACED` re-arm
  sensors and schedules.
- **Reconciliation after reboot:** on boot, re-query usage events since `lastProcessedTime`, re-arm
  commitments, re-check permissions, and reconcile queue state.
- **Force-stop detection:** detect the "app was force-stopped" state (no receiver will fire) and show
  manual recovery instructions. Do not pretend to recover.

### 10.3 Watchdog

- Preserve the 30-minute *approximate* watchdog concept where technically appropriate: a periodic
  `AlarmManager` check (inexact while idle) verifies heartbeat freshness and service state.
- No tight loop, no endless restart loop. Backoff with jitter; cap daily restart attempts.
- If the watchdog itself cannot run (Doze, force-stop), say so in the UI; do not claim recovery.
- The watchdog never uses exact alarms for its own operation.

### 10.4 Xiaomi HyperOS onboarding

Guide the user through, with **manual instructions as the fallback** (deep links vary by version and are
`UNVERIFIED`):

1. Autostart permission.
2. Battery restriction / "No restrictions" for the app.
3. Notification access.
4. Notification permission (`POST_NOTIFICATIONS`).
5. Usage access.
6. Recents lock, where available.
7. Shizuku setup, if desired.

The onboarding screen must be able to show plain-text manual steps for every item, and must detect
success where the platform exposes a check. It must never claim a setting is correct without checking.

### 10.5 Scheduling correction

- WorkManager for non-urgent periodic operations (nightly learning, retention, backup verification).
- Exact alarms only for legitimate time-critical user-facing functionality, with permission checks.
- Never request exact alarms "just in case"; never use exact alarms for polling.

### 10.6 Honest background statement (user-visible)

The UI must include an honest status line, for example: *"BT BIOS runs while Android allows. It is not
guaranteed to run continuously. If the system stops it, open the app to restore monitoring."* This text
is required, not optional.

---

## 11. Security and privacy

Security is a design property, not a feature. The threat model assumes a **single-device, single-user,
co-located-apps** environment: other apps on the device may be hostile, and the network is untrusted.

### 11.1 Database encryption

- Room + SQLCipher, AES-256, per-database random passphrase (32 bytes from `SecureRandom`).
- The passphrase is encrypted with **AES-GCM** using a key in the **Android Keystore**
  (`KeyGenParameterSpec`, `AndroidKeyStore`, no user authentication required — background operation must
  not depend on a locked key).
- Only the encrypted passphrase (ciphertext + IV + tag) is stored, in app-private storage excluded from
  backups.
- `EncryptedSharedPreferences` is **not used** (deprecated pattern, and the directive bans it).
- Disable Android backup for the database and key material via `dataExtractionRules`
  (`<exclude domain="database" .../>`, `<exclude domain="sharedpref" .../>`) and `allowBackup="false"`
  where appropriate.
- Handle key loss: if the Keystore key is missing/invalid and a database exists, do **not** create a new
  key and silently lose data. Enter recovery mode (§15.4) and tell the user exactly what can and cannot
  be recovered.
- SQLCipher `PRAGMA secure_delete=ON`; wipe paths overwrite sensitive buffers.

### 11.2 Keystore and crypto rules

| Rule | Detail |
|---|---|
| AES-GCM | 256-bit key, 96-bit random IV per encryption, 128-bit tag. |
| Key usage | One key for the DB passphrase; separate subkeys/labels for the API token and backup wrapping where practical. |
| Randomness | `SecureRandom` only; no `Random`, no `Math.random`. |
| Password hashing (recovery secret) | PBKDF2-HMAC-SHA256, ≥ 200,000 iterations (verify current OWASP guidance at implementation), per-install random salt, constant-time comparison. |
| TLS | Not used; loopback only. No external endpoints. |
| Logging | Never log plaintext notification text, DB passphrase, API token, or model output containing source text. |

### 11.3 Localhost API security

(See §4.4 for the server design.) Security requirements, restated as invariants with tests:

1. Bind `127.0.0.1` only — asserted by test and by runtime bind-address check.
2. Token is 32 random bytes, base64url, stored encrypted.
3. `Authorization` required on every endpoint; missing/invalid → `401` with a generic error.
4. Endpoint allowlist; unknown paths → `404` (not a stack trace).
5. Request size cap enforced at the socket read layer.
6. Rate limit + auth throttling; logs retained per retention policy.
7. No shell endpoint — architectural invariant, enforced by test and by code review checklist.
8. Errors never include internal paths, SQL, or raw event text.
9. Replay protection (`nonce` + timestamp window) for state-changing endpoints.
10. User can disable the API entirely; when disabled, no socket is bound.

### 11.4 API token and identity

- The token is shown once in the UI and can be rotated; rotation invalidates old tokens and logs the event.
- Tokens are never included in logs or exports.
- For outbound BT communication, BIOS pins signing-certificate SHA-256 hashes; a mismatch is a security
  event and the message is dropped.

### 11.5 Shizuku security

(See §4.6.) Additional invariants: allowlist only; argument grammar validation; timeouts; exit-code
capture; audit with argument hashes; no command constructed from untrusted text; user-visible list of
what Shizuku can do.

### 11.6 Data retention

| Data | Default retention | Configurable | Notes |
|---|---|---|---|
| Raw notification text | 30 days | yes | Raw text is never exported without redaction. |
| Structured events | 60 days | yes | |
| Debug log | 7 days | yes | Redacted by default. |
| Commitment archive | 90 days | yes | Financial/commitment redaction on export. |
| Habit models | 180 days of observations | yes | Aggregates may be retained longer than raw events. |
| API request log | 14 days | yes | No raw payloads. |

- Automatic cleanup runs via WorkManager; cleanup is idempotent and logged.
- User can shorten retention; the UI states that shortening deletes data.
- Secure wipe: deleting a habit/contact/export overwrites sensitive fields and vacuums where supported.

### 11.7 Export controls

- Export is user-initiated, via SAF (`CreateDocument`), and produces redacted JSON/CSV.
- Financial exports include a clear "unverified" marker for non-confirmed entries.
- Exports never include raw notification text unless the user explicitly enables it, and the UI warns.
- Export integrity: manifest with schema version, counts, and SHA-256.

### 11.8 Privacy-aware logging

- Logs contain identifiers, event types, rule IDs, latencies, and error codes — not message bodies.
- A debug mode can include more detail; it is off by default and warns the user.
- Logs are covered by the 7-day retention and are excluded from backups.

### 11.9 Network privacy and egress verification

- The app must operate offline after installation and local model setup.
- No analytics SDK, no advertising SDK, no hidden telemetry, no external transmission of notification or
  financial data.
- `INTERNET` permission exists **only** for loopback sockets. `NetworkSecurityConfig` blocks cleartext
  (defence in depth). No external endpoints are coded; the optional Ollama endpoint defaults to
  `127.0.0.1` and is user-configured.
- **Egress test protocol** (required before release):
  1. Build with no external URLs in code (grep + manifest review).
  2. Run on-device with a firewall/proxy that logs all egress; verify zero connections except loopback.
  3. Use `adb shell netstat`/`ss` and `dumpsys netstats` to confirm the app UID opens no external
     sockets during a full soak (notification, rules, ledger, AI, nudge, API).
  4. Repeat with Shizuku enabled/disabled and with AI enabled/disabled.
  5. Record the results in the release notes; any external connection is a release blocker.
- **No hidden behaviour:** the network security config and the absence of external endpoints are part of
  the acceptance evidence.

---

## 12. User interface

AMOLED-friendly dark interface (pure black background, Material 3 dark scheme, edge-to-edge, minimal
 chrome, no large images, no animations that cost battery). Lightweight and responsive on 4 GB RAM.

### 12.1 Required sections

1. **System Status Dashboard** — notification listener state, foreground service state, last heartbeat,
   last successful event, queue status, database status, AI availability, Shizuku availability, API
   availability, permission problems, honest background statement.
2. **Permission and Repair Centre** — every permission/capability with status, rationale, "open settings"
   intent, "repair" action, and manual fallback instructions.
3. **Event Console** — bounded to the latest 500 entries; filters: All, Rules, AI, Shizuku, Learning,
   Errors; JSON export with privacy redaction.
4. **Learned Habits** — cards with confidence, explanation, history, mute, stop tracking, false-positive
   report.
5. **Open Commitments** — pending/confirmed, confirm/edit/snooze/reschedule/skip.
6. **Commitment Archive** — done/skipped/expired, retention-aware.
7. **Finance Ledger** — entries with state badges, review queue, manual correction, filters by
   provider/currency/state, export.
8. **Quick Command** — text/intent entry that creates a commitment or triggers an approved action; output
   is shown; never silent.
9. **AI Engine Status** — runtime, model metadata, hash status, last benchmark, queue depth, enable/disable.
10. **Shizuku Status** — binder, permission, service state, allowlist, degraded reasons.
11. **Privacy and Security** — retention controls, export, wipe, token rotation, network status, egress
    evidence.
12. **Data Backup and Restore** — create encrypted backup, restore with verification, recovery secret
    setup/status.
13. **Configuration and Rules Management** — source list, rule list with enable/disable, overrides,
    `rules_version`, hot reload, JSON schema validation errors.

### 12.2 Dashboard

The dashboard is the first screen. It must answer, at a glance: *is it working, and what needs me?*
Status chips are derived from live state, not cached assumptions. Any `DEGRADED`/`UNAVAILABLE` chip is
tappable and leads to the relevant repair action. The dashboard shows the honest background statement
(§10.6) and the last heartbeat age.

### 12.3 Event Console

- In-memory/Room-backed ring buffer capped at 500 entries; older entries are dropped from the console but
  retained in `DebugLog` per retention.
- Filters by subsystem; search by rule ID/error code only (not free-text body search, to avoid surfacing
  raw content).
- JSON export uses the same redaction as §11.7 and includes a manifest.

### 12.4 Notification HUD

Actions: **Done**, **Later**, **Skip Today**, **Stop Tracking**.

| Constraint | Rule |
|---|---|
| Simultaneous HUDs | Maximum 3. |
| Nudges per day | Maximum 3. |
| Same-category spacing | ≥ 2 hours. |
| DND | No nudges while `getCurrentInterruptionFilter()` indicates no interruptions (or policy access unavailable → err on the side of no nudge). |
| Screen off | No nudges. |
| Permission | `POST_NOTIFICATIONS` granted; channel enabled; user has not muted the category. |
| Channel | Dedicated low-importance channel; user-configurable. |

Every nudge decision (shown/suppressed and why) is logged. Suppression reasons are visible in the console.

---

## 13. BT ecosystem integration

BT BIOS is reusable local intelligence infrastructure. Integration is versioned, authenticated,
least-privilege, and explicit.

### 13.1 Architecture

- **Hub-and-spoke.** BIOS is the hub. BT apps register with BIOS; BIOS never introduces direct app-to-app
  dependencies.
- **Versioned API.** `btbios.api.v1` with an explicit compatibility policy: additive changes are minor
  versions; breaking changes require a major version and a migration window.
- **Identity.** An app is identified by package name **and** signing-certificate SHA-256. Both must match
  a user-approved registration record (`AppRegistration`).
- **Permissions.** Per-app, per-purpose grants (`ApiPermission`): `event:read`, `event:write`,
  `commitment:read`, `commitment:write`, `ledger:read`, `ledger:summary`, `habit:read`, `intent:write`,
  `health:read`. Least privilege: an app requests exactly what it needs; the user approves each grant.
- **Schemas.** All events, requests, and responses are versioned JSON validated server-side.
- **Errors.** Stable error codes; no internal details.
- **No circular dependencies.** An app cannot request BIOS to call another app on its behalf in a way
  that creates a cycle; legacy `bt_intent` actions are rejected rather than executed.

### 13.2 Integration patterns (informative)

| App | Pattern | Required permission |
|---|---|---|
| BT Assistant | read approved events, submit commands, read commitments | `event:read`, `commitment:read`, `intent:write` |
| BT Learning | submit study commitments, read revision reminders | `commitment:write`, `commitment:read` |
| BT Player | submit playback events, receive approved triggers | `event:write`, `intent:write` |
| BT Finance | read permitted ledger summaries only | `ledger:summary` (never raw notification text) |
| Future BT apps | register, subscribe to approved event types, submit events | per grant |

Financial information, contact information, and private commitments require **separate** authorisation.
An app in the BT ecosystem never receives all BIOS data by default.

### 13.3 Registration and revocation

- Registration is user-approved in the UI (not self-registered over the API).
- Registration records the package, certificate hash, requested permissions, and approval time.
- Revocation is immediate, deletes the token/grant, and is logged.
- A registered app's data access is scoped: queries are filtered by the app's grants at the API layer,
  not by trusting the request parameters.

Full contract: `ECOSYSTEM_API_v1.md`.

---

## 14. Data model

Full DDL, indices, foreign keys, constraints, migration strategy, and per-entity retention are in
`DATA_MODEL.md`. This section states the rules the model must satisfy.

### 14.1 Required entities

Preserve: `Event`, `RuleOverride`, `LedgerEntry`, `Commitment`, `Habit`, `ContactDossier`, `NudgeLog`,
`DebugLog`, `ApiRequestLog`.

Add: `AppRegistration`, `ApiPermission`, `TransactionAudit`, `ModelMetadata`, `ProcessingQueue`,
`BackupMetadata`, `HealthHeartbeat`.

### 14.2 Model rules

| Rule | Requirement |
|---|---|
| Primary keys | Stable, explicit; no exposed sequential IDs in API responses. |
| Foreign keys | Enforced (`PRAGMA foreign_keys=ON`); `ON DELETE` behaviour explicit per relation. |
| Indices | Every query pattern has a supporting index; documented in `DATA_MODEL.md`. |
| Constraints | `NOT NULL`, `CHECK` on enums/state, unique where idempotency requires it. |
| Money | `INTEGER` minor units + currency code + exponent; no real/double columns. |
| Timestamps | Epoch millis UTC + zone id where local time matters. |
| Migrations | Every schema change has a numbered Room migration + a test; destructive migrations are forbidden without a user-confirmed path. |
| Retention | Each entity has a declared retention policy and a cleanup path. |
| Transactions | Important event processing is transactional; queue operations are idempotent. |
| Append-only | `TransactionAudit`, `DebugLog`, `NudgeLog`, `ApiRequestLog`, `ReminderHistory` are append-only (no update/delete except retention purge). |
| Soft delete | Habits support a permanent tombstone; contacts support exclusion; no silent hard deletes. |

### 14.3 Database versioning

`Room` database version is separate from `rules_version` and `api_version`. Schema version changes ship
migrations; rule version changes ship assets; API version changes ship contracts. The three must never
be conflated.

---

## 15. Backup and recovery

### 15.1 Requirements

- Encrypted database backup, user-controlled export, restore verification, integrity checking, version
  compatibility, migration support, clear recovery errors, secure deletion.
- **Never back up the Keystore key in a way that defeats encryption.** Keystore keys are not exportable;
  the backup must be recoverable through a *separate* user-controlled mechanism.

### 15.2 Backup design

- Export produces an archive (e.g., ZIP/stream) containing: a manifest (schema version, DB version,
  counts, timestamps, SHA-256), an encrypted database image, and encrypted preferences (non-sensitive
  settings only).
- The database image is encrypted with a **backup key**:
  - Generate a random 32-byte backup key.
  - Wrap it with a key derived from the user's **recovery secret** (PBKDF2-HMAC-SHA256, per-backup salt)
    using AES-GCM.
  - Store the wrapped key and salt in the manifest.
  - The recovery secret never leaves the device and is never stored.
- Integrity: SHA-256 of the archive and of the database image, verified on import before any write.
- Export destination is chosen by the user via SAF; the app never picks a cloud destination.

### 15.3 Restore

- Verify integrity, schema compatibility, and wrapped-key availability before touching the live DB.
- Restore into a temporary database; verify it opens and passes sanity checks; then swap atomically.
- If the current install has a Keystore key but the backup was made on another install, the Keystore key
  is irrelevant: the backup key (from the recovery secret) is what decrypts the backup. This is the
  documented cross-install recovery path.
- Clear, specific errors: wrong secret, corrupt archive, incompatible version, insufficient space.
- A failed restore leaves the current database untouched.

### 15.4 Recovery secret loss

**Documented consequence:** if the recovery secret is lost, backups cannot be decrypted, and after a
reinstall the live database cannot be decrypted either (the Android Keystore key is deleted on
uninstall). The user must be told this at setup time, in plain language, before they rely on backups.
This is not a recoverable support case; it is a cryptographic fact.

### 15.5 Metadata and security

`BackupMetadata` records export time, schema version, app version, counts, hash, and whether it contains
financial data. `BackupMetadata` is itself covered by retention. Old backups can be securely deleted
(overwrite then delete) from the UI.

---

## 16. Performance requirements

The directive's targets are **initial engineering goals, not verified guarantees**. Every target has a
measurement method, a device, and an acceptance threshold; failure to meet a target is a finding, not a
silent pass.

### 16.1 Budgets

| Path | Target | Measurement | Threshold for action |
|---|---|---|---|
| Fast path: deterministic rule matching | < 5 ms median per event | JVM benchmark + on-device trace (`System.nanoTime` around `RuleEvaluator.evaluate`) | p95 > 5 ms triggers optimisation |
| Notification callback | < 20 ms median return | Instrumented callback timer; logged | p95 > 20 ms triggers refactor |
| Event ingest to persisted | < 50 ms p95 | Pipeline timer | investigated |
| Ledger duplicate check | < 10 ms p95 | DAO timer | investigated |
| AI first token | measured, no fixed target | On-device benchmark | model enable/disable decision |
| AI total (bounded task) | measured | Worker timer | timeout budget enforced |
| App cold start to interactive | < 1.5 s on target device | Macrobenchmark | investigated |
| Steady-state RAM | < 120 MB total (AI unloaded) | `dumpsys meminfo` | investigated |
| Nightly WorkManager job | < 60 s, no network | Logs | investigated |
| Notification HUD dispatch | < 100 ms | Timer | investigated |

### 16.2 Optimisation rules

- **No AI inference, database work, disk I/O, or crypto on the notification callback path.** Callback
  does extraction + enqueue only.
- Rule matching uses indexed candidate selection and precompiled regexes; short-circuits on first
  decisive rule.
- Bounded buffers everywhere; no unbounded lists; no `String` concatenation in loops on hot paths.
- AI is the only large allocation; it is unloaded when idle beyond a short grace period.
- Queries are indexed; no full-table scans on the hot path; `EXPLAIN QUERY PLAN` reviewed in CI for new
  DAO methods.
- No polling loops; adaptive usage polling only.
- Baseline profiles / R8 for release builds; startup path kept lean.
- Measure on the **actual target device**; emulator numbers are informational only.

### 16.3 Benchmark harness

A `:core:testing` benchmark module plus a debug-only "Performance" screen expose: rule latency
histograms, callback latency, queue depth, AI latency, memory, and battery drain estimates. Results can
be exported (redacted) for the release record.

---

## 17. Observability and testability

| Mechanism | Purpose |
|---|---|
| `DebugLog` (7-day retention) | Structured, redacted diagnostics. |
| Event Console (500 entries) | User-visible, filterable operational view. |
| `HealthHeartbeat` | Detect silent death. |
| `ApiRequestLog` | API audit. |
| `NudgeLog` | Nudge decisions and suppression reasons. |
| `TransactionAudit` | Financial state history. |
| `ProcessingQueue` | Durable, idempotent work queue with retry counts and terminal states. |
| Debug overlays | Toggleable in debug builds; off in release. |
| Export | Redacted JSON for support. |

Every important operation has a trace ID (event ID / queue ID) that appears in logs, console, and API
responses. No operation is silent.

---

## 18. Testing strategy

| Layer | Tool | Coverage requirement |
|---|---|---|
| Rule engine | JVM JUnit + fixtures | 100% of default rules exercised; deterministic-output tests. |
| Financial parser | JVM JUnit + corpus | Every fixture class in §5.6; property tests for amount parsing. |
| AI validation | JVM JUnit | Brace parser fuzzing; schema/type/range tests; retry-once semantics. |
| Idempotency | JVM + Room instrumentation | Re-delivery produces no duplicate side effects. |
| Learning | JVM JUnit | Wilson math, windows, cross-midnight, feedback clamps, tombstones. |
| Commitments | JVM + Robolectric | Lifecycle, reschedule, timezone, recovery. |
| Sensors | Robolectric + instrumented | Callback cost, de-dupe, truncated detection. |
| Security | JVM + instrumented | Keystore round-trip, token rotation, rate limit, no-egress. |
| API | Instrumented + JVM | Schema validation, auth, allowlist, error redaction. |
| Backup | Instrumented | Round-trip, corruption detection, wrong-secret, version mismatch. |
| Performance | Macrobenchmark + on-device | §16 budgets. |
| Battery | Battery Historian / `dumpsys batterystats` | Soak test with sensors active. |
| UI | Compose UI tests | Critical flows, dark theme, talkback labels. |

**Definition of done for any feature:** unit tests + at least one integration/instrumented test + a
verified degradation path + a redacted fixture if it touches user content.

---

## 19. Build, packaging, and distribution

### 19.1 Toolchain (to verify at implementation)

| Item | Value |
|---|---|
| Kotlin | 2.x (pinned) |
| AGP | pinned stable |
| `compileSdk` / `targetSdk` | 34 |
| `minSdk` | 26 |
| JDK | 17 |
| Room | 2.6.x + KSP |
| SQLCipher | pinned (verify artifact and Room `SupportFactory` integration) |
| WorkManager | 2.9.x |
| kotlinx.serialization | pinned |
| Coroutines | pinned |
| Compose BOM / Material 3 | pinned |
| Shizuku | pinned (`api` + `provider`) |
| LiteRT-LM | pinned **only if** §7.2 gate passes |
| R8 | enabled; rules for SQLCipher, Shizuku, serialization, SQLite |

Dependency versions must be pinned in `gradle/libs.versions.toml`; floating versions are forbidden.
Every dependency is justified in `IMPLEMENTATION_PLAN.md`; no analytics or ads SDKs.

### 19.2 Manifest and backup configuration

- `allowBackup="false"` plus explicit `dataExtractionRules` excluding the DB, Keystore prefs, and logs.
- `NetworkSecurityConfig`: no cleartext; no external endpoints.
- `<queries>` generated from the verified source packages.
- FGS type and subtype declared; exact-alarm permission declared but requested only when needed.
- All receivers/services exported state explicit; signature permission for BT broadcasts.

### 19.3 Distribution

Private/side-loaded APK (or private track if ever published). No Play policy compliance work is required,
but `specialUse` eligibility must still be truthful and documented.

---

## 20. Migration from v2.1 to v3.0

Detailed in `MIGRATION_v2_TO_V3.md`. Summary:

| Area | v2.1 | v3.0 |
|---|---|---|
| Intelligence | Rules + AI | Rules-first with explicit `DEFERRED_TO_AI`; AI gated and bounded |
| Finance | Basic entries | Four-state model, integer minor units, reversals, audit, review queue |
| Learning | Wilson + feedback | Same core, plus cold-start, distinct-day, cross-midnight, explanations, tombstones |
| Commitments | Basic lifecycle | Full lifecycle, timezone-safe, recovery-aware |
| Background | FGS + watchdog | Same concept, explicit degradation, HyperOS onboarding, honest status |
| Security | Basic | Keystore + SQLCipher, token auth, least-privilege API, retention, egress proof |
| UI | Basic sections | 13 sections, dashboard, repair centre, console, redaction |
| Ecosystem | Ad-hoc | Versioned API, identity, per-app permissions |
| Data | Basic entities | Full model with migrations, audit, idempotency keys |

Preserved from v2.1 (must not regress): Wilson `z=1.96` method; the starting thresholds; feedback values;
retention targets; the 30-minute watchdog concept; HUD actions and limits; Quick Command; local-first
philosophy.

---

## 21. Acceptance criteria

The build is acceptable only if **all** of the following are demonstrated with evidence:

1. **Principles:** a traceability review shows every principle is enforced structurally.
2. **Rules:** all default financial rules pass the fixture suite; no promo/OTP/failed/ambiguous/truncated
   message creates a successful entry; ambiguous `$` never auto-converts to USD.
3. **Finance:** integer minor units everywhere; four-state model visible; duplicate/reversal/failure
   detection passes its suite; audit trail complete.
4. **AI:** zero AI calls without `DEFERRED_TO_AI`; single-in-flight; bounded; retry-once; all extractions
   `Pending`; every fallback reachable; model gate documented.
5. **Learning:** Wilson math matches reference values; cold-start and distinct-day rules enforced;
   feedback clamped; tombstone blocks relearning.
6. **Commitments:** survive reboot/process death/update; no silent deletion on scheduling failure.
7. **Background:** degradation matrix demonstrated; force-stop limitation stated; watchdog does not loop.
8. **Security:** SQLCipher + Keystore verified; token auth, rate limit, size cap, allowlist verified; no
   shell endpoint (test); egress test shows no external connections.
9. **Privacy:** retention defaults and configurability; redaction in logs/exports; backup excludes keys.
10. **UI:** 13 sections present; dashboard truthful; console capped at 500; HUD limits enforced.
11. **API:** versioned contract, identity + certificate pinning, least privilege, stable errors.
12. **Backup:** round-trip, corruption detection, wrong-secret failure, cross-install recovery via
    recovery secret, documented loss consequence.
13. **Performance:** §16 budgets measured on the target device; notification callback within budget.
14. **Testing:** definition-of-done met; CI green; on-device checklist signed off.

---

## 22. Risk register

| ID | Risk | Likelihood | Impact | Mitigation |
|---|---|---|---|---|
| R1 | HyperOS kills the service despite FGS | High | High | Honest UI; watchdog; onboarding; degrade gracefully; no correctness dependency on exact timing |
| R2 | Notification listener disconnects and does not rebind | Medium | High | Backoff rebind; health monitoring; manual recovery instructions |
| R3 | LiteRT-LM / FunctionGemma incompatible or too slow | Medium | Medium | Runtime abstraction; validation gate; deterministic fallback |
| R4 | Model hallucinates a commitment/transaction | Medium | High | Bounded output; strict validation; always `Pending`; review queue |
| R5 | Financial misclassification (spoofed sender, promo) | Medium | High | Multi-factor matching; conservative states; review queue |
| R6 | Keystore key loss after reinstall | Medium | High | Recovery secret; clear documentation; no silent data loss |
| R7 | Localhost API abused by a co-located app | Medium | Medium | Token, least privilege, allowlist, logging, user disable |
| R8 | Shizuku command injection via untrusted text | Low | High | Allowlist templates; grammar validation; never concatenate |
| R9 | Battery drain from usage polling | Medium | Medium | Adaptive polling; screen-off suspension; benchmark |
| R10 | Room migration failure on update | Low | High | Numbered migrations + tests; safe restore path |
| R11 | Xiaomi settings deep links wrong for the version | Medium | Low | Manual instructions fallback; no claim of correctness |
| R12 | Package names for providers differ from assumptions | Medium | Medium | `package_candidates` + ADB verification; unverified disabled |
| R13 | Retention cleanup deletes needed data | Low | Medium | User-configurable; confirmation; audit of cleanup counts |
| R14 | AI memory pressure on 4 GB device | Medium | Medium | Pre-run memory gate; unload when idle; abort safely |

---

## 23. Open questions and unverified claims

Every item below is a **gate or a to-verify**, not an implementation detail to be silently assumed.

| # | Item | Status | Required evidence |
|---|---|---|---|
| Q1 | Notification listener `requestRebind` availability/signature on API 34 | `ASSUMED` | compileSdk reference |
| Q2 | FGS `specialUse` eligibility wording and subtype property | `ASSUMED` | API 34 reference + vendor behaviour |
| Q3 | `TelephonyCallback` API level | `ASSUMED` | compileSdk reference |
| Q4 | HyperOS autostart/battery menu paths for Redmi 14C | `UNVERIFIED` | On-device screenshots/manual steps |
| Q5 | LiteRT-LM compatibility with Android 14 / Helio G81 | `UNVERIFIED` | §7.2 gate |
| Q6 | FunctionGemma 270M availability, licence, Android support | `UNVERIFIED` | §7.2 gate |
| Q7 | Actual package names for EcoCash, EcoCash SuperApp, InnBucks, O'mari, NMBConnect | `UNVERIFIED` | Appendix B ADB procedure |
| Q8 | Currency representation for ZiG/ZWG and provider wording | `UNVERIFIED` | Provider fixtures |
| Q9 | SQLCipher + Room `SupportFactory` artifact and version | `ASSUMED` | Dependency resolution test |
| Q10 | Shizuku provider manifest permission/authority | `ASSUMED` | Pinned library docs |
| Q11 | Exact-alarm behaviour on HyperOS during Doze | `UNVERIFIED` | On-device test |
| Q12 | Notification-listener access to `bigText` on all target apps | `ASSUMED` | On-device fixtures |
| Q13 | AI JSON schema-valid rate at scale | `UNVERIFIED` | ≥ 1000-task benchmark |
| Q14 | Battery/thermal impact of AI | `UNVERIFIED` | On-device benchmark |
| Q15 | Termux/Ollama endpoint viability and security | `UNVERIFIED` | User-configured test |

None of these may be promoted to "verified" in code comments or UI without the named evidence.

---

## Appendix A — Glossary

| Term | Meaning |
|---|---|
| BIOS | Basic Input/Output System; here, the shared local intelligence layer. |
| Fast path | Deterministic rule evaluation without AI or I/O. |
| Review item | A queued, user-visible item requiring a decision; never a silent fact. |
| HUD | Heads-up notification used for nudge actions. |
| Tombstone | A permanent record that blocks relearning a stopped habit. |
| Idempotency key | A stable key that makes re-delivery a no-op. |
| Degraded result | A structured failure with a reason and a user action. |
| Wilson lower bound | Lower bound of a binomial proportion confidence interval; the initial habit confidence method. |

## Appendix B — Source package verification procedure (ADB)

Package names must be verified, not assumed. Procedure:

```bash
# 1. List installed packages matching likely names.
adb shell pm list packages | grep -Ei 'whatsapp|ecocash|innbucks|omari|o\'mari|nmb|messaging|gmail'

# 2. Confirm the posting package for a real notification.
adb shell dumpsys notification --noredact | grep -E 'pkg=|package=' | sort -u

# 3. Confirm a component's package/label.
adb shell cmd package resolve-activity --brief <package>

# 4. Record evidence (package, label, signing cert SHA-256, Android version, date).
adb shell dumpsys package <package> | grep -A3 'signatures\|Signing'

# 5. Put the verified package into notification_sources.json with verified=true and the evidence string.
```

Rules: a source is enabled only when `verified=true`; the evidence string is stored with the config;
the verification is repeated when the app or OS is updated if the source misbehaves.

## Appendix C — Default rules catalogue (summary)

Default rules live in `assets/rules/`; full contract and examples in `RULES_AND_AI.md`. Categories:
financial credits/debits per provider, commitment extraction from messaging/mail, OTP/promotional
suppression, habit signals, call-state signals, and BT intents. Every default financial rule has the
fixture suite in §5.6.

## Appendix D — Anonymised financial message fixtures

See `RULES_AND_AI.md` §Fixtures. All fixtures are synthetic or anonymised: no real phone numbers, names,
amounts tied to real people, or references. Fixtures are labelled with the expected `RuleDecision` and
ledger state.

## Appendix E — Directive traceability matrix

| Directive requirement | Spec section |
|---|---|
| Role, principles, project identity | §0, §1 |
| Target device / version / package | Document control, §2.1 |
| Four layers | §3.2 |
| Notification monitoring | §4.1 |
| Call monitoring | §4.2 |
| Application usage | §4.3 |
| Localhost API | §4.4, §11.3 |
| BT application communication | §4.5, §13 |
| Shizuku | §4.6, §11.5 |
| `notification_sources.json` | §4.7, Appendix B |
| Rules engine | §5 |
| Default rules in assets | §5.4, Appendix C |
| Rule versioning / overrides / hot reload | §5.4 |
| Financial rules | §5.5 |
| Ledger | §6 |
| Money as minor units | §6.1 |
| Four-state transaction model | §6.3 |
| Duplicate/reversal/failure | §6.4, §6.5 |
| Audit / manual correction | §6.6 |
| AI preferred model + validation gate | §7.2 |
| AI only when rules defer | §7.1 |
| AI validation pipeline | §7.3 |
| Commitment extraction constraints | §7.4 |
| Model fallback | §7.5 |
| Learning engine / Wilson | §8.1, §8.2 |
| Thresholds | §8.2 |
| Feedback values | §8.3 |
| Learning controls | §8.4 |
| Commitment lifecycle | §9 |
| Background reliability / FGS | §10 |
| Watchdog | §10.3 |
| HyperOS onboarding | §10.4 |
| Scheduling correction | §10.5 |
| DB encryption / Keystore | §11.1, §11.2 |
| Localhost API security | §11.3 |
| Shizuku security | §11.5 |
| Retention | §11.6 |
| Network privacy / egress | §11.9 |
| UI sections | §12 |
| Dashboard contents | §12.2 |
| Event console | §12.3 |
| Notification HUD limits | §12.4 |
| Ecosystem integration | §13 |
| Data model entities | §14, `DATA_MODEL.md` |
| Backup and recovery | §15 |
| Performance targets | §16 |
| `[Interpretation]` performance completion | §16 |
| Testing / observability | §17, §18 |

— End of master specification. Companion documents: `DATA_MODEL.md`, `ECOSYSTEM_API_v1.md`,
`RULES_AND_AI.md`, `IMPLEMENTATION_PLAN.md`, `VERIFICATION_MATRIX.md`, `MIGRATION_v2_TO_V3.md`,
`RISKS_AND_OPEN_QUESTIONS.md`.


