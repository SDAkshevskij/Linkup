# Roadmap

TASKS.md is the source of priority and acceptance criteria.

1. P0-A restores local Activity collection and verifies actual OS events on Android and X11. P0-B contains legacy plaintext exposure. P0-C diagnoses Android Supabase connectivity and validates it on a physical device with disposable credentials.
2. P1 starts with the [S1–S5 secure channel plan](SECURITY_ROADMAP.md) after v0.2.2 stabilization. The separate local HeliBoard keyboard and offline dictation can proceed independently.
3. P2 covers automatic clipboard and background synchronization after their security gates, and the larger Activity presentation redesign.
4. The Android mobile fixes and signed-upgrade workflow are already merged. Maintain their regression coverage. v0.2.1 is published. Further production publication requires owner approval and the applicable security gates.

## Next feature release — owner override
P0-AGENT is the highest new feature priority. Finish pending v0.2.2 stabilization separately; start complete independent LinkUp Agent (proposed v0.3.0) per AGENT_MODULE.md. Android and Linux connect directly to OpenAI with official Sign in with ChatGPT and implement their own local tool loop; no PC-hosted Codex or local LLM. Ship a universal task-general agent, not a file finder: generic orchestration and extensible multi-family capabilities, complete supported background tools, UI automation, script runtime/library/scheduling, task UI and encrypted cross-device capabilities, not a demo. S1–S5 are mandatory for cross-device traffic, not a prerequisite for local direct inference. Virtual display implementation where technically supported; otherwise explicit owner-approved exclusion. Defer lower-priority keyboard/UX work. No automatic publication.
