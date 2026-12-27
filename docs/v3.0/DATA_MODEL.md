# BT BIOS v3.0 — Data Model

Companion to [`BT_BIOS_v3.0_Specification.md`](../BT_BIOS_v3.0_Specification.md) §14.
Authoritative for entity schemas, indices, constraints, migrations, and retention.

- Database: SQLite via SQLCipher (AES-256), accessed through Room.
- All timestamps are epoch milliseconds in UTC unless a column name ends in `_zone`.
- All money is `INTEGER` minor units with an explicit currency code and exponent.
- `REAL` appears only for confidence values, never for money.
- Append-only tables are never updated or deleted except by retention purge.
- Foreign keys are enforced (`PRAGMA foreign_keys=ON`).

---

## 1. Entity inventory

| Entity | Table | Purpose | Retention |
|---|---|---|---|
| `Event` | `event` | Normalised, structured sensor event | 60 days |
| `RawNotification` | `raw_notification` | Raw notification extras (JSON), separated for shorter retention | 30 days |
| `ProcessingQueue` | `processing_queue` | Durable, idempotent work queue | Until terminal + 7 days |
| `LedgerEntry` | `ledger_entry` | Financial evidence and state | User-configured (default 60 days; financial may be longer) |
| `TransactionAudit` | `transaction_audit` | Append-only financial history | With ledger entry (never shorter) |
| `Commitment` | `commitment` | Commitment record | Open indefinitely; archive 90 days |
| `ReminderHistory` | `reminder_history` | Append-only reminder/snooze/reschedule log | With commitment |
| `Habit` | `habit` | Learned habit and confidence | 180 days after last observation |
| `HabitObservation` | `habit_observation` | Per-window observation counts | 180 days |
| `ContactDossier` | `contact_dossier` | Privacy-minimal contact metadata / exclusions | Until user deletion |
| `NudgeLog` | `nudge_log` | Nudge decisions and suppression reasons | 30 days |
| `DebugLog` | `debug_log` | Redacted diagnostics | 7 days |
| `ApiRequestLog` | `api_request_log` | Local API audit | 14 days |
| `AppRegistration` | `app_registration` | Approved BT app identity | Until revoked + 30 days |
| `ApiPermission` | `api_permission` | Per-app grants | Until revoked |
| `ModelMetadata` | `model_metadata` | AI model provenance and benchmark | Current record |
| `BackupMetadata` | `backup_metadata` | Backup manifest | Until backup deleted |
| `HealthHeartbeat` | `health_heartbeat` | Service health time series | 14 days |
| `RuleOverride` | `rule_override` | User rule overrides | Until deleted |
| `Meta` | `meta` | Key-value state (`rules_version`, `last_usage_processed`, …) | Indefinite |

---

## 2. Core DDL

### 2.1 `event` — structured event

```sql
CREATE TABLE event (
    event_id                 TEXT    NOT NULL PRIMARY KEY,
    idempotency_key          TEXT    NOT NULL UNIQUE,
    source_type              TEXT    NOT NULL
        CHECK (source_type IN ('notification','call','usage','api','bt_broadcast','manual','system')),
    source_package           TEXT,
    source_sender_key        TEXT,
    source_sender_display    TEXT,
    title                    TEXT,
    structured_summary       TEXT,
    payload_hash             TEXT    NOT NULL,
    event_time_utc_millis    INTEGER NOT NULL,
    ingest_time_utc_millis   INTEGER NOT NULL,
    truncated                INTEGER NOT NULL DEFAULT 0 CHECK (truncated IN (0,1)),
    outcome                  TEXT    NOT NULL
        CHECK (outcome IN ('ACCEPTED','DUPLICATE','REJECTED','DEFERRED')),
    rejection_reason         TEXT,
    created_at_utc_millis    INTEGER NOT NULL
);

CREATE INDEX idx_event_time            ON event(event_time_utc_millis);
CREATE INDEX idx_event_source_time     ON event(source_package, event_time_utc_millis);
CREATE INDEX idx_event_outcome_time    ON event(outcome, created_at_utc_millis);
CREATE INDEX idx_event_created         ON event(created_at_utc_millis);
```

Notes:

- `body` is intentionally **not** in this table. Raw text lives in `raw_notification` with a shorter
  retention, so structured analytics can outlive raw content.
- `source_sender_key` is a stable provider identifier (phone number / sender ID) when available;
  `source_sender_display` is the spoofable display string.

### 2.2 `raw_notification`

