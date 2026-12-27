# BT BIOS v3.0 — Verification Matrix

Companion to [`BT_BIOS_v3.0_Specification.md`](../BT_BIOS_v3.0_Specification.md) §2, §16, §18.
This is the evidence protocol. A requirement is verified only when the named evidence exists and is
attached to the release record.

---

## 1. Test environment

### 1.1 Primary device (required)

| Attribute | Required |
|---|---|
| Device | Xiaomi Redmi 14C |
| OS | Android 14 / HyperOS (exact build recorded) |
| SoC | MediaTek Helio G81 |
| RAM | 4 GB |
| ABI | recorded (`adb shell getprop ro.product.cpu.abi`) |
| Battery | healthy; no extreme throttling |
| Network | Wi-Fi for setup; airplane mode available for egress test |
| Accounts | test accounts for providers; synthetic transactions only |

### 1.2 Secondary devices (recommended)

| Purpose | Minimum |
|---|---|
| Android 13 (API 33) | permission/notification differences |
| Android 12 (API 31) | exact-alarm changes |
| Android 10 (API 29) | FGS type / usage events fallback |
| Non-Xiaomi OEM | manufacturer-policy baseline |
| Low-end 3 GB device | memory pressure |

If a secondary device is unavailable, the gap is recorded as a risk, not silently ignored.

### 1.3 Tooling

`adb`, Android Studio logcat, `dumpsys notification|package|netstats|battery|meminfo|deviceidle`,
Battery Historian, Macrobenchmark, a loopback HTTP client for the API, a firewall/proxy for egress,
and a synthetic notification injector (test-only broadcast/intent or `cmd notification`).

---

## 2. Android-version dependency matrix

| Feature | 26 | 29 | 30 | 31 | 33 | 34 | Evidence required |
|---|---|---|---|---|---|---|---|
| Notification listener | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | on-device callback log |
| Notification channels | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | UI screenshot |
| `POST_NOTIFICATIONS` runtime | n/a | n/a | n/a | n/a | ✅ | ✅ | grant/deny test |
| Usage events `MOVE_TO_*` | ⚠️ fallback | ✅ | ✅ | ✅ | ✅ | ✅ | usage transition log |
| `TelephonyCallback` | ⚠️ fallback | ⚠️ fallback | ✅ | ✅ | ✅ | ✅ | call-state log |
| FGS type required | — | ✅ | ✅ | ✅ | ✅ | ✅ | service start log |
| `specialUse` FGS | — | — | — | — | — | ✅ | manifest + start |
| Exact alarms permission | — | — | — | ✅ | ✅ | ✅ | `canScheduleExactAlarms` |
| Thermal status | — | ✅ | ✅ | ✅ | ✅ | ✅ | gate log |
| Package visibility `<queries>` | — | — | ✅ | ✅ | ✅ | ✅ | package resolution |
| Receiver exported flags | — | — | — | — | ✅ | ✅ | manifest |
| Keystore AES-GCM | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | crypto test |
| `dataExtractionRules` | — | — | — | — | — | ✅ | backup inspection |

`n/a` = feature did not exist; `—` = not applicable; `⚠️` = fallback path. Every ✅ must have evidence.

---

## 3. Permission-state matrix

For each permission/capability, test all states: **not requested**, **requested/denied**, **granted**,
**revoked after grant**, **force-stopped**.

| Capability | Detection API | Not granted behaviour | Revoked behaviour | Evidence |
|---|---|---|---|---|
| Notification access | `NotificationManagerCompat.getEnabledListenerPackages` / `Settings.Secure` | sensor `UNAVAILABLE`; UI repair action | health event; rebind attempts | logcat + UI |
| `POST_NOTIFICATIONS` | `checkSelfPermission` | no HUD/reminders; status shown | health event | test |
| Usage access | `AppOpsManager` check | usage sensor off | health event | test |
| `READ_PHONE_STATE` | `checkSelfPermission` | call sensor off | rules skipped | test |
| `READ_CALL_LOG` | `checkSelfPermission` | call-log rules off | rules skipped | test |
| Exact alarms | `canScheduleExactAlarms` | inexact fallback + warning | fallback + warning | test |
| Battery whitelist | `isIgnoringBatteryOptimizations` | normal | normal | test |
| Shizuku | binder/permission checks | degraded results | degraded results | test |
| API enabled/disabled | server state | no socket | n/a | port scan |
| Force-stopped | no receiver fires | manual recovery UI | manual recovery UI | test |

