package io.github.joeyzhou.deeptutor.quiz;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

/**
 * 标准 SM-2 间隔重复算法：根据作答质量动态计算下次复习间隔与难度系数，
 * 答错时立即重置复习轮次并保底难度系数 1.30，避免遗忘曲线雪崩。
 */
public final class Sm2Scheduler {

    public static final BigDecimal DEFAULT_EASE = new BigDecimal("2.50");
    private static final BigDecimal MIN_EASE = new BigDecimal("1.30");

    private Sm2Scheduler() {
    }

    public static ReviewSchedule schedule(
            int currentRepetitions,
            int currentIntervalDays,
            BigDecimal currentEaseFactor,
            int quality,
            LocalDateTime now) {
        int q = Math.max(0, Math.min(5, quality));
        double ef = currentEaseFactor == null ? DEFAULT_EASE.doubleValue() : currentEaseFactor.doubleValue();
        double nextEfRaw = ef + (0.1 - (5 - q) * (0.08 + (5 - q) * 0.02));
        BigDecimal nextEf = BigDecimal.valueOf(Math.max(MIN_EASE.doubleValue(), nextEfRaw))
                .setScale(2, RoundingMode.HALF_UP);

        int nextReps;
        int nextInterval;
        if (q < 3) {
            nextReps = 0;
            nextInterval = 1;
        } else {
            if (currentRepetitions <= 0) {
                nextInterval = 1;
            } else if (currentRepetitions == 1) {
                nextInterval = 6;
            } else {
                nextInterval = Math.max(1, (int) Math.round(Math.max(1, currentIntervalDays) * nextEf.doubleValue()));
            }
            nextReps = currentRepetitions + 1;
        }

        // 连续稳定掌握 3 次且间隔拉长到 14 天以上时标记为已掌握
        String status = (nextReps >= 3 && nextInterval >= 14) ? "MASTERED" : "DUE";
        LocalDateTime nextReviewAt = now.truncatedTo(ChronoUnit.SECONDS).plusDays(nextInterval);
        return new ReviewSchedule(nextReps, nextInterval, nextEf, nextReviewAt, status);
    }

    public record ReviewSchedule(
            int repetitions,
            int intervalDays,
            BigDecimal easeFactor,
            LocalDateTime nextReviewAt,
            String status) {
    }
}
