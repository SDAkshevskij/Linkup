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

The December 2 Transfer follow-up is on `stabilize/v0.2.2`, [PR #8](https://github.com/SDAkshevskij/Linkup/pull/8). Code head `3b5e1fc` passed both Android and Linux CI. `node --test tests/*.mjs` passed 41 tests. Android build/Lint, the API 35 Share/gesture/3-button suite and `tools/test-android-upgrade.sh` passed. PostgreSQL verified Transfer tombstones and account isolation. The Xvfb/Qt suite passed 15 tests, including upgrade from the published v0.2.1 ZIP. The APK upgrade started from the published v0.2.1 binary and used disposable re-signing. Downloaded APK and ZIP matched SHA256SUMS and report 0.2.2/4. The APK verified with v3 and a different signer from the published APK. [Exact code CI](https://github.com/SDAkshevskij/Linkup/actions/runs/46889626280) · [APK, Linux ZIP, SHA256SUMS](https://github.com/SDAkshevskij/Linkup/actions/runs/46889626280/artifacts/15608708867) · [Transfer test matrix](linkup-v0.2.0/TRANSFER-VERIFICATION.md)

Next, run the disposable-accounts and physical Android/Mint checklist, then the owner signing/release gate. Start the next development milestone with the [S1–S5 plan](SECURITY_ROADMAP.md).

v0.2.2 is prepared on `stabilize/v0.2.2`, based on main `8ee04f9`. The November candidate and first published-baseline upgrade run on `7d3814e` passed with the real v0.2.1 binaries. The expanded candidate run exposed a premature IndexedDB error and a class-wide instrumentation invocation, both fixed in follow-up. A further Linux run exposed the Qt fixture's dependency on an expose notification before the X11 window manager confirmed mapping. The fixture now tests the native managed and viewable state. The owner still needs the physical-device and test-account checks and final approval. [PR #8 and exact-head evidence](https://github.com/SDAkshevskij/Linkup/pull/8) · [Baseline upgrade CI](https://github.com/SDAkshevskij/Linkup/actions/runs/46153932452) · [Stabilization audit](linkup-v0.2.0/STABILIZATION.md)

Run `node --test tests/*.mjs`, `python3 -m unittest discover -s tests -p 'test_*.py'`, the Xvfb command in ARCHITECTURE.md, and Android build, Lint and the mobile/upgrade scripts. Downloads used by the 3 → 4 gate come from the v0.2.1 release and are pinned in the test workflow's helper. On a supported physical phone, repeat the [owner checklist](linkup-v0.2.0/P0-VERIFICATION.md) and record the sanitized native probe phase and the failed WebView stage. Proceed to the [owner release procedure](linkup-v0.2.0/RELEASES.md) only with owner approval.

The code candidate `c87496f` passed the PR and push runs. `node --test tests/*.mjs` passed 30 cases. The Xvfb command in ARCHITECTURE.md passed all 15 Linux tests, and PostgreSQL passed the existing RLS fixture. All 15 Linux tests also passed on Mint 22.2 with the actual CI ZIP and published v0.2.1 ZIP. `gradle :app:assembleDebug :app:lintDebug :app:testDebugUnitTest :app:assembleDebugAndroidTest` passed with zero Lint errors and 10 warnings. `bash ../tools/test-android-mobile.sh` passed the API 35 gesture and three-button cases, with two upgrade cases run by `bash ../tools/test-android-upgrade.sh`. The latter exercised matching and mismatched APK signers, installed the new APK over the published v0.2.1 build re-signed with the same disposable key, and verified the retained fixtures. [PR CI](https://github.com/SDAkshevskij/Linkup/actions/runs/46176303960) · [Independent push CI](https://github.com/SDAkshevskij/Linkup/actions/runs/46176299061)

Both downloaded candidate assets matched `sha256sum -c SHA256SUMS`. `apksigner verify --verbose LinkUp-Android-4.apk` validated the APK's v3 signature, `aapt dump badging` reported version 4/0.2.2, and the release history check rejected the disposable certificate. The live `linkup-release` environment has a `main` allow-list and currently relies on explicit owner dispatch for approval. Production publication and device/account validation remain open. [Test-signed candidate](https://github.com/SDAkshevskij/Linkup/actions/runs/46176303960/artifacts/15275986354)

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
