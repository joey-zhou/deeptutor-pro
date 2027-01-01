package io.github.joeyzhou.deeptutor.engine;

import io.github.joeyzhou.deeptutor.provider.ProviderConnectionService;
import io.github.joeyzhou.deeptutor.provider.ProviderPresets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 原生 Spring AI 2.1 苏格拉底启发式辅导引擎：
 * 配置真实模型 Key 时调用 Spring AI ChatClient 生成反问引导；未配置外部 Key 时提供基于 PDFBox 原文坐标的确定性启发式引导兜底。
 */
@Component
public class SpringAiSocraticEngine {

    private static final Logger log = LoggerFactory.getLogger(SpringAiSocraticEngine.class);
    private static final String UNCONFIGURED_PLACEHOLDER = "demo-not-configured";
    private static final String SOCRATIC_SYSTEM_PROMPT = """
            你是一位耐心的真人学科老师。请直接、自然地与学生对话：
            1. 优先结合提供的教材内容，用 1~2 个循序渐进的问题帮学生理清思路，不要直接给出完整最终答案。
            2. 严禁在回复中提及教学策略本身（不要说“我不直接给答案”“先不跳到结论”“顺着思路引导”等元话术），也不要提及界面元素或红框。
            3. 语气自然亲切、直入主题，回复控制在 200 字以内。
            """;

    private final ChatClient chatClient;
    private final String openAiApiKey;
    private final ObjectMapper objectMapper;

    public SpringAiSocraticEngine(
            ObjectProvider<ChatClient.Builder> chatClientBuilderProvider,
            ObjectMapper objectMapper,
            @Value("${spring.ai.openai.api-key:}") String openAiApiKey) {
        ChatClient.Builder builder = chatClientBuilderProvider.getIfAvailable();
        this.chatClient = builder == null ? null : builder.defaultSystem(SOCRATIC_SYSTEM_PROMPT).build();
        this.objectMapper = objectMapper;
        this.openAiApiKey = openAiApiKey;
    }

    public EngineResult tutor(String question, List<TutorCitation> citations) {
        return tutor(question, citations, "", null);
    }

    public EngineResult tutor(
            String question,
            List<TutorCitation> citations,
            String conversationContext,
            ProviderConnectionService.ResolvedProviderConfig providerOverride) {
        String topic = DeepTutorEngineAdapter.extractTopic(question, citations);
        String userPrompt = buildGroundedPrompt(question, citations, conversationContext);

        // 优先复用机构在连接池中配置的默认 CHAT Provider（解决国内/国际域名混用问题）
        if (providerOverride != null) {
            EngineResult customResult = tryCallOpenAiCompatible(providerOverride, userPrompt, topic, citations);
            if (customResult != null) {
                return customResult;
            }
        }

        if (hasLiveLlmKey() && chatClient != null) {
            try {
                ChatResponse response = chatClient.prompt()
                        .user(userPrompt)
                        .call()
                        .chatResponse();
                if (response != null && response.getResult() != null
                        && response.getResult().getOutput() != null
                        && response.getResult().getOutput().getText() != null) {
                    String answer = response.getResult().getOutput().getText().strip();
                    Usage usage = response.getMetadata() == null ? null : response.getMetadata().getUsage();
                    long promptTokens = usage != null && usage.getPromptTokens() != null
                            ? usage.getPromptTokens() : SessionContextBudgeter.estimateTokens(userPrompt);
                    long completionTokens = usage != null && usage.getCompletionTokens() != null
                            ? usage.getCompletionTokens() : SessionContextBudgeter.estimateTokens(answer);
                    return new EngineResult(
                            answer,
                            "SPRING_AI_SOCRATIC",
                            promptTokens,
                            completionTokens,
                            topic,
                            citations
                    );
                }
            } catch (RuntimeException ex) {
                log.warn("Spring AI LLM call failed, switching to local grounded Socratic fallback: {}", ex.getMessage());
            }
        }

        String fallbackAnswer = buildDeterministicSocraticReply(question, citations);
        long promptTokens = SessionContextBudgeter.estimateTokens(userPrompt);
        long completionTokens = SessionContextBudgeter.estimateTokens(fallbackAnswer);
        return new EngineResult(
                fallbackAnswer,
                "SPRING_AI_LOCAL_SOCRATIC",
                promptTokens,
                completionTokens,
                topic,
                citations
        );
    }

