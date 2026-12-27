# BT BIOS v3.0 — Technical Research and Known-Problems Report

Companion to [`BT_BIOS_v3.0_Specification.md`](../BT_BIOS_v3.0_Specification.md).
Purpose: verify the platform/runtime facts the specification depends on, and record known failure modes
from real implementations so they are designed out of BT BIOS.

Search date: 2026-12-26. Every claim below carries a source. Where a claim is still `UNVERIFIED`, it is
marked and remains a gate.

---

## 1. AI runtime — LiteRT-LM and FunctionGemma 270M

### 1.1 Verified

- The Android runtime artifact is **`com.google.ai.edge.litertlm:litertlm-android`**, distributed through
  Google Maven, not Maven Central. [1](https://developers.google.com/edge/litert-lm/android)
  [2](https://github.com/google-ai-edge/LiteRT-LM/blob/main/docs/api/kotlin/getting_started.md)
- Kotlin API shape (verified against the official getting-started page):
  - `Engine(EngineConfig(modelPath=…, backend=Backend.CPU()|GPU()|NPU(...), cacheDir=…, maxNumTokens=…))`
  - `engine.initialize()` — **can block for seconds; must be called off the main thread**.
  - `engine.createConversation(ConversationConfig(systemInstruction=Contents.of(...), samplerConfig=SamplerConfig(topK, topP, temperature)))`
  - `conversation.sendMessageAsync(text): Flow<Message>` (recommended), or `sendMessage(text): Message`.
  - `Engine` and `Conversation` are `AutoCloseable`; a **second close throws `IllegalStateException`**;
    closing an engine whose `initialize()` threw also throws. Store the engine only after `initialize()`
    returns. [1](https://developers.google.com/edge/litert-lm/android)
  [4](https://developer.android.com/agents/skills/device-ai/litert/litert-lm/skill)
- GPU backend requires manifest `uses-native-library` entries for `libvndksupport.so` and
  `libOpenCL.so`; without them, initialization succeeds and the first reply fails with
  `Can not find OpenCL library on this device`. [1](https://developers.google.com/edge/litert-lm/android)
- **ABI:** the AAR ships native libraries for **arm64-v8a and x86_64 only**; a 32-bit ARM device throws
  `UnsatisfiedLinkError` at load. The target (Helio G81) is arm64-v8a, so it is supported — but the app
  must check `Build.SUPPORTED_ABIS` before enabling the runtime. [7](https://dev.to/charleshartmann/mediapipe-llm-inference-is-maintenance-only-start-on-litert-lm-and-add-this-abi-check-48h2)
- **Kotlin metadata floor:** `litertlm-android` 0.17.0+ carries Kotlin metadata 2.4.0, so the consumer
  needs **Kotlin 2.3+** (2.4 recommended). 0.16.1 builds with Kotlin 2.2. [9](https://github.com/google-ai-edge/LiteRT-LM/pull/3509)
- **GPU crashes:** the 0.18.0/0.18.1 Android GPU engine crashes (SIGSEGV) on some bundles; 0.19.0+ is the
  fix. Pin ≥ 0.19.x. [2](https://huggingface.co/Serkan007/SmolLM3-3B-LiteRT-LM)
- Maven listing at time of search: 0.19.1 (2026-11-05). [3](https://mvnrepository.com/artifact/com.google.ai.edge.litertlm/litertlm-android)
- FunctionGemma 270M exists in `.litertlm` form. Candidates:
  - `google/functiongemma-270m-it` (base, converted bundles ~283–456 MB). [10](https://huggingface.co/litetune/functiongemma-270m-it-litert-lm)
  - `soniqo/FunctionGemma-270M-LiteRT-LM` (~283 MB, function-calling grammar). [6](https://github.com/soniqo/speech-android)
  - `litert-community/FunctionGemma_270M_Mobile_Actions` (mobile actions). [8](https://huggingface.co/litert-community/FunctionGemma_270M_Mobile_Actions)
- Google AI Edge Gallery can import a `.litertlm` from local storage or directly from Hugging Face in
  v1.0.16+; import path is **Models → + → From local model file**. [1](https://github.com/google-ai-edge/gallery/wiki/6.-Importing-Local-Models-(optional))
  [4](https://aimodelstart.com/en/guides/android-gguf-vs-litertlm/)
- A `.litertlm` bundle carries its own tokenizer and chat template; do not bundle it in `assets/` (large,
  and `EngineConfig` needs an absolute path). [4](https://developer.android.com/agents/skills/device-ai/litert/litert-lm/skill)

### 1.2 Known problems and mitigations for BT BIOS

| Problem | Evidence | Mitigation in BT BIOS |
|---|---|---|
| Engine init blocks seconds; ANR if on main thread | [1] | Initialize on `Dispatchers.Default`/`IO`; UI shows progress. |
| Double-close / close-after-failed-init crashes | [4] | Single owner, `Mutex`, close exactly once, store engine only after init. |
| GPU crash on 0.18.x; missing OpenCL libs | [2][1] | Default to `Backend.CPU()`; GPU behind a flag with try/catch fallback; manifest entries only if GPU enabled. |
| 32-bit ABI `UnsatisfiedLinkError` | [7] | `Build.SUPPORTED_ABIS` gate; disable runtime otherwise. |
| Runtime not thread-safe | [4][6] | One `Mutex`, one conversation at a time, `cancelProcess()` before close on cancellation. |
| Model licence/availability varies by repo | [8][10] | Model metadata screen shows licence; gate enablement on explicit user acceptance. |
| Function-calling grammar is strict sentinel text, not JSON | [6][8] | Prompt formatter emits the tool schema; parser handles sentinels **and** JSON; validation pipeline unchanged. |
| Large model (~283 MB) download may fail/truncate | [2] | Resumable download to cache, SHA-256 verify before import, size check; never import incomplete files. |
| AI Edge Gallery cannot load custom checkpoints into its prebuilt Mobile Actions workflow | [4](https://arxiv.org/html/2609.25373) | BT BIOS uses the runtime directly, not Gallery's workflow. |

### 1.3 Download/connect procedure (to embed in the app UI)

1. In BT BIOS → AI Engine → **Download model**: show the licensed source, size, SHA-256, licence, and a
   "Download" button. Download via `DownloadManager`/OkHttp to app-private storage (never `assets`).
2. Verify size and SHA-256. On mismatch: delete and report; do not import.
3. Copy/keep at `filesDir/models/<id>/<file>.litertlm`; record `ModelMetadata`.
4. **Load**: background `Engine`/`Conversation`; show progress; on success mark `is_active`.
5. **Offline check**: toggle airplane mode and run one bounded prompt; require a reply.
6. **Fallback**: if anything fails, `NoOpRuntime`; deterministic engine unaffected.
7. Alternative for users who prefer Gallery: show the manual import steps (Models → + → local file) and
   note that Gallery runs the model itself; BT BIOS loads its own copy.

---

## 2. WiFi / network management — hard platform limits

### 2.1 Verified limits

- Since **Android 10 (API 29)**, a normal app cannot turn Wi-Fi on/off or connect to a chosen saved
  network: `setWifiEnabled()` and `enableNetwork()` are no-ops; `addNetwork()` returns `-1`;
  `WifiNetworkSpecifier` binds only the requesting app and shows a dialog; `WifiNetworkSuggestion` only
  **suggests** and the system decides. [1](https://github.com/nd4y/netswitcher)
  [2](https://developer.android.com/develop/connectivity/wifi/wifi-suggest)
  [3](https://stackoverflow.com/questions/56905956/is-it-possible-to-add-a-network-configuration-on-android-q)
- `WifiNetworkSuggestion` requires **location permission** and a **one-time user approval**; a declined
  suggestion removes `CHANGE_WIFI_STATE` from the app, restorable under
  **Settings → Apps → Special app access → Wi-Fi control**. [2](https://developer.android.com/develop/connectivity/wifi/wifi-suggest)
- Explicitly disconnecting a suggested network blacklists it for **24 hours**, even across
  remove/re-add. [2](https://developer.android.com/develop/connectivity/wifi/wifi-suggest)
- `ACTION_WIFI_ADD_NETWORKS` (API 30+) adds a saved network but requires **user approval for every
  request** and is not back-supported. [5](https://developer.android.com/develop/connectivity/wifi/wifi-infrastructure)
- The only path to programmatic connect-by-id / `cmd wifi` is a **privileged shell**: Shizuku (ADB uid
  2000) or root. `cmd wifi connect-network <ssid> wpa2 <pass>` **adds/overwrites** a saved entry;
  `IWifiManager.connect(netId)` joins an already-saved network without touching its settings. [1](https://github.com/nd4y/netswitcher)
- Shizuku on an unrooted phone must be restarted with ADB after every boot; auto-start without root is
  supported on Android 13+ when connected to a trusted Wi-Fi (v13.6.0). [2](https://github.com/RikkaApps/Shizuku/releases)

### 2.2 Consequence for the requested "password trial" behaviour

**BT BIOS will not implement password guessing.** Automated trial of a series of candidate Wi-Fi
passwords against a network is credential guessing. It is a security risk, it is indistinguishable from
an attack tool, and it is unnecessary: Android already stores and replays the user's own Wi-Fi
credentials, and a privileged path can join a saved network **without re-entering or guessing the
password**. [1](https://github.com/nd4y/netswitcher)

What BT BIOS **will** implement (the safe, supported equivalent):

1. **Network quality monitor** — scores the current and visible networks (signal, band, validation,
   metered, saved) and recommends the best one.
2. **Saved-network reconnect (optional, Shizuku)** — joins an already-saved network by id via a
   privileged helper; never constructs commands from untrusted text; never guesses passwords.
3. **Network suggestions** — for user-approved home SSIDs, register `WifiNetworkSuggestion` so the OS
   auto-joins; user approves once in Wi-Fi control.
4. **One-tap connect** — a user-initiated action for a network the user explicitly owns; the credential
   is entered once, stored encrypted in app-private storage, and reused for that SSID only.
5. **Settings shortcuts** — deep links to Wi-Fi settings, per-network settings where available, and the
   manual steps fallback.
6. **Honest UI** — states what the platform allows and what requires a tap; never claims silent
   auto-switch.

### 2.3 Known problems and mitigations

| Problem | Evidence | Mitigation |
|---|---|---|
| `enableNetwork` silently fails on API 29+ | [1][3] | Check return value; degrade to suggestion/settings shortcut; log reason. |
| Suggestion ignored if a saved network with same SSID exists | [7](https://github.com/MBanucu/phone-link/issues/39) | Prefer saved-network connect; don't double-register. |
| 24-hour blacklist after explicit disconnect | [2] | Do not fight it; show explanation and let the user reconnect manually. |
| `cmd wifi connect-network` overwrites saved settings | [1] | Prefer connect-by-id for saved networks; only add when not saved, and warn the user. |
| No way to read Wi-Fi passwords from an app | [1][7] | Never ask the app to; use OS-stored credentials or user-entered credential for a network the user owns. |

---

## 3. Background execution, notifications, and alarms

### 3.1 Foreground service types (Android 14)

- Android 14 requires a `foregroundServiceType` for every FGS and the matching normal permission;
  missing type → `MissingForegroundServiceTypeException`. [1](https://developer.android.com/about/versions/14/changes/fgs-types-required)
- `specialUse` + `FOREGROUND_SERVICE_SPECIAL_USE` + a `<property
  android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE" android:value="…"/>` is the correct
  declaration for a continuous local intelligence service not covered by other types. No runtime
  prerequisite. [1](https://developer.android.com/about/versions/14/changes/fgs-types-required)
  [2](https://developer.android.com/develop/background-work/services/fgs/service-types)
- Use `ServiceCompat.startForeground(id, notification, types)`; request runtime permissions **before**
  starting. [1](https://developer.android.com/about/versions/14/changes/fgs-types-required)

### 3.2 Notification listener reliability (real-world failure modes)

- `requestRebind()` alone does **not** recover a stale binding on some ROMs; AOSP returns early unless the
  component is snoozed. Recovery: **unbind then rebind** (API 24+ `requestUnbind(ComponentName)`), or
  toggle the component enabled state. [3](https://github.com/hiratazx/Saku/pull/5)
- Android can leave the listener unbound after process death, force-stop, long idle, or an update,
  **without** calling `onListenerDisconnected()`. Track the bound state explicitly; recover on app
  resume, boot, and package update. [4](https://github.com/metabrainz/listenbrainz-android/issues/772)
- Manufacturers (MIUI/HyperOS/MagicOS) are known to unbind listeners and block autostart; a persisted
  watchdog plus a manual recovery action is required. [4](https://github.com/metabrainz/listenbrainz-android/issues/772)
- Notifications posted during the brief unbind/rebind window can be missed; keep a dedupe window. [3](https://github.com/hiratazx/Saku/pull/5)

### 3.3 Exact alarms

- `SCHEDULE_EXACT_ALARM` is **not pre-granted** to fresh installs targeting Android 13+ on Android 14;
  check `canScheduleExactAlarms()` and degrade gracefully. [1](https://developer.android.com/about/versions/14/changes/schedule-exact-alarms)
- Per-UID concurrent alarm cap is **500**; the fix is one alarm for the earliest due item, not one alarm
  per task. [3](https://developer.zebra.com/blog/scheduling-hundreds-of-reminders-without-hitting-androids-500-alarm-limit)
- WorkManager is the correct tool for non-urgent periodic work. [4](https://developer.android.com/develop/background-work/background-tasks/persistent)

### 3.4 Xiaomi / HyperOS onboarding (verified)

- Autostart deep link: `com.miui.securitycenter /
  com.miui.permcenter.autostart.AutoStartManagementActivity` (try candidates, check `resolveActivity`,
  fall back to app details). [1](https://bleadvertiserapp.medium.com/android-ble-scanning-in-2026-why-your-app-stops-finding-devices-in-the-background-and-fix-ba5ae06c17c3)
  [5](https://www.codewithkarani.com/blog/oem-autostart-battery-optimisation-android-deep-links)
- Powerkeeper battery screen: `com.miui.powerkeeper/.ui.HiddenAppsConfigActivity` with package extras;
  some builds use `HiddenAppsContainerManagementActivity`. [3](https://github.com/iganramdani/V2Vex/issues/9)
- HyperOS splits "Autostart" (app info / Security) from "Background autostart" (app permissions); both
  may be needed. [10](https://www.olle.tech/messagealarm/blog/xiaomi-notifications-delayed-fix/)
- There is **no API** to read whether autostart is granted; the app must watch for the service dying and
  ask the user to confirm. [5](https://www.codewithkarani.com/blog/oem-autostart-battery-optimisation-android-deep-links)
- Deep links are undocumented and version-dependent; always probe, catch, and fall back to manual steps.

---

## 4. Security libraries and integration facts

### 4.1 SQLCipher for Android

- The legacy `net.zetetic:android-database-sqlcipher` is **deprecated**; current artifact is
  **`net.zetetic:sqlcipher-android`** (4.x; 4.20.0 released 2026-10-27). Package moved from
  `net.sqlcipher.*` to `net.zetetic.database.sqlcipher.*`; class is **`SupportOpenHelperFactory`** (not
  `SupportFactory`). [1](https://github.com/sqlcipher/android-database-sqlcipher)
  [6](https://sukrara.mauri.app/research/31-db-encryption/)
  [7](https://www.zetetic.net/sqlcipher/sqlcipher-for-android-migration/)
- The native library must be loaded with **`System.loadLibrary("sqlcipher")`**; `SQLiteDatabase.loadLibs()`
  no longer exists. [5](https://github.com/sulhimbn/blokp/pull/555)
- 16 KB page-size support is required for Play and is present in current `sqlcipher-android` builds
  (4.6.1+). [8](https://www.zetetic.net/blog/2025/06/26/sqlcipher-for-android-16kb-page-size-support/)
- Passphrase: 32 random bytes from `SecureRandom`; clear the byte array after open. [9](https://github.com/greyson-signal/sqlcipher-android)

### 4.2 Shizuku

- Current API artifact coordinates: `dev.rikka.shizuku:api` and `dev.rikka.shizuku:provider`, version
  13.1.5 (API v13). Shizuku app latest stable 13.6.0. [1](https://github.com/RikkaApps/Shizuku-API)
  [2](https://github.com/RikkaApps/Shizuku/releases)
- The provider **must be declared by the host app**; the library only merges the permission/metadata.
  Required attributes: `authorities="${applicationId}.shizuku"`, `multiprocess="false"`,
  `exported="true"`, `permission="android.permission.INTERACT_ACROSS_USERS_FULL"`. Without it:
  `provider is null <pkg> 0` and `pingBinder()` stays false. [5](https://github.com/cr1437/Shizako/blob/main/docs/API.md)
  [6](https://github.com/JasirVoriya/cozyting/pull/144)
- R8 keep rules for `rikka.shizuku.**` and `moe.shizuku.**` are required. [6](https://github.com/JasirVoriya/cozyting/pull/144)
- ADB privilege is uid 2000; root is 0. `Shizuku.getUid()` distinguishes. ADB cannot read other apps'
  private data. [8](https://deepwiki.com/RikkaApps/Shizuku-API)

### 4.3 Room

- Room 2.x uses `openHelperFactory(SupportOpenHelperFactory(...))`; Room 3 (stable July 2026) adds
  `setDriver(SQLCipherDriver(...))`. Use Room 2.x for this implementation unless Room 3 is validated.
  [6](https://sukrara.mauri.app/research/31-db-encryption/)

---

## 5. Spec corrections resulting from this research

| Spec section | Correction |
|---|---|
| §2.2 `requestRebind` "API 24" | `requestRebind` is API 24+, but **unbind-then-rebind** is the reliable recovery; add to §4.1. |
| §2.2 SQLCipher artifact | Use `net.zetetic:sqlcipher-android` + `System.loadLibrary("sqlcipher")` + `SupportOpenHelperFactory`. |
| §7.2 LiteRT-LM | Artifact `com.google.ai.edge.litertlm:litertlm-android` from **Google Maven**, not Maven Central; Kotlin 2.3+; CPU default; ABI gate. |
| §10.1 FGS | `specialUse` + `FOREGROUND_SERVICE_SPECIAL_USE` + subtype property confirmed. |
| §10.3 watchdog | Add persisted watchdog and manual recovery action; listener can be unbound silently. |
| §19.1 build | Pin Kotlin 2.4.x, AGP 8.10.x, Gradle 8.14.x; verify KSP. |
| New § | Network management (this research §2). |

These corrections are applied to the implementation plan and the Kotlin project. The master spec's
`UNVERIFIED`/`ASSUMED` markers for these items are upgraded to `VERIFIED` with the evidence above.

---

## 6. Remaining gates

| Item | Status | Gate |
|---|---|---|
| LiteRT-LM 0.19.1 loads on Helio G81 / Android 14 | `UNVERIFIED` | on-device load test |
| FunctionGemma licence acceptable | `UNVERIFIED` | licence text review |
| Model SHA-256 values | `UNVERIFIED` | fetch at download time and show in UI |
| Shizuku provider registration on HyperOS | `UNVERIFIED` | on-device binder test |
| HyperOS autostart deep link resolves on Redmi 14C build | `UNVERIFIED` | probe list + fallback |
| Room/SQLCipher migration on device | `UNVERIFIED` | instrumented test |
| Exact-alarm grant on device | `UNVERIFIED` | `canScheduleExactAlarms` test |
