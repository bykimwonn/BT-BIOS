# BT BIOS v3.0 — Migration from v2.1

Companion to [`BT_BIOS_v3.0_Specification.md`](../BT_BIOS_v3.0_Specification.md) §20.
This document is written as if v2.1 behaviour is known. Because no v2.1 implementation is present in
this repository, the v2.1 column describes the behaviour the directive says to preserve.

---

## 1. Migration principles

1. **No silent data loss.** Every v2.1 record maps to a v3.0 record or is explicitly reported.
2. **No silent semantic change.** If a v2.1 entry meant "confirmed" and v3.0 would call it "unverified",
   the entry is marked `UNVERIFIED` and surfaced, not quietly upgraded.
3. **User data survives updates.** User rules, habits, commitments, and ledger entries survive an app
   update; user rule files are never overwritten by a default-rules update.
4. **Opt-in for new privileged behaviour.** AI, Shizuku, exact alarms, and `READ_CALL_LOG` are off by
   default in v3.0 even if v2.1 used them.
5. **Rollback is possible** within one release cycle: keep the v2.1 APK and the v2.1 backup format
   documented; a v3.0 backup must be restorable by v3.0, and a v2.1 backup must be importable.

---

## 2. Behaviour map

| Area | v2.1 (preserved intent) | v3.0 | Migration action |
|---|---|---|---|
| Rules | Regex + source + sender + priority | Same, plus refs, versioning, hot reload, structured actions | Re-validate rule files against `rule.schema.json`; map legacy fields |
| Default rules | Shipped in assets | Same, `rules_version` gated | Copy to internal storage; do not overwrite user files |
| User rules | Internal storage | Same, separate namespace | Preserve file; merge by priority |
| Finance | Basic entries | Four-state model, minor units, audit, review | Convert amounts to integer minor units; mark state |
| Currency | Implicit | Explicit, ambiguous preserved | Set `raw_currency`; ambiguous stays ambiguous |
| Duplicates | Basic | Reference + hash/window | Backfill references where possible; re-run detection |
| Reversals | Ad hoc | Linked reversals | Link existing reversals by reference/amount window |
| Learning | Wilson z=1.96 | Same core | Preserve habit rows; recalculate confidence with cold-start |
| Feedback | +0.08 / −0.05 / 0 / 0 | Same, clamped, separate | Preserve adjustment history; clamp on import |
| Thresholds | 4/7, 0.55; 4/8wk, 0.50 | Same defaults | Preserve; expose as tunable |
| Commitments | Pending/done/skipped/expired | Same + timezone + recovery | Add zone; reschedule; verify |
| Background | FGS + 30-min watchdog | Same concept, explicit degradation | Re-run onboarding; no exact-alarm dependency |
| HUD | Done/Later/Skip/Stop; limits | Same limits | Preserve `NudgeLog`; re-apply limits |
| Security | Basic | Keystore + SQLCipher + token API | Encrypt DB; issue API token; rotate |
| Retention | 30/60/7/90 | Same defaults + configurable | Apply defaults; log cleanup counts |
| Ecosystem | Ad hoc | Versioned API | Register apps; request grants |
| UI | Basic sections | 13 sections | Data preserved; new screens read same DB |

---

## 3. Data migration steps (v2.1 → v3.0)

### 3.1 Preconditions

- v2.1 database is backed up (unencrypted export or file copy).
- v3.0 ships migrations from every v2.1 schema version it supports.
- Migration runs once, transactionally, with a progress log; it is resumable.

### 3.2 Mapping

| v2.1 | v3.0 | Notes |
|---|---|---|
| `event(id, source, title, body, ts)` | `event` + `raw_notification` | Split raw text into `raw_notification` with 30-day retention |
| `ledger(id, amount REAL, currency, dir, ts)` | `ledger_entry(amount_minor, currency_code, currency_exponent, …)` | Convert with the currency exponent; reject unconvertible rows into a review list |
| `commitment(id, who, what, due, state)` | `commitment(..., due_at_zone, dedupe_hash, source_type)` | Zone defaults to device zone; record assumption |
| `habit(id, label, confidence, hits)` | `habit(base_confidence, feedback_adjustment, distinct_windows, state)` | Preserve base; recompute distinct windows |
| `nudge_log`, `debug_log` | same | Append-only preserved |
| `rule_override` | same | Preserve |
| contacts | `contact_dossier` | Hash identifiers; drop raw identifiers |

### 3.3 Conversion rules

- **Money:** `amount_minor = round(amount × 10^exponent)` using `BigDecimal`; any `NaN`/`Infinity`/
  precision loss → quarantine table + user-visible report, never a guessed value.
- **State:** v2.1 "confirmed" → `USER_CONFIRMED` only if the v2.1 entry had explicit confirmation;
  otherwise `UNVERIFIED`.
- **Timestamps:** naive local times are interpreted in the recorded device zone; the assumption is
  logged.
- **Rules:** a rule that cannot be parsed is quarantined and listed; it does not block startup.
- **Habits:** `BLOCKED` tombstones are preserved; a blocked habit stays blocked.

### 3.4 Post-migration

- Run integrity checks: counts, referential integrity, checksum of converted money totals.
- Show a migration report (created/updated/quarantined counts) in the UI.
- Offer a rollback to v2.1 (with the pre-migration backup) for one release cycle.

---

## 4. Rule migration

1. Export v2.1 rules to JSON.
2. Validate against `schemas/rule.schema.json`.
3. Map `source` strings to `@source_refs` where a `notification_sources.json` entry exists.
4. Assign `rule_id` if missing (stable hash of the rule content).
5. Mark financial rules `enabled: false` until their source is verified.
6. Show a diff (added/changed/removed) before applying.
7. On any validation failure: keep v2.1 rules active, surface the error, do not partially apply.

---

## 5. Configuration migration

- `notification_sources.json`: create from v2.1 package list; mark all `verified: false` until ADB
  verification; unverified sources are disabled.
- Retention: apply v3.0 defaults; do not silently shorten a user's existing retention.
- API: disabled by default; user must enable and set a token.
- AI: disabled until the gate passes.
- Shizuku: disabled until the user enables it and grants permission.

---

## 6. Onboarding and user communication

- First v3.0 launch shows a migration summary and a one-time onboarding refresh (HyperOS settings,
  notification access, usage access, API token, backup/recovery secret).
- The user is told plainly: AI is optional and off; Shizuku is optional; exact alarms are used only for
  reminders; the recovery secret must be stored safely.
- Existing users see their data immediately; nothing is hidden behind onboarding.

---

## 7. Rollback

- v3.0 writes a pre-migration backup automatically (exported to user storage if possible).
- v2.1 can restore its own backup format.
- After one release cycle, the v2.1 import path may be removed, with prior notice.

---

## 8. Migration test checklist

- [ ] Every v2.1 DB version has a migration test with a seeded fixture.
- [ ] Money conversion matches `BigDecimal` reference values for all supported currencies.
- [ ] Quarantined rows are surfaced, not dropped.
- [ ] User rules survive a default-rules update with a higher `rules_version`.
- [ ] Habits, tombstones, and feedback history survive.
- [ ] Commitments survive and reminders re-arm.
- [ ] Backup/recovery works across the migration.
- [ ] Rollback path documented and tested for one cycle.
