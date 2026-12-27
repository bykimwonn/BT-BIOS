# BT BIOS v3.0 — Risks, Deviations, and Open Questions

Companion to [`BT_BIOS_v3.0_Specification.md`](../BT_BIOS_v3.0_Specification.md) §22–§23.
This is the living register. Entries are never deleted; they are resolved with evidence and a date.

---

## 1. How to use this register

- **Risk:** a future problem with likelihood/impact/mitigation/owner.
- **Deviation:** an approved departure from the spec or plan, with evidence and approver.
- **Open question:** a claim that is `UNVERIFIED`/`ASSUMED` and blocks or gates a feature.
- **Decision:** a resolved architectural choice, recorded so it is not re-litigated.

Status values: `OPEN`, `MITIGATED`, `ACCEPTED`, `RESOLVED`, `BLOCKED`.

---

## 2. Risk register

| ID | Risk | Likelihood | Impact | Status | Mitigation | Owner |
|---|---|---|---|---|---|---|
| R1 | HyperOS kills the service despite FGS | High | High | OPEN | Honest status UI; watchdog; onboarding; no exact-timing correctness dependency | Systems |
| R2 | Notification listener does not rebind | Medium | High | OPEN | Backoff rebind; health monitoring; manual recovery | Systems |
| R3 | LiteRT-LM / FunctionGemma incompatible | Medium | Medium | OPEN | Runtime abstraction; 8-step gate; deterministic fallback | ML |
| R4 | Model hallucinates a transaction/commitment | Medium | High | OPEN | Bounded output; validation; always `PENDING`; review queue | ML |
| R5 | Financial misclassification | Medium | High | OPEN | Multi-factor rules; conservative states; review queue; spoof labelling | Kotlin/QA |
| R6 | Keystore key loss after reinstall | Medium | High | OPEN | Recovery secret; clear loss documentation; no silent overwrite | Security |
| R7 | Localhost API abused by co-located app | Medium | Medium | OPEN | Token; least privilege; allowlist; audit; user disable | Security |
| R8 | Shizuku command injection | Low | High | OPEN | Template allowlist; grammar validation; never concatenate untrusted text | Security |
| R9 | Battery drain from usage polling | Medium | Medium | OPEN | Adaptive polling; screen-off suspension; benchmark | Systems |
| R10 | Room migration failure | Low | High | OPEN | Numbered migrations + tests; no destructive fallback | Kotlin |
| R11 | Xiaomi deep links wrong for the version | Medium | Low | OPEN | Manual fallback; no false success claims | Systems |
| R12 | Provider package names differ | Medium | Medium | OPEN | `package_candidates` + ADB verification; unverified disabled | Kotlin |
| R13 | Retention deletes needed data | Low | Medium | OPEN | Configurable; confirmation; purge counts logged | Kotlin |
| R14 | AI memory pressure on 4 GB | Medium | Medium | OPEN | Pre-run memory gate; unload idle; abort safely | ML |
| R15 | Egress violation from a transitive dependency | Low | High | OPEN | Dependency audit; no analytics/ads; egress test | Security |
| R16 | Backup restore corruption | Low | High | OPEN | Integrity hashes; temp-DB verification; atomic swap | Kotlin |
| R17 | HUD annoyance / notification fatigue | Medium | Medium | OPEN | Hard limits; DND/screen-off suppression; per-category mute | Systems |
| R18 | Model licence incompatible with distribution | Low | High | OPEN | Licence review before enablement; disable if unclear | ML/Legal |

---

## 3. Deviation log

| ID | Date | Deviation | Reason | Evidence | Approver | Status |
|---|---|---|---|---|---|---|
| — | — | *(none yet)* | — | — | — | — |

Rules: a deviation requires a spec/plan change or a log entry in the same change set. Silent deviation is
a release blocker.

---

## 4. Open questions and gates

