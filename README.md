<div align="center">

# deeptutor-pro

**Multi-Tenant Institutional Java Server, 4-Tier Academic Management, Minor Protection, WeChat Mini Program Extensions & Full-Duplex Interruptible Voice Tutoring for [`HKUDS/DeepTutor`](https://github.com/HKUDS/DeepTutor)**

[English](./README.md) | [简体中文](./README_CN.md) | [Architecture](./docs/ARCHITECTURE.md)

[![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](./LICENSE)
[![CI](https://github.com/joey-zhou/deeptutor-pro/actions/workflows/ci.yml/badge.svg)](https://github.com/joey-zhou/deeptutor-pro/actions/workflows/ci.yml)
[![Java](https://img.shields.io/badge/Java-25-orange.svg)](https://openjdk.org/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.2-6DB33F.svg)](https://spring.io/projects/spring-boot)
[![Spring AI](https://img.shields.io/badge/Spring%20AI-2.1-6DB33F.svg)](https://spring.io/projects/spring-ai)
[![Vue](https://img.shields.io/badge/Vue-3.5-4FC08D.svg)](https://vuejs.org/)
[![Status](https://img.shields.io/badge/Status-v0.5.0%20Released-brightgreen.svg)](#roadmap)

<br />

![deeptutor-pro 15s product walkthrough](./docs/assets/demo.gif)

</div>

---

## Why `deeptutor-pro`?

[`HKUDS/DeepTutor`](https://github.com/HKUDS/DeepTutor) (v1.7.x / v1.8.0) is an outstanding agent-native personalized learning platform featuring multi-workspace study flows, 3-tier inspectable learner memory graphs, optional directory-based multi-user isolation (`auth.enabled=true` via `data/users/<uid>/`), and pluggable STT/TTS voice I/O.

While DeepTutor excels for individual learners and small self-hosted groups, **schools, training institutions, exam-prep teams, and corporate L&D departments** face distinct production gaps when operating at scale:

| Dimension | Upstream `HKUDS/DeepTutor` (v1.8.0) | `deeptutor-pro` (Institutional Server) |
| :--- | :--- | :--- |
| **Organization Hierarchy** | Individual workspace or flat `data/users/<uid>/` directory isolation | **4-tier academic hierarchy**: `Institution -> Class -> Instructor -> Student / Guardian` backed by **MySQL 8.4 + Redis 7.4** |
| **Courseware & Analytics** | Per-user personal notebooks and memory graphs | Instructor-managed **central textbook/exam distribution**, class-wide knowledge gap radar, and **PDF original-page BBox highlight** (pure Apache-2.0 `PDFBox`) |
| **Voice Tutoring Experience** | Pluggable half-duplex STT/TTS audio I/O & narrated lessons | **~1.2s full-duplex interruptible voice tutoring** (WebRTC + acoustic turn-taking + barge-in + backchannel tolerance) synchronized with on-screen problem highlighting |
| **Minor Safety & Quotas** | General-purpose workspace | Built-in **minor audience guard** (local CPU ONNX content filter, daily study-time quotas, late-night curfew policies, and guardian weekly digests) |
| **Mobile & Billing Integration** | Desktop/Web workspace (Next.js + Electron/AppImage) | Ready-to-integrate **WeChat Mini Program APIs**, class QR enrollment, seat/hour quota ledger, and pluggable payment callbacks |

> **Design Principle & Notice**: `deeptutor-pro` is an independent community institutional server built for [`HKUDS/DeepTutor`](https://github.com/HKUDS/DeepTutor) (not affiliated with HKUDS). It preserves upstream compatibility via a versioned inference adapter (`DeepTutorEngineAdapter`) while owning multi-tenant academic data, real-time full-duplex audio orchestration, safety guardrails, and institutional operations cleanly inside the JVM.

---

## Architecture Overview

```mermaid
flowchart LR
    subgraph Clients["Multi-Role Clients"]
        Admin["Vue 3.5 Institution & Instructor Console\n(Classes / Courseware / Gap Radar)"]
        Learner["Student Web Workspace\n(Split-Screen PDF BBox + Full-Duplex Voice)"]
        MiniApp["WeChat Mini Program / Guardian Portal\n(QR Enrollment / Weekly Digest / Billing)"]
    end

    subgraph Server["deeptutor-pro (Java 25 + Spring Boot 4.2 + Spring AI 2.1)"]
        Academic["4-Tier Academic RBAC & Billing\n(Institution / Class / Instructor / Student)"]
        Safety["Minor Protection & Content Guard\n(Daily Quota / Curfew / Local ONNX Filter)"]
        Doc["Pure Apache-2.0 PDF & BBox Engine\n(Apache PDFBox + Section Coordinate Index)"]
        Voice["Full-Duplex Voice Pipeline\n(WebRTC / AEC / Turn-Taking / Barge-in)"]
        Bridge["Upstream Engine Adapter\n(HTTP/SSE Bridge + Fallback Spring AI)"]
        Store["MySQL 8.4 + Redis 7.4\n(Tenant Data / Analytics / Usage Ledger)"]
    end

    subgraph Upstream["Pluggable Reasoning Core"]
        DT["HKUDS/DeepTutor Python Engine\n(Multi-Agent Loops + 3-Tier Memory)"]
        LLM["Native Spring AI Model Providers\n(Fallback / Direct Socratic Mode)"]
    end

    Admin & Learner & MiniApp --> Academic
    Academic --> Safety --> Voice & Doc
    Voice & Doc --> Bridge
    Bridge --> DT & LLM
    Academic & Safety & Doc --> Store
```

See [docs/ARCHITECTURE.md](./docs/ARCHITECTURE.md) for tenant schema boundaries, full-duplex voice state machine design, and pure Apache-2.0 document indexing details.

---

## Key Features

- **4-Tier Institutional RBAC & Class Operations**
  - Clean separation across `Institution Admin`, `Instructor`, `Student`, and `Guardian` views with MySQL-backed tenant isolation.
  - One-click distribution of class PDFs, syllabus trees, and practice banks to hundreds of enrolled students, plus class-level mastery heatmaps.
- **Full-Duplex Interruptible Socratic Voice Tutoring**
  - Low-latency WebRTC audio pipeline with acoustic turn-taking, mid-sentence barge-in, and backchannel tolerance—upgrading half-duplex readouts into natural conversational tutoring.
  - Synchronized PDF viewer highlighting: as the tutor explains step 2 of a proof or reading passage, the student's PDF canvas jumps to and highlights the exact region.
- **Minor Safety, Anti-Addiction & Guardian Loop**
  - Audience-aware content filtering (optional pure-CPU ONNX safety classifier), configurable daily study caps, curfew enforcement, and structured weekly progress summaries for guardians.
- **Mobile & Commercial Extensibility**
  - Standard REST/SSE APIs tailored for WeChat Mini Programs (QR class join, study streak, quota packages) alongside per-institution token/minute cost accounting.

---

## Quick Start

### 10-Second Single-Container Demo (No MySQL / Redis Required)

Try the 3-column PDF highlight workspace, full-duplex voice demo, and minor safety guard immediately using embedded H2, an in-memory quota ledger, and a built-in sample textbook:

```bash
docker run -p 8080:8080 -e SPRING_PROFILES_ACTIVE=standalone-demo ghcr.io/joey-zhou/deeptutor-pro:latest
```

Open `http://localhost:8080`, click any seeded demo role (`demo-academy`, password `demo1234`), and try asking `"How do I find the parabola vertex and axis of symmetry?"` to jump straight to page 2 with bounding-box highlighting.

### Production / Full Stack (Docker Compose)

> **Note**: All backend and frontend dependencies are resolved directly from public Maven Central / npmjs registries—100% self-contained and ready to build and run right after `git clone`. Demo roles (instructor, adult/minor student, guardian, institution admin) are seeded automatically on first boot.

```bash
# 1. Clone the repository and prepare env
git clone https://github.com/joey-zhou/deeptutor-pro.git
cd deeptutor-pro
cp .env.example .env
# Optionally set SPRING_AI_OPENAI_API_KEY in .env (works out of the box even without an external key)

# 2A. Fastest: start with prebuilt GHCR image (no local Java/Node build required)
docker compose -f docker-compose.ghcr.yml up -d

# 2B. Or build from source locally (MySQL 8.4 + Redis 7.4 + deeptutor-pro on port 8080)
docker compose up -d --build

# 2C. Optional: run alongside upstream HKUDS/DeepTutor (ghcr.io/hkuds/deeptutor:latest)
docker compose -f docker-compose.ghcr.yml -f docker-compose.upstream.yml up -d
```

Open `http://localhost:8080` and pick any seeded demo role (`demo-academy`, password `demo1234`) to try:
- **Instructor Console**: upload a PDF textbook (pure Apache-2.0 `PDFBox` coordinate extraction), publish to a class, inspect the class knowledge-gap radar, and adjust minor quota/curfew policies.
- **Student 3-Column Workspace**: ask questions via text or full-duplex interruptible voice (`/ws/voice` with barge-in flushing & backchannel tolerance) while the right-hand PDF.js viewer flips and highlights the exact cited passage.
- **Guardian Weekly Report**: view 7-day learning trends, weak topics, and minor rest-window status for bound students only.

### Local Development Requirements

- **JDK 25** (e.g., Eclipse Temurin 25)
- **Maven 3.9+**
- **Node.js 22+** & **pnpm 9+** (for `web/`)
- **Docker** (for MySQL 8.4, Redis 7.4, and optional upstream `HKUDS/DeepTutor` container)

---

## Roadmap

- [x] **Core Institutional Foundation**: Multi-tenant MySQL schema, 4-tier RBAC (`Institution / Class / Instructor / Student / Guardian`), pure Apache-2.0 `PDFBox` coordinate indexing, usage ledger, and loosely coupled DeepTutor HTTP bridge + native Spring AI 2.1 Socratic engine.
- [x] **Full-Duplex Voice Tutoring, BBox Sync & Minor Guard**: WebSocket full-duplex interruptible voice pipeline (barge-in queue flush, `played_ms` context truncation, backchannel tolerance, optional CPU ONNX turn/safety hooks), 3-column PDF highlight workspace, class knowledge-gap radar, and guardian 7-day digest.
- [x] **Mobile Ecosystem & Commercial Billing Hooks**: WeChat Mini Program reference client (`miniapp/`, uni-app Vue 3), QR class enrollment, mobile homework Q&A under minor guard, pluggable quota packages with HMAC-verified idempotent WeChat Pay callbacks, and pedagogical error-cause auto-diagnosis.
- [x] **Server-Side Binary PCM & Pluggable Cloud ASR/TTS (`v0.2`)**: Real 16kHz PCM binary streaming over `/ws/voice`, sustained-speech acoustic barge-in gate, bounded pre-roll WAV buffering, pluggable OpenAI-compatible ASR/TTS provider (`Whisper` / `TTS` / DashScope / local compatible gateways) with browser `AudioContext` instant-cut playback and zero-config browser fallback.
- [x] **PDF-Grounded Class Quizzes & SM-2 Spaced Repetition (`v0.3`)**: One-click textbook-to-quiz generation pinned to exact `PDFBox` page & BBox coordinates, student side-by-side quiz & wrong-answer passage jump, automatic classroom radar & error-diagnosis feedback, and SM-2 spaced repetition review cards under `MinorSafetyGuard`.
- [x] **Upstream DeepTutor v1.7.x Protocol v2.0 Bridge & Batch CSV Roster Onboarding (`v0.4`)**: Native JDK 25 WebSocket client speaking `HKUDS/DeepTutor` v1.7.x Turn Protocol v2.0 (`/ws` `start_turn` + live `/health/ready` & `/api/system/runtime` probe in Instructor Console), plus UTF-8 BOM / RFC-4180 CSV batch onboarding (students + classroom enrollment + guardian auto-linking with role-overwrite protection).
- [x] **Zero-Dependency `standalone-demo` Profile (`v0.4.1`)**: Embedded H2 (MySQL mode), Redis-free in-memory quota enforcement, and auto-seeded sample textbook PDF for 10-second single-container demos, alongside `HKUDS/DeepTutor` `v1.7.7` compatibility alignment.
- [x] **DeepTutor `v1.8.0` Alignment, Provider Pool, Session Compaction, Multi-Select Quizzes & Incremental Index Cleanup (`v0.5.0`)**:
  - Reusable institution-scoped LLM Provider Connection pool with explicit `baseUrl` and CN/global presets (`SiliconFlow .cn / .com`, `DeepSeek`, `DashScope`, `OpenAI`, custom gateways) plus live `/models` connectivity checks (`#4061`).
  - Shared context Token budget tracker and on-demand session compaction preserving system instructions, structured learning summaries, and the latest N turns with token-saving stats (`v1.8.0`).
  - `multiple_select` quiz generation/grading (full, partial without wrong picks, and strict zero-on-wrong rules) with interactive multi-select UI and SM-2 review cards (`#3600`).
  - Per-document chunk/vector index tracking (`LocalChunkIndexer`) and incremental single-document deletion without full-index rebuilds (`#3395`).
- [ ] **Upcoming (`v0.6`)**: Native WebRTC media transport option, multi-institution OIDC/SSO federation, and optional lightweight pedagogical ONNX model weights.

---

## Contributing

Issues and pull requests are welcome. Please keep all bundled document-parsing and local ML dependencies strictly **Apache-2.0 / MIT** compatible.

## License

Licensed under the [Apache License 2.0](./LICENSE). Copyright 2026 JoeyZhou.
