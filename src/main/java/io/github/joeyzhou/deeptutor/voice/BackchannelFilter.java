package io.github.joeyzhou.deeptutor.voice;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 语音附和词识别器：按标点/空白切分短语并校验每段是否均为听讲附和词，避免误冲刷正在播报的讲题音频。
 */
public final class BackchannelFilter {

    private static final Pattern CLAUSE_SPLIT = Pattern.compile("[,，。！？!?；;、\\s]+");
    private static final Pattern INNER_PUNCT = Pattern.compile("[\\p{Punct}\\p{IsPunctuation}]+");
    private static final Set<String> BACKCHANNELS = Set.of(
            "嗯", "嗯嗯", "嗯嗯嗯", "嗯好", "嗯好的", "嗯对", "嗯明白",
            "哦", "哦哦", "噢", "噢噢", "啊", "啊啊",
            "好", "好的", "好嘞", "好吧", "行", "行行",
            "对", "对对", "对的", "是的", "没错",
            "明白", "明白了", "懂了", "知道了", "收到", "继续", "接着说",
            "uhhuh", "mmhmm", "mhm", "yeah", "yep", "ok", "okay", "right", "got", "it", "gotit", "sure", "yes"
    );

    private BackchannelFilter() {
    }

    public static boolean isBackchannel(String transcript) {
        if (transcript == null || transcript.isBlank()) {
            return true;
        }
        String lower = transcript.toLowerCase(Locale.ROOT).strip();
        String[] clauses = CLAUSE_SPLIT.split(lower);
        int totalChars = 0;
        boolean hasClause = false;
        for (String rawClause : clauses) {
            String clause = INNER_PUNCT.matcher(rawClause).replaceAll("");
            if (clause.isEmpty()) {
                continue;
            }
            hasClause = true;
            totalChars += clause.length();
            if (totalChars > 10 || !BACKCHANNELS.contains(clause)) {
                return false;
            }
        }
        return hasClause;
    }
}
