# Changelog

## Agent development branch

- Added Android Sign in with ChatGPT, protected account profiles, direct Responses streaming and owner-approved SAF filename search for review. The complete v0.3.0 contract and physical validation remain open.
- Replaced the Android task loop with OpenPhoneUse's Kotlin engine, tool executor and registry. Kept LinkUp's SIWC account and transport code. Added the donor's device status tool without a folder grant, and OpenRing workflow drafts that require review before use. [Pinned sources and test provenance](THIRD_PARTY.md)
- Displayed workflow drafts in their execution order with readable steps. Removed raw tool data from Android debug logs and corrected the virtual-display test's call to Android's launch policy. [Verification matrix](linkup-v0.2.0/AGENT-ANDROID-HANDOFF.md)
- Kept the task action visible in compact landscape. Updated Linux Activity test setup to verify X11 window mapping before real focus changes and collection.
- Added on-device Android Agent memory per ChatGPT profile, with local editing and one-task permission to recall notes. Added the device clock and an optional daily summary of local Activity, with overlap and civil-day handling. [Verification matrix](linkup-v0.2.0/AGENT-ANDROID-HANDOFF.md)
- Connected the OpenPhoneUse Android calendar reader to the Agent with system permission and one-task consent. Shared events include their titles and times. [Verification matrix](linkup-v0.2.0/AGENT-ANDROID-HANDOFF.md)
- Added a profile-scoped Android workflow library using OpenRing. Approved versions run offline, support bounded conditions and repeats, and can schedule safe reads of the local device and Activity. Editing a workflow requires fresh approval and clears its schedule. [Verification matrix](linkup-v0.2.0/AGENT-ANDROID-HANDOFF.md)
- Connected the draft S1 record format to native Android and Linux authentication and transactional SQLite inboxes. Verified shared framing vectors, tamper rejection and replay protection for synthetic records. [Wire contract](SECURITY_PROTOCOL.md)
- Aligned Android application, libraries and build pipelines on Java 21 for the native crypto dependency. The minimum Android SDK remains 29.
- Added one-task permission to search launchable Android apps by label or package ID through the donor registry. [Verification matrix](linkup-v0.2.0/AGENT-ANDROID-HANDOFF.md)
- Added and verified a Linux Secret Service credential adapter for the independent SIWC client. [Current integration status](STATUS.md)
- Added one-shot approval to open an exact Android launcher component. On Android 14 and newer, separate consent enables OpenPhoneUse to observe the approved foreground window. Android-protected windows and changed window identities stop disclosure, and a visible control lets the user end access. [Source provenance and security boundary](THIRD_PARTY.md)
- Added individually confirmed semantic clicks on labelled controls from the current approved Android window. The agent reports Android's actual response and whether the visible interface changed. [Verification matrix](linkup-v0.2.0/AGENT-ANDROID-HANDOFF.md)
- Made the Android Activity integration test disable Wi-Fi explicitly and assert that real collection remains offline. It restores the emulator's radio settings at the end of the test. [Original CI failure](https://github.com/SDAkshevskij/Linkup/actions/runs/47707593812/job/146265605216)
- Added individually confirmed text entry into an empty labelled control in the approved Android app. The broker verifies insertion locally and keeps existing field values out of observations. [Source provenance](THIRD_PARTY.md)
- Excluded labels and action targets that are clipped by the display or overlap a window above the approved Android app, including the LinkUp stop control. [Agent verification](linkup-v0.2.0/AGENT-ANDROID-HANDOFF.md)
- Retained the issued Android Sign in with ChatGPT registration before code exchange so a fresh sign-in can recover from a network interruption or expired code. Verified registrations remain separate from unfinished sign-ins.
- Added a distinct Android approval when an approved click opens a new window in the same app. The agent needs a fresh observation after approval.

## Unreleased — Activity reliability and cloud containment

