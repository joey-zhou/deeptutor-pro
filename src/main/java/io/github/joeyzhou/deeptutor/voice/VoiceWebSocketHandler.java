package io.github.joeyzhou.deeptutor.voice;

import cn.dev33.satoken.stp.StpUtil;
import io.github.joeyzhou.deeptutor.academic.AcademicAccessGuard;
import io.github.joeyzhou.deeptutor.academic.AuthUser;
import io.github.joeyzhou.deeptutor.common.BizException;
import io.github.joeyzhou.deeptutor.common.DeepTutorProperties;
import io.github.joeyzhou.deeptutor.engine.TutorService;
import io.github.joeyzhou.deeptutor.safety.MinorSafetyGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.AbstractWebSocketHandler;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 全双工语音私教 WebSocket 处理器（/ws/voice）：
 * 支持 JSON 信令与 16kHz PCM 二进制帧并发收发，所有推理与分片下发在 JDK 25 虚拟线程执行。
 */
@Component
public class VoiceWebSocketHandler extends AbstractWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(VoiceWebSocketHandler.class);

    private final AcademicAccessGuard accessGuard;
    private final MinorSafetyGuard minorSafetyGuard;
    private final TutorService tutorService;
    private final AcousticEndpointDetector endpointDetector;
    private final SpeechProvider speechProvider;
    private final DeepTutorProperties properties;
    private final ObjectMapper objectMapper;
    private final ConcurrentHashMap<String, SessionBundle> sessions = new ConcurrentHashMap<>();

    public VoiceWebSocketHandler(
            AcademicAccessGuard accessGuard,
            MinorSafetyGuard minorSafetyGuard,
            TutorService tutorService,
            AcousticEndpointDetector endpointDetector,
            SpeechProvider speechProvider,
            DeepTutorProperties properties,
            ObjectMapper objectMapper) {
        this.accessGuard = accessGuard;
        this.minorSafetyGuard = minorSafetyGuard;
        this.tutorService = tutorService;
        this.endpointDetector = endpointDetector;
        this.speechProvider = speechProvider;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession ws) throws Exception {
        if (!properties.getVoice().isEnabled()) {
            ws.close(CloseStatus.SERVICE_RESTARTED.withReason("VOICE_DISABLED"));
            return;
        }
        String token = extractToken(ws);
        Object loginId = token == null ? null : StpUtil.getLoginIdByToken(token);
        if (loginId == null) {
            ws.close(CloseStatus.POLICY_VIOLATION.withReason("UNAUTHORIZED"));
            return;
        }
        AuthUser actor;
        try {
            actor = accessGuard.loadUser(Long.parseLong(String.valueOf(loginId)));
        } catch (RuntimeException ex) {
            ws.close(CloseStatus.POLICY_VIOLATION.withReason("ACCOUNT_UNAVAILABLE"));
            return;
        }

        FullDuplexVoiceSession voiceSession = new FullDuplexVoiceSession(
                ws.getId(), actor, properties.getVoice().getCharsPerSecond());
        SessionBundle bundle = new SessionBundle(ws, voiceSession, endpointDetector.newTracker());
        sessions.put(ws.getId(), bundle);

        Map<String, Object> ready = new LinkedHashMap<>();
        ready.put("type", "session_ready");
        ready.put("sessionId", ws.getId());
        ready.put("detectorMode", endpointDetector.getDetectorMode());
        ready.put("asrMode", speechProvider.asrMode());
        ready.put("ttsMode", speechProvider.ttsMode());
        ready.put("ttsVoice", speechProvider.configuredTtsVoice());
        ready.put("pcmSampleRate", PcmAudioCodec.SAMPLE_RATE);
        ready.put("bargeInMinSpeechMs", properties.getVoice().getBargeInMinSpeechMs());
        ready.put("state", voiceSession.getState().name());
        sendJson(bundle, ready);
    }

    @Override
    protected void handleTextMessage(WebSocketSession ws, TextMessage message) {
        SessionBundle bundle = sessions.get(ws.getId());
        if (bundle == null) {
            return;
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(message.getPayload());
        } catch (RuntimeException ex) {
            sendError(bundle, "INVALID_JSON", "语音信令格式无效");
            return;
        }
        String type = root.path("type").asString("");
        switch (type) {
            case "session.start" -> handleSessionStart(bundle, root);
            case "speech.partial" -> handleSpeech(bundle, root, false);
            case "speech.final" -> handleSpeech(bundle, root, true);
            case "barge_in" -> handleForceBargeIn(bundle, root);
            case "playback.progress" -> {
                long genId = root.path("generationId").asLong(0);
                long playedMs = root.path("playedMs").asLong(0);
                bundle.voiceSession.reportPlaybackProgress(genId, playedMs);
            }
            case "playback.done" -> {
                long genId = root.path("generationId").asLong(0);
                bundle.voiceSession.completeSpeaking(genId);
                sendJson(bundle, Map.of("type", "state_change", "state", bundle.voiceSession.getState().name()));
            }
            case "ping" -> sendJson(bundle, Map.of("type", "pong"));
            default -> sendError(bundle, "UNKNOWN_EVENT", "未识别的语音事件: " + type);
        }
    }

    @Override
    protected void handleBinaryMessage(WebSocketSession ws, BinaryMessage message) {
        SessionBundle bundle = sessions.get(ws.getId());
        if (bundle == null) {
            return;
        }
        byte[] pcm = new byte[message.getPayloadLength()];
        message.getPayload().get(pcm);
        // 16kHz * 16-bit mono = 32 bytes/ms
        int durationMs = Math.max(20, pcm.length / PcmAudioCodec.BYTES_PER_MS);
        AcousticEndpointDetector.FrameDecision decision =
                endpointDetector.analyzePcm16(pcm, durationMs, bundle.tracker);

        // 讲解期检测到连续人声达到门限时主动触发声学打断，避免偶发杂音误触
        if (bundle.voiceSession.getState() == VoiceSessionState.SPEAKING
                && decision.speechActive()
                && decision.consecutiveSpeechMs() >= properties.getVoice().getBargeInMinSpeechMs()) {
            FullDuplexVoiceSession.SpeechOutcome bargeOutcome = bundle.voiceSession.forceBargeIn(null);
            if (bargeOutcome.action() == FullDuplexVoiceSession.SpeechAction.BARGE_IN_FLUSH) {
                sendBargeInFlush(bundle, bargeOutcome);
            }
        }

        bundle.pcmBuffer.appendFrame(pcm, decision.speechActive());

        if (decision.turnComplete()) {
            byte[] utterancePcm = bundle.pcmBuffer.drainAndReset();
            long utteranceMs = PcmAudioCodec.durationMs(utterancePcm.length);
            sendJson(bundle, Map.of(
                    "type", "vad_endpoint",
                    "speechActive", false,
                    "turnComplete", true,
                    "rmsEnergy", decision.rmsEnergy(),
                    "utteranceMs", utteranceMs,
                    "detectorMode", decision.detectorMode()
            ));
            if (speechProvider.isAsrAvailable() && utteranceMs >= 200L) {
                dispatchCloudAsr(bundle, utterancePcm, utteranceMs);
            }
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession ws, CloseStatus status) {
        SessionBundle removed = sessions.remove(ws.getId());
        if (removed != null) {
            removed.pcmBuffer.clear();
        }
    }

    private void handleSessionStart(SessionBundle bundle, JsonNode root) {
        long classroomId = root.path("classroomId").asLong(0);
        Long coursewareId = root.hasNonNull("coursewareId") && root.path("coursewareId").asLong(0) > 0
                ? root.path("coursewareId").asLong() : null;
        if (classroomId <= 0) {
            sendError(bundle, "CLASSROOM_REQUIRED", "请先选择班级再开启语音学习");
            return;
        }
        try {
            accessGuard.requireClassroomAccess(bundle.voiceSession.getActor(), classroomId);
            bundle.pcmBuffer.clear();
            bundle.voiceSession.configureContext(classroomId, coursewareId);
            MinorSafetyGuard.SafetyDecision safety = minorSafetyGuard.evaluate(
                    bundle.voiceSession.getActor(), classroomId, null);
            if (!safety.allowed()) {
                sendSafetyBlocked(bundle, safety.reasonCode(), safety.message(), safety);
                return;
            }
            Map<String, Object> ack = new LinkedHashMap<>();
            ack.put("type", "session_configured");
            ack.put("classroomId", classroomId);
            ack.put("coursewareId", coursewareId);
            ack.put("state", bundle.voiceSession.getState().name());
            ack.put("safetyStatus", safety);
            sendJson(bundle, ack);
        } catch (BizException ex) {
            sendError(bundle, ex.getCode(), ex.getMessage());
        }
    }

    private void handleSpeech(SessionBundle bundle, JsonNode root, boolean isFinal) {
        String text = root.path("text").asString("");
        Long playedMs = root.hasNonNull("playedMs") ? root.path("playedMs").asLong() : null;
        processSpeechText(bundle, text, isFinal, playedMs);
    }

    private void processSpeechText(SessionBundle bundle, String text, boolean isFinal, Long playedMs) {
        FullDuplexVoiceSession.SpeechOutcome outcome = bundle.voiceSession.onUserSpeech(text, isFinal, playedMs);

        switch (outcome.action()) {
            case BACKCHANNEL_TOLERATED -> sendJson(bundle, Map.of(
                    "type", "backchannel_ack",
                    "text", text,
                    "generationId", outcome.generationId(),
                    "state", bundle.voiceSession.getState().name()
            ));
            case BARGE_IN_FLUSH -> sendBargeInFlush(bundle, outcome);
            case BARGE_IN_AND_COMMIT -> {
                sendBargeInFlush(bundle, outcome);
                dispatchTutorReply(bundle, outcome.generationId(), text.strip());
            }
            case COMMIT_UTTERANCE -> dispatchTutorReply(bundle, outcome.generationId(), text.strip());
            case PARTIAL_LISTENING -> sendJson(bundle, Map.of(
                    "type", "listening",
                    "text", text,
                    "state", bundle.voiceSession.getState().name()
            ));
            case IGNORED -> {
                // 忽略空白语音片段
            }
        }
    }

    private void dispatchCloudAsr(SessionBundle bundle, byte[] utterancePcm, long utteranceMs) {
        Thread.startVirtualThread(() -> {
            Optional<String> transcript = speechProvider.transcribePcm16(
                    utterancePcm, properties.getVoice().getAsrLanguage());
            if (transcript.isEmpty() || !bundle.ws.isOpen()) {
                return;
            }
            String text = transcript.get();
            sendJson(bundle, Map.of(
                    "type", "asr_transcript",
                    "text", text,
                    "utteranceMs", utteranceMs
            ));
            processSpeechText(bundle, text, true, null);
        });
    }

    private void handleForceBargeIn(SessionBundle bundle, JsonNode root) {
        Long playedMs = root.hasNonNull("playedMs") ? root.path("playedMs").asLong() : null;
        FullDuplexVoiceSession.SpeechOutcome outcome = bundle.voiceSession.forceBargeIn(playedMs);
        if (outcome.action() == FullDuplexVoiceSession.SpeechAction.BARGE_IN_FLUSH) {
            sendBargeInFlush(bundle, outcome);
        }
    }

    private void dispatchTutorReply(SessionBundle bundle, long genId, String utterance) {
        Long classroomId = bundle.voiceSession.getClassroomId();
        Long coursewareId = bundle.voiceSession.getCoursewareId();
        if (classroomId == null) {
            sendError(bundle, "SESSION_NOT_CONFIGURED", "请先初始化班级上下文");
            bundle.voiceSession.resetToListening();
            return;
        }
        long requestStartNanos = System.nanoTime();
        Thread.startVirtualThread(() -> {
            try {
                // 估算本次语音交互计费时长（按文本字数折算，最低计 0.25 分钟）
                BigDecimal voiceMin = BigDecimal.valueOf(Math.max(0.25, utterance.length() / 160.0))
                        .setScale(2, RoundingMode.HALF_UP);
                TutorService.TutorAskResponse response = tutorService.ask(
                        bundle.voiceSession.getActor(), classroomId, coursewareId, utterance, voiceMin);

                if (bundle.voiceSession.currentGenerationId() != genId) {
                    return;
                }
                if (!response.citations().isEmpty()) {
                    sendJson(bundle, Map.of(
                            "type", "citation",
                            "generationId", genId,
                            "citations", response.citations()
                    ));
                }

                List<FullDuplexVoiceSession.TtsSegment> segments =
                        bundle.voiceSession.beginSpeaking(genId, response.answer());
                if (segments.isEmpty()) {
                    return;
                }

                long firstChunkLatencyMs = 0L;
                boolean cloudTts = speechProvider.isTtsAvailable();
                for (FullDuplexVoiceSession.TtsSegment seg : segments) {
                    if (bundle.voiceSession.currentGenerationId() != genId) {
                        return;
                    }
                    Optional<SpeechProvider.SynthesizedAudio> synthesized = cloudTts
                            ? speechProvider.synthesizeSentence(seg.text())
                            : Optional.empty();
                    // 合成耗时期间若已被学员打断，立刻丢弃过期音频分片
                    if (bundle.voiceSession.currentGenerationId() != genId) {
                        return;
                    }
                    if (firstChunkLatencyMs == 0L) {
                        firstChunkLatencyMs = Math.max(1L, (System.nanoTime() - requestStartNanos) / 1_000_000L);
                    }
                    Map<String, Object> chunk = new LinkedHashMap<>();
                    chunk.put("type", "tts_chunk");
                    chunk.put("generationId", genId);
                    chunk.put("seq", seg.seq());
                    chunk.put("text", seg.text());
                    chunk.put("startMs", seg.startMs());
                    chunk.put("endMs", seg.endMs());
                    chunk.put("estimatedMs", seg.estimatedMs());
                    if (synthesized.isPresent()) {
                        SpeechProvider.SynthesizedAudio audio = synthesized.get();
                        chunk.put("audioBase64", Base64.getEncoder().encodeToString(audio.audioBytes()));
                        chunk.put("audioMimeType", audio.mimeType());
                    }
                    sendJson(bundle, chunk);
                }

                if (bundle.voiceSession.currentGenerationId() != genId) {
                    return;
                }
                Map<String, Object> done = new LinkedHashMap<>();
                done.put("type", "turn_complete");
                done.put("generationId", genId);
                done.put("turnId", response.turnId());
                done.put("classroomId", response.classroomId());
                done.put("coursewareId", response.coursewareId());
                done.put("question", response.question());
                done.put("answer", response.answer());
                done.put("citations", response.citations());
                done.put("safetyStatus", response.safetyStatus());
                done.put("firstChunkLatencyMs", firstChunkLatencyMs);
                sendJson(bundle, done);
            } catch (BizException ex) {
                bundle.voiceSession.resetToListening();
                if (ex.getCode().startsWith("MINOR_")) {
                    sendSafetyBlocked(bundle, ex.getCode(), ex.getMessage(), ex.getDetails());
                } else {
                    sendError(bundle, ex.getCode(), ex.getMessage());
                }
            } catch (RuntimeException ex) {
                log.error("Voice tutor pipeline error", ex);
                bundle.voiceSession.resetToListening();
                sendError(bundle, "VOICE_PIPELINE_ERROR", "语音讲解服务暂时繁忙，请重试");
            }
        });
    }

    private void sendBargeInFlush(SessionBundle bundle, FullDuplexVoiceSession.SpeechOutcome outcome) {
        Map<String, Object> flush = new LinkedHashMap<>();
        flush.put("type", "barge_in_flush");
        flush.put("generationId", outcome.generationId());
        flush.put("flushedGenerationId", outcome.flushedGenerationId());
        flush.put("heardPrefix", outcome.heardPrefix());
        flush.put("playedMs", outcome.playedMs());
        flush.put("latencyMs", outcome.bargeInLatencyMs());
        flush.put("state", bundle.voiceSession.getState().name());
        sendJson(bundle, flush);
    }

    private void sendSafetyBlocked(SessionBundle bundle, String code, String message, Object details) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("type", "safety_blocked");
        payload.put("code", code);
        payload.put("message", message);
        payload.put("details", details);
        sendJson(bundle, payload);
    }

    private void sendError(SessionBundle bundle, String code, String message) {
        sendJson(bundle, Map.of("type", "error", "code", code, "message", message));
    }

    private void sendJson(SessionBundle bundle, Object payload) {
        synchronized (bundle.sendLock) {
            if (!bundle.ws.isOpen()) {
                return;
            }
            try {
                bundle.ws.sendMessage(new TextMessage(objectMapper.writeValueAsString(payload)));
            } catch (IOException | RuntimeException ex) {
                log.debug("Failed to push WebSocket event on session {}: {}", bundle.ws.getId(), ex.getMessage());
            }
        }
    }

    private static String extractToken(WebSocketSession ws) {
        URI uri = ws.getUri();
        if (uri != null && uri.getRawQuery() != null) {
            for (String pair : uri.getRawQuery().split("&")) {
                int eq = pair.indexOf('=');
                if (eq > 0 && "token".equals(pair.substring(0, eq))) {
                    return URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
                }
            }
        }
        String auth = ws.getHandshakeHeaders().getFirst("Authorization");
        if (auth != null && auth.startsWith("Bearer ")) {
            return auth.substring(7).trim();
        }
        return null;
    }

    private static final class SessionBundle {
        private final WebSocketSession ws;
        private final FullDuplexVoiceSession voiceSession;
        private final AcousticEndpointDetector.EndpointTracker tracker;
        private final PcmAudioCodec.UtteranceBuffer pcmBuffer = new PcmAudioCodec.UtteranceBuffer();
        private final Object sendLock = new Object();

        private SessionBundle(
                WebSocketSession ws,
                FullDuplexVoiceSession voiceSession,
                AcousticEndpointDetector.EndpointTracker tracker) {
            this.ws = ws;
            this.voiceSession = voiceSession;
            this.tracker = tracker;
        }
    }
}