```sql
CREATE TABLE raw_notification (
    event_id          TEXT NOT NULL PRIMARY KEY,
    extras_json       TEXT NOT NULL,
    received_at_utc_millis INTEGER NOT NULL,
    FOREIGN KEY (event_id) REFERENCES event(event_id) ON DELETE CASCADE
);
```

`extras_json` contains only the fixed allowlist of `Notification.extras` keys (§4.1 of the master spec).
No intents, no remote views, no images.

### 2.3 `processing_queue`

```sql
CREATE TABLE processing_queue (
    queue_id             INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
    dedupe_key           TEXT    NOT NULL UNIQUE,
    event_id             TEXT    NOT NULL,
    state                TEXT    NOT NULL
        CHECK (state IN ('PENDING','PROCESSING','DONE','FAILED','DEFERRED')),
    attempts             INTEGER NOT NULL DEFAULT 0,
    max_attempts         INTEGER NOT NULL DEFAULT 5,
    available_at_utc_millis INTEGER NOT NULL,
    last_error_code      TEXT,
    created_at_utc_millis INTEGER NOT NULL,
    updated_at_utc_millis INTEGER NOT NULL,
    FOREIGN KEY (event_id) REFERENCES event(event_id) ON DELETE CASCADE
);

CREATE INDEX idx_queue_state_available ON processing_queue(state, available_at_utc_millis);
CREATE INDEX idx_queue_event           ON processing_queue(event_id);
```

Idempotency is enforced by `dedupe_key UNIQUE`: a duplicate insert fails and is translated to a
`DUPLICATE` outcome. This is database-enforced, not application-enforced.

### 2.4 `ledger_entry`

```sql
CREATE TABLE ledger_entry (
    entry_id                   TEXT    NOT NULL PRIMARY KEY,
    event_id                   TEXT,
    source_package             TEXT,
    sender_key                 TEXT,
    sender_display             TEXT,
    provider                   TEXT,
    currency_code              TEXT    NOT NULL,
    currency_exponent          INTEGER NOT NULL DEFAULT 2,
    amount_minor               INTEGER NOT NULL,
    direction                  TEXT    NOT NULL CHECK (direction IN ('CREDIT','DEBIT')),
    raw_amount                 TEXT,
    raw_currency               TEXT,
    reference                  TEXT,
    transaction_time_utc_millis INTEGER,
    status                     TEXT    NOT NULL
        CHECK (status IN ('PENDING','COMPLETED','FAILED','REVERSED','CANCELLED')),
    state                      TEXT    NOT NULL
        CHECK (state IN ('DETECTED','PARSED','UNVERIFIED','USER_CONFIRMED','REJECTED','REVERSED','FAILED')),
    confidence                 REAL,
    review_reason              TEXT,
    reversal_of_entry_id       TEXT,
    created_at_utc_millis      INTEGER NOT NULL,
    updated_at_utc_millis      INTEGER NOT NULL,
    FOREIGN KEY (event_id) REFERENCES event(event_id) ON DELETE SET NULL,
    FOREIGN KEY (reversal_of_entry_id) REFERENCES ledger_entry(entry_id) ON DELETE SET NULL
);

CREATE UNIQUE INDEX idx_ledger_provider_reference
    ON ledger_entry(provider, reference) WHERE reference IS NOT NULL;
CREATE INDEX idx_ledger_tx_time   ON ledger_entry(transaction_time_utc_millis);
CREATE INDEX idx_ledger_state     ON ledger_entry(state, status);
CREATE INDEX idx_ledger_source    ON ledger_entry(source_package, transaction_time_utc_millis);
CREATE INDEX idx_ledger_review    ON ledger_entry(state) WHERE state IN ('DETECTED','PARSED','UNVERIFIED');
```

`amount_minor` is never compared with floating point. The partial unique index on `(provider, reference)`
is the primary duplicate guard; the hash+window guard (§6.4 master spec) is applied in the repository.

### 2.5 `transaction_audit` (append-only)

```sql
CREATE TABLE transaction_audit (
    audit_id            INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
    entry_id            TEXT    NOT NULL,
    actor               TEXT    NOT NULL
        CHECK (actor LIKE 'user:%' OR actor LIKE 'rule:%' OR actor IN ('system','import')),
    action              TEXT    NOT NULL,
    before_state        TEXT,
    after_state         TEXT,
    reason              TEXT,
    created_at_utc_millis INTEGER NOT NULL
);

CREATE INDEX idx_tx_audit_entry_time ON transaction_audit(entry_id, created_at_utc_millis);
```

