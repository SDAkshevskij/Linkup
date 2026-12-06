# Agent feature handoff — 2026-12-07

PR #9 uses branch `feature/p0-agent` with main `f1e0bf2` merged in `98198c8`. Android tasks run through OpenPhoneUse over LinkUp's existing SIWC transport. This checkpoint connects profile-scoped SQLite memory and `recall`, the device clock, one-task local Activity summaries and read-only calendar access. The full A0–A6 release gate remains open. [Donor versions, licenses and patches](THIRD_PARTY.md) · [Verification matrix](linkup-v0.2.0/AGENT-ANDROID-HANDOFF.md) · [PR #9 checks](https://github.com/SDAkshevskij/Linkup/pull/9/checks)

Checkpoint `d246c05` passed Android and Linux CI, including signed-upgrade and emulator checks. Its two donor modules ran 266 JVM tests locally. API 36 verified memory and Activity, a real calendar event and the native permission dialog. [Exact-head CI](https://github.com/SDAkshevskij/Linkup/actions/runs/47565648962) · [Android diagnostics and screenshots](https://github.com/SDAkshevskij/Linkup/actions/runs/47565648962/artifacts/15952515885)

Android's OpenRing library now supports manually created and model-drafted local workflows, explicit approval, versioned editing, bounded control flow and interval jobs. The runtime can report native time, battery and daily Activity totals without a network or ChatGPT session. See the verification matrix for real emulator and WorkManager evidence and the remaining task lifecycle gates. [Workflow evidence](linkup-v0.2.0/AGENT-ANDROID-HANDOFF.md)

Gradle 8.13 `:app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug :app:testDebugUnitTest :phoneuse-engine:testDebugUnitTest :openring-runtime:testDebugUnitTest` passed with 271 JVM checks in the two donor modules and 0 lint errors. On API 36, `adb shell am instrument -w -e class io.linkup.app.AgentWorkflowUiTest,io.linkup.app.agent.WorkflowLibraryTest,io.linkup.app.WorkflowScheduledTest,io.linkup.app.AgentUiTest#checksAndroidLaunchPolicyForUnprivilegedPrivateVirtualDisplay io.linkup.app.test/androidx.test.runner.AndroidJUnitRunner` returned `OK (5 tests)`. The real JobScheduler job used WorkManager's reserved range. An explicitly embeddable fixture remained disallowed on the new untrusted display.

S1 now reuses the PR #6 format and independent vectors on both platforms. Android and Linux verify trusted epoch and sender, Ed25519 and XChaCha20-Poly1305 before atomically inserting into local SQLite inboxes with replay protection. The shared vector passed the real Android API 36 check. APK inspection verified native libraries for four ABIs, packaged license notices and 16 KiB alignment. The local JVM codec test, 12 Python framing/record tests and libsodium known-answer oracle passed. Remote actions still require verified enrollment and keys, authenticated dispatch and S2–S5. [Wire and rollout contract](SECURITY_PROTOCOL.md)

Checkpoint `ba86b69` passed Android and Linux CI with the workflow library and Linux S1. LazySodium's class-file level 65 required a Java 21 build toolchain. The Android app, both Kotlin modules and both standalone JVM checks now target Java 21. Android stays at minSdk 29. [Last completed workflow/S1 CI](https://github.com/SDAkshevskij/Linkup/actions/runs/47568244413) · [Native dependency failure on JDK 17](https://github.com/SDAkshevskij/Linkup/actions/runs/47569040930) · [Current checks](https://github.com/SDAkshevskij/Linkup/pull/9/checks)

On the Java 21 build, `javap -verbose` reported class-file major 65 for MainActivity, DonorRun and WorkflowProgram. `aapt dump badging` confirmed `io.linkup.app`, version code 3 and SDKs min 29 and target 35. Gradle built both APKs, ran 272 donor and integration JVM tests and reported 0 lint errors. The targeted API 36 Agent suite passed all 15 tests, including app-search consent, offline workflow execution, WorkManager, SQLite and native record crypto. CI now runs native validation on API 29 alongside the existing API 35 suite.

`bash tools/test-android-upgrade.sh` on API 36 and JDK 21 passed all three fixture phases across code 2 → 3. Android rejected the incompatible certificate and accepted the matching test signature. Settings, session, Activity and local Transfer fixtures persisted. This exercises the branch's upgrade path with temporary PKCS12 keys. It leaves the later upgrade from the published release to v0.3.0 as a release gate.

The Linux SIWC vault adapter uses libsecret and stores one protected item per enrollment. An isolated D-Bus/GNOME Keyring exercised repeat reads, rotation and clearing across two synthetic profiles. A subprocess with an unavailable bus confirmed fail-closed storage. All three adapter tests passed. At `94046c8` both Android and Linux CI passed, including Android minimum API 29. Linux's complete SIWC transport and UI remain open. [Exact-head CI](https://github.com/SDAkshevskij/Linkup/actions/runs/47571022111)

Android Agent searches the actual `PackageManager` catalog with task-scoped consent. An independent one-shot approval gates launch of the exact native component. A second opt-in on Android 14+ activates structured foreground reads via OpenPhoneUse. It binds disclosure to the originally observed window, refuses Android-protected windows, and ends access when the user stops the task. [Verification matrix](linkup-v0.2.0/AGENT-ANDROID-HANDOFF.md)

Gradle 8.13 built the debug and test APKs with Java 21 and ran 273 module tests with no test failures. Lint reported 0 errors and 6 warnings. The five scoped launch and screen tests returned `OK (5 tests)` on API 36. APK metadata still reports `io.linkup.app`, minSdk 29 and targetSdk 35. The PR checks track GitHub Actions results and screenshot artifacts for each commit. [PR #9 checks](https://github.com/SDAkshevskij/Linkup/pull/9/checks)

Next on `feature/p0-agent` in PR #9, connect donor semantic UI actions through fresh node revalidation, explicit per-action approval and native postcondition checks. Continue the independent Linux SIWC transport and local engine with the tested Linux credential vault. The remaining P0-AGENT acceptance requirements are open in TASKS.md. [PR #9](https://github.com/SDAkshevskij/Linkup/pull/9)

Code checkpoint `062b26b` builds debug and instrumentation APKs. Local Gradle reported 256 module checks and lint with 0 errors and 10 warnings. Android test compilation fixes the instance/statically invoked display API that stopped the previous GitHub run. [Previous CI failure](https://github.com/SDAkshevskij/Linkup/actions/runs/46908065598)

On `bd1ba46` the local API 36 emulator reported `OK (18 tests)`, with two conditional checks awaiting their Activity/upgrade arguments. All seven Agent checks ran, including native battery, Keystore, SSE terminal states, rotation, draft rendering and virtual-display launch policy. [API 35 CI checkpoint](https://github.com/SDAkshevskij/Linkup/actions/runs/46934342682) · [Current PR checks](https://github.com/SDAkshevskij/Linkup/pull/9/checks)

On `c0490b6` the API 36 cutout run also exercised real offline Activity collection and returned `OK (18 tests)`. The dedicated signed upgrade still uses its own arguments. Linux's X11 fixture now waits for an Openbox-managed, viewable X11 window. The full local Xvfb/Openbox and Qt WebEngine suite passed all 12 tests after this adjustment. [Previous Linux fixture failure](https://github.com/SDAkshevskij/Linkup/actions/runs/46934342682/job/143651707617)

The local signed-upgrade script completed with exit 0 on API 36. Disposable keys verified data retention through the branch's version-code 2 → 3 exercise and rejection of an incompatible signature. The release-lint Metaspace limit in the project build was raised after the Android CI upgrade job exhausted the default. [CI diagnostic](https://github.com/SDAkshevskij/Linkup/actions/runs/46934542321/job/143652437984)

The Linux fixture now uses XTerm windows with an explicit X11 resource class. All 12 Linux integration tests passed on three consecutive runs with actual Xvfb/Openbox, Qt WebEngine and the packaged updater. The Kotlin groups use the Google-hosted Maven Central mirror after repeated CI HTTP 429 responses. [Failed resolution and fixture logs](https://github.com/SDAkshevskij/Linkup/actions/runs/46935187441)

The compact 320×640 API 36 run passed all seven Agent tests. Both the task action and sign-in button stayed inside the open dialog after rotation. The screenshot test checks the actual header pixels before writing the landscape artifact. [Current PR checks and artifacts](https://github.com/SDAkshevskij/Linkup/pull/9/checks)

Next on `feature/p0-agent`, adapt the vendored Accessibility controller to the host-owned foreground lease. Scope observations to an approved package and window, reject secure screens, and verify an approved semantic action on a disposable external fixture before expanding the runtime registry. Linux, physical SIWC, S1–S5, the remaining native tools and the full release gate remain open. PR #8 stays separate. [Agent PR](https://github.com/SDAkshevskij/Linkup/pull/9) · [Stabilization CI](https://github.com/SDAkshevskij/Linkup/actions/runs/46890855036)

# Development status — 2026-11-28

Historical validation for LinkUp v0.2.0. The Android build/lint fixes were merged into main via PR #1. [Pull request #1](https://github.com/SDAkshevskij/Linkup/pull/1) · [Successful Android CI](https://github.com/SDAkshevskij/Linkup/actions/runs/46025692710)

## Verified baseline (v0.2.0)
- `node --test tests/test_activity.mjs tests/test_cloud.mjs` on CI with Node 22 ran 7 tests, all passing.
- `gradle :app:assembleDebug :app:lintDebug :app:testDebugUnitTest :app:assembleDebugAndroidTest` succeeded on CI with Gradle 8.9 and Java 17. Lint reported 0 errors and 11 warnings. Gradle reported `NO-SOURCE` for the Android JVM unit-test task. [CI diagnostics](https://github.com/SDAkshevskij/Linkup/actions/runs/46025692710/artifacts/15211043497)
- `gradle :app:connectedDebugAndroidTest` ran on the API 35 Google APIs x86_64 emulator. Both smoke tests passed, covering local WebView startup, the native bridge, opening Activity, and importing text from Android Share. [Instrumentation report](https://github.com/SDAkshevskij/Linkup/actions/runs/46025692710/artifacts/15211043497)
- Downloaded `LinkUp-Android-debug` with `gh run download 46025692710 -R SDAkshevskij/Linkup -n LinkUp-Android-debug`. `apksigner verify --verbose app-debug.apk` validated the v2 signature. APK SHA-256 is `8987b31b5aa06eef1fc6fc87d0125af147f0a9fdddbd4c932fbb5a52f181109f`. [Tested APK](https://github.com/SDAkshevskij/Linkup/actions/runs/46025692710/artifacts/15211278532)
- `python3 -m unittest discover -s tests -p 'test_agent.py'` ran locally from `linkup-v0.2.0/` and passed all 4 Linux-agent unit tests.

## Released baseline and signing

[PR #2](https://github.com/SDAkshevskij/Linkup/pull/2) merged into main at `be9590f`. The release workflow reads the 0.2.1 version from `version.properties`, builds the native packages, verifies APK signing and publishes from approved `main`. The app settings expose update checks on both platforms and separate cloud connection status for Supabase and the selected disk.

- `node --test tests/*.mjs` passed 10 tests on CI, including timeout, authentication/schema and disk-token/binding scenarios. [CI](https://github.com/SDAkshevskij/Linkup/actions/runs/46035377985)
- `gradle :app:assembleDebug :app:lintDebug :app:testDebugUnitTest :app:assembleDebugAndroidTest` passed. Lint reported 0 errors and 13 warnings. JVM unit tests reported `NO-SOURCE`. `gradle :app:connectedDebugAndroidTest` passed all 3 smoke tests on API 35. The standalone upgrade test is selected via instrumentation arguments and skipped in that smoke-test invocation. [CI](https://github.com/SDAkshevskij/Linkup/actions/runs/46035377985)
- `bash ../tools/test-android-upgrade.sh` passed on API 35. It ran `:app:assembleRelease` and the actual release signing and packaging script with a disposable PKCS12. It verified the APK certificate and SHA-256 checksums, used `adb install -r` to upgrade versionCode 2 to 3, and confirmed preserved WebView settings and session, IndexedDB history and attachment, and native preferences and SQLite history. An APK signed by a second test key was rejected with `INSTALL_FAILED_UPDATE_INCOMPATIBLE`. [Successful upgrade CI](https://github.com/SDAkshevskij/Linkup/actions/runs/46035377985)
- `LINKUP_TEST_WEBENGINE=1 LIBGL_ALWAYS_SOFTWARE=1 QTWEBENGINE_CHROMIUM_FLAGS=--disable-gpu xvfb-run -a /usr/bin/python3 -m unittest discover -s tests -p 'test_*.py' -v` passed all 8 Linux tests on CI. Two packaged versions retained the Qt WebEngine IndexedDB item and blob, browser settings and session, native SQLite history and native session. The rollback test confirmed that failure to launch retains the old version. [Linux CI](https://github.com/SDAkshevskij/Linkup/actions/runs/46035377985)
- Android CI corrections included building instrumentation against each target, writing fixtures directly to IndexedDB and allowing Chromium to commit LocalStorage before stopping the baseline process. Linux CI uses Xvfb for a working Qt graphics context. [Instrumentation diagnostic](https://github.com/SDAkshevskij/Linkup/actions/runs/46033722811) · [WebView diagnostic](https://github.com/SDAkshevskij/Linkup/actions/runs/46035385606)
- The owner reported a physical Android connection problem in 0.2.0. Device-specific cause and behavior with a real cloud account still need confirmation. The regression scenarios use synthetic data.
- GitHub has the `linkup-release` environment and v0.2.1 is published. Future releases require the applicable gates and owner authorization. [Published release](https://github.com/SDAkshevskij/Linkup/releases/tag/v0.2.1) The [release guide](linkup-v0.2.0/RELEASES.md) documents the safe debug transition and protected Environment contract.

## Merged Android mobile UI

The mobile changes merged into main at `853d475`. [PR #3](https://github.com/SDAkshevskij/Linkup/pull/3)

- Apply system bar, cutout, and IME insets once at the native view container. Fit the compact composer and settings scroll container to this viewport.
- Handle rotation with the active WebView. Reattach that WebView on in-process Activity recreation to preserve dialogs, draft files, scroll position, pending requests and transient credentials in memory.
- `node --test tests/*.mjs` passed all 10 shared tests on CI. `gradle :app:assembleDebug :app:lintDebug :app:testDebugUnitTest :app:assembleDebugAndroidTest` passed with 0 Lint errors and 13 warnings. Android JVM unit tests reported `NO-SOURCE`. The Linux Qt WebEngine job passed all 8 tests. [CI run](https://github.com/SDAkshevskij/Linkup/actions/runs/46043809149)
- `bash ../tools/test-android-mobile.sh` passed on API 35 at 320 dp with a simulated cutout. The gesture run passed 7 tests and skipped the separately invoked upgrade test. The three-button run passed the portrait/landscape IME and layout scenario. CI collected 8 synthetic screenshots including the baseline. [Diagnostics](https://github.com/SDAkshevskij/Linkup/actions/runs/46043809149/artifacts/15221423298)
- `bash ../tools/test-android-upgrade.sh` passed independently on API 35. VersionCode 2 → 3 retained Android preferences, SQLite activity history, WebView settings and session, and IndexedDB history and attachment. The emulator rejected an incompatible APK signature. [Upgrade log](https://github.com/SDAkshevskij/Linkup/actions/runs/46043809149)
- The diagnostic sequence fixed screenshot collection after test APK cleanup, exercised the physical emulator size so its simulated cutout reached the app, and checked reachability after ordinary page and form scrolling. The short landscape IME viewport uses a scrolling settings header. [Initial diagnostic](https://github.com/SDAkshevskij/Linkup/actions/runs/46038612229) · [Landscape IME diagnostic](https://github.com/SDAkshevskij/Linkup/actions/runs/46040961760)

## Current work and handoff

The P0-A calendar follow-up is on `fix/activity-civil-day`, based on current main `6937e0b`. The view tracks today's local calendar date on refresh/resume and keeps an explicitly selected historical day open. Separate local boundaries and the elapsed-time ruler cover transitions at midnight and days with nonstandard lengths. A pending request clears figures when its interval changes, and stale responses can no longer replace the current date. The release and native storage paths are unchanged. [PR #7](https://github.com/SDAkshevskij/Linkup/pull/7) · [Design, test matrix and skill evidence](linkup-v0.2.0/ACTIVITY-DAY.md)

Three regressions failed on the baseline and passed after the fix. A fourth RED/GREEN test confirms that a user can retry an unanswered bridge request while background refreshes remain coalesced. From `linkup-v0.2.0/`, run `node --test tests/*.mjs` and the Xvfb command in ARCHITECTURE.md. The local JS suite and 12 isolated Mint tests passed. The Mint test used two live X11 windows, recorded data through the collector, opened an empty archive date and returned to the same Qt timeline. The [initial branch CI](https://github.com/SDAkshevskij/Linkup/actions/runs/46151255608) records the first end-to-end run.

Next action remains the owner checklist on a physical Android device and a normal Mint X11 login, including the disposable cloud account and signing-compatible installation. PR #6 tracks S1 independently. [Owner checklist](linkup-v0.2.0/P0-VERIFICATION.md) · [S1 draft](https://github.com/SDAkshevskij/Linkup/pull/6)

## Merged P0 implementation

The P0 implementation commit is `499a067` on `fix/activity-cloud-p0`, based on `bf1df8a`. E2EE and the local keyboard remain in P1. No production workflow was dispatched. [PR #5](https://github.com/SDAkshevskij/Linkup/pull/5) · [Implementation CI](https://github.com/SDAkshevskij/Linkup/actions/runs/46130074791) · [Verified main baseline](https://github.com/SDAkshevskij/Linkup/actions/runs/46047931490)

### Implementation and handoff

- Android reconstructs the foreground state from recent OS UsageEvents and counts time from opt-in onward. It uses the same SQLite history for collection while the screen is open and for JobScheduler. Linux distinguishes idle, unavailable tooling, stale agents and Wayland, and supervises the collector process.
- The Activity timeline reads local history directly. Source controls show permission and collector state. An optional inspector exposes local health and excludes app names and exact activity times from copied summaries.
- Native Activity upload and automatic clipboard sharing are paused. Legacy cloud Transfer requires accounts to opt in separately from login. HTTPS/WSS and public Supabase credentials are enforced. The checked-in schema also removes INSERT access to Activity for old clients and preserves owner access to existing rows. Applying the schema to a live project remains a separate owner action.
- Android settings expose an unauthenticated native network probe with separate DNS, TLS, timeout and HTTP outcomes. WebView sign-in reports auth and schema separately. The cause of the owner's phone failure remains unresolved until this path is exercised on that phone.
- After PR review, run the physical checklist on the owner's Android and a Mint X11 login with an isolated Supabase account and synthetic text/file. Retain local history when installing a compatible test build and collect the redacted report if Android fails. [Verification checklist](linkup-v0.2.0/P0-VERIFICATION.md)

### Reproducible verification

- `node --test tests/*.mjs` passed all 13 cases on CI. `python3 -m unittest discover -s tests -p 'test_*.py'` passed 10 tests locally and skipped the Qt/X11 integration cases, which require the CI display setup.
- `gradle :app:assembleDebug :app:lintDebug :app:testDebugUnitTest :app:assembleDebugAndroidTest` passed with 0 errors and 10 Lint warnings. The JVM unit-test task reported `NO-SOURCE`. [Android reports](https://github.com/SDAkshevskij/Linkup/actions/runs/46129655786/artifacts/15256574325)
- `bash ../tools/test-android-mobile.sh` passed on API 35 at 320 dp. Gesture navigation passed 10 tests with the separate upgrade case skipped. Three-button navigation passed its layout/IME test. The offline UsageEvents test checked native JobScheduler, SQLite, rendered history, revocation and the recovery action. The WebView test exercised legacy opt-in, opt-out and local transfer against mocked responses. The native DNS error used the operating system resolver. [Reports and screenshots](https://github.com/SDAkshevskij/Linkup/actions/runs/46129655786/artifacts/15256574325)
- `bash ../tools/test-android-upgrade.sh` passed with a disposable signing key and versions 2 → 3. It retained Android preferences, local SQLite history, WebView settings/session and IndexedDB history/blob. Android rejected the separately signed APK. [Upgrade run and APK](https://github.com/SDAkshevskij/Linkup/actions/runs/46129655786)
- `LINKUP_TEST_WEBENGINE=1 LINKUP_TEST_X11=1 LIBGL_ALWAYS_SOFTWARE=1 QTWEBENGINE_CHROMIUM_FLAGS=--disable-gpu xvfb-run -a /usr/bin/python3 -m unittest discover -s tests -p 'test_*.py' -v` passed all 12 tests. It rendered the real X11 sample after collector restart and verified packaged upgrade storage and rollback. [Linux timeline screenshot](https://github.com/SDAkshevskij/Linkup/actions/runs/46130070300/artifacts/15257372229)
- `psql -X -d postgres -f tests/test_activity_policy.sql` passed on disposable PostgreSQL. The fixture verifies legacy upload denial, owner access and isolation from a second account. [Linux and PostgreSQL job](https://github.com/SDAkshevskij/Linkup/actions/runs/46130074791/job/140933061754)


## Product-quality directive — 2026-11-28

The owner explicitly raised the quality bar for future implementation. Design is now a first-class acceptance criterion rather than post-functional polish, and executors are responsible for inventing a broad adversarial test matrix instead of implementing only named happy paths. PRODUCT_QUALITY.md is now the binding design/testing contract and AGENTS.md requires it to be read before work.


## Persistent executor instructions — 2026-11-28

Detailed implementation guidance that previously existed only in chat prompts has been moved into EXECUTOR_PLAYBOOK.md. Agents must read it before work; chat prompts should point to repository instructions rather than duplicate critical process requirements.


## Open Source First — 2026-11-28

Added OPEN_SOURCE_FIRST.md as a binding planning and implementation policy, with initial public upstream research mapped to current P0, S1–S5, local keyboard, clipboard, background Transfer, Activity design, tests and optional expansion. This is candidate research only, no source imports or builds. Next P0 executor should inspect ActivityWatch collector source/tests, evaluate native Android HTTP diagnostics and local Supabase/pgTAP tests before implementing. All existing security gates and design/test requirements remain in force.


## Repo-local Agent Skills — 2026-11-28

Eight selected skills installed under .agents/skills, pinned to upstream revisions with license/provenance. SKILLS_POLICY.md defines mandatory task routing, evidence and safety constraints; AGENTS.md and EXECUTOR_PLAYBOOK.md require it. Impeccable is a text-only local adaptation (no downloaded engine or hooks). No app dependencies, code, release, or CI changes. Actual skill discovery/invocation in Codex needs a fresh session from the updated checkout.


## Next feature milestone — LinkUp Agent, 2026-12-02
Owner requested Codex-powered Android/Linux agent. Added AGENT_MODULE.md and A0–A6 to TASKS.md, linked in AGENTS.md, context, architecture and roadmap, with preliminary upstream research in OPEN_SOURCE_FIRST.md. Proposed v0.3.0 after stabilization v0.2.2 (PR #8); no version bump or implementation in this docs change. Next executor: reconcile updated main instructions into the stabilization branch without mixing feature code; then separate agent feature branch, first A1/A2 local vertical slice and bounded runtime, with applicable S1–S5 as mandatory remote-action gate. PR #6 remains draft. No production publication or privilege escalation authorized. Actual Codex plan/auth, phone-only hosting, physical Android behavior and virtual display remain unverified.


## Owner override — independent complete Agent, 2026-12-02
Supersedes PC-hosted Codex/vertical-slice approach above. P0-AGENT is now the highest feature priority. Direct official OSS Sign in with ChatGPT and Responses API on Android (and independent Linux), own local agent loop, no PC or local LLM. Reviewed current official SIWC registration, eligible plan inference, model catalog and preview restrictions; live Android OAuth and tool calls still unverified. Full supported A1–A6 product required for next feature release, with owner decision for genuine OS blockers. Local tasks can proceed without S1–S5; remote actions require those gates. Finish v0.2.2 separately, no release publication in this docs change. Next action: reconcile PR #8, implement direct Android SIWC + native agent immediately in separate feature branch, continue through full acceptance rather than stopping at proof of concept.


## Owner clarification — universal agent, 2026-12-02
Reviewed PR #9 head 073acc94356e4d04a0f0f54a4068a9f67c25040b, AgentAccounts.java/runTask and AgentFileTool.java. Current model instruction explicitly restricts the only local operation to find_files; this is a useful intermediate auth/transport smoke test, not the product goal. Owner clarified that folder search is merely an example and must not dominate work. AGENT_MODULE.md now requires task-general orchestration, modular capability registry, broad supported native/UI/workflow families and multi-family acceptance with unseen goals. Next executor: reconcile latest main into PR #9, retain the SIWC/security foundation, decouple auth from task orchestration and file-specific handlers/UI; implement the full capability breadth and continue through all release gates. No code change, merge, or release in this documentation commit.


## Owner directive — repository/subsystem composition, 2026-12-02
Supersedes reference-only reuse strategy. Owner requires actual import of complete suitable open-source repositories/libraries/cohesive blocks and composition via small adapters, not independently rebuilding their engines. Added binding reuse/rewrite exception gate across project docs. Primary Agent donor is pinned OpenPhoneUse (actual engine/registry/controller/native tools/auth source and tests inspected); complementary OpenRing workflow/runtime blocks. Next executor: reconcile latest main into PR #9, compile donor integration slice, connect it to retained suitable LinkUp auth/transport/policy, reuse tests, and continue full P0-AGENT acceptance. No fresh competing one-tool engine. No dependency, code, PR merge or release change in this documentation commit; actual donor build/security compatibility unverified.


## Owner directive — no premature completion, 2026-12-02
Added a prominent binding completion gate to AGENTS.md and reinforced it in EXECUTOR_PLAYBOOK.md, AGENT_MODULE.md, TASKS.md, OPEN_SOURCE_FIRST.md and PRODUCT_QUALITY.md. At checked PR #9 head 311ddc4 the real donor agent loop and narrow tools are connected, but Accessibility and workflow executor/scheduler are vendored outside active source sets and major required features are not usable. Next executor: reconcile latest main into PR #9; complete all available P0-AGENT integration and release acceptance requirements, not another import-only or demo checkpoint. Continue independent work when physical/live-auth/owner approval is unavailable. Record real blockers and exact remaining work if interrupted; no false completion or unauthorized release. This is a documentation-only change, not implementation or a change to CI.
