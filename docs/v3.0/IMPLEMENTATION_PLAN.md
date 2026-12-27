# BT BIOS v3.0 — Implementation Plan

Companion to [`BT_BIOS_v3.0_Specification.md`](../BT_BIOS_v3.0_Specification.md).
This plan is the delivery roadmap. It is sequenced so that every phase produces a testable, shippable
slice and no phase depends on an unverified gate.

---

## 1. Guiding delivery rules

1. **Spec-first.** A pull request that changes behaviour changes the spec (or records a deviation in
   `RISKS_AND_OPEN_QUESTIONS.md`) in the same change.
2. **Tests before features.** Rule fixtures, idempotency tests, and degradation tests land with the code.
3. **No floating dependencies.** All versions pinned in `gradle/libs.versions.toml`.
4. **Gated capabilities.** AI, Shizuku, exact alarms, and `READ_CALL_LOG` are off until explicitly enabled
   and validated.
5. **One process, one pipeline.** No background polling loops; no multi-process design.
6. **Definition of done** (per feature): unit tests, one instrumented/integration test, a demonstrated
   degradation path, redacted fixture if user content is involved, perf measurement if on a hot path,
   spec updated.

---

## 2. Module layout

| Module |depends on| Contents |
|---|---|---|
| `:app` | all `:core:*` | Manifest, `BtBiosApplication`, Compose UI, services, receivers, onboarding, navigation |
| `:core:event` | — | `RawSensorEvent`, `EventQueue`, `IngestController`, idempotency |
| `:core:rules` | `:core:event` | Rule model, parser, `RuleEvaluator`, `RuleActionExecutor`, `RuleStore`, hot reload |
| `:core:ledger` | `:core:event`, `:core:data` | `TransactionClassifier`, `DuplicateDetector`, `ReversalDetector`, `LedgerRepository` |
| `:core:ai` | `:core:event` | `LlmRuntime`, `LitertLmRuntime`, `OllamaEndpointRuntime`, `NoOpRuntime`, `AiWorker`, `AiValidation`, `CommitmentExtractor` |
| `:core:learning` | `:core:data` | `WilsonScore`, `HabitEngine`, `FeedbackStore`, `ObservationWindow` |
| `:core:commitment` | `:core:data` | `CommitmentRepository`, `CommitmentScheduler`, `CommitmentActionReceiver` |
| `:core:security` | — | `DatabaseKeyManager`, `ApiTokenManager`, `CryptoBox`, `RecoverySecretDerivation` |
| `:core:data` | `:core:security` (for open) | Room entities, DAOs, `AppDatabase`, migrations, retention jobs |
| `:core:sensors` | `:core:event` | `NotificationMonitorService`, `CallMonitor`, `UsageMonitor` |
| `:core:api` | `:core:data` | `LocalApiServer`, routers, auth, rate limit |
| `:core:btlink` | `:core:data` | `BtBroadcastReceiver`, `BtEventClient`, certificate pinning |
| `:core:shizuku` | `:core:event` | `ShizukuGateway`, command templates, audit |
| `:core:backup` | `:core:data`, `:core:security` | Export/import, manifest, recovery secret |
| `:core:testing` | `:core:rules`, `:core:ledger` | Fixtures, fakes, corpus, benchmark harness |

Dependency rule: `:core:*` never depends on `:app`. `:core:data` owns all Room access; other modules use
repositories/DAOs exposed by `:core:data`.

---

## 3. Build configuration (pinned; verify before first sync)

`gradle/libs.versions.toml`:

```toml
[versions]
kotlin = "2.0.21"              # verify latest stable
agp = "8.7.3"                  # verify latest stable
compileSdk = "34"
minSdk = "26"
targetSdk = "34"
jdk = "17"
room = "2.6.1"
ksp = "2.0.21-1.0.28"          # must match Kotlin
coroutines = "1.9.0"
serialization = "1.7.3"
lifecycle = "2.8.7"
work = "2.9.1"
composeBom = "2024.12.01"      # verify latest stable
material3 = "1.3.1"
activityCompose = "1.9.3"
navigationCompose = "2.8.5"
sqlcipher = "4.6.0"            # verify artifact + SupportFactory integration
androidxSqlite = "2.4.0"
shizukuApi = "13.1.5"          # verify latest; provider artifact must match
litert = "0.1.0"               # ONLY if §7.2 gate passes
junit = "4.13.2"
robolectric = "4.14.1"
androidxTest = "1.6.1"
espresso = "3.6.1"
benchmark = "1.3.3"
```

