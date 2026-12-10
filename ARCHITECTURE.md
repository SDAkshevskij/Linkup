# Architecture

## Current layout
- `linkup-v0.2.0/android/`: Java/Kotlin Android app (minSdk 29, compile/target 35; AGP 8.7.3, JDK 21 and JVM target 21 in every Android module). MainActivity hosts a bundled WebView and a constrained native bridge. Collector/CollectJob use UsageEvents, optional location and scheduled jobs.
- `linkup-v0.2.0/linux/`: Python PyQt5 Qt WebEngine shell and X11 active-window/idle agent; D-Bus unlock where available. Wayland not implemented.
- `linkup-v0.2.0/ui/`: shared HTML/CSS/JS, IndexedDB transfer storage, cloud transports, daily activity UI.
- `linkup-v0.2.0/schema.sql`: Supabase schema and RLS.
- `linkup-v0.2.0/tests/`: JS logic/transport mock tests and Python Linux agent tests.
- `.github/workflows/android.yml` builds and lints the APK, runs JS tests, Android emulator and signed upgrade tests, native X11 and Qt upgrade tests, and tests the Activity policy in PostgreSQL. It publishes diagnostic artifacts.
- `.github/workflows/release.yml`: main-only release pipeline. Keeps release credentials in the protected environment and publishes the signed APK, the Linux installer and SHA-256 checksums after CI.
- `linkup-v0.2.0/version.properties`: shared release name and numeric version code.

## Data flow

Activity reads only the native SQLite event store. Android initializes foreground state from recent real UsageEvents and counts time from the opt-in cursor. It collects on opening the day view and in a periodic JobScheduler job. Linux samples idle time and the active X11 window from a single locked agent process. Its UI supervises the process and shows source health and Wayland limitations. Location remains optional on Android. Native Activity upload and refresh credentials are removed from the active collection path. Existing local and server history are left in place.

Transfer uses IndexedDB for local text and files. Supabase login can validate access to the schema without starting synchronization. Legacy cloud Transfer requires a separate opt-in scoped to the account and project. The cloud path requires HTTPS/WSS and a public key. Local drafts created while opt-out stay local, and automatic expiry applies to local history. Clipboard input is manual. The common E2EE transport remains P1. The Android connectivity inspector compares the WebView login/schema stage with an unauthenticated native HTTPS probe. Reapplying the checked-in Supabase schema revokes the legacy Activity INSERT grant and policy and retains owner-scoped reads and deletes of historical rows.

TASKS.md sets active priorities. Baseline smoke and upgrade evidence does not establish physical-device Activity or cloud reachability. [Test matrix and physical checks](linkup-v0.2.0/P0-VERIFICATION.md)

## Android window and UI lifecycle

Android applies stable system bar and cutout insets and the visible IME inset to the native container. The WebView fits within that measured viewport, so the shared stylesheet can size the composer and dialogs without adding system insets. Rotation resizes the Activity in place. In-process Activity recreation reattaches the live WebView and rebinds its bridge to the new Activity. DOM state, pending connections, draft attachments and unsaved credentials stay in memory. Durable data still uses the existing SQLite, IndexedDB and WebView settings stores.

## Updates and local data

Both native shells read stable releases from the LinkUp GitHub Releases API and check the SHA-256 digest of their platform asset. Android also checks the package ID, numeric version and signing certificate before passing its private cached APK to the system installer. It retains the app ID and WebView origin. Linux stages code under `~/.local/opt/linkup/versions`, switches `current` atomically and rolls back failed startup. Its SQLite database, persistent Qt profile and localhost origin are retained. [Release and upgrade guide](linkup-v0.2.0/RELEASES.md)

## Test commands
From repository root:
```sh
cd linkup-v0.2.0
node --test tests/*.mjs
python3 -m unittest discover -s tests -p 'test_*.py'
# The full Linux suite uses Xvfb, Openbox, XTerm, X11 utilities and Qt WebEngine.
LINKUP_TEST_WEBENGINE=1 LINKUP_TEST_X11=1 LIBGL_ALWAYS_SOFTWARE=1 \
  QTWEBENGINE_CHROMIUM_FLAGS=--disable-gpu xvfb-run -a \
  /usr/bin/python3 -m unittest discover -s tests -p 'test_*.py' -v
cd android
gradle :app:assembleDebug :app:lintDebug :app:testDebugUnitTest :app:assembleDebugAndroidTest \
  :phoneuse-engine:testDebugUnitTest :openring-runtime:testDebugUnitTest
# With an authorized connected test emulator:
gradle :app:connectedDebugAndroidTest
# These scripts reset LinkUp on a disposable emulator and change its display settings for the mobile suite:
bash ../tools/test-android-mobile.sh
bash ../tools/test-android-upgrade.sh
```
See nested README.md and ANDROID-CI.md for setup details. The PostgreSQL test runs `psql -X -d postgres -f tests/test_activity_policy.sql` on a fresh CI runner. Use a disposable cluster for local runs because the fixture sets up Supabase-compatible roles. No real cloud tokens are required for the automated tests.


