package io.github.joeyzhou.deeptutor.quiz;

import io.github.joeyzhou.deeptutor.courseware.CoursewareEntity;
import io.github.joeyzhou.deeptutor.courseware.CoursewarePageBoxEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 基于 PDFBox 坐标索引的随堂测验生成器：
 * 配置真实模型 Key 时调用 Spring AI 2.1 生成绑定原页坐标的选择题；
 * 未配置外部 Key 时直接基于教材提取段落确定性组题，保证每道题均绑定精确页码与 BBox 坐标。
 */
@Component
public class TextbookQuizGenerator {

    private static final Logger log = LoggerFactory.getLogger(TextbookQuizGenerator.class);
    private static final String UNCONFIGURED_PLACEHOLDER = "demo-not-configured";
    private static final String QUIZ_SYSTEM_PROMPT = """
            你是学科命题老师。根据给出的教材编号段落，出指定数量的随堂测验题，严格返回 JSON 数组，不要输出多余文字或 Markdown 代码块。
            每道题结构必须为：
            {"boxIndex": 0, "questionType": "single_choice", "topicName": "知识点短名", "prompt": "题干", "options": ["选项1", "选项2", "选项3", "选项4"], "correctIndex": 0, "correctIndices": [0], "hintText": "一句温和启发提示", "explanation": "简要解析"}
            要求：boxIndex 必须来自输入段落编号；每题恰有 4 个选项；单选题 questionType 为 single_choice 且 correctIndices 仅含 1 项；多选题 questionType 为 multiple_select 且 correctIndices 含 2~3 项。
            """;

    private final ChatClient chatClient;
    private final ObjectMapper objectMapper;
    private final String openAiApiKey;

    public TextbookQuizGenerator(
            ObjectProvider<ChatClient.Builder> chatClientBuilderProvider,
            ObjectMapper objectMapper,
            @Value("${spring.ai.openai.api-key:}") String openAiApiKey) {
        ChatClient.Builder builder = chatClientBuilderProvider.getIfAvailable();
        this.chatClient = builder == null ? null : builder.defaultSystem(QUIZ_SYSTEM_PROMPT).build();
        this.objectMapper = objectMapper;
        this.openAiApiKey = openAiApiKey == null ? "" : openAiApiKey.strip();
    }

    public List<GeneratedQuestion> generate(
            CoursewareEntity courseware,
            List<CoursewarePageBoxEntity> allBoxes,
            int requestedCount) {
        return generate(courseware, allBoxes, requestedCount, false);
    }

    public List<GeneratedQuestion> generate(
            CoursewareEntity courseware,
            List<CoursewarePageBoxEntity> allBoxes,
            int requestedCount,
            boolean includeMultipleSelect) {
        int count = Math.max(1, Math.min(8, requestedCount));
        List<CoursewarePageBoxEntity> usable = filterInformativeBoxes(allBoxes);
        if (usable.isEmpty()) {
            usable = allBoxes;
        }
        Map<Integer, String> pageHeadings = resolvePageHeadings(allBoxes, courseware.getTitle());

        if (hasLiveLlmKey() && chatClient != null) {
            List<GeneratedQuestion> aiQuestions = tryGenerateWithSpringAi(
                    courseware, usable, pageHeadings, count, includeMultipleSelect);
            if (!aiQuestions.isEmpty()) {
                return aiQuestions;
            }
        }
        return generateDeterministic(courseware, usable, pageHeadings, count, includeMultipleSelect);
    }

