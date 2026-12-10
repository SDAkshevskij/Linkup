# LinkUp — project context

## Confirmed product direction
LinkUp is one connected personal application across Android and Linux Mint, with platform-specific UI and capabilities as needed. Devices must remain usable independently, even when the other is off. A web-only PWA is not the final product; system integration and background agents are required.

- Supabase is the chosen server for structured data, auth and synchronization; use Yandex Disk or Google Drive for heavy files.
- Transfer: a shared stream for text, links and arbitrary files, with history, search/filter, copy/download, individual deletion, and cleanup by age (day/week/month etc.). Preserve offline operation and queued changes.
- Activity: track the user's own device activity, foreground applications, usage duration, session history, device source and location history where permission allows. Combine both platforms into one day view; use colored time segments and separate device tracks, with drill-down into sessions.
- Until the common E2EE channel passes its release gates, Activity stays on each device and automatic clipboard sharing is paused. Cloud login and disk setup leave Transfer local until the user explicitly enables legacy sharing for that account and project.
- Design: bold, memorable and intentionally unconventional while remaining obvious to use. Do not default to generic forms, dashboard card grids or developer/admin UI simply because they are easy to implement. The executor is expected to invent stronger interaction/composition ideas and test them against usability. Dark/lime is the current identity, not a license to ship basic components. PRODUCT_QUALITY.md defines the acceptance bar.
- Agent (highest feature priority): independent on-device orchestration on Android, direct OpenAI inference via official Sign in with ChatGPT, no PC-hosted Codex, no local LLM or mandatory paid API. General-purpose agent with extensible capability registry and arbitrary task composition within grants; file discovery is one example only. Native background tools, visible opt-in UI control, reusable bounded local scripts, scheduling and full task UI. Virtual display where supported, with evidence and explicit owner approval for exclusions. Complete supported product in next feature release. See AGENT_MODULE.md. Keep the existing Linux Agent work and Linux Mint functionality. The Linux client does not gate the Android Agent release. Existing offline IME dictation remains independent.
- Prefer free infrastructure during personal prototyping. Root is not required for baseline functionality.

## Development approach

Open Source First is a permanent owner requirement: compose complete proven repositories, libraries and cohesive subsystems with thin LinkUp adapters, including upstream tests and notices. Actual reuse is the default; unjustified rewriting is prohibited. Research and validate candidates before integration; a major replacement of suitable code needs an evidence-based, owner-approved exception. See OPEN_SOURCE_FIRST.md. Preserve the native/local-first architecture, security and original product design; do not add dependencies blindly.
Version 0.1.0 was a web prototype. Version 0.2.0 uses installed native shells/agents with a bundled local HTML/CSS/JS UI. This is not a hosted website. Flutter was proposed but not adopted due to toolchain availability. Do not migrate without evaluating preservation of functionality and discussing the decision.

Stable updates use GitHub Releases with a monotonic version code. Android uses the owner-controlled signing key and in-place installation. Linux Mint switches per-user program versions and retains its existing data paths. Release CI uses only synthetic test data and temporary test keys until the owner enables protected release signing.

GitHub is the common source of truth for ChatGPT and Codex. The repository is intentionally public at the owner's direction; publish code and sanitized project decisions only. Do not copy private chats, personal records or credentials.
