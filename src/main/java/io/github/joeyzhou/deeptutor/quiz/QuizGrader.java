package io.github.joeyzhou.deeptutor.quiz;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * 随堂测验纯算法判分器：
 * 支持 single_choice（单选）与 multiple_select（多选：全对 1.00，漏选无错选按开关给部分分，含任一错选 0.00）。
 */
public final class QuizGrader {

    public static final String TYPE_SINGLE = "single_choice";
    public static final String TYPE_MULTIPLE = "multiple_select";

    public static final String STATUS_FULL = "FULL";
    public static final String STATUS_PARTIAL = "PARTIAL";
    public static final String STATUS_WRONG = "WRONG";

    private QuizGrader() {
    }

    public static String normalizeType(String raw) {
        return TYPE_MULTIPLE.equalsIgnoreCase(raw == null ? "" : raw.strip()) ? TYPE_MULTIPLE : TYPE_SINGLE;
    }

    public static List<Integer> normalizeIndices(List<Integer> raw, int optionCount) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        Set<Integer> sorted = new TreeSet<>();
        for (Integer idx : raw) {
            if (idx != null && idx >= 0 && (optionCount <= 0 || idx < optionCount)) {
                sorted.add(idx);
            }
        }
        return List.copyOf(sorted);
    }

    public static GradeResult grade(
            String questionType,
            List<Integer> correctIndices,
            List<Integer> selectedIndices,
            int optionCount,
            boolean allowPartialCredit) {
        List<Integer> correct = normalizeIndices(correctIndices, optionCount);
        List<Integer> selected = normalizeIndices(selectedIndices, optionCount);

        if (TYPE_SINGLE.equals(normalizeType(questionType))) {
            int expected = correct.isEmpty() ? -1 : correct.getFirst();
            int actual = selected.isEmpty() ? -1 : selected.getFirst();
            boolean ok = expected >= 0 && actual == expected;
            return new GradeResult(ok, ok ? BigDecimal.ONE.setScale(2, RoundingMode.HALF_UP) : zeroPoints(),
                    ok ? STATUS_FULL : STATUS_WRONG, selected, correct);
        }

        if (correct.isEmpty() || selected.isEmpty()) {
            return new GradeResult(false, zeroPoints(), STATUS_WRONG, selected, correct);
        }

        Set<Integer> correctSet = Set.copyOf(correct);
        boolean hasWrongChoice = selected.stream().anyMatch(i -> !correctSet.contains(i));
        if (hasWrongChoice) {
            // 多选题只要包含任一错误项即判零分，避免全选套利
            return new GradeResult(false, zeroPoints(), STATUS_WRONG, selected, correct);
        }

        if (selected.size() == correct.size()) {
            return new GradeResult(true, BigDecimal.ONE.setScale(2, RoundingMode.HALF_UP),
                    STATUS_FULL, selected, correct);
        }

        if (allowPartialCredit) {
            BigDecimal partial = BigDecimal.valueOf(selected.size())
                    .divide(BigDecimal.valueOf(correct.size()), 2, RoundingMode.HALF_UP);
            return new GradeResult(false, partial, STATUS_PARTIAL, selected, correct);
        }
        return new GradeResult(false, zeroPoints(), STATUS_WRONG, selected, correct);
    }

    private static BigDecimal zeroPoints() {
        return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    }

    public record GradeResult(
            boolean correct,
            BigDecimal scoreRatio,
            String gradeStatus,
            List<Integer> normalizedSelected,
            List<Integer> normalizedCorrect) {
    }
}