No `UPDATE`/`DELETE` except retention purge. Actor naming makes the cause traceable.

### 2.6 `commitment` and `reminder_history`

```sql
CREATE TABLE commitment (
    commitment_id        TEXT    NOT NULL PRIMARY KEY,
    who                  TEXT    NOT NULL CHECK (length(who) <= 80),
    what                 TEXT    NOT NULL CHECK (length(what) <= 280),
    due_at_utc_millis    INTEGER NOT NULL,
    due_at_zone          TEXT    NOT NULL,
    state                TEXT    NOT NULL
        CHECK (state IN ('PENDING','CONFIRMED','DONE','SKIPPED','EXPIRED')),
    source_type          TEXT    NOT NULL
        CHECK (source_type IN ('rule','ai','manual','quick_command','bt_app')),
    source_id            TEXT,
    source_attribution   TEXT,
    recurring            INTEGER NOT NULL DEFAULT 0 CHECK (recurring IN (0,1)),
    dedupe_hash          TEXT    NOT NULL,
    reminder_scheduled   INTEGER NOT NULL DEFAULT 0 CHECK (reminder_scheduled IN (0,1)),
    created_at_utc_millis INTEGER NOT NULL,
    updated_at_utc_millis INTEGER NOT NULL
);

CREATE UNIQUE INDEX idx_commitment_dedupe
    ON commitment(dedupe_hash) WHERE recurring = 0;
CREATE INDEX idx_commitment_due     ON commitment(state, due_at_utc_millis);
CREATE INDEX idx_commitment_source ON commitment(source_type, source_id);

CREATE TABLE reminder_history (
    reminder_id          INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
    commitment_id        TEXT    NOT NULL,
    action               TEXT    NOT NULL
        CHECK (action IN ('SCHEDULED','FIRED','SNOOZED','RESCHEDULED','CANCELLED','FAILED')),
    scheduled_at_utc_millis INTEGER,
    detail               TEXT,
    created_at_utc_millis INTEGER NOT NULL,
    FOREIGN KEY (commitment_id) REFERENCES commitment(commitment_id) ON DELETE CASCADE
);

CREATE INDEX idx_reminder_commitment ON reminder_history(commitment_id, created_at_utc_millis);
```

### 2.7 `habit` and `habit_observation`

```sql
CREATE TABLE habit (
    habit_id             TEXT    NOT NULL PRIMARY KEY,
    category             TEXT    NOT NULL,
    label                TEXT,
    window_type          TEXT    NOT NULL CHECK (window_type IN ('DAILY','WEEKLY')),
    base_confidence      REAL    NOT NULL,
    feedback_adjustment  REAL    NOT NULL DEFAULT 0
        CHECK (feedback_adjustment BETWEEN -0.30 AND 0.30),
    display_confidence   REAL    NOT NULL,
    hits                 INTEGER NOT NULL DEFAULT 0,
    distinct_windows     INTEGER NOT NULL DEFAULT 0,
    first_seen_utc_millis INTEGER,
    last_seen_utc_millis INTEGER,
    state                TEXT    NOT NULL
        CHECK (state IN ('LEARNING','ACTIVE','MUTED','BLOCKED')),
    blocked_at_utc_millis INTEGER,
    explanation          TEXT,
    created_at_utc_millis INTEGER NOT NULL,
    updated_at_utc_millis INTEGER NOT NULL
);

CREATE INDEX idx_habit_state ON habit(state, last_seen_utc_millis);

CREATE TABLE habit_observation (
    observation_id        INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
    habit_id              TEXT    NOT NULL,
    window_start_utc_millis INTEGER NOT NULL,
    hit_count             INTEGER NOT NULL DEFAULT 1,
    created_at_utc_millis INTEGER NOT NULL,
    FOREIGN KEY (habit_id) REFERENCES habit(habit_id) ON DELETE CASCADE
);

CREATE UNIQUE INDEX idx_habit_obs_window ON habit_observation(habit_id, window_start_utc_millis);
```

`BLOCKED` is the permanent tombstone: it is never re-evaluated for relearning until the user clears it.

### 2.8 `contact_dossier`

```sql
CREATE TABLE contact_dossier (
    contact_id            TEXT    NOT NULL PRIMARY KEY,
    contact_key_hash      TEXT    NOT NULL UNIQUE,
    display_name          TEXT,
    category              TEXT,
    excluded              INTEGER NOT NULL DEFAULT 0 CHECK (excluded IN (0,1)),
    exclusion_reason      TEXT,
    created_at_utc_millis INTEGER NOT NULL,
    updated_at_utc_millis INTEGER NOT NULL
);
```