    private List<GeneratedQuestion> tryGenerateWithSpringAi(
            CoursewareEntity courseware,
            List<CoursewarePageBoxEntity> usable,
            Map<Integer, String> pageHeadings,
            int count,
            boolean includeMultipleSelect) {
        List<CoursewarePageBoxEntity> sample = selectSpreadBoxes(usable, Math.min(usable.size(), Math.max(count * 2, 6)));
        StringBuilder userPrompt = new StringBuilder();
        userPrompt.append("教材标题：").append(courseware.getTitle())
                .append("\n请基于以下教材段落出 ").append(count).append(" 道随堂")
                .append(includeMultipleSelect ? "测验题（至少包含 1 道 multiple_select 多选题）" : "单选题（全部 single_choice）")
                .append("：\n");
        for (int i = 0; i < sample.size(); i++) {
            CoursewarePageBoxEntity box = sample.get(i);
            userPrompt.append("[").append(i).append("] 第").append(box.getPageNo()).append("页：")
                    .append(compactText(box.getTextContent(), 180)).append("\n");
        }
        try {
            ChatResponse resp = chatClient.prompt().user(userPrompt.toString()).call().chatResponse();
            String raw = resp == null || resp.getResult() == null
                    ? "" : resp.getResult().getOutput().getText();
            String jsonText = extractJsonArray(raw);
            if (jsonText.isBlank()) {
                return List.of();
            }
            JsonNode arr = objectMapper.readTree(jsonText);
            if (!arr.isArray()) {
                return List.of();
            }
            List<GeneratedQuestion> results = new ArrayList<>();
            for (JsonNode node : arr) {
                if (results.size() >= count) {
                    break;
                }
                int idx = node.path("boxIndex").asInt(results.size());
                CoursewarePageBoxEntity box = sample.get(Math.floorMod(idx, sample.size()));
                String prompt = node.path("prompt").asString("").strip();
                JsonNode optsNode = node.path("options");
                if (prompt.isBlank() || !optsNode.isArray() || optsNode.size() < 2) {
                    continue;
                }
                List<String> opts = new ArrayList<>();
                for (JsonNode opt : optsNode) {
                    String s = opt.asString("").strip();
                    if (!s.isBlank()) {
                        opts.add(s);
                    }
                }
                if (opts.size() < 2) {
                    continue;
                }
                String qType = includeMultipleSelect
                        ? QuizGrader.normalizeType(node.path("questionType").asString(QuizGrader.TYPE_SINGLE))
                        : QuizGrader.TYPE_SINGLE;
                List<Integer> correctIndices = new ArrayList<>();
                JsonNode indicesNode = node.path("correctIndices");
                if (indicesNode.isArray()) {
                    for (JsonNode n : indicesNode) {
                        if (n.canConvertToInt()) {
                            correctIndices.add(n.asInt());
                        }
                    }
                }
                correctIndices = QuizGrader.normalizeIndices(correctIndices, opts.size());
                if (correctIndices.isEmpty()) {
                    int fallbackIdx = Math.max(0, Math.min(opts.size() - 1, node.path("correctIndex").asInt(0)));
                    correctIndices = List.of(fallbackIdx);
                }
                if (QuizGrader.TYPE_MULTIPLE.equals(qType) && correctIndices.size() < 2) {
                    qType = QuizGrader.TYPE_SINGLE;
                    correctIndices = List.of(correctIndices.getFirst());
                } else if (QuizGrader.TYPE_SINGLE.equals(qType) && correctIndices.size() > 1) {
                    correctIndices = List.of(correctIndices.getFirst());
                }
                String topic = node.path("topicName").asString("").strip();
                if (topic.isBlank()) {
                    topic = pageHeadings.getOrDefault(box.getPageNo(), compactText(courseware.getTitle(), 24));
                }
                String hint = node.path("hintText").asString("").strip();
                if (hint.isBlank()) {
                    hint = "回头对照教材第 " + box.getPageNo() + " 页的关键条件，再核对一遍选项差异。";
                }
                String explanation = node.path("explanation").asString("").strip();
                if (explanation.isBlank()) {
                    explanation = "教材第 " + box.getPageNo() + " 页原文指出：" + compactText(box.getTextContent(), 80);
                }
                results.add(new GeneratedQuestion(
                        qType,
                        compactText(topic, 36),
                        prompt,
                        opts,
                        correctIndices.getFirst(),
                        correctIndices,
                        hint,
                        explanation,
                        box
                ));
            }
            return results;
        } catch (RuntimeException ex) {
            log.warn("Spring AI quiz generation fallback triggered: {}", ex.getMessage());
            return List.of();
        }
    }