    private EngineResult tryCallOpenAiCompatible(
            ProviderConnectionService.ResolvedProviderConfig config,
            String userPrompt,
            String topic,
            List<TutorCitation> citations) {
        String endpoint = ProviderPresets.resolveOpenAiEndpoint(config.baseUrl(), "/v1/chat/completions");
        int timeoutSec = Math.max(3, Math.min(60, config.timeoutSeconds()));
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(Math.min(5, timeoutSec)));
        factory.setReadTimeout(Duration.ofSeconds(timeoutSec));
        RestClient client = RestClient.builder().requestFactory(factory).build();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", config.defaultModel());
        body.put("temperature", 0.4);
        body.put("messages", List.of(
                Map.of("role", "system", "content", SOCRATIC_SYSTEM_PROMPT),
                Map.of("role", "user", "content", userPrompt)
        ));

        try {
            String raw = client.post()
                    .uri(endpoint)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", "Bearer " + config.apiKey().strip())
                    .body(body)
                    .retrieve()
                    .body(String.class);
            if (raw == null || raw.isBlank()) {
                return null;
            }
            JsonNode root = objectMapper.readTree(raw);
            String answer = root.path("choices").path(0).path("message").path("content").asString("").strip();
            if (answer.isBlank()) {
                return null;
            }
            JsonNode usage = root.path("usage");
            long promptTokens = usage.path("prompt_tokens").asLong(SessionContextBudgeter.estimateTokens(userPrompt));
            long completionTokens = usage.path("completion_tokens").asLong(SessionContextBudgeter.estimateTokens(answer));
            return new EngineResult(
                    answer,
                    "PROVIDER_" + config.region(),
                    promptTokens,
                    completionTokens,
                    topic,
                    citations
            );
        } catch (RuntimeException ex) {
            log.warn("Configured provider '{}' ({}) failed, falling back: {}", config.name(), endpoint, ex.getMessage());
            return null;
        }
    }

    private boolean hasLiveLlmKey() {
        return openAiApiKey != null
                && !openAiApiKey.isBlank()
                && !UNCONFIGURED_PLACEHOLDER.equalsIgnoreCase(openAiApiKey.trim());
    }

    private String buildGroundedPrompt(String question, List<TutorCitation> citations, String conversationContext) {
        StringBuilder sb = new StringBuilder();
        if (conversationContext != null && !conversationContext.isBlank()) {
            sb.append(conversationContext.strip()).append("\n\n");
        }
        sb.append("学生问题：").append(question).append("\n\n");
        if (!citations.isEmpty()) {
            sb.append("相关教材内容：\n");
            for (int i = 0; i < citations.size(); i++) {
                TutorCitation c = citations.get(i);
                sb.append("[").append(i + 1).append("] 《").append(c.coursewareTitle())
                        .append("》第 ").append(c.pageNo()).append(" 页：")
                        .append(c.excerpt()).append("\n");
            }
        }
        return sb.toString();
    }

    private String buildDeterministicSocraticReply(String question, List<TutorCitation> citations) {
        if (citations.isEmpty()) {
            return "先把题目里的已知条件和要解决的问题分别列出来看看。\n\n"
                    + "结合这一节的定义，你觉得哪条核心关系式能把它们联系起来？把你的第一步想法告诉我。";
        }
        TutorCitation primary = citations.getFirst();
        String snippet = primary.excerpt().replaceAll("\\s+", " ").trim();
        if (snippet.length() > 110) {
            snippet = snippet.substring(0, 110) + "...";
        }
        return "先看《" + primary.coursewareTitle() + "》第 " + primary.pageNo() + " 页的这段内容：\n"
                + "「" + snippet + "」\n\n"
                + "结合这段话看「" + compactQuestion(question) + "」：\n"
                + "1. 题目里给了哪几个关键条件或参数？\n"
                + "2. 把它们代入上面的关系后，第一步能写出什么式子？";
    }

    private static String compactQuestion(String question) {
        String clean = question == null ? "当前问题" : question.strip().replaceAll("\\s+", " ");
        return clean.length() > 26 ? clean.substring(0, 26) + "..." : clean;
    }
}
