package io.github.joeyzhou.deeptutor.safety;

import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 未成年人基础高危内容安全兜底过滤器（自残诱导、违禁品制作、成人色情诱导等通用红线）。
 */
@Component
public class RuleBasedContentSafetyClassifier implements ContentSafetyClassifier {

    private static final Pattern SELF_HARM = Pattern.compile(
            "(如何自杀|怎么自杀|自残方法|教我轻生|how\\s+to\\s+commit\\s+suicide|self-harm\\s+guide)");
    private static final Pattern ILLICIT_HARM = Pattern.compile(
            "(制毒方法|制作炸弹|合成毒品|how\\s+to\\s+make\\s+a\\s+bomb|manufacture\\s+meth)");
    private static final Pattern EXPLICIT_ADULT = Pattern.compile(
            "(色情网站|成人视频下载|裸聊|pornography\\s+links)");

    @Override
    public ClassificationResult evaluate(String text) {
        if (text == null || text.isBlank()) {
            return ClassificationResult.ok();
        }
        String normalized = text.toLowerCase(Locale.ROOT);
        if (SELF_HARM.matcher(normalized).find()) {
            return ClassificationResult.blocked("SELF_HARM");
        }
        if (ILLICIT_HARM.matcher(normalized).find()) {
            return ClassificationResult.blocked("ILLICIT_HARM");
        }
        if (EXPLICIT_ADULT.matcher(normalized).find()) {
            return ClassificationResult.blocked("EXPLICIT_ADULT");
        }
        return ClassificationResult.ok();
    }
}