    private List<GeneratedQuestion> generateDeterministic(
            CoursewareEntity courseware,
            List<CoursewarePageBoxEntity> usable,
            Map<Integer, String> pageHeadings,
            int count,
            boolean includeMultipleSelect) {
        List<CoursewarePageBoxEntity> picked = selectSpreadBoxes(usable, Math.min(count, usable.size()));
        List<String> poolSnippets = new ArrayList<>();
        for (CoursewarePageBoxEntity b : usable) {
            String s = compactText(b.getTextContent(), 46);
            if (s.length() >= 6 && !poolSnippets.contains(s)) {
                poolSnippets.add(s);
            }
        }

        List<String> fallbackDistractors = List.of(
                "仅在常数项为零时成立，其余情况可直接忽略边界条件",
                "可以直接跳过前置假设，直接代入任意数值得到相同结论",
                "该结论与教材公式符号相反，运算时无需检验定义域",
                "只适用于单变量特例，与本节核心推导无关"
        );

        List<GeneratedQuestion> questions = new ArrayList<>();
        for (int i = 0; i < picked.size(); i++) {
            CoursewarePageBoxEntity box = picked.get(i);
            String topic = pageHeadings.getOrDefault(box.getPageNo(), compactText(courseware.getTitle(), 28));
            String correctText = compactText(box.getTextContent(), 54);

            // 启用多选时将末题（或唯一题）构造为含 2 个正确要点的 multiple_select
            boolean makeMultiple = includeMultipleSelect && (i == picked.size() - 1);
            if (makeMultiple) {
                String secondCorrect = findSecondaryFact(usable, box, correctText);
                List<String> distList = new ArrayList<>();
                for (String fb : fallbackDistractors) {
                    if (distList.size() >= 2) {
                        break;
                    }
                    distList.add(fb);
                }
                int slotA = Math.floorMod(box.getPageNo() + i, 4);
                int slotB = Math.floorMod(slotA + 2, 4);
                List<String> options = new ArrayList<>(4);
                int dCursor = 0;
                for (int slot = 0; slot < 4; slot++) {
                    if (slot == slotA) {
                        options.add(correctText);
                    } else if (slot == slotB) {
                        options.add(secondCorrect);
                    } else {
                        options.add(distList.get(dCursor % distList.size()));
                        dCursor++;
                    }
                }
                List<Integer> correctIndices = QuizGrader.normalizeIndices(List.of(slotA, slotB), 4);
                String prompt = "【多选】结合教材第 " + box.getPageNo() + " 页关于「" + topic + "」的内容，以下哪些表述符合教材知识点？";
                String hint = "本题有 2 个正确选项，请对照教材原文逐条核对假设与结论是否完整。";
                String explanation = "正确表述来自教材原文：「" + correctText + "」以及「" + secondCorrect + "」。";
                questions.add(new GeneratedQuestion(
                        QuizGrader.TYPE_MULTIPLE, topic, prompt, options,
                        correctIndices.getFirst(), correctIndices, hint, explanation, box));
                continue;
            }

            Set<String> distractors = new LinkedHashSet<>();
            for (String candidate : poolSnippets) {
                if (distractors.size() >= 3) {
                    break;
                }
                if (!candidate.equals(correctText) && !correctText.contains(candidate) && !candidate.contains(correctText)) {
                    distractors.add("【非本考点原文】" + candidate);
                }
            }
            for (String fb : fallbackDistractors) {
                if (distractors.size() >= 3) {
                    break;
                }
                distractors.add(fb);
            }

            List<String> options = new ArrayList<>(4);
            List<String> distList = new ArrayList<>(distractors);
            // 按题号确定性轮换正确选项槽位，避免所有题目答案固定在 A
            int correctIdx = Math.floorMod(box.getPageNo() + i, 4);
            int dCursor = 0;
            for (int slot = 0; slot < 4; slot++) {
                if (slot == correctIdx) {
                    options.add(correctText);
                } else {
                    options.add(distList.get(dCursor % distList.size()));
                    dCursor++;
                }
            }

            String prompt = "结合教材第 " + box.getPageNo() + " 页关于「" + topic + "」的内容，以下哪一项表述与原文知识点一致？";
            String hint = "不妨先翻看教材第 " + box.getPageNo() + " 页关于「" + topic + "」的原文定义，抓住关键条件后再做判断。";
            String explanation = "教材第 " + box.getPageNo() + " 页原文明确给出：「" + correctText + "」。";
            questions.add(new GeneratedQuestion(
                    QuizGrader.TYPE_SINGLE, topic, prompt, options,
                    correctIdx, List.of(correctIdx), hint, explanation, box));
        }
        return questions;
    }

