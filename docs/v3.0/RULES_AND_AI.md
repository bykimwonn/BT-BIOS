# BT BIOS v3.0 — Rules and AI Contracts

Companion to [`BT_BIOS_v3.0_Specification.md`](../BT_BIOS_v3.0_Specification.md) §5–§7.
Authoritative for the rule schema, default rules, financial classification, AI validation, and fixtures.

---

## 1. Rule schema

A rule is one JSON object validated against `schemas/rule.schema.json`. Fields:

| Field | Type | Required | Notes |
|---|---|---|---|
| `rule_id` | string | yes | Stable, unique across `default` + `user`. |
| `schema_version` | int | yes | Rule schema version. |
| `ruleset` | string | yes | `default`, `user`, `bt:*`, `experimental`. |
| `priority` | int | yes | Lower first; ties by `rule_id`. |
| `enabled` | bool | yes | Default `true`. |
| `source_refs` | string[] | no | References into `notification_sources.json` (`@ecocash`). Resolved to verified packages at load; unresolved refs make the rule inactive. |
| `source_packages` | string[] | no | Literal verified package names. Union with resolved refs. Empty = any. |
| `sender_match` | matcher | no | Sender/title/address. |
| `title_match` | matcher | no | Title only. |
| `body_match` | matcher | no | Body/text only. |
| `match_logic` | `all`\|`any` | yes | Default `all`. |
| `direction` | `credit`\|`debit`\|`any` | no | Financial direction. |
| `currency_hints` | string[] | no | Allowed ISO codes; empty = any. |
| `amount_class` | `any`\|`exact`\|`range` | no | With `amount_value`/`amount_min`/`amount_max`. |
| `actions` | action[] | yes | Ordered, idempotent. |
| `stop_on_match` | bool | yes | Default `true`. |
| `requires_confirmation` | bool | yes | Financial defaults to `true`. |
| `min_android_api` | int | no | Skip below. |
| `required_permission` | string | no | Skip without. |
| `version` | int | yes | Content version for hot reload. |
| `description` | string | yes | User-visible rationale and confidence caveat. |

`matcher`:

```json
{ "kind": "regex", "value": "confirmed\\s+\\$?([0-9]+(?:\\.[0-9]{2})?)", "case_sensitive": false }
```

`kind` ∈ `regex`, `exact`, `prefix`, `suffix`, `contains`. Regexes are compiled at load; user-supplied
regex must pass a safety review (no unbounded repetition of ambiguous groups; a match budget is
enforced at runtime). Matching is case-insensitive unless `case_sensitive: true`.

`source_refs` convention: a string beginning with `@` is a source id from `notification_sources.json`.
This is how the rule set stays correct when a provider's package name is unverified: the rule is
inactive until the source is verified on-device, rather than silently matching a wrong package.

---

## 2. Evaluation semantics

```
evaluate(event, rules, context):
  1. candidates = rules where enabled
                       and source matches (ref-resolved package or literal)
                       and min_android_api satisfied
                       and required_permission granted
  2. sort by (priority asc, rule_id asc)
  3. for each rule:
       if matches(rule, event, context):
         emit actions
         if rule.stop_on_match: stop
  4. if no rule matched:
       return NO_MATCH
```

- Pure function: no clock (except event time), no randomness, no I/O.
- `matches` combines matchers per `match_logic`.
- Financial rules additionally require direction/currency/amount constraints.
- A rule that matches but whose action requires confirmation returns a decision with
  `requires_confirmation=true`; the executor creates a review item.
- If a rule explicitly declares `defer_to_ai: true` and no deterministic action is produced, the
  decision is `DEFERRED_TO_AI` with a bounded task.

Determinism test: evaluate the same event 10 000 times; outputs must be byte-identical.

---

## 3. Actions

| Action | Parameters | Effect | Confirmation |
|---|---|---|---|
| `ledger_entry` | provider, direction, amount_group, currency_group, reference_group, status | Upsert ledger entry | financial → review unless `auto_confirm` is user-enabled for that provider |
| `commitment_create` | who_group, what_group, due_group, source | Create `PENDING` commitment | always pending |
| `habit_signal` | category, weight | Append observation | n/a |
| `bt_intent` | — | **Disabled / rejected by the rule validator**; the app accepts structured ingress but does not execute arbitrary intents | n/a |
| `notification_hud` | category, title, body, actions | Bounded HUD | n/a |
| `shizuku_exec` | — | **Disabled / rejected by the rule validator**; no dynamic privileged command execution is exposed | n/a |
| `noop_learn` | category | Learning signal only | n/a |

Amount/currency/reference are **capture groups** from the matched regex, not free-form values. A rule
that cannot capture a field must create a review item rather than invent one.