- Repaired Android foreground bootstrap and Linux X11 diagnostics. Rendered local SQLite history independently of cloud access and moved source permissions into integrated controls.
- Paused native cloud Activity and required separate account-scoped consent for legacy Transfer. Restricted transport to HTTPS/WSS and public Supabase keys. The repository's Supabase schema blocks authenticated Activity inserts from old clients when applied and preserves existing rows. Added a credential-free Android connectivity probe.
- Added end-to-end Activity coverage from real OS events to the visible timeline on Android API 35 and Linux Xvfb/Openbox, plus regression scenarios for consent and unsafe transport. Physical-device and disposable-account checks are listed separately. [P0 verification](linkup-v0.2.0/P0-VERIFICATION.md)
- Verified data retention across Android signed upgrade and Linux packaged upgrade, including incompatible signing and Linux startup rollback. Verified the Activity policy change on disposable PostgreSQL. [Implementation CI](https://github.com/SDAkshevskij/Linkup/actions/runs/46130074791)
- Updated Activity day navigation, calendar boundaries and ruler for midnight and clock changes. Opening another day clears unrelated figures while its local history loads. [Activity day verification](linkup-v0.2.0/ACTIVITY-DAY.md)

## v0.2.1 — published

- Added main-only GitHub Releases workflow using an owner-controlled PKCS12. Both clients check release versions and download checksums. Android verifies the APK identity and signing certificate and invokes the system installer. Linux updates its per-user installation and restores the previous version if the new UI fails to load.
- Kept the Android app ID and WebView origin and the Linux user data directory and Qt WebEngine origin across upgrades. Added fixture-based upgrade and data retention tests, including Android rejection of an incompatible signing key and Linux startup rollback.
- Added separate Supabase and cloud-disk connection progress, timeouts, validation feedback and success states. Documented the debug APK transition and release-key setup. [Release guide](linkup-v0.2.0/RELEASES.md)
- Verified Android 0.2.0 → 0.2.1 on API 35 using a disposable signing key, including data retention and rejection of an incompatible signature. Verified Linux package update, data retention and startup rollback, 10 shared JS tests, 8 Linux tests and 3 Android smoke tests. v0.2.1 is available as an owner-signed GitHub Release. [CI](https://github.com/SDAkshevskij/Linkup/actions/runs/46035377985)

- Apply Android system bar, cutout and keyboard insets at the native container. Keep the live WebView through rotation and in-process Activity recreation, preserving open dialogs, transient form state, draft files and active connection requests.
- Improve compact Android settings and composer layout and theme scrollbars in the shared UI. Verified portrait and landscape on API 35 with a simulated cutout and both navigation modes, including IME, lifecycle and signed-upgrade data retention. [CI and screenshots](https://github.com/SDAkshevskij/Linkup/actions/runs/46043809149/artifacts/15221423298)

## v0.2.0 — experimental
- Installed Android Java and Linux PyQt5 shells with local shared UI; preserved Transfer stream, history, file/text operations and cleanup.
- Added optional native usage/activity and location collection, local storage, cloud upload and colored daily timeline with device filtering.
- Added Yandex Disk as a storage choice; retained Google Drive.
- Imported code into GitHub, added emulator smoke-test CI.
- Corrected workflow directory paths and SDK package configuration. [Baseline CI](https://github.com/SDAkshevskij/Linkup/actions/runs/46024155107) confirmed SDK setup, seven shared tests and debug APK assembly.
- Handled Android location permission failures and checked consent again before storing a fix. Scoped the lint exception to Android's Usage Access declaration, which requires user approval in system Settings.
- Verified `:app:assembleDebug`, `:app:lintDebug` (0 errors, 11 warnings), `:app:assembleDebugAndroidTest`, and `:app:connectedDebugAndroidTest` (2 passed on API 35). CI passed all 7 shared JS tests and published the tested debug APK. The Linux-agent unit tests passed locally (4). [Successful CI](https://github.com/SDAkshevskij/Linkup/actions/runs/46025692710) · [APK](https://github.com/SDAkshevskij/Linkup/actions/runs/46025692710/artifacts/15211278532)
- Added shared repository context and handoff instructions for ChatGPT and Codex.

## v0.1.0 — prototype
- Adaptive PWA proof of concept for Transfer, IndexedDB, Supabase and Google Drive. Superseded as the primary platform by v0.2.0.

## Next release — planned / not yet implemented

- Verify Activity collection on the owner's Android and Linux Mint devices and run two-way Transfer with a disposable cloud account.
- Enforce the LinkUp product-design rule across the app: no default-looking scrollbars/raw controls/admin-form layouts in shipped user-facing surfaces.
