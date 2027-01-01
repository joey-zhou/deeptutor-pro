<div align="center">

# deeptutor-pro

**面向 [`HKUDS/DeepTutor`](https://github.com/HKUDS/DeepTutor) 的机构多租户 Java 服务端：四层教务体系、1.2s 全双工可打断语音私教、未成年防沉迷与微信小程序扩展底座**

[English](./README.md) | [简体中文](./README_CN.md) | [架构设计](./docs/ARCHITECTURE.md)

[![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](./LICENSE)
[![CI](https://github.com/joey-zhou/deeptutor-pro/actions/workflows/ci.yml/badge.svg)](https://github.com/joey-zhou/deeptutor-pro/actions/workflows/ci.yml)
[![Java](https://img.shields.io/badge/Java-25-orange.svg)](https://openjdk.org/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.2-6DB33F.svg)](https://spring.io/projects/spring-boot)
[![Spring AI](https://img.shields.io/badge/Spring%20AI-2.1-6DB33F.svg)](https://spring.io/projects/spring-ai)
[![Vue](https://img.shields.io/badge/Vue-3.5-4FC08D.svg)](https://vuejs.org/)
[![Status](https://img.shields.io/badge/Status-v0.5.0%20已发布-brightgreen.svg)](#路线图)

<br />

![deeptutor-pro 15 秒功能演示](./docs/assets/demo.gif)

</div>

---

## 为什么需要 `deeptutor-pro`？

[`HKUDS/DeepTutor`](https://github.com/HKUDS/DeepTutor)（v1.7.x / v1.8.0）是非常优秀的 Agent-Native 个性化学习平台，具备多工作区学习流、三层可检视学习记忆图谱、可选基础多用户目录隔离（`auth.enabled=true` 与 `data/users/<uid>/`）以及可插拔基础 STT/TTS 语音输入输出能力。

但当**学校、教培机构、职业考证团队与企业内训部门**希望将其规模化落地给成百上千名学员使用时，会遇到五个显著的工程与教务断层：

| 维度 | 上游 `HKUDS/DeepTutor` (v1.8.0) | `deeptutor-pro`（机构级服务端） |
| :--- | :--- | :--- |
| **组织与教务层级** | 个人学习空间或扁平目录隔离（`data/users/<uid>/`） | **四层教务体系**：`机构 -> 班级 -> 讲师 -> 学员 / 家长`，基于 **MySQL 8.4 + Redis 7.4** 高并发强隔离 |
| **教材分发与班级学情** | 学员各自维护个人笔记与学习图谱 | 讲师统一上传教材/题库**一键下发全班**、全班薄弱知识点热力雷达、纯 Apache-2.0 `PDFBox` **原页 BBox 高亮讲题** |
| **实时语音私教交互** | 可插拔半双工 STT/TTS 语音 I/O 与异步解说课 | **~1.2s 全双工可随时打断实时语音私教**（WebRTC + 声学判停 + 附和词放行 + 随时插话追问），并与右侧 PDF 题目高亮实时联动 |
| **未成年保护与合规** | 通用学习工作区 | 内置**未成年人保护闸门**（纯 CPU ONNX 内容安全过滤、每日学习时长配额、夜间宵禁与家长学情周报） |
| **移动端与教务计费** | 桌面端 / Web 端（Next.js + Electron/AppImage） | 原生预留**微信小程序 API**、扫码进班、课时/额度账本与可插拔支付回调接口 |

> **架构原则与声明**：`deeptutor-pro` 是面向 [`HKUDS/DeepTutor`](https://github.com/HKUDS/DeepTutor) 的独立社区机构级服务端项目（与 HKUDS 官方无隶属关系）。本项目通过版本化的 `DeepTutorEngineAdapter` 与上游 Python 核心推理引擎保持松耦合，将多租户教务数据、高并发全双工音视频流、安全防沉迷及商业计费能力完整收敛在 Java 25 服务端内。

---

## 总体架构

```mermaid
flowchart LR
    subgraph Clients["多角色终端"]
        Admin["Vue 3.5 机构与讲师后台\n（班级 / 教材分发 / 学情雷达）"]
        Learner["学员网页学习工作区\n（分屏 PDF 高亮 + 全双工语音私教）"]
        MiniApp["微信小程序 / 家长端\n（扫码进班 / 学情周报 / 课时订阅）"]
    end

    subgraph Server["deeptutor-pro (Java 25 + Spring Boot 4.2 + Spring AI 2.1)"]
        Academic["四层教务 RBAC 与课时账本\n（机构 / 班级 / 讲师 / 学员 / 家长）"]
        Safety["未成年保护与内容安全闸门\n（日配额 / 宵禁 / 本地 ONNX 审核）"]
        Doc["纯 Apache-2.0 PDF 坐标引擎\n（Apache PDFBox + 章节坐标索引）"]
        Voice["全双工实时语音管线\n（WebRTC / AEC / 判停 / 随时打断）"]
        Bridge["上游引擎适配层\n（HTTP/SSE 桥接 + Spring AI 兜底）"]
        Store["MySQL 8.4 + Redis 7.4\n（教务数据 / 学情聚合 / 用量账本）"]
    end

    subgraph Upstream["可插拔推理内核"]
        DT["HKUDS/DeepTutor Python 引擎\n（多 Agent 推理环 + 三层记忆）"]
        LLM["原生 Spring AI 模型直连\n（启发式追问 / 降级兜底）"]
    end

    Admin & Learner & MiniApp --> Academic
    Academic --> Safety --> Voice & Doc
    Voice & Doc --> Bridge
    Bridge --> DT & LLM
    Academic & Safety & Doc --> Store
```

详细租户表结构、全双工语音状态机及纯 Apache-2.0 文档解析边界请参阅 [docs/ARCHITECTURE.md](./docs/ARCHITECTURE.md)。

---

## 核心特性

- **四层教务 RBAC 与班级管理**
  - 严格隔离 `机构管理员 / 讲师 / 学员 / 家长` 权限，支持大班课并发访问与讲师一键下发标准化教材、讲义和测验题库。
  - 自动聚合班级错题分布与薄弱知识点热力图，帮助讲师精准定位教学盲区。
- **全双工可打断苏格拉底式语音私教**
  - 基于 WebRTC 打造低时延实时语音交互，支持自然声学判停、随时插话打断与“嗯嗯”附和词放行，告别传统朗读式问答等待。
  - 支持“边讲边标”：语音讲到某道例题或段落时，右侧 PDF 预览画布同步翻页并高亮标注对应原文区域。
- **未成年安全护栏与家长闭环**
  - 内置面向未成年学员的内容准入与输出过滤（可选纯 CPU ONNX 模型）、每日时长与提问额度上限、夜间宵禁控制，以及家长端周度学情摘要。
- **微信生态与计费账本扩展**
  - 提供面向微信小程序的标准化 REST/SSE 接口，支持扫码入班、机构级 Token/语音分钟数精算账本与可插拔课时包订阅回调。

---

## 快速开始

### 单容器 10 秒零依赖体验（免装 MySQL / Redis）

启用 `standalone-demo` Profile（内嵌 H2 内存库 + 内存配额账本 + 自动内置演示教材），一行命令立即体验三栏 PDF 原页高亮与语音私教演示：

```bash
docker run -p 8080:8080 -e SPRING_PROFILES_ACTIVE=standalone-demo ghcr.io/joey-zhou/deeptutor-pro:latest
```

启动后访问 `http://localhost:8080`，一键切换任意演示角色（机构编码 `demo-academy`，密码 `demo1234`），在学员工作区试问 `"How do I find the parabola vertex and axis of symmetry?"` 即可直跳教材第 2 页并高亮对应公式区域。

### 完整部署（Docker Compose）

> **说明**：全仓依赖均来自公开 Maven Central 与 npm 仓库，单仓 100% 独立自包含、`git clone` 后即可一键构建运行。首次启动会自动注入演示机构与四层教务角色（机构编码 `demo-academy`，密码 `demo1234`）。

```bash
# 1. 克隆仓库并准备环境变量
git clone https://github.com/joey-zhou/deeptutor-pro.git
cd deeptutor-pro
cp .env.example .env
# 可按需在 .env 中填写 SPRING_AI_OPENAI_API_KEY（不填外部 Key 也能零依赖开箱体验）

# 2A. 极速启动：直接拉取公开 GHCR 镜像（免本地编译，约 10 秒拉起）
docker compose -f docker-compose.ghcr.yml up -d

# 2B. 或本地源码构建启动（MySQL 8.4 + Redis 7.4 + deeptutor-pro，监听 8080 端口）
docker compose up -d --build

# 2C. 可选：与上游 HKUDS/DeepTutor（ghcr.io/hkuds/deeptutor:latest）双容器联调启动
docker compose -f docker-compose.ghcr.yml -f docker-compose.upstream.yml up -d
```

启动后打开 `http://localhost:8080`，一键切换演示角色体验全链路：
- **讲师教务台**：上传 PDF 教材（纯 Apache-2.0 `PDFBox` 提取页/段落坐标）、一键下发班级、查看全班薄弱知识点热力雷达、配置未成年日配额与夜间休息时段。
- **学员三栏分屏工作区**：左栏回看学习记录，中栏支持文字提问与全双工可打断语音私教（`/ws/voice` 随时打断冲刷、附和词放行、`played_ms` 上下文对齐），右栏 PDF.js 同步翻页高亮教材原文出处。
- **家长周报预览页**：仅可查看已绑定学员近 7 日学习趋势、薄弱知识点与夜间守护状态，支持打印简报。

### 本地开发环境要求

- **JDK 25**（推荐 Eclipse Temurin 25）
- **Maven 3.9+**
- **Node.js 22+** 与 **pnpm 9+**（用于 `web/` 前端工作区）
- **Docker**（用于 MySQL 8.4、Redis 7.4 及可选上游 `HKUDS/DeepTutor` 容器）

---

## 路线图

- [x] **机构多租户与教务底座**：MySQL 四层教务库表、机构/班级/讲师/学员/家长 RBAC、纯 Apache-2.0 `PDFBox` 坐标索引、用量账本与松耦合 DeepTutor 桥接层 + 原生 Spring AI 2.1 苏格拉底引擎。
- [x] **全双工语音私教、原页高亮与防沉迷**：WebSocket 全双工可打断语音管线（打断冲刷、`played_ms` 上下文截断、附和词放行、可选纯 CPU ONNX 判停与安全分类挂载点）、三栏分屏 PDF 高亮工作区、全班薄弱知识点热力雷达与家长 7 日学情周报。
- [x] **微信生态与商业化扩展底座**：uni-app Vue 3 微信小程序参考端（`miniapp/`）、微信扫码进班、手机端作业答疑（未成年防沉迷零绕过）、可插拔课时包与 HMAC 防重放幂等微信支付回调、以及 5 类教学错因自动归类。
- [x] **服务端真·全双工音频流与可插拔云端 ASR/TTS（`v0.2`）**：`/ws/voice` 16kHz PCM 二进制实时上行、讲解期连续人声声学自动打断、带预录与上限保护的 WAV 缓冲、可插拔 OpenAI 兼容云端语音网关（兼容 OpenAI、阿里百炼、本地 Whisper/Kokoro 等）及前端 `AudioContext` 硬件级秒停播报（未配 Key 自动回退浏览器语音）。
- [x] **教材随堂测验与 SM-2 错题复练闭环（`v0.3`）**：讲师基于已上传 PDF 一键生成绑定原页 BBox 坐标的随堂小测，学员分屏作答并一键跳回教材原文高亮区，错题自动反哺班级热力雷达、5 类错因诊断与 SM-2 间隔重复复习卡片（全程强制走未成年防沉迷闸门）。
- [x] **上游 DeepTutor v1.7.x 真实协议桥接与 CSV 批量花名册导入（`v0.4`）**：使用 JDK 25 原生 WebSocket 对接上游 `HKUDS/DeepTutor` v1.7.x Turn Protocol v2.0（`/ws`）并在讲师台实时探测 `/health/ready` 与 `/api/system/runtime`；新增中英双语表头 / UTF-8 BOM CSV 批量导入，一次完成学员建档、入班与家长自动绑定（防跨机构及防覆写非学员角色）。
- [x] **零依赖 `standalone-demo` 单容器体验模式（`v0.4.1`）**：新增内嵌 H2（MySQL 兼容模式）+ 免 Redis 内存配额 + 内置双页示例教材 PDF，一行 `docker run` 即可 10 秒体验三栏 PDF 高亮与语音演示，并同步对齐上游 `HKUDS/DeepTutor` `v1.7.7` 兼容性。
- [x] **适配 DeepTutor `v1.8.0`：可复用 Provider 连接池、按需会话压缩、多选题与增量索引清理（`v0.5.0`）**：
  - 机构级可复用 LLM Provider 连接池，支持显式 `baseUrl` 与国内/国际端点预设（`SiliconFlow .cn / .com`、`DeepSeek`、阿里云百炼国内/国际、`OpenAI`、自定义网关），内置 Key 脱敏与连通性测试卡片（直击 `#4061`）。
  - 共享上下文 Token 预算追踪与按需会话压缩：保留系统指令预算、结构化学习进度摘要（含引用页码）与最近 N 轮完整对话，记录节省 Token 统计（对齐 `v1.8.0`）。
  - 随堂测验新增多选题 `multiple_select`（全对满分 / 漏选无错选部分得分 / 含错选判零分），支持前端多选作答与 SM-2 错题复练（对接 `#3600`）。
  - 单文档分片/向量索引记录（`LocalChunkIndexer`）与精准增量删除清理，删除单份教材不影响同机构其他教材索引、无需全库重建（直击 `#3395`）。
- [ ] **后续规划（`v0.6`）**：原生 WebRTC 媒体传输通道、跨机构 OIDC/SSO 单点登录，以及可选轻量教学专精 ONNX 权重支持。

---

## 参与贡献

欢迎提交 Issue 与 Pull Request。请确保所有引入的文档解析库与本地推理模型权重严格遵守 **Apache-2.0 / MIT** 商用友好许可。

## 开源许可

本项目采用 [Apache License 2.0](./LICENSE) 开源许可协议。Copyright 2026 JoeyZhou.