The contact key is stored only as a salted hash. Raw identifiers are not persisted.

### 2.9 `nudge_log` (append-only)

```sql
CREATE TABLE nudge_log (
    nudge_id              INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
    habit_id              TEXT,
    category              TEXT    NOT NULL,
    decision              TEXT    NOT NULL CHECK (decision IN ('SHOWN','SUPPRESSED','FAILED')),
    suppression_reason    TEXT,
    created_at_utc_millis INTEGER NOT NULL
);

CREATE INDEX idx_nudge_time      ON nudge_log(created_at_utc_millis);
CREATE INDEX idx_nudge_habit     ON nudge_log(habit_id, created_at_utc_millis);
CREATE INDEX idx_nudge_category  ON nudge_log(category, created_at_utc_millis);
```

The per-category ≥2-hour spacing and ≤3/day limits are computed from this table.

### 2.10 `debug_log` (append-only)

```sql
CREATE TABLE debug_log (
    log_id                INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
    level                 TEXT    NOT NULL CHECK (level IN ('DEBUG','INFO','WARN','ERROR')),
    subsystem             TEXT    NOT NULL,
    message               TEXT    NOT NULL,
    trace_id              TEXT,
    created_at_utc_millis INTEGER NOT NULL
);

CREATE INDEX idx_debug_time       ON debug_log(created_at_utc_millis);
CREATE INDEX idx_debug_subsystem  ON debug_log(subsystem, created_at_utc_millis);
CREATE INDEX idx_debug_level_time ON debug_log(level, created_at_utc_millis);
```

`message` must be redacted by the logger; raw notification text must never reach this table.

### 2.11 `api_request_log` (append-only)

```sql
CREATE TABLE api_request_log (
    request_id            TEXT    NOT NULL PRIMARY KEY,
    caller_package        TEXT,
    caller_cert_sha256    TEXT,
    endpoint              TEXT    NOT NULL,
    method                TEXT    NOT NULL,
    status_code           INTEGER NOT NULL,
    bytes_in              INTEGER NOT NULL,
    bytes_out             INTEGER NOT NULL,
    latency_ms            INTEGER NOT NULL,
    error_code            TEXT,
    created_at_utc_millis INTEGER NOT NULL
);

CREATE INDEX idx_api_time     ON api_request_log(created_at_utc_millis);
CREATE INDEX idx_api_caller   ON api_request_log(caller_package, created_at_utc_millis);
CREATE INDEX idx_api_endpoint ON api_request_log(endpoint, status_code);
```

### 2.12 `app_registration` and `api_permission`

```sql
CREATE TABLE app_registration (
    registration_id       TEXT    NOT NULL PRIMARY KEY,
    package_name          TEXT    NOT NULL UNIQUE,
    cert_sha256           TEXT    NOT NULL,
    app_label             TEXT,
    approved_at_utc_millis INTEGER NOT NULL,
    revoked_at_utc_millis INTEGER,
    revoked_reason        TEXT,
    is_active             INTEGER NOT NULL DEFAULT 1 CHECK (is_active IN (0,1))
);

CREATE INDEX idx_app_reg_active ON app_registration(is_active, package_name);

CREATE TABLE api_permission (
    permission_id         INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
    registration_id       TEXT    NOT NULL,
    permission            TEXT    NOT NULL
        CHECK (permission IN ('event:read','event:write','commitment:read','commitment:write',
                              'ledger:read','ledger:summary','habit:read','intent:write','health:read')),
    granted_at_utc_millis INTEGER NOT NULL,
    revoked_at_utc_millis INTEGER,
    UNIQUE (registration_id, permission),
    FOREIGN KEY (registration_id) REFERENCES app_registration(registration_id) ON DELETE CASCADE
);

CREATE INDEX idx_api_perm_reg ON api_permission(registration_id, permission);
```

Identity = `package_name` + `cert_sha256`. Both must match; a mismatch is a security event.

### 2.13 `model_metadata`

```sql
CREATE TABLE model_metadata (
    model_id              TEXT    NOT NULL PRIMARY KEY,
    runtime               TEXT    NOT NULL,
    version               TEXT    NOT NULL,
    sha256                TEXT    NOT NULL,
    licence               TEXT,
    size_bytes            INTEGER,
    context_window        INTEGER,
    loaded_at_utc_millis  INTEGER,
    last_benchmark_json   TEXT,
    schema_valid_rate     REAL,
    is_active             INTEGER NOT NULL DEFAULT 0 CHECK (is_active IN (0,1))
);
```