| ID | Question | Status | Blocks | Required evidence | Owner |
|---|---|---|---|---|---|
| Q1 | `requestRebind` availability/signature on API 34 | `ASSUMED` | Listener recovery | compileSdk reference | Systems |
| Q2 | FGS `specialUse` eligibility and subtype property | `ASSUMED` | FGS start | API 34 reference + device | Systems |
| Q3 | `TelephonyCallback` API level | `ASSUMED` | Call sensor | compileSdk reference | Systems |
| Q4 | HyperOS autostart/battery paths (Redmi 14C) | `UNVERIFIED` | Onboarding | device screenshots | Systems |
| Q5 | LiteRT-LM compatibility (Android 14 / Helio G81) | `UNVERIFIED` | AI enable | §7.2 gate | ML |
| Q6 | FunctionGemma 270M availability/licence | `UNVERIFIED` | AI enable | licence + model | ML/Legal |
| Q7 | Provider package names (EcoCash, InnBucks, O'mari, NMBConnect, EcoCash SuperApp) | `UNVERIFIED` | Financial rules | Appendix B ADB | Kotlin |
| Q8 | ZiG/ZWG ISO code and provider wording | `UNVERIFIED` | Currency table | provider fixtures | Kotlin |
| Q9 | SQLCipher + Room `SupportFactory` artifact/version | `ASSUMED` | DB layer | dependency resolution | Kotlin |
| Q10 | Shizuku provider manifest authority/permission | `ASSUMED` | Shizuku | pinned library docs | Systems |
| Q11 | Exact-alarm behaviour on HyperOS in Doze | `UNVERIFIED` | Reminders | device test | Systems |
| Q12 | `bigText` availability across target apps | `ASSUMED` | Truncation detection | device fixtures | Kotlin |
| Q13 | AI JSON schema-valid rate ≥ target | `UNVERIFIED` | AI enable | ≥ 1000-task benchmark | ML |
| Q14 | AI battery/thermal impact | `UNVERIFIED` | AI enable | soak test | ML |
| Q15 | Termux/Ollama loopback viability | `UNVERIFIED` | Optional endpoint | user-configured test | ML |
| Q16 | Battery budget value (absolute) | `OPEN` | Release | soak measurement | Systems |
| Q17 | Steady-state RAM budget on 4 GB | `OPEN` | Release | meminfo measurement | Systems |

A feature gated by an open question ships **disabled**, with a UI explanation, until the question is
resolved.

---

## 5. Decision log

| ID | Date | Decision | Rationale | Consequences |
|---|---|---|---|---|
| D1 | 2026-12-26 | Single process, single serialized ingest pipeline | Simplicity, determinism, low RAM | Throughput limited by design; far above need |
| D2 | 2026-12-26 | Rules pure; side effects outside evaluation | Testability and the 5 ms budget | Slightly more plumbing |
| D3 | 2026-12-26 | AI behind an interface; `NoOpRuntime` first | No dependence on unverified model/runtime | Extra abstraction |
| D4 | 2026-12-26 | Raw text separated from structured events | 30-day raw retention vs 60-day structured | Two tables |
| D5 | 2026-12-26 | Money as integer minor units everywhere | No float error | Conversion layer |
| D6 | 2026-12-26 | `source_refs` instead of hardcoded packages | ADB verification required | Rules inactive until verified |
| D7 | 2026-12-26 | No shell endpoint; Shizuku templates only | Directive principle 11 | Users needing arbitrary commands must use Termux separately |
| D8 | 2026-12-26 | Backup key wrapped by recovery secret, not Keystore | Keystore keys die on uninstall | Recovery secret loss is fatal; documented |
| D9 | 2026-12-26 | `INTERNET` declared for loopback only | Local API needs sockets | Must prove no egress |
| D10 | 2026-12-26 | `targetSdk`/`compileSdk` 34, `minSdk` 26 | Target device is Android 14 | Verify catalog versions |

---

## 6. Escalation

- A risk that becomes an incident is recorded here with the date, impact, and fix.
- A gate that fails stays failed; the feature remains disabled.
- A question that cannot be resolved is escalated to the systems architect and recorded as `BLOCKED`
  with the blocking dependency.