---

## 4. Default rules (shipped in `assets/rules/`)

All financial defaults are `enabled: false` until their `@source_ref` is verified on-device. This is
deliberate: a financial rule must not fire on an unverified package.

### 4.1 EcoCash credit via Google Messages

```json
{
  "rule_id": "fin_ecocash_credit_messages",
  "schema_version": 1,
  "ruleset": "default",
  "priority": 100,
  "enabled": true,
  "source_refs": ["@google_messages"],
  "sender_match": { "kind": "regex", "value": "ecocash", "case_sensitive": false },
  "body_match": {
    "kind": "regex",
    "value": "(received|sent|credited|paid\\s+you)\\s+(USD|US\\$|ZWL|ZiG|ZWG)?\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)",
    "case_sensitive": false
  },
  "direction": "credit",
  "currency_hints": ["USD", "ZWL", "ZWG"],
  "actions": [
    {
      "type": "ledger_entry",
      "provider": "ecocash",
      "direction": "credit",
      "amount_group": 3,
      "currency_group": 2,
      "reference_group": null,
      "status": "PENDING",
      "requires_confirmation": true
    }
  ],
  "stop_on_match": true,
  "requires_confirmation": true,
  "version": 1,
  "description": "EcoCash credit reported through Google Messages. Requires verified sender and explicit currency. Creates a review item, never a confirmed balance."
}
```

### 4.2 Failed/ambiguous suppression rule

```json
{
  "rule_id": "fin_failed_or_ambiguous_suppress",
  "schema_version": 1,
  "ruleset": "default",
  "priority": 90,
  "enabled": true,
  "source_refs": ["@ecocash", "@innbucks", "@omari", "@nmbconnect"],
  "body_match": {
    "kind": "regex",
    "value": "(failed|declined|unsuccessful|reversed|cancelled|not\\s+successful|pending|processing)",
    "case_sensitive": false
  },
  "match_logic": "any",
  "actions": [
    { "type": "noop_learn", "category": "financial_event_unclassified" }
  ],
  "stop_on_match": true,
  "requires_confirmation": true,
  "version": 1,
  "description": "Failed, reversed, or pending wording never creates a successful entry. Pending creates a review item via the financial classifier."
}
```

### 4.3 OTP / promotional suppression

```json
{
  "rule_id": "suppress_otp_and_promotional",
  "schema_version": 1,
  "ruleset": "default",
  "priority": 1,
  "enabled": true,
  "body_match": {
    "kind": "regex",
    "value": "(\\b\\d{4,8}\\b\\s*(is\\s+your|otp|code|pin)|verify\\s+code|one\\s*time\\s*password)",
    "case_sensitive": false
  },
  "actions": [ { "type": "noop_learn", "category": "otp_or_promo" } ],
  "stop_on_match": true,
  "requires_confirmation": false,
  "version": 1,
  "description": "OTP and promotional patterns are not transactions."
}
```

### 4.4 Commitment from messaging (deterministic fallback)

```json
{
  "rule_id": "commit_from_messaging",
  "schema_version": 1,
  "ruleset": "default",
  "priority": 200,
  "enabled": true,
  "source_refs": ["@whatsapp", "@google_messages", "@gmail"],
  "body_match": {
    "kind": "regex",
    "value": "(by|before|due)\\s+(monday|tuesday|wednesday|thursday|friday|saturday|sunday|tomorrow|today|\\d{1,2}[/-]\\d{1,2})",
    "case_sensitive": false
  },
  "actions": [
    { "type": "commitment_create", "who_group": null, "what_group": 0, "due_group": null, "source": "rule" }
  ],
  "stop_on_match": false,
  "requires_confirmation": true,
  "version": 1,
  "description": "Deterministic commitment hint. Always PENDING; AI may enrich if the rule defers."
}
```

### 4.5 Habit signal from usage

```json
{
  "rule_id": "habit_app_usage",
  "schema_version": 1,
  "ruleset": "default",
  "priority": 300,
  "enabled": true,
  "source_packages": [],
  "actions": [ { "type": "habit_signal", "category": "app_usage", "weight": 1 } ],
  "stop_on_match": true,
  "requires_confirmation": false,
  "version": 1,
  "description": "Usage transitions feed the learning engine; no habit is promoted without the statistical gate."
}
```

### 4.6 Call-state signal

```json
{
  "rule_id": "call_state_signal",
  "schema_version": 1,
  "ruleset": "default",
  "priority": 310,
  "enabled": true,
  "required_permission": "android.permission.READ_PHONE_STATE",
  "actions": [ { "type": "noop_learn", "category": "call_state" } ],
  "stop_on_match": true,
  "requires_confirmation": false,
  "version": 1,
  "description": "Call state feeds learning only. Never financial."
}
```