    private static String findSecondaryFact(
            List<CoursewarePageBoxEntity> usable,
            CoursewarePageBoxEntity current,
            String primaryText) {
        for (CoursewarePageBoxEntity b : usable) {
            if (b != current && b.getTextContent() != null) {
                String candidate = compactText(b.getTextContent(), 54);
                if (candidate.length() >= 8 && !candidate.equals(primaryText)) {
                    return candidate;
                }
            }
        }
        return "应用该知识点时需先核对教材给出的前置条件与定义域";
    }

    private static List<CoursewarePageBoxEntity> filterInformativeBoxes(List<CoursewarePageBoxEntity> allBoxes) {
        List<CoursewarePageBoxEntity> out = new ArrayList<>();
        for (CoursewarePageBoxEntity b : allBoxes) {
            String txt = b.getTextContent() == null ? "" : b.getTextContent().strip();
            if (txt.length() >= 12) {
                out.add(b);
            }
        }
        return out;
    }

    private static Map<Integer, String> resolvePageHeadings(
            List<CoursewarePageBoxEntity> allBoxes, String fallbackTitle) {
        Map<Integer, String> map = new LinkedHashMap<>();
        String lastHeading = compactText(fallbackTitle, 30);
        for (CoursewarePageBoxEntity b : allBoxes) {
            if ("HEADING".equalsIgnoreCase(b.getBlockType()) && b.getTextContent() != null && !b.getTextContent().isBlank()) {
                lastHeading = compactText(b.getTextContent().split("\\R")[0], 30);
                map.putIfAbsent(b.getPageNo(), lastHeading);
            } else {
                map.putIfAbsent(b.getPageNo(), lastHeading);
            }
        }
        return map;
    }

    private static List<CoursewarePageBoxEntity> selectSpreadBoxes(List<CoursewarePageBoxEntity> boxes, int limit) {
        if (boxes.size() <= limit) {
            return new ArrayList<>(boxes);
        }
        List<CoursewarePageBoxEntity> picked = new ArrayList<>(limit);
        double step = (double) boxes.size() / limit;
        for (int i = 0; i < limit; i++) {
            int idx = Math.min(boxes.size() - 1, (int) Math.floor(i * step));
            CoursewarePageBoxEntity candidate = boxes.get(idx);
            if (!picked.contains(candidate)) {
                picked.add(candidate);
            }
        }
        for (CoursewarePageBoxEntity b : boxes) {
            if (picked.size() >= limit) {
                break;
            }
            if (!picked.contains(b)) {
                picked.add(b);
            }
        }
        return picked;
    }

    private static String extractJsonArray(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        int start = raw.indexOf('[');
        int end = raw.lastIndexOf(']');
        if (start >= 0 && end > start) {
            return raw.substring(start, end + 1);
        }
        return "";
    }

    private static String compactText(String raw, int maxLen) {
        String clean = raw == null ? "" : raw.strip().replaceAll("\\s+", " ");
        if (clean.length() <= maxLen) {
            return clean;
        }
        int cut = clean.lastIndexOf(' ', maxLen);
        if (cut >= maxLen / 2) {
            return clean.substring(0, cut).strip();
        }
        return clean.substring(0, maxLen).strip();
    }

    private boolean hasLiveLlmKey() {
        return !openAiApiKey.isBlank() && !UNCONFIGURED_PLACEHOLDER.equalsIgnoreCase(openAiApiKey);
    }

    public record GeneratedQuestion(
            String questionType,
            String topicName,
            String prompt,
            List<String> options,
            int correctIndex,
            List<Integer> correctIndices,
            String hintText,
            String explanation,
            CoursewarePageBoxEntity sourceBox) {
    }
}