---

## 4. Hardware/capability matrix

| Capability | Present | Absent | Test |
|---|---|---|---|
| Notification posting | all sensors work | n/a | synthetic notifications |
| Telephony | call rules work | call rules skipped | `adb emu gsm call` or test broadcast |
| Usage stats | usage sensor works | usage sensor off | foreground/background transitions |
| AI model | AI path testable | NoOp fallback | model gate |
| Shizuku | privileged path | degraded path | Shizuku start/stop |
| Thermal headroom | AI allowed | AI deferred | thermal injection/benchmark |
| Memory pressure | normal | AI aborts | memory pressure test |

---

## 5. Functional validation protocol

### 5.1 Notification sensor

1. Post synthetic notifications for every approved source (real provider messages where possible).
2. Verify: posted, updated (same key, changed payload), repeated (identical), removed, truncated.
3. Assert callback duration p95 < 20 ms.
4. Assert duplicates produce `DUPLICATE`, updates produce one entry, removals recorded.
5. Assert unlisted packages are ignored and never persisted.
6. Revoke notification access; assert `UNAVAILABLE` and rebind behaviour.

### 5.2 Usage sensor

1. Drive foreground/background transitions across approved and unapproved apps.
2. Assert `lastProcessedTime` advances and is transactional.
3. Turn screen off; assert polling suspends/backoff.
4. Reboot; assert no reprocessing and no loss.

### 5.3 Rules and ledger

Run the fixture suite on-device as well as JVM. For each financial fixture, assert the resulting ledger
state and review queue. Additionally:

- Inject 1 000 notifications; assert no crash, bounded memory, no ANR.
- Verify deterministic rule ordering under concurrent ingest.
- Verify hot reload with a valid file and an invalid file.

### 5.4 Commitments

1. Create from each source (rule, AI, manual, Quick Command, BT app).
2. Reboot; assert reminders re-armed.
3. Kill the process; assert reminders re-armed.
4. Update the app; assert commitments intact.
5. Simulate a scheduling failure; assert the commitment is retained and flagged.
6. Change time zone and DST; assert wall-clock correctness.
7. Verify duplicate suggestion and recurrence handling.

### 5.5 Learning

1. Feed a known pattern; assert Wilson confidence matches reference values.
2. Verify cold-start (no promotion before minimum observation).
3. Verify distinct-day requirement (one burst does not promote).
4. Verify cross-midnight attribution.
5. Apply each feedback action; assert adjustment and clamp.
6. Stop tracking; assert tombstone and no relearning after re-enable refusal.

### 5.6 AI gate

Execute the eight-step gate (master spec §7.2) and record:

| Step | Result | Evidence |
|---|---|---|
| LiteRT-LM compatibility | | build/runtime log |
| Model availability/licence | | licence file |
| Android runtime compatibility | | load log |
| Memory benchmark | | `dumpsys meminfo` |
| Latency benchmark | | harness output |
| Target-hardware test | | device log |
| JSON reliability (≥1000 tasks) | | pass rate |
| Battery/thermal impact | | battery log |

If any step fails, the runtime remains disabled. Record the failure; do not enable partially.

### 5.7 API and Shizuku

1. Port scan: only `127.0.0.1:7777` (or configured port) is open.
2. No token → `401`. Wrong token → `401`. Expired/replayed nonce → `409`.
3. Oversized body → `413`. Unknown endpoint → `404`.
4. Permission matrix: each permission grants exactly its endpoints.
5. Certificate mismatch → `403` + security log.
6. Attempt to reach a shell/exec endpoint → absent; attempt to inject via params → rejected.
7. Shizuku: stop Shizuku → degraded results; restart → recovery; timeout command → structured failure;
   argument injection → rejected.

### 5.8 Backup/restore

1. Export → modify a value → restore → verify value and counts.
2. Corrupt the archive → integrity failure, live DB untouched.
3. Wrong recovery secret → clear failure, no partial restore.
4. Version mismatch → clear failure.
5. Reinstall → restore with recovery secret → data recovered.
6. Lose the recovery secret → documented unrecoverable path.

