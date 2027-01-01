# Changelog

All notable changes to `deeptutor-pro` are documented in this file.

## [0.5.0] - 2027-01-01

Day-0 alignment with upstream `HKUDS/DeepTutor` `v1.8.0` (2026-12-29) and key community requests (`#4061`, `#3600`, `#3395`).

### Added
- **Reusable LLM Provider Connection Pool (`#4061`)**: Added institution-scoped `dt_provider_connection` management (`/api/providers`) with explicit `baseUrl` configuration and CN/global presets (`SiliconFlow .cn / .com`, `DeepSeek`, `Alibaba DashScope CN / Intl`, `OpenAI`, and custom OpenAI-compatible gateways), masked API key handling, unique default switching per purpose, live `/models` connectivity verification with latency reporting, runtime reuse inside `SpringAiSocraticEngine`, and the Instructor Console management card (`ProviderPoolCard.vue`).
- **Shared Context Budget & On-Demand Session Compaction (`v1.8.0`)**: Added `dt_tutor_session_compaction`, `SessionContextBudgeter`, and endpoints `GET /api/tutor/context-status` and `POST /api/tutor/compact`. Preserves system prompt budget, structured study progress summaries (with cited PDF page references), and the latest N full turns while tracking tokens before/after/saved, surfaced via the compact context budget bar in `StudentWorkspace.vue`.
- **Multiple-Select Quiz Questions (`multiple_select`, `#3600`)**: Extended quiz entities, generator, grader (`QuizGrader`), APIs, and `QuizPanel.vue` to support `multiple_select` alongside `single_choice` with full-credit, configurable partial-credit (no wrong options selected), and zero-credit-on-wrong-choice scoring rules, plus SM-2 spaced repetition review support for missed multi-select cards.
- **Per-Document Incremental Chunk/Vector Index Cleanup (`#3395`)**: Added `dt_courseware_chunk_index` with pure Apache-2.0 deterministic chunk fingerprinting and 32-dim L2-normalized feature vectors (`LocalChunkIndexer`), `GET /api/courseware/index-stats`, and `DELETE /api/courseware/{coursewareId}` to remove only the target document's index records, BBoxes, class bindings, dependent quizzes, and PDF file without rebuilding the rest of the institution index.

### Changed
- Aligned `DeepTutorEngineAdapter` comments, environment notes, and documentation with `HKUDS/DeepTutor` `v1.8.0`.
- Added Flyway migration `V4__v0_5_provider_compaction_multiselect.sql` (compatible with both MySQL 8.4 and H2 MySQL mode).
- Shared `ProviderPresets.resolveOpenAiEndpoint` across provider checks, chat completions, and `OpenAiCompatibleSpeechProvider`.

## [0.4.1] - 2026-12-24
- Added zero-dependency `standalone-demo` profile with embedded H2 (MySQL mode), Redis-free quota counter, and auto-seeded sample textbook PDF.
- Aligned compatibility documentation with `HKUDS/DeepTutor` `v1.7.7`.

## [0.4.0] - 2026-12-18
- Added native JDK 25 WebSocket bridge speaking `HKUDS/DeepTutor` v1.7.x Turn Protocol v2.0 (`/ws`) with live `/health/ready` and `/api/system/runtime` probes.
- Added UTF-8 BOM / RFC-4180 CSV batch roster onboarding with guardian linking and role-overwrite protection.

## [0.3.0] - 2026-12-17
- Added PDF-grounded classroom quizzes, original-page BBox mistake jumps, and SM-2 spaced repetition review cards under `MinorSafetyGuard`.

## [0.2.0] - 2026-12-17
- Added server-side 16kHz PCM binary streaming over `/ws/voice`, sustained-speech acoustic barge-in gate, and pluggable OpenAI-compatible ASR/TTS providers.