Rules:

- Verify every coordinate resolves before committing the version catalog.
- No `+`, no `latest.release`, no dynamic constraints.
- No analytics, ads, crash-reporting, or social SDK.
- `INTERNET` permission declared only for loopback.
- `compileSdk`/`targetSdk` 34; `minSdk` 26.

`build.gradle.kts` (app) essentials:

```kotlin
android {
    compileSdk = 34
    defaultConfig { minSdk = 26; targetSdk = 34; versionCode = 1; versionName = "3.0.0" }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}
```

R8 keep rules required:

- SQLCipher native libs (do not strip `libsqlcipher`).
- Shizuku provider/binder classes and `rikka.shizuku.*`.
- kotlinx.serialization generated serializers (`@Serializable`).
- Room generated implementations (`*_Impl`).
- LitRT-LM JNI/model loader classes (if enabled).
- Reflection used by `SupportFactory`.

Baseline profile: startup + hot paths (rule evaluation, ledger read). Macrobenchmark to validate.

---

## 4. Phases

### Phase 0 — Bootstrap (no behaviour)

- Gradle skeleton, version catalog, module layout, CI (lint, unit tests, schema-export check).
- `.gitignore` for build outputs; no secrets in repo.
- Spec/companion docs in place (this repository).
- Acceptance: empty app builds, installs, launches; CI green.

### Phase 1 — Data and security foundation

- `DatabaseKeyManager` (Keystore AES-GCM), first-run passphrase generation, open sequence.
- Room entities/DAOs per `DATA_MODEL.md`; migrations; schema export JSON.
- `Meta` keys; retention job skeleton.
- `ApiTokenManager` (token generation, encryption, rotation).
- Unit/instrumented tests: key round-trip, migration, foreign keys, retention.
- Acceptance: DB opens encrypted; `PRAGMA cipher_version` present; backup exclusion verified; key-loss
  path enters recovery, not data loss.

### Phase 2 — Event pipeline and sensors

- `RawSensorEvent`, `EventQueue`, `IngestController`, terminal outcomes, idempotency.
- `NotificationMonitorService` (fixed extras allowlist, callback timer, rebind/backoff).
- `CallMonitor`, `UsageMonitor` (persistent `lastProcessedTime`, adaptive polling).
- Health heartbeats.
- Acceptance: callback < 20 ms p95; duplicate re-delivery is a no-op; every ingest logged; adaptive
  polling benchmarked.

### Phase 3 — Rules engine and ledger

- Rule parser/validator, `RuleEvaluator`, `RuleActionExecutor`, `RuleStore` with hot reload.
- `notification_sources.json` loader/validator; `@source_ref` resolution.
- Ledger classifier, duplicate/reversal/failure detectors, audit, review queue.
- Default rules + fixture suite.
- Acceptance: all fixtures pass; no promo/OTP/failed/ambiguous/truncated creates a success; ambiguous
  `$` never USD; deterministic evaluation test.

### Phase 4 — Commitments and scheduling

- Lifecycle, dedupe, timezone handling, reminder history.
- `CommitmentScheduler` (exact alarms only where permitted; WorkManager for the rest).
- `BOOT_COMPLETED`, `MY_PACKAGE_REPLACED`, process-death recovery.
- Acceptance: survives reboot/update/process death; no silent deletion; schedule failure surfaces.

### Phase 5 — Learning engine

- `WilsonScore`, windows, distinct-day/cold-start, cross-midnight, feedback, tombstones.
- Habit UI data (explanation, confidence history).
- Acceptance: math matches reference; thresholds enforced; feedback clamped; tombstone blocks relearning.

### Phase 6 — AI engine (gated)

- `LlmRuntime` abstraction; `NoOpRuntime` first.
- `AiWorker` (single-in-flight, budgets, gates), `AiValidation`, `CommitmentExtractor`.
- `LitertLmRuntime` behind a flag, enabled only after the §7.2 eight-step gate.
- `OllamaEndpointRuntime` behind a flag, loopback only.
- Acceptance: no AI call without `DEFERRED_TO_AI`; retry-once; all extractions PENDING; fallback works;
  gate evidence recorded.

### Phase 7 — Local API, BT link, Shizuku

- `LocalApiServer` (bind loopback, auth, allowlist, size cap, rate limit, replay, redaction, logging).
- `BtLink` (signature permission, cert pinning, explicit broadcasts).
- `ShizukuGateway` (state checks, allowlist templates, timeouts, audit).
- App registration/permission UI.
- Acceptance: API security invariants tested; no shell endpoint; Shizuku degraded paths tested.

