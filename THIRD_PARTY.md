# Vendored Agent components

The Android feature branch keeps two upstream Android codebases in separate Kotlin Gradle modules. Source lists record upstream paths so reviewers can compare the imports with their exact revisions. The modules keep the upstream package names and MIT notices. Each module also packages its notice under `assets/third-party/`.

| Component | Revision and license | Linked into LinkUp |
|---|---|---|
| [OpenPhoneUse](https://github.com/joungminsung/OpenPhoneUse/tree/137af3b09b48bffc4e655db5bcd3deb4cb916d26) | `137af3b09b48bffc4e655db5bcd3deb4cb916d26`, [MIT](linkup-v0.2.0/android/phoneuse-engine/LICENSE) | `phoneuse-engine` compiles the donor loop, executor, registry, tools, screen processing, memory and routine engine, together with their source dependencies. `UPSTREAM-SOURCES.txt`, `UPSTREAM-TESTS.txt` and `UPSTREAM-CONTROLLER.txt` inventory the imported files. |
| [OpenRing](https://github.com/SunZhi-Will/OpenRing/tree/b61094ab9e427d14913e61cea194fe9f4cee43cb) | `b61094ab9e427d14913e61cea194fe9f4cee43cb`, [MIT](linkup-v0.2.0/android/openring-runtime/LICENSE) | `openring-runtime` compiles the donor script, step, schedule and storage contracts. `UPSTREAM-SOURCES.txt` lists the imports. The pinned project supplies no local unit tests for these types. |

LinkUp retains Android API 29 support, app identity, data directories, and the repository's Android Gradle Plugin. The modules use Kotlin 2.0.21, JVM 17, kotlinx.coroutines 1.9.0, kotlinx.serialization 1.6.3, OkHttp 4.12.0, AndroidX ExifInterface 1.3.7 and Room annotations 2.7.2. The GitHub Actions workflow runs the vendored JVM suites alongside LinkUp's interop suite and emulator jobs.

## Adaptations and security review

- The donor `ToolExecutor` uses a block body compatible with Kotlin 2.0 and adds a LinkUp mode that denies unadvertised tools before reading the screen. The default retains upstream behavior for its tests. The shipped adapter publishes planning, device status, scoped SAF search when authorized, and OpenRing draft preparation. It holds no foreground input lease.
- The donor `AgentLoop` no longer logs raw tool arguments or results even in a debug APK. The UI distinguishes the model's requested steps from observed results.
- The native OpenPhoneUse Accessibility controller, tree reader, service and helper sources are included under `upstream/` outside the Gradle source sets. Before activation, they need LinkUp's permission broker with root/window revalidation, sensitive-field filtering and cancellation. The app has no new Accessibility service registration.
- OpenRing's executor, scheduler and worker are included under `upstream/`. LinkUp currently decodes an upstream step list and presents it for review with a fresh disabled schedule. Before activation, OpenRing's backend calls, app control and worker must use the same permission boundary as interactive actions. The app adds no scheduling permissions.
- Both Android OAuth implementations use the official public SIWC route. LinkUp keeps its existing browser and PKCE callback, explicit scope checks, unique JWKS key selection and encrypted per-account profiles. The donor's active-account store and additional model providers weren't added. `SiwcModel` adapts the retained Responses transport to OpenPhoneUse's model interface.
- Screen content, URLs from other apps, persistent memory, contacts and cloud actions are outside the current tool grant. Tool output and filenames are untrusted observations. Remote actions still depend on S1–S5.