`last_benchmark_json` stores latency/memory/thermal results. `schema_valid_rate` is populated by the
validation benchmark; a low rate is a gate failure.

### 2.14 `backup_metadata`

```sql
CREATE TABLE backup_metadata (
    backup_id             TEXT    NOT NULL PRIMARY KEY,
    created_at_utc_millis INTEGER NOT NULL,
    app_version           TEXT    NOT NULL,
    schema_version        INTEGER NOT NULL,
    db_version            INTEGER NOT NULL,
    archive_sha256        TEXT    NOT NULL,
    entry_count           INTEGER,
    contains_financial    INTEGER NOT NULL DEFAULT 0 CHECK (contains_financial IN (0,1)),
    destination_uri       TEXT,
    verified_at_utc_millis INTEGER
);

CREATE INDEX idx_backup_time ON backup_metadata(created_at_utc_millis);
```

### 2.15 `health_heartbeat`

```sql
CREATE TABLE health_heartbeat (
    heartbeat_id          INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
    service_state         TEXT    NOT NULL,
    listener_state        TEXT,
    shizuku_state         TEXT,
    api_state             TEXT,
    ai_state              TEXT,
    queue_depth           INTEGER NOT NULL DEFAULT 0,
    created_at_utc_millis INTEGER NOT NULL
);

CREATE INDEX idx_heartbeat_time ON health_heartbeat(created_at_utc_millis);
```

### 2.16 `rule_override` and `meta`

```sql
CREATE TABLE rule_override (
    rule_id               TEXT    NOT NULL PRIMARY KEY,
    ruleset               TEXT    NOT NULL,
    enabled               INTEGER NOT NULL DEFAULT 1 CHECK (enabled IN (0,1)),
    priority              INTEGER,
    actions_json          TEXT,
    updated_at_utc_millis INTEGER NOT NULL
);

CREATE TABLE meta (
    key                   TEXT    NOT NULL PRIMARY KEY,
    value                 TEXT    NOT NULL
);
```

`meta` keys include: `rules_version`, `db_version`, `last_usage_processed_utc_millis`,
`api_token_version`, `retention_*`, `learning_*`. The `rules_version` is separate from the Room schema
version and the API version.

---

## 3. Room definitions

### 3.1 Entities (abridged — fields mirror the DDL exactly)

```kotlin
@Entity(
    tableName = "event",
    indices = [
        Index(value = ["event_time_utc_millis"]),
        Index(value = ["source_package", "event_time_utc_millis"]),
        Index(value = ["outcome", "created_at_utc_millis"]),
        Index(value = ["created_at_utc_millis"]),
    ],
)
data class EventEntity(
    @PrimaryKey val eventId: String,
    val idempotencyKey: String,          // @Index unique handled via @Entity(indices=... unique=true)
    val sourceType: String,
    val sourcePackage: String?,
    val sourceSenderKey: String?,
    val sourceSenderDisplay: String?,
    val title: String?,
    val structuredSummary: String?,
    val payloadHash: String,
    val eventTimeUtcMillis: Long,
    val ingestTimeUtcMillis: Long,
    val truncated: Boolean,
    val outcome: String,
    val rejectionReason: String?,
    val createdAtUtcMillis: Long,
)
```

The same pattern applies to every table above. Unique indices use
`@Index(value = [...], unique = true)`; partial indices (`WHERE ...`) are created in a Room
`Migration`/`Callback` or via `RoomDatabase.Callback`'s `onOpen` raw SQL, because Room's `@Index`
does not express partial predicates. The implementation must keep the DDL in this document and the
Room-generated schema in sync; a schema-export test compares them.

### 3.2 DAOs and query patterns

| Use case | Query | Supporting index |
|---|---|---|
| Event by time range | `WHERE event_time BETWEEN ? AND ?` | `idx_event_time` |
| Events by source | `WHERE source_package = ? AND event_time > ?` | `idx_event_source_time` |
| Queue drain | `WHERE state = 'PENDING' AND available_at <= ? ORDER BY available_at` | `idx_queue_state_available` |
| Ledger by reference | `WHERE provider = ? AND reference = ?` | `idx_ledger_provider_reference` |
| Ledger review queue | `WHERE state IN (...)` | `idx_ledger_review` |
| Commitments due | `WHERE state = 'CONFIRMED' AND due_at <= ?` | `idx_commitment_due` |
| Habit observations | `WHERE habit_id = ? AND window_start = ?` | `idx_habit_obs_window` |
| Nudge limits | `WHERE category = ? AND created_at > ?` | `idx_nudge_category` |
| Debug tail | `WHERE created_at > ? ORDER BY created_at DESC LIMIT 500` | `idx_debug_time` |
| API audit | `WHERE caller_package = ? AND created_at > ?` | `idx_api_caller` |