### Phase 8 — UI

- 13 sections per §12, Compose Material 3 dark/AMOLED.
- Dashboard with live status and honest background statement.
- Permission/Repair Centre with manual fallbacks.
- Event console (500), redacted export.
- HUD with limits and suppression logging.
- Acceptance: all sections present; dark theme; talkback labels; critical flows tested.

### Phase 9 — Backup and restore

- Encrypted export/import, manifest, integrity, recovery secret.
- Cross-install recovery path; wrong-secret/corrupt/version-mismatch errors.
- Acceptance: round-trip; corruption detected; live DB untouched on failure; loss consequence documented.

### Phase 10 — Hardening and on-device validation

- Performance budgets measured on target device.
- Battery soak, thermal test, memory profiling.
- Egress test per §11.9.
- HyperOS onboarding verified; manual fallbacks.
- Migration tests from every DB version.
- Acceptance: §16 thresholds, egress clean, on-device checklist signed.

### Phase 11 — Release

- Release build, R8, baseline profile, signed APK.
- Release notes with evidence (benchmarks, egress, gate results).
- Version catalog lock; DB schema export committed.

---

## 5. Task breakdown (representative IDs)

| ID | Task | Phase | Depends on | Acceptance |
|---|---|---|---|---|
| T01 | Version catalog + module skeleton | 0 | — | build green |
| T02 | Room schema + migrations + export test | 1 | T01 | schema test |
| T03 | Keystore DB passphrase + recovery mode | 1 | T02 | instrumented test |
| T04 | Event pipeline + idempotency | 2 | T02 | duplicate no-op test |
| T05 | Notification sensor + rebind | 2 | T04 | callback timer |
| T06 | Call + usage sensors | 2 | T04 | adaptive polling test |
| T07 | Rule engine + hot reload | 3 | T04 | determinism test |
| T08 | notification_sources loader | 3 | T07 | validation test |
| T09 | Ledger + audit | 3 | T07 | fixture suite |
| T10 | Default rules + fixtures | 3 | T09 | CI rule tests |
| T11 | Commitments + scheduling | 4 | T09 | recovery tests |
| T12 | Learning engine | 5 | T09 | Wilson reference test |
| T13 | AI runtime abstraction + NoOp | 6 | T04 | fallback test |
| T14 | AI validation + extractor | 6 | T13 | fuzz + fixture tests |
| T15 | LiteRT-LM gate + integration | 6 | T14 | 8-step evidence |
| T16 | Local API + security tests | 7 | T13 | invariant tests |
| T17 | BT link + Shizuku | 7 | T16 | degraded-path tests |
| T18 | UI sections | 8 | T11,T12 | UI tests |
| T19 | Backup/restore | 9 | T03 | round-trip tests |
| T20 | Perf/battery/egress/on-device | 10 | T18 | evidence record |
| T21 | Release build + notes | 11 | T20 | signed APK |

---

## 6. CI pipeline

1. Kotlin compile + lint (Android Lint, detekt).
2. JVM unit tests (rules, ledger, learning, AI validation, security).
3. Robolectric tests (Room, receivers, scheduling).
4. Schema-export comparison (`DATA_MODEL.md` vs generated Room schema).
5. Rule fixture suite; a rule without a fixture fails the build.
6. Dependency vulnerability scan; license report.
7. Instrumented tests on an emulator (API 34) — notification listener, sensors, API, backup.
8. Release build + R8 verification (no missing classes).
9. Egress static check: no external endpoints in code or manifest.

On-device validation is not CI; it is a release gate recorded in the release notes.

---

## 7. Roles and review gates

| Role | Responsibility |
|---|---|
| Systems architect | Spec authority, deviation decisions, API compatibility |
| Kotlin engineer | Modules, tests, performance |
| ML engineer | AI gate evidence, prompt/schema, benchmarks |
| Security reviewer | Keystore, API, Shizuku, egress, threat model |
| QA | Fixtures, on-device protocol, regression suite |

Review gates: spec change review, security review before Phase 7/9, ML gate review before Phase 6
enablement, release review before Phase 11.

---

## 8. Deviation log

Deviations from this plan or the spec are recorded in `RISKS_AND_OPEN_QUESTIONS.md` with: what changed,
why, evidence, and approval. Silent deviation is a release blocker.