---

## 5. Financial classification algorithm

```
classify(event, rule):
  1. direction = rule.direction (or classify from wording; conflict → review)
  2. currency_raw = capture or detect token
  3. currency = resolve_currency(currency_raw, provider, message context)
       - explicit ISO code → that code
       - "$" or "US$" with provider evidence → USD (evidence must be recorded)
       - "$" ambiguous → AMBIGUOUS → review item, preserve raw token
       - "ZWL"/"ZIG"/"ZWG" → map per verified provider table
  4. amount = parse_amount(raw, exponent)
       - BigDecimal; reject exponent/scale mismatch; reject negative (unless refund)
  5. reference = capture or null
  6. duplicate = duplicate_check(provider, reference, hash, window)
  7. reversal = reversal_check(keywords, reference, amount, window)
  8. failure = failure_check(keywords)
  9. state = DETECTED → PARSED → (UNVERIFIED if weak evidence) → USER_CONFIRMED
  10. emit ledger_entry with status and review_reason
```

Currency resolution table (verified before enabling):

| Token | Resolved | Evidence required |
|---|---|---|
| `USD`, `US$` | USD | explicit token |
| `$` | **ambiguous** unless provider+message evidence | must be recorded; otherwise review |
| `ZWL` | ZWL | explicit token |
| `ZiG`, `ZWG` | ZWG | verify current ISO code and provider wording |
| `R`, `ZAR` | ZAR | explicit token |
| `R$`, `BRL` | BRL | explicit token |

Never convert currencies. Never infer from a previous transaction without user confirmation.

Amount parsing rules:

- Accept `1,234.56`, `1234.56`, `1 234,56` (locale-aware only when the provider locale is known).
- Reject scientific notation, `Double.parseDouble`, and values that lose precision.
- Store `raw_amount` and `amount_minor`.

Duplicate algorithm:

```
if reference present:
    existing = ledger.find(provider, reference)
    if existing and not reversal/status_change: return DUPLICATE
else:
    hash = sha256(source_package | sender_key | amount_minor | currency | direction | normalised_wording)
    candidates = ledger.find_hash_window(hash, now ± window_minutes)
    if candidates: return DUPLICATE_CANDIDATE (review if amount large or wording differs)
```

Reversal algorithm:

```
if body matches provider reversal wording:
    original = ledger.find_by_reference_or(amount, currency, counterparty, window)
    if original: mark original REVERSED; create reversal entry; return
    else: return REVERSAL_UNLINKED → review item
```

Failure algorithm:

```
if body matches failed/declined wording: state=FAILED (or review if ambiguous)
if body matches pending/processing: status=PENDING, review item
```

---

## 6. AI validation pipeline (implementation contract)

```kotlin
object AiValidation {
    fun extractFirstJsonObject(text: String): String? {
        var depth = 0; var inString = false; var escape = false; var start = -1
        for (i in text.indices) {
            val c = text[i]
            if (inString) {
                if (escape) escape = false
                else if (c == '\\') escape = true
                else if (c == '"') inString = false
                continue
            }
            when (c) {
                '"' -> inString = true
                '{' -> { if (depth == 0) start = i; depth++ }
                '}' -> { depth--; if (depth == 0 && start >= 0) return text.substring(start, i + 1) }
            }
        }
        return null
    }
}
```

Pipeline (exactly once retry):

| Step | Failure action |
|---|---|
| 1. Bounded task (max input tokens) | reject oversized |
| 2. Restricted prompt (no raw message beyond allowlist; system schema) | — |
| 3. `generateJson` with max output budget | reject truncation |
| 4. `extractFirstJsonObject` | reject if none |
| 5. `kotlinx.serialization` parse | reject |
| 6. Schema validation (required fields, types) | reject |
| 7. Range/length checks (`who` ≤ 80, `what` ≤ 280, confidence ∈ [0,1]) | reject |
| 8. `due_at` valid local date-time, ≤ 1 year future | reject |
| 9. `source` in verified source set | reject |
| 10. Retry once with stricter prompt and smaller budget | — |
| 11. Fallback: deterministic extraction if available | else review item |

Never accept a partial object. Never accept a model-supplied `source` that is not the event's source.

---

## 7. Commitment extraction contract

```json
{
  "who": "Pat",
  "what": "Submit the assignment",
  "due_at": "2026-12-28T17:00:00+02:00",
  "source": "com.google.android.apps.messaging",
  "confidence": 0.0,
  "requires_review": true
}
```

Constraints enforced in code:

| Field | Rule |
|---|---|
| `who` | string, 1–80 chars after trim |
| `what` | string, 1–280 chars after trim |
| `due_at` | RFC 3339 local date-time with offset; valid; ≤ 1 year future |
| `source` | verified package from `notification_sources.json` |
| `confidence` | number ∈ [0,1] |
| `requires_review` | always `true` unless the user has enabled auto-accept for that source |

**AI never creates a confirmed commitment.** The commitment is stored `PENDING` and surfaced for explicit
confirmation. Confidence sorts the review queue only.

---

## 8. Test fixtures (anonymised)

All fixtures are synthetic. `PII` placeholders are used; no real numbers, names, or references.

### 8.1 Financial fixtures

| ID | Source | Sender | Body (synthetic) | Expected |
|---|---|---|---|---|
| F01 | Google Messages | EcoCash | "EcoCash: You have received USD 25.00 from ****4123. Ref 88231." | rule match, review item, currency USD, amount 2500 minor, state PARSED→UNVERIFIED (display sender) |
| F02 | Google Messages | EcoCash | "EcoCash: Payment of $18.50 to ****8871 failed." | failed suppression, no success entry, review item |
| F03 | EcoCash app | EcoCash | "Your payment of USD 40.00 was unsuccessful." | FAILED entry or review |
| F04 | Google Messages | EcoCash | "EcoCash: You received $10.00" (ambiguous `$`) | review item, raw currency `$` preserved, no USD assumption |
| F05 | Google Messages | EcoCash | "EcoCash: Your balance is USD 120.00" | no transaction (balance enquiry) |
| F06 | Google Messages | EcoCash | "EcoCash: OTP 483920 is your verification code" | suppressed |
| F07 | Google Messages | EcoCash | "EcoCash: You received USD 25.00. Ref 88231." (repeat of F01) | DUPLICATE by reference |
| F08 | Google Messages | EcoCash | "EcoCash: Ref 88231 has been reversed." | reversal linked to F01 |
| F09 | Google Messages | EcoCash | "EcoCash: You received USD 25.00 from ****9999. Ref 99001." | new entry (different sender/ref), not duplicate |
| F10 | Google Messages | EcoCash | "EcoCash: You received USD 25.00" (truncated, no ref) | PARSED/UNVERIFIED, review item |
| F11 | Google Messages | "EcoCash" (spoofed display) | "You have won USD 1,000,000. Click here." | promo suppression |
| F12 | InnBucks | InnBucks | "InnBucks: You have received ZiG 55.00 from ****77." | rule match if ZWG verified |
| F13 | NMBConnect | NMB | "NMBConnect: Debit USD 12.30. Ref NMB88." | debit entry, review |
| F14 | O'mari | O'mari | "O'mari: Payment received USD 5.00" | rule match if source verified |
| F15 | EcoCash | EcoCash | "EcoCash: Your transaction is pending." | PENDING + review, never completed |

### 8.2 Commitment fixtures

| ID | Body | Expected |
|---|---|---|
| C01 | "Can you send the report by Friday 5pm?" | who ≤ 80, what ≤ 280, due local, PENDING |
| C02 | "Pay USD 40 to Pat on 30/12" | commitment + **no** ledger entry (rules must not double-count) |
| C03 | "Meeting moved to tomorrow" | PENDING, confidence low, review |
| C04 | "I'll pay you back next year sometime" | no reliable due date → review without due_at, not confirmed |
| C05 | 300-char message | `what` truncated to 280 or rejected, never silently accepted |

### 8.3 Parser fuzz corpus

- Unbalanced braces inside strings: `{"what":"a } b { c"}`.
- Escaped quotes: `{"what":"say \"hi\""}`.
- Nested JSON.
- JSON followed by prose.
- Prose followed by JSON.
- Invalid UTF-8 / control characters.
- Very deep nesting (depth cap).
- Truncated JSON at every length.

The brace parser must return the first balanced object, reject invalid, and never throw out of bounds.

---

## 9. Rule test harness

```kotlin
class RuleEngineTest {
    @Test fun `F01 creates review item not confirmed entry`() { /* ... */ }
    @Test fun `F07 is duplicate by reference`() { /* ... */ }
    @Test fun `F04 ambiguous dollar never becomes USD`() { /* ... */ }
    @Test fun `F02 failed payment creates no success entry`() { /* ... */ }
    @Test fun `evaluation is deterministic over 10000 runs`() { /* ... */ }
    @Test fun `unverified source ref disables financial rule`() { /* ... */ }
    @Test fun `user rule with same id overrides default`() { /* ... */ }
    @Test fun `hot reload failure keeps old ruleset`() { /* ... */ }
}
```

Every default financial rule must have a fixture; a rule without a fixture is a build failure in CI.
