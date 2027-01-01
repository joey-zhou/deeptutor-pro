package io.github.joeyzhou.deeptutor.engine;

import io.github.joeyzhou.deeptutor.academic.AuthUser;
import io.github.joeyzhou.deeptutor.common.DeepTutorProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;

/**
 * 松耦合上游 HKUDS/DeepTutor（v1.7.x / v1.8.0）多协议桥接适配器：
 * 优先使用 JDK 25 原生 WebSocket 客户端对接上游 Canonical Turn Protocol v2.0（/ws），
 * 兼容自定义 HTTP /api/v1/solve 网关，并在上游未启用或异常时返回 empty 触发本地 Spring AI 兜底。
 */
@Component
public class DeepTutorEngineAdapter {

    private static final Logger log = LoggerFactory.getLogger(DeepTutorEngineAdapter.class);
    public static final String TURN_PROTOCOL_VERSION = "2.0";

    private final DeepTutorProperties properties;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;
    private final RestClient probeClient;
    private final HttpClient wsHttpClient;

    public DeepTutorEngineAdapter(DeepTutorProperties properties) {
        this(properties, new ObjectMapper());
    }

    @Autowired
    public DeepTutorEngineAdapter(DeepTutorProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        int timeoutSec = Math.max(2, properties.getUpstream().getTimeoutSeconds());

        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(Math.min(5, timeoutSec)));
        factory.setReadTimeout(Duration.ofSeconds(timeoutSec));
        this.restClient = RestClient.builder().requestFactory(factory).build();

        SimpleClientHttpRequestFactory probeFactory = new SimpleClientHttpRequestFactory();
        probeFactory.setConnectTimeout(Duration.ofSeconds(2));
        probeFactory.setReadTimeout(Duration.ofSeconds(3));
        this.probeClient = RestClient.builder().requestFactory(probeFactory).build();