Every new DAO method requires an `EXPLAIN QUERY PLAN` review in CI and a matching index or a documented
reason that the table is small.

### 3.3 Transactions

- Event insert + queue insert are one transaction; a failure rolls back both.
- Ledger state change + audit insert are one transaction.
- Commitment state change + reminder history insert are one transaction.
- Retention purge runs in batches within transactions, with a per-batch limit to avoid long locks.

### 3.4 Type converters

Room converters exist only for value objects that are not flat columns: none required for money (stored
as `Long`), timestamps (`Long`), or enums (stored as `String`). Avoid converters that hide columns.

---

## 4. Migration strategy

Rules:

1. Every schema change ships a numbered Room migration (`Migration(N, N+1)`) with a test that upgrades
   from every prior version.
2. `fallbackToDestructiveMigration()` is **forbidden**. A missing migration is a hard crash, not data
   loss.
3. Destructive changes (column drop, table rename) require a user-visible explanation and an export
   prompt.
4. Money columns, once introduced, are never retyped.
5. Indices are added in migrations, not by editing only the `@Entity` (Room would not recreate them).
6. Schema export JSON is committed under `schemas/` and checked in CI.
7. The database version is independent of `rules_version` and `api_version`.

Example migration (add a column with a default):

```kotlin
val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "ALTER TABLE ledger_entry ADD COLUMN review_reason TEXT"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_ledger_review ON ledger_entry(state) " +
                "WHERE state IN ('DETECTED','PARSED','UNVERIFIED')"
        )
    }
}
```

Cross-install restore is not a Room migration; it is the backup subsystem (§15 of the master spec).

---

## 5. Retention policy

| Table | Default | Mechanism |
|---|---|---|
| `raw_notification` | 30 days | Nightly WorkManager purge by `received_at_utc_millis` |
| `event` | 60 days | Nightly purge by `created_at_utc_millis` |
| `debug_log` | 7 days | Nightly purge |
| `commitment` (archive states) | 90 days | Nightly purge of `DONE`/`SKIPPED`/`EXPIRED` |
| `nudge_log` | 30 days | Nightly purge |
| `api_request_log` | 14 days | Nightly purge |
| `health_heartbeat` | 14 days | Nightly purge |
| `habit_observation` | 180 days | Nightly purge |
| `processing_queue` | terminal + 7 days | Post-terminal purge |
| `app_registration` (revoked) | 30 days | Nightly purge |
| `transaction_audit` | tied to its ledger entry | Purged only with the entry, never independently |

Retention is user-configurable; the UI states that reducing retention deletes data. Purges are batched,
idempotent, and logged with counts.

---

## 6. Database open sequence

```
1. Read encrypted DB passphrase blob (or run first-run generation).
2. If first run: SecureRandom 32 bytes → encrypt with Keystore AES-GCM → store blob.
3. If blob present: decrypt with Keystore → passphrase.
4. If Keystore key missing and DB exists: enter recovery mode; do not overwrite.
5. Open Room with SupportFactory(passphrase) + SQLCipher config.
6. PRAGMA foreign_keys=ON; PRAGMA secure_delete=ON.
7. Run migrations; verify schema hash.
8. Emit HealthHeartbeat(DB_OK).
```

The passphrase is held in memory only for the process lifetime and is cleared on service destruction
(best effort; the OS may retain it).

---

## 7. Schema checklist (implementation contract)

- [ ] Every table in §2 has a matching `@Entity` with identical nullability and `CHECK` constraints.
- [ ] Every index in §2 exists in the Room schema export.
- [ ] No `Double`/`Float` column stores money.
- [ ] No append-only table has a `UPDATE`/`DELETE` DAO method except retention purge.
- [ ] `PRAGMA foreign_keys=ON` is verified at open.
- [ ] Idempotency keys are `UNIQUE` and duplicate inserts map to `DUPLICATE`.
- [ ] Room schema JSON is committed and CI-checked.
- [ ] Migration tests cover every version pair.
- [ ] Retention jobs are covered by tests with clock injection.