---

## 6. Performance validation

| Metric | Method | Budget | Pass criterion |
|---|---|---|---|
| Rule evaluation | in-process timer, 10 000 events | < 5 ms median | p95 ≤ 5 ms |
| Notification callback | instrumented timer | < 20 ms median | p95 ≤ 20 ms |
| Ingest→persisted | pipeline timer | < 50 ms | p95 ≤ 50 ms |
| Cold start | Macrobenchmark | < 1.5 s | median ≤ 1.5 s |
| Steady RAM | `dumpsys meminfo` | < 120 MB | AI unloaded |
| AI first token | harness | measured | gate decision |
| AI total | harness | ≤ timeout budget | no ANR |
| Nightly job | logs | < 60 s | no network |

Record device build, ambient temperature, battery level, and background load with every run. Repeat 5×
and report median/p95. Emulator results are labelled informational.

---

## 7. Battery and thermal validation

1. **Idle soak (12 h):** all sensors enabled, screen off; record `dumpsys batterystats` and Battery
   Historian. Budget: no excessive wake locks; no repeating alarm faster than configured.
2. **Active soak (2 h):** notifications every 5 min, rules processing, HUD actions; measure drain.
3. **AI soak:** 50 bounded AI tasks; record thermal status transitions and latency.
4. **Compare** against a baseline with the service disabled.
5. **Pass:** no unexplained wake locks; drain within the agreed budget; thermal throttling handled by
   deferral, not crashes.

---

## 8. Network egress validation

1. Static: grep code/manifest for external hosts; verify `NetworkSecurityConfig`.
2. Dynamic: firewall/proxy logs for the app UID during a full soak (sensors, rules, ledger, AI, API,
   Shizuku on/off).
3. `adb shell netstat`/`ss` and `dumpsys netstats` for the app UID.
4. Airplane-mode test: all core features still work (AI offline, API on loopback).
5. **Pass:** zero external connections; only loopback. Any external connection is a release blocker.

---

## 9. HyperOS onboarding validation

| Step | Deep link | Manual fallback | Verified |
|---|---|---|---|
| Autostart | `com.miui.securitycenter` intent (version-dependent) | screenshot steps | ☐ |
| Battery | `IGNORE_BATTERY_OPTIMIZATION_SETTINGS` / app detail | screenshot steps | ☐ |
| Notification access | `ACTION_NOTIFICATION_LISTENER_SETTINGS` | screenshot steps | ☐ |
| Notification permission | `APP_NOTIFICATION_SETTINGS` | screenshot steps | ☐ |
| Usage access | `USAGE_ACCESS_SETTINGS` | screenshot steps | ☐ |
| Recents lock | no deep link | screenshot steps | ☐ |
| Shizuku | Shizuku app | screenshot steps | ☐ |

Deep links that fail on the target build fall back to manual instructions; the UI never claims success
without a check.

---

## 10. Acceptance checklist (release gate)

- [ ] §2 Android matrix evidence complete.
- [ ] §3 permission matrix evidence complete.
- [ ] §5 functional protocol complete.
- [ ] §6 performance budgets met on the primary device.
- [ ] §7 battery/thermal soak complete.
- [ ] §8 egress test clean.
- [ ] §9 HyperOS onboarding verified with fallbacks.
- [ ] AI gate recorded (pass or explicitly disabled).
- [ ] Backup/recovery tests complete.
- [ ] Security invariants tested; no shell endpoint.
- [ ] Rule fixture suite green; no rule without a fixture.
- [ ] Migration tests green for every DB version.
- [ ] Spec and companion docs updated; deviations logged.

A single unchecked box blocks release unless the risk is explicitly accepted and recorded.

---

## 11. Evidence record template

```
Requirement ID:          (e.g., PERF-NOTIF-CALLBACK)
Device:                  model / Android build / HyperOS version
Date:                    YYYY-MM-DD
App version:             3.0.0 (versionCode)
Test:                    method
Input:                   fixture / scenario
Result:                  value(s) + pass/fail
Raw evidence:            logcat file / screenshot / CSV
Tester:
Notes:
```

Store evidence outside the repository (or in a private release record); do not commit personal data.
