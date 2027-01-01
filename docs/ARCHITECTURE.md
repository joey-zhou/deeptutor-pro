# Architecture Design — `deeptutor-pro`

## 1. Design Goals

`deeptutor-pro` provides an institutional multi-tenant Java 25 server layer around [`HKUDS/DeepTutor`](https://github.com/HKUDS/DeepTutor), enabling schools, training organizations, and learning teams to deploy personalized AI tutoring with strict academic governance, real-time full-duplex voice interaction, minor safety controls, and mobile ecosystem extensibility.

Core architectural decisions:
1. **Strict 4-Tier Academic Isolation**: Replace single-node flat user directories with relational MySQL 8.4 multi-tenant modeling (`institution -> classroom -> instructor -> student / guardian`) enforced at every query and API boundary.
2. **Loosely Coupled Reasoning Bridge**: Communicate with upstream `HKUDS/DeepTutor` Python services via a versioned `DeepTutorEngineAdapter` (HTTP/SSE), with a clean Spring AI 2.1 fallback path for direct Socratic Q&A so upstream releases never break institutional operations.
3. **100% Apache-2.0 / MIT Document Licensing**: Initial PDF parsing, text extraction, and bounding-box coordinate indexing rely exclusively on **Apache PDFBox** and deterministic structural heuristics—avoiding copyleft/AGPL model dependencies.
4. **Full-Duplex Interruptible Voice State Machine**: Upgrade half-duplex STT/TTS interactions into a streaming WebRTC pipeline supporting acoustic turn detection, low-latency barge-in cancellation, backchannel tolerance, and synchronized UI citation highlights.
5. **100% Self-Contained Build**: All backend and frontend modules reside cleanly within this repository using standard public Maven Central and npm dependencies—enabling one-step `mvn package` and `docker compose up -d` right after `git clone`.

---

## 2. Layered Module Topology

| Layer | Package / Directory | Responsibilities |
| :--- | :--- | :--- |
| **Academic & RBAC** | `io.github.joeyzhou.deeptutor.academic` | 4-tier hierarchy (`INSTITUTION_ADMIN`, `INSTRUCTOR`, `STUDENT`, `GUARDIAN`), class enrollment via QR/invite codes, guardian-student bindings |
| **Courseware & PDF BBox** | `io.github.joeyzhou.deeptutor.courseware` | Instructor textbook/worksheet upload, Apache PDFBox page/coordinate extraction, class-wide courseware publishing, citation BBox resolution |
| **Minor Safety & Quotas** | `io.github.joeyzhou.deeptutor.safety` | Audience policy enforcement (`AUDIENCE_CHILD`), daily minutes/turns quotas in Redis, curfew schedules, optional in-JVM CPU ONNX content filter |
| **Full-Duplex Voice** | `io.github.joeyzhou.deeptutor.voice` | WebRTC / WebSocket streaming audio sessions, VAD/turn-taking hooks, barge-in TTS queue flushing, accurate played-audio truncation for context alignment |
| **Provider Pool** | `io.github.joeyzhou.deeptutor.provider` | Institution-scoped reusable LLM/ASR/TTS connections with explicit `baseUrl`, CN/global presets, masked API keys, and `/models` connectivity checks |
| **Engine Bridge** | `io.github.joeyzhou.deeptutor.engine` | Versioned WS/HTTP adapter to upstream `HKUDS/DeepTutor` (`v1.7.x / v1.8.0`), shared context budget & on-demand session compaction, and native Spring AI 2.1 Socratic mode |
| **Analytics & Billing** | `io.github.joeyzhou.deeptutor.analytics` | Class knowledge-gap aggregation, weak-topic radar metrics, guardian weekly digest generation, per-institution token/voice usage ledger & pluggable order hooks |
| **Frontend Workspace** | `web/` | Vue 3.5 + TypeScript 5.9 + Ant Design Vue 4.2 + PDF.js split-screen tutoring workspace and institutional admin console |

---

## 3. Full-Duplex Voice + PDF Highlight Synchronization Flow

1. **Session Guard**: Before establishing a study session, `safety` verifies the student's remaining daily quota and curfew window.
2. **Streaming Speech Ingress**: Audio streams over WebRTC/WebSocket into `voice`. Acoustic endpointing and backchannel filtering distinguish genuine interruptions ("Wait, why did step 2 drop the minus sign?") from passive affirmations ("uh-huh").
3. **Instant Barge-In & Context Alignment**: On genuine interruption, `voice` immediately flushes pending TTS audio frames and records exact `played_ms` timestamps so the tutoring context reflects only what the student actually heard.
4. **Grounded Tutoring & Citation Events**: `engine` resolves relevant courseware sections (via DeepTutor or native Spring AI) and emits structured SSE/WebSocket events carrying both streamed spoken text and `{ documentId, page, bbox }` citation coordinates.
5. **Dual-Surface Delivery**: Audio plays back with sub-1.5s first-response target while `web/` smoothly scrolls the PDF pane to the cited page and renders bounding-box highlights.
6. **Mastery Aggregation**: Session takeaways and missed concepts update the student profile and roll up asynchronously into the instructor's class gap radar.

---

## 4. Storage & Deployment Topology

- **MySQL 8.4**: Institutions, classes, user roles, guardian links, courseware metadata, coordinate indices, mastery rollups, and usage/quota ledgers (managed via Flyway).
- **Redis 7.4**: Real-time daily study-time counters, curfew locks, active voice session routing, and short-lived class invite codes.
- **Object / Volume Storage**: Uploaded textbooks, worksheets, and rendered page assets stored cleanly per institution namespace (`./data/courseware/<institution_id>/`).