        this.wsHttpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(Math.min(4, timeoutSec)))
                .build();
    }

    public Optional<EngineResult> trySolve(
            AuthUser student,
            Long classroomId,
            String question,
            List<TutorCitation> citations) {
        if (!properties.getUpstream().isEnabled()) {
            return Optional.empty();
        }
        String baseUrl = properties.getUpstream().getUrl();
        if (baseUrl == null || baseUrl.isBlank()) {
            return Optional.empty();
        }
        String protocol = normalizeProtocol(properties.getUpstream().getProtocol());
        if ("ws_v2".equals(protocol) || "auto".equals(protocol)) {
            Optional<EngineResult> wsResult = trySolveViaWsV2(baseUrl, student, classroomId, question, citations);
            if (wsResult.isPresent() || "ws_v2".equals(protocol)) {
                return wsResult;
            }
        }
        if ("http_legacy".equals(protocol) || "auto".equals(protocol)) {
            return trySolveViaLegacyHttp(baseUrl, student, classroomId, question, citations);
        }
        return Optional.empty();
    }

    /**
     * 探测上游 HKUDS/DeepTutor 存活与运行时协议状态（/health/ready + /api/system/runtime）。
     */
    public UpstreamStatusView probeUpstreamStatus() {
        String protocolMode = normalizeProtocol(properties.getUpstream().getProtocol());
        String baseUrl = properties.getUpstream().getUrl();
        if (!properties.getUpstream().isEnabled() || baseUrl == null || baseUrl.isBlank()) {
            return new UpstreamStatusView(false, false, baseUrl == null ? "" : baseUrl, protocolMode,
                    "", 0, "disabled", "not_configured", "SpringAiSocraticEngine");
        }
        String cleanUrl = baseUrl.replaceAll("/+$", "");
        boolean ready = false;
        try {
            probeClient.get().uri(cleanUrl + "/health/ready").retrieve().toBodilessEntity();
            ready = true;
        } catch (RuntimeException ex) {
            log.debug("Upstream /health/ready probe unreachable ({}): {}", cleanUrl, ex.getMessage());
        }

        String upstreamProto = "";
        int workerCount = 0;
        String coordinationMode = "unknown";
        String redisStatus = "unknown";
        try {
            RestClient.RequestHeadersSpec<?> req = probeClient.get().uri(cleanUrl + "/api/system/runtime");
            String apiKey = properties.getUpstream().getApiKey();
            if (apiKey != null && !apiKey.isBlank()) {
                req.header("Authorization", "Bearer " + apiKey.strip());
            }
            String body = req.retrieve().body(String.class);
            if (body != null && !body.isBlank()) {
                JsonNode node = objectMapper.readTree(body);
                upstreamProto = node.path("protocol_version").asString("");
                workerCount = node.path("worker_count").asInt(1);
                coordinationMode = node.path("coordination_mode").asString("unknown");
                redisStatus = node.path("redis_status").asString("unknown");
                ready = true;
            }
        } catch (RuntimeException ex) {
            log.debug("Upstream /api/system/runtime probe unavailable ({}): {}", cleanUrl, ex.getMessage());
        }

        return new UpstreamStatusView(
                true,
                ready,
                cleanUrl,
                protocolMode,
                upstreamProto,
                workerCount,
                coordinationMode,
                redisStatus,
                "SpringAiSocraticEngine"
        );
    }

    private Optional<EngineResult> trySolveViaWsV2(
            String baseUrl,
            AuthUser student,
            Long classroomId,
            String question,
            List<TutorCitation> citations) {
        URI wsUri = resolveWsUri(baseUrl);
        int timeoutSec = Math.max(3, properties.getUpstream().getTimeoutSeconds());
        String workspaceId = buildWorkspaceId(student, classroomId);
        Map<String, Object> startCmd = buildStartTurnPayload(workspaceId, question, citations);

        TurnStreamCollector collector = new TurnStreamCollector(objectMapper);
        WebSocket socket = null;
        try {
            WebSocket.Builder builder = wsHttpClient.newWebSocketBuilder()
                    .connectTimeout(Duration.ofSeconds(Math.min(4, timeoutSec)));
            String apiKey = properties.getUpstream().getApiKey();
            if (apiKey != null && !apiKey.isBlank()) {
                builder.header("Authorization", "Bearer " + apiKey.strip());
            }
            socket = builder.buildAsync(wsUri, collector).get(Math.min(5, timeoutSec), TimeUnit.SECONDS);
            String payloadJson = objectMapper.writeValueAsString(startCmd);
            socket.sendText(payloadJson, true).get(3, TimeUnit.SECONDS);

            String answer = collector.completionFuture().get(timeoutSec, TimeUnit.SECONDS);
            if (answer == null || answer.isBlank()) {
                return Optional.empty();
            }
            String topic = extractTopic(question, citations);
            return Optional.of(new EngineResult(
                    answer.strip(),
                    "DEEPTUTOR_UPSTREAM_WS_V2",
                    estimateTokens(String.valueOf(startCmd.get("content"))),
                    estimateTokens(answer),
                    topic,
                    citations
            ));
        } catch (Exception ex) {
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            log.debug("Upstream DeepTutor WS v2.0 unavailable ({}): {}", wsUri, ex.getMessage());
            return Optional.empty();
        } finally {
            if (socket != null) {
                try {
                    socket.sendClose(WebSocket.NORMAL_CLOSURE, "done");
                } catch (RuntimeException ignored) {
                    // 忽略关闭异常
                }
            }
        }
    }

    private Optional<EngineResult> trySolveViaLegacyHttp(
            String baseUrl,
            AuthUser student,
            Long classroomId,
            String question,
            List<TutorCitation> citations) {
        String endpoint = baseUrl.replaceAll("/+$", "") + "/api/v1/solve";
        Map<String, Object> payload = new HashMap<>();
        payload.put("workspace_id", buildWorkspaceId(student, classroomId));
        payload.put("user_id", String.valueOf(student.userId()));
        payload.put("question", question);
        payload.put("mode", "socratic");
        payload.put("context_excerpts", citations.stream().map(TutorCitation::excerpt).toList());

        try {
            RestClient.RequestBodySpec req = restClient.post()
                    .uri(endpoint)
                    .contentType(MediaType.APPLICATION_JSON);
            String apiKey = properties.getUpstream().getApiKey();
            if (apiKey != null && !apiKey.isBlank()) {
                req.header("Authorization", "Bearer " + apiKey.strip());
            }
            UpstreamSolveResponse response = req.body(payload).retrieve().body(UpstreamSolveResponse.class);
            if (response == null || response.answer() == null || response.answer().isBlank()) {
                return Optional.empty();
            }
            long promptTokens = response.promptTokens() != null ? response.promptTokens() : estimateTokens(question);
            long completionTokens = response.completionTokens() != null
                    ? response.completionTokens() : estimateTokens(response.answer());
            String topic = response.topic() != null && !response.topic().isBlank()
                    ? response.topic() : extractTopic(question, citations);
            return Optional.of(new EngineResult(
                    response.answer(),
                    "DEEPTUTOR_UPSTREAM",
                    promptTokens,
                    completionTokens,
                    topic,
                    citations
            ));
        } catch (RuntimeException ex) {
            log.warn("Upstream DeepTutor bridge unavailable ({}), falling back to SpringAiSocraticEngine: {}",
                    endpoint, ex.getMessage());
            return Optional.empty();
        }
    }

    /**
     * 严格遵循 HKUDS/DeepTutor v1.7.x / v1.8.0 TurnRequest（extra="forbid"）字段白名单构造 start_turn 指令。
     */
    static Map<String, Object> buildStartTurnPayload(
            String workspaceId,
            String question,
            List<TutorCitation> citations) {
        StringBuilder content = new StringBuilder();
        if (citations != null && !citations.isEmpty()) {
            content.append("Textbook references:\n");
            for (int i = 0; i < Math.min(3, citations.size()); i++) {
                TutorCitation cite = citations.get(i);
                content.append("- [P.").append(cite.pageNo()).append("] ")
                        .append(trimCleanly(cite.excerpt(), 180)).append("\n");
            }
            content.append("\nStudent question: ");
        }
        content.append(question == null ? "" : question.strip());

        Map<String, Object> cmd = new LinkedHashMap<>();
        cmd.put("type", "start_turn");
        cmd.put("protocol_version", TURN_PROTOCOL_VERSION);
        cmd.put("content", content.toString());
        cmd.put("capability", "chat");
        cmd.put("workspace_id", workspaceId);
        cmd.put("client_submission_id", UUID.randomUUID().toString());
        return cmd;
    }

    static URI resolveWsUri(String baseUrl) {
        String clean = baseUrl.strip().replaceAll("/+$", "");
        if (clean.startsWith("https://")) {
            return URI.create("wss://" + clean.substring("https://".length()) + "/ws");
        }
        if (clean.startsWith("http://")) {
            return URI.create("ws://" + clean.substring("http://".length()) + "/ws");
        }
        if (clean.startsWith("ws://") || clean.startsWith("wss://")) {
            return clean.endsWith("/ws") ? URI.create(clean) : URI.create(clean + "/ws");
        }
        return URI.create("ws://" + clean + "/ws");
    }

    private static String buildWorkspaceId(AuthUser student, Long classroomId) {
        return "inst_" + student.institutionId() + "_class_" + classroomId + "_student_" + student.userId();
    }

    private static String normalizeProtocol(String raw) {
        if (raw == null || raw.isBlank()) {
            return "auto";
        }
        return switch (raw.strip().toLowerCase(Locale.ROOT)) {
            case "ws_v2", "ws" -> "ws_v2";
            case "http_legacy", "http" -> "http_legacy";
            default -> "auto";
        };
    }

    static long estimateTokens(String text) {
        if (text == null || text.isBlank()) {
            return 0L;
        }
        return Math.max(16L, Math.round(text.length() * 0.75));
    }

    static String extractTopic(String question, List<TutorCitation> citations) {
        if (citations != null && !citations.isEmpty()) {
            // 优先使用同次召回的章节标题作为知识点名称，避免将长段落截断在半个词处
            for (TutorCitation cite : citations) {
                if ("HEADING".equalsIgnoreCase(cite.blockType()) && cite.excerpt() != null && !cite.excerpt().isBlank()) {
                    return trimCleanly(cite.excerpt().split("\\R")[0], 36);
                }
            }
            String firstLine = citations.getFirst().excerpt().split("\\R")[0].strip();
            if (firstLine.length() >= 3) {
                return trimCleanly(firstLine, 36);
            }
        }
        String trimmed = question == null ? "通用知识点" : question.strip();
        return trimCleanly(trimmed, 30);
    }

    static String trimCleanly(String raw, int maxLen) {
        String clean = raw == null ? "" : raw.strip().replaceAll("\\s+", " ");
        if (clean.length() <= maxLen) {
            return clean;
        }
        // 对英文按空格边界回退，避免出现截断半个单词的脏标签
        int cut = clean.lastIndexOf(' ', maxLen);
        if (cut >= maxLen / 2) {
            return clean.substring(0, cut).strip();
        }
        return clean.substring(0, maxLen).strip();
    }

    /**
     * 汇聚上游 /ws Protocol v2.0 流式文本帧（content / result / done / error）。
     */
    static final class TurnStreamCollector implements WebSocket.Listener {

        private final ObjectMapper objectMapper;
        private final StringBuilder frameBuf = new StringBuilder();
        private final StringBuilder contentBuf = new StringBuilder();
        private final CompletableFuture<String> done = new CompletableFuture<>();
        private String resultText = "";

        TurnStreamCollector(ObjectMapper objectMapper) {
            this.objectMapper = objectMapper;
        }

        CompletableFuture<String> completionFuture() {
            return done;
        }

        @Override
        public void onOpen(WebSocket webSocket) {
            webSocket.request(1);
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            frameBuf.append(data);
            if (last) {
                String json = frameBuf.toString();
                frameBuf.setLength(0);
                processEventJson(json);
            }
            webSocket.request(1);
            return null;
        }

        void processEventJson(String json) {
            try {
                JsonNode node = objectMapper.readTree(json);
                String type = node.path("type").asString("");
                switch (type) {
                    case "content" -> contentBuf.append(node.path("content").asString(""));
                    case "result" -> {
                        String r = node.path("content").asString("");
                        if (!r.isBlank()) {
                            resultText = r;
                        }
                    }
                    case "done" -> {
                        String merged = !contentBuf.isEmpty() ? contentBuf.toString() : resultText;
                        done.complete(merged);
                    }
                    case "error", "protocol_error" -> done.complete("");
                    default -> {
                        // 忽略 thinking / progress / stage_start 等中间态事件
                    }
                }
            } catch (RuntimeException ex) {
                done.complete("");
            }
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            if (!done.isDone()) {
                String merged = !contentBuf.isEmpty() ? contentBuf.toString() : resultText;
                done.complete(merged);
            }
            return null;
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            if (!done.isDone()) {
                done.complete("");
            }
        }
    }

    public record UpstreamSolveResponse(
            String answer,
            Long promptTokens,
            Long completionTokens,
            String topic) {
    }

    public record UpstreamStatusView(
            boolean enabled,
            boolean reachable,
            String configuredUrl,
            String protocolMode,
            String upstreamProtocolVersion,
            int workerCount,
            String coordinationMode,
            String redisStatus,
            String fallbackEngine) {
    }
}
