# BT BIOS

**Local-first Android background intelligence and automation infrastructure.**

| Field | Value |
|---|---|
| Project | BT BIOS |
| Android package | `com.btsoftware.bios` |
| Specification | **v3.0.0** — production-ready implementation specification |
| Target device | Xiaomi Redmi 14C · Android 14 / HyperOS · MediaTek Helio G81 · 4 GB RAM class |
| Primary language | Kotlin |
| Database | Room + SQLCipher (AES-256, Keystore-wrapped key) |
| Architecture | Local-first, event-driven, rules-first intelligence engine |
| Privilege integration | Shizuku (optional, never required) |
| Distribution | Private / side-loaded (not a Google Play title) |

BT BIOS is **not** a launcher, **not** a cloud service, and **not** a conventional chatbot. It is a local
event-processing system, a deterministic decision engine, a private learning engine, and controlled
automation infrastructure. It is designed to be the shared intelligence layer for the BT application
ecosystem.

---

## Non-negotiable principles

1. Rules first, AI second.
2. Local processing by default.
3. No continuous AI inference.
4. No mandatory cloud AI or paid API.
5. No root dependency.
6. Shizuku is optional.
7. Every operation has a deterministic fallback where possible.
8. User privacy is protected.
9. Low RAM and battery consumption are priorities.
10. Features degrade gracefully when permissions or services are unavailable.
11. No arbitrary shell execution.
12. Important events are never silently discarded.
13. Uncertain financial information is never presented as verified.
14. Important operations are observable and testable.

These principles are binding on every design decision in this document. Where a later section appears to
conflict with a principle, the principle wins and the section must be corrected.

---

## Document set

| Document | Purpose |
|---|---|
| [`docs/BT_BIOS_v3.0_Specification.md`](docs/BT_BIOS_v3.0_Specification.md) | **Master specification.** Architecture, requirements, constraints, acceptance criteria. |
| [`docs/v3.0/DATA_MODEL.md`](docs/v3.0/DATA_MODEL.md) | Full entity schemas, DDL, indices, migrations, retention. |
| [`docs/v3.0/ECOSYSTEM_API_v1.md`](docs/v3.0/ECOSYSTEM_API_v1.md) | Versioned local API for BT applications: identity, permissions, schemas, errors. |
| [`docs/v3.0/RULES_AND_AI.md`](docs/v3.0/RULES_AND_AI.md) | Rule contract, default rules, financial classification, AI validation pipeline, fixtures. |
| [`docs/v3.0/IMPLEMENTATION_PLAN.md`](docs/v3.0/IMPLEMENTATION_PLAN.md) | Module layout, build configuration, phased delivery, tasks. |
| [`docs/v3.0/VERIFICATION_MATRIX.md`](docs/v3.0/VERIFICATION_MATRIX.md) | Android-version / permission / hardware dependency matrix and validation protocol. |
| [`docs/v3.0/LOCAL_AI_SETUP.md`](docs/v3.0/LOCAL_AI_SETUP.md) | Optional guided local-AI candidate, licence/checksum review, and device gate. |
| [`docs/v3.0/MIGRATION_v2_TO_V3.md`](docs/v3.0/MIGRATION_v2_TO_V3.md) | What changed from v2.1 and how to migrate safely. |
| [`docs/v3.0/RISKS_AND_OPEN_QUESTIONS.md`](docs/v3.0/RISKS_AND_OPEN_QUESTIONS.md) | Risk register and every claim that remains unverified. |
| [`docs/v3.0/config/notification_sources.json`](docs/v3.0/config/notification_sources.json) | Validated, editable notification-source configuration template. |
| [`docs/v3.0/schemas/`](docs/v3.0/schemas/) | JSON Schemas: rules, events, AI output. |
| [`docs/v3.0/assets/rules/`](docs/v3.0/assets/rules/) | Default rule files shipped in `assets/rules/`. |

---

## Verification status legend

Every platform-dependent claim in this document carries one of four statuses. This is a hard rule:
**no claim may be promoted to "verified" without the named evidence.**

| Status | Meaning |
|---|---|
| `VERIFIED` | Confirmed against the pinned `compileSdk` reference, vendor documentation, or on-device ADB evidence. Evidence is cited. |
| `ASSUMED` | Reasonable engineering assumption; must be confirmed during implementation. |
| `UNVERIFIED` | Depends on a runtime capability, model, vendor behaviour, or external service that has not been measured. Implementation is gated on a validation step. |
| `NOT_GUARANTEED` | Android, HyperOS, or the hardware does not provide this guarantee. The design must not depend on it. |

A `NOT_GUARANTEED` item is never a TODO. It is a constraint that shapes the design.

---

## Reading this specification

- **Shall / must / will** = mandatory requirement.
- **Should** = strong recommendation; deviation requires a documented rationale.
- **May** = permitted option.
- **Verify** = a validation step that blocks the dependent feature until evidence exists.
- **[Interpretation]** = text added to complete the governing directive where the received text was truncated or ambiguous.

---

## Current status

The Android implementation is under `app/`; the documents remain the design and verification contract. The
`Build debug APK` workflow runs unit tests and publishes a universal APK plus per-ABI debug APKs. CI success
is not device validation: Redmi/HyperOS launch, permission, and background behavior still require on-device
evidence.

### Install and validate a debug build

1. Record the phone ABI with `adb shell getprop ro.product.cpu.abi` and choose the matching APK (for example,
   `arm64-v8a`). The universal APK is available when a split is not suitable.
2. Install with `adb install -r <selected-apk>` and open the app. The first-open setup screen explains storage,
   notification permission, notification access, and battery settings.
3. If Android closes the app, capture the actual failure rather than guessing:
   `adb logcat -c && adb logcat -v threadtime | grep -E 'BtBios|AndroidRuntime|FATAL|SQLCipher'`.
4. Test cold launch, force-stop/relaunch, reboot, permission denial, and notification-listener recovery. Do not
   mark background or cross-app features verified from a successful build alone.

See [`docs/v3.0/IMPLEMENTATION_PLAN.md`](docs/v3.0/IMPLEMENTATION_PLAN.md) for the delivery sequence and
`docs/v3.0/RISKS_AND_OPEN_QUESTIONS.md` for unresolved platform gates.
