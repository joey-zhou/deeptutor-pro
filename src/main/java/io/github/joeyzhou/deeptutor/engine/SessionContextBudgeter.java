package io.github.joeyzhou.deeptutor.engine;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 共享上下文 Token 预算计算与按需会话压缩规划器：
 * 保留系统指令预算、关键学习进度摘要与最近 N 轮完整对话，将早期轮次确定性压缩为结构化摘要。
 */
public final class SessionContextBudgeter {

    private static final Pattern PAGE_REF = Pattern.compile("pageNo\":(\\d+)");
    private static final int MAX_SUMMARY_CHARS = 720;

    private SessionContextBudgeter() {
    }

    /**
     * 统一的中英文混合 Token 估算口径，确保压缩前后的节省统计可比。
     */
    public static int estimateTokens(String text) {
        if (text == null || text.isBlank()) {
            return 0;
        }
        int cjk = 0;
        int other = 0;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (isCjk(ch)) {
                cjk++;
            } else {
                other++;
            }
        }
        return Math.max(1, (int) Math.ceil(cjk * 1.15 + other * 0.30));
    }

    public static int estimateTurnTokens(TutorTurnEntity turn) {
        return estimateTokens(turn.getQuestion()) + estimateTokens(turn.getAnswer()) + 8;
    }

    public static List<TutorTurnEntity> filterActiveTurns(
            List<TutorTurnEntity> allTurnsAsc,
            SessionCompactionEntity latestCompaction) {
        if (allTurnsAsc == null || allTurnsAsc.isEmpty()) {
            return List.of();
        }
        long threshold = latestCompaction == null || latestCompaction.getCompactedThroughTurnId() == null
                ? 0L : latestCompaction.getCompactedThroughTurnId();
        return allTurnsAsc.stream()
                .filter(t -> t.getId() != null && t.getId() > threshold)
                .toList();
    }

    public static BudgetSnapshot measureBudget(
            List<TutorTurnEntity> allTurnsAsc,
            SessionCompactionEntity latestCompaction,
            int totalTokensSavedHistory,
            int maxContextTokens,
            int systemReserveTokens,
            int keepRecentTurns,
            double suggestRatio) {
        int safeMax = Math.max(512, maxContextTokens);
        int safeReserve = Math.max(64, Math.min(safeMax / 2, systemReserveTokens));
        int safeKeep = Math.max(1, keepRecentTurns);

        List<TutorTurnEntity> activeTurns = filterActiveTurns(allTurnsAsc, latestCompaction);
        String latestSummary = latestCompaction == null ? "" : nullToEmpty(latestCompaction.getSummaryText());
        int summaryTokens = estimateTokens(latestSummary);
        int activeTurnTokens = activeTurns.stream().mapToInt(SessionContextBudgeter::estimateTurnTokens).sum();
        int totalUsedTokens = safeReserve + summaryTokens + activeTurnTokens;
        int remainingTokens = Math.max(0, safeMax - totalUsedTokens);
        double ratio = Math.round((totalUsedTokens * 10000.0) / safeMax) / 10000.0;
        int totalCompactedCount = allTurnsAsc == null ? 0 : Math.max(0, allTurnsAsc.size() - activeTurns.size());
        boolean shouldCompact = ratio >= suggestRatio && activeTurns.size() > safeKeep;

        return new BudgetSnapshot(
                safeMax,
                safeReserve,
                summaryTokens,
                activeTurnTokens,
                totalUsedTokens,
                remainingTokens,
                ratio,
                activeTurns.size(),
                totalCompactedCount,
                safeKeep,
                shouldCompact,
                latestSummary,
                Math.max(0, totalTokensSavedHistory)
        );
    }

    public static CompactionPlan planCompaction(
            List<TutorTurnEntity> allTurnsAsc,
            SessionCompactionEntity latestCompaction,
            int systemReserveTokens,
            int keepRecentTurns) {
        int safeKeep = Math.max(1, keepRecentTurns);
        List<TutorTurnEntity> activeTurns = filterActiveTurns(allTurnsAsc, latestCompaction);
        if (activeTurns.size() <= safeKeep) {
            int summaryTokens = latestCompaction == null ? 0 : estimateTokens(latestCompaction.getSummaryText());
            int total = systemReserveTokens + summaryTokens
                    + activeTurns.stream().mapToInt(SessionContextBudgeter::estimateTurnTokens).sum();
            return CompactionPlan.skipped(total, safeKeep);
        }

        int splitIdx = activeTurns.size() - safeKeep;
        List<TutorTurnEntity> toCompact = activeTurns.subList(0, splitIdx);
        List<TutorTurnEntity> kept = activeTurns.subList(splitIdx, activeTurns.size());

        String previousSummary = latestCompaction == null ? "" : nullToEmpty(latestCompaction.getSummaryText());
        int prevSummaryTokens = estimateTokens(previousSummary);
        int activeBeforeTokens = activeTurns.stream().mapToInt(SessionContextBudgeter::estimateTurnTokens).sum();
        int tokensBefore = systemReserveTokens + prevSummaryTokens + activeBeforeTokens;

        String summaryText = buildStructuredSummary(previousSummary, toCompact);
        int newSummaryTokens = estimateTokens(summaryText);
        int keptTokens = kept.stream().mapToInt(SessionContextBudgeter::estimateTurnTokens).sum();
        int tokensAfter = systemReserveTokens + newSummaryTokens + keptTokens;
        int tokensSaved = Math.max(0, tokensBefore - tokensAfter);

        Long throughTurnId = toCompact.getLast().getId();
        return new CompactionPlan(
                true,
                throughTurnId,
                toCompact.size(),
                kept.size(),
                summaryText,
                tokensBefore,
                tokensAfter,
                tokensSaved
        );
    }

    public static String buildStructuredSummary(String previousSummary, List<TutorTurnEntity> toCompact) {
        Set<String> keyQuestions = new LinkedHashSet<>();
        Set<String> citedPages = new LinkedHashSet<>();
        List<String> progressNotes = new ArrayList<>();

        if (previousSummary != null && !previousSummary.isBlank()) {
            progressNotes.add(compactLine(previousSummary.replaceAll("\\R+", " "), 200));
        }

        for (TutorTurnEntity turn : toCompact) {
            String q = compactLine(turn.getQuestion(), 42);
            if (!q.isBlank()) {
                keyQuestions.add(q);
            }
            if (turn.getCitationsJson() != null) {
                Matcher matcher = PAGE_REF.matcher(turn.getCitationsJson());
                while (matcher.find()) {
                    citedPages.add("P." + matcher.group(1));
                }
            }
        }

        TutorTurnEntity lastCompacted = toCompact.getLast();
        String lastTakeaway = compactLine(lastCompacted.getAnswer(), 96);

        StringBuilder sb = new StringBuilder();
        sb.append("【阶段学习摘要】已回顾 ").append(toCompact.size()).append(" 轮早期问答");
        if (!citedPages.isEmpty()) {
            sb.append("（涉及教材页码：").append(String.join("、", citedPages)).append("）");
        }
        sb.append("。\n");
        if (!progressNotes.isEmpty()) {
            sb.append("前期进度：").append(progressNotes.getFirst()).append("\n");
        }
        if (!keyQuestions.isEmpty()) {
            sb.append("已讨论问题：");
            int added = 0;
            for (String q : keyQuestions) {
                if (added >= 6) {
                    sb.append(" 等");
                    break;
                }
                if (added > 0) {
                    sb.append("；");
                }
                sb.append(q);
                added++;
            }
            sb.append("\n");
        }
        if (!lastTakeaway.isBlank()) {
            sb.append("衔接要点：").append(lastTakeaway);
        }
        String result = sb.toString().strip();
        return result.length() > MAX_SUMMARY_CHARS ? result.substring(0, MAX_SUMMARY_CHARS) + "..." : result;
    }

    public static String composeConversationContext(String summaryText, List<TutorTurnEntity> activeTurns) {
        StringBuilder sb = new StringBuilder();
        if (summaryText != null && !summaryText.isBlank()) {
            sb.append(summaryText.strip()).append("\n\n");
        }
        if (activeTurns != null && !activeTurns.isEmpty()) {
            sb.append("最近对话记录：\n");
            for (TutorTurnEntity turn : activeTurns) {
                sb.append("学生：").append(compactLine(turn.getQuestion(), 120)).append("\n");
                sb.append("老师：").append(compactLine(turn.getAnswer(), 180)).append("\n");
            }
        }
        return sb.toString().strip();
    }

    private static boolean isCjk(char ch) {
        Character.UnicodeBlock block = Character.UnicodeBlock.of(ch);
        return block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS
                || block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A
                || block == Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS;
    }

    private static String compactLine(String raw, int maxLen) {
        String clean = raw == null ? "" : raw.strip().replaceAll("\\s+", " ");
        return clean.length() <= maxLen ? clean : clean.substring(0, maxLen) + "...";
    }

    private static String nullToEmpty(String raw) {
        return raw == null ? "" : raw;
    }

    public record BudgetSnapshot(
            int maxContextTokens,
            int systemReserveTokens,
            int summaryTokens,
            int activeTurnTokens,
            int totalUsedTokens,
            int remainingTokens,
            double utilizationRatio,
            int activeTurnCount,
            int compactedTurnCount,
            int keepRecentTurns,
            boolean shouldCompact,
            String latestSummary,
            int totalTokensSaved) {
    }

    public record CompactionPlan(
            boolean shouldApply,
            Long compactedThroughTurnId,
            int compactedTurnCount,
            int keptRecentTurns,
            String summaryText,
            int tokensBefore,
            int tokensAfter,
            int tokensSaved) {

        static CompactionPlan skipped(int currentTokens, int keepRecentTurns) {
            return new CompactionPlan(false, null, 0, keepRecentTurns, "", currentTokens, currentTokens, 0);
        }
    }
}
