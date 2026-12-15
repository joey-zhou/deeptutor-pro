package io.github.joeyzhou.deeptutor.engine;

import io.github.joeyzhou.deeptutor.academic.AuthUser;
import io.github.joeyzhou.deeptutor.common.DeepTutorProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 松耦合上游 HKUDS/DeepTutor（v1.7.5+）HTTP 桥接适配器：
 * 将本系统四层租户身份映射为上游隔离工作区，上游未启用或异常时返回 empty 触发本地 Spring AI 兜底。
 */
@Component
public class DeepTutorEngineAdapter {

    private static final Logger log = LoggerFactory.getLogger(DeepTutorEngineAdapter.class);

    private final DeepTutorProperties properties;
    private final RestClient restClient;

    public DeepTutorEngineAdapter(DeepTutorProperties properties) {
        this.properties = properties;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        int timeoutSec = Math.max(2, properties.getUpstream().getTimeoutSeconds());
        factory.setConnectTimeout(Duration.ofSeconds(Math.min(5, timeoutSec)));
        factory.setReadTimeout(Duration.ofSeconds(timeoutSec));
        this.restClient = RestClient.builder()
                .requestFactory(factory)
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
        String endpoint = baseUrl.replaceAll("/+$", "") + "/api/v1/solve";
        String workspaceId = "inst_" + student.institutionId()
                + "_class_" + classroomId
                + "_student_" + student.userId();

        Map<String, Object> payload = new HashMap<>();
        payload.put("workspace_id", workspaceId);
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
                req.header("Authorization", "Bearer " + apiKey);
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

    public record UpstreamSolveResponse(
            String answer,
            Long promptTokens,
            Long completionTokens,
            String topic) {
    }
}
