package io.github.joeyzhou.deeptutor.courseware;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 面向中英文与数学符号的确定性教材段落检索器，按词元与 CJK 二元组重合度召回最相关的 PDF BBox。
 */
@Component
public class CoursewareCitationRetriever {

    private static final Pattern LATIN_OR_NUM = Pattern.compile("[a-z0-9]+(?:[._^+-][a-z0-9]+)*");

    public List<ScoredBox> retrieveTopK(String query, List<CoursewarePageBoxEntity> candidates, int topK) {
        if (candidates == null || candidates.isEmpty() || topK <= 0) {
            return List.of();
        }
        Set<String> queryTokens = tokenize(query);
        if (queryTokens.isEmpty()) {
            return candidates.stream()
                    .limit(topK)
                    .map(box -> new ScoredBox(box, 0.1))
                    .toList();
        }

        // 计算简易 IDF 权重，让高频虚词降权、专有名词与公式符号升权
        Map<String, Integer> docFreq = new HashMap<>();
        List<Set<String>> candidateTokenSets = new ArrayList<>(candidates.size());
        for (CoursewarePageBoxEntity box : candidates) {
            Set<String> tokens = tokenize(box.getTextContent());
            candidateTokenSets.add(tokens);
            for (String token : tokens) {
                docFreq.merge(token, 1, Integer::sum);
            }
        }

        int totalDocs = candidates.size();
        List<ScoredBox> scored = new ArrayList<>(totalDocs);
        String normalizedQuery = query.toLowerCase(Locale.ROOT).replaceAll("\\s+", "");

        for (int i = 0; i < totalDocs; i++) {
            CoursewarePageBoxEntity box = candidates.get(i);
            Set<String> docTokens = candidateTokenSets.get(i);
            double score = 0.0;
            int matchedTokens = 0;
            for (String qToken : queryTokens) {
                if (docTokens.contains(qToken)) {
                    int df = docFreq.getOrDefault(qToken, 1);
                    double idf = Math.log((totalDocs + 1.0) / (df + 0.5)) + 1.0;
                    double lengthBoost = qToken.length() >= 2 ? 1.5 : 0.6;
                    score += idf * lengthBoost;
                    matchedTokens++;
                }
            }
            // 短语直接包含给予加分，提升例题编号/公式精确命中率
            String normalizedText = box.getTextContent().toLowerCase(Locale.ROOT).replaceAll("\\s+", "");
            if (normalizedQuery.length() >= 3 && normalizedText.contains(normalizedQuery)) {
                score += 6.0;
            }
            // 正文段落在同分时略优于纯标题，方便红框圈中完整题干/定理内容
            if (matchedTokens > 0 && "PARAGRAPH".equals(box.getBlockType())) {
                score += 0.35;
            }
            if (score > 0.0) {
                scored.add(new ScoredBox(box, Math.round(score * 1000.0) / 1000.0));
            }
        }

        if (scored.isEmpty()) {
            return candidates.stream()
                    .filter(box -> "PARAGRAPH".equals(box.getBlockType()))
                    .findFirst()
                    .or(() -> candidates.stream().findFirst())
                    .map(box -> List.of(new ScoredBox(box, 0.05)))
                    .orElse(List.of());
        }

        scored.sort(Comparator.comparingDouble(ScoredBox::score).reversed()
                .thenComparingInt(s -> s.box().getPageNo())
                .thenComparingInt(s -> s.box().getBoxIndex()));
        return scored.subList(0, Math.min(topK, scored.size()));
    }

    static Set<String> tokenize(String text) {
        Set<String> tokens = new HashSet<>();
        if (text == null || text.isBlank()) {
            return tokens;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        Matcher matcher = LATIN_OR_NUM.matcher(lower);
        while (matcher.find()) {
            tokens.add(matcher.group());
        }
        StringBuilder cjkRun = new StringBuilder();
        for (int i = 0; i < lower.length(); i++) {
            char ch = lower.charAt(i);
            if (isCjk(ch)) {
                cjkRun.append(ch);
            } else {
                flushCjkRun(cjkRun, tokens);
            }
        }
        flushCjkRun(cjkRun, tokens);
        return tokens;
    }

    private static void flushCjkRun(StringBuilder run, Set<String> tokens) {
        if (run.isEmpty()) {
            return;
        }
        for (int i = 0; i < run.length(); i++) {
            tokens.add(String.valueOf(run.charAt(i)));
            if (i + 1 < run.length()) {
                tokens.add(run.substring(i, i + 2));
            }
        }
        run.setLength(0);
    }

    private static boolean isCjk(char ch) {
        Character.UnicodeBlock block = Character.UnicodeBlock.of(ch);
        return block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS
                || block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A
                || block == Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS;
    }

    public record ScoredBox(CoursewarePageBoxEntity box, double score) {
    }
}