## Verification philosophy

PRODUCT_QUALITY.md defines the project-wide test and design acceptance bar. Test lists in this file are minimum commands, not a complete plan. Each change must derive additional cases from its own state transitions, platform APIs, persistence, concurrency, retries and failure modes.

For native Activity collection specifically, proof requires the real source path:
- Android: actual UsageEvents -> Collector -> SQLite -> native bridge -> Activity UI.
- Linux X11: actual active window/xprintidle/xprop -> agent -> SQLite -> Qt bridge -> Activity UI.

Synthetic rows, direct emit() calls and pre-seeded databases are useful lower-level tests but are not evidence that collection itself works.

## Agent architecture and release scope
See AGENT_MODULE.md (P0-AGENT). Android native agent -> official SIWC OAuth + public OpenAI Responses API streaming -> generic typed local function-call loop -> extensible capability registry + native policy broker -> supported OS/app, storage/document, calendar/contact, reminders, explicit clipboard, LinkUp tools, authorized Android UI control and bounded local runtime. OAuth, task loop and tool implementations are separate modules; no file-specific core or mandatory folder grant. The Android Agent signs in independently and can complete local tasks with the PC powered off, without Supabase. Native credential stores; no token exposure to WebView. Optional cross-device execution uses S1–S5 encrypted authenticated queue; no public inbound control or PC-hosted Codex. Saved approved local workflows execute offline. Full Agent UI, scheduling, task history and real progress. Virtual-display mode subject to verified Android support; no privilege bypass.

## Composition on the Agent branch
LinkUp owns product UI, existing data and services, account and permission policy, secure inter-device transport and the release/update contract. Android's Java `AgentAccounts` calls the vendored Kotlin `phoneuse-engine` module, which runs OpenPhoneUse's loop and registry. `SiwcModel` bridges the donor's model interface to LinkUp's retained SIWC Responses transport. The registry publishes capabilities for the current task. OpenPhoneUse's SQLite memory is local to each SIWC registration, and its calendar reader requires both a task grant and the Android read permission. Activity summaries project the existing local database without changing the collector or passing individual sessions to the model. `openring-runtime` stores and executes approved scripts on Android with a version-specific capability broker, local run results and best-effort WorkManager intervals. Offline script tools currently read time, battery or local Activity through the same engine modules used by interactive tasks. Native foreground control and the full local task lifecycle remain in the release scope. Preserve the existing Linux credential adapter and encrypted record code. Further Linux Agent and cross-device Agent integration is deferred. [Imported modules](THIRD_PARTY.md) · [Release contract](AGENT_MODULE.md)

The Linux credential adapter uses libsecret through GObject Introspection to store each enrollment in its own Secret Service item. A test starts a disposable D-Bus session and GNOME Keyring, exercises scoped rotation and removal, and checks failure when the D-Bus service is unavailable. The adapter will serve the independent Linux SIWC client once its transport is wired. [Secret Service binding](https://gnome.pages.gitlab.gnome.org/libsecret/)

Android launcher approval is a one-shot decision bound to the task, request ID and resolved component. The separate screen consent requires an enabled native Accessibility service and Android 14 or newer. The service uses the donor's tree reader and compressor on one foreground window. It rechecks Android's protected-window status and the window identity before model disclosure. The visible stop control ends access and cancels that task. LinkUp sends structured observations through the same Responses tool exchange. [Source provenance](THIRD_PARTY.md)

Each semantic click consumes the current observation reference and receives its own foreground approval. The service checks that the same labelled control remains visible and enabled at its original semantic path. It records acceptance and any observed change through separate results. A click that opens a new non-secure window in the same app prompts for a new window grant over that window. The broker rechecks the exact foreground window after the decision. An unexpected app switch still interrupts disclosure. [Android Agent verification](linkup-v0.2.0/AGENT-ANDROID-HANDOFF.md)

Text entry uses the same approval and target revalidation. It writes one reviewed line into an empty non-sensitive field. The service verifies the value locally and reports the outcome through the tool without including existing field values in observations. [Source provenance](THIRD_PARTY.md)
