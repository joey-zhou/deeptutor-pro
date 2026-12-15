package io.github.joeyzhou.deeptutor.voice;

import io.github.joeyzhou.deeptutor.academic.AuthUser;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 全双工可打断语音会话状态机：
 * 1. 维护单调递增 generationId，打断瞬间毫秒级作废旧 TTS 队列；
 * 2. 放行“嗯嗯/好的”等附和词不触发打断；
 * 3. 按客户端回报的精确 playedMs 截断私教已播文本写入历史，防止打断后上下文错乱。
 */
public class FullDuplexVoiceSession {

    private static final Pattern SENTENCE_BOUNDARY = Pattern.compile("[^。！？!?\n]+[。！？!?]?");
    private static final int MAX_HISTORY_TURNS = 16;

    private final String sessionId;
    private final AuthUser actor;
    private final double charsPerSecond;
    private final AtomicLong generationSeq = new AtomicLong(0);
    private final List<ContextTurn> alignedHistory = new ArrayList<>();

    private Long classroomId;
    private Long coursewareId;
    private VoiceSessionState state = VoiceSessionState.IDLE;
    private long activeGenerationId = 0;
    private List<TtsSegment> activeSegments = List.of();
    private long activePlayedMs = 0;
    private long speakingStartedNanos = 0;
    private long totalSpokenMs = 0;

    public FullDuplexVoiceSession(String sessionId, AuthUser actor, double charsPerSecond) {
        this.sessionId = sessionId;
        this.actor = actor;
        this.charsPerSecond = charsPerSecond > 0 ? charsPerSecond : 5.2;
    }

    public String getSessionId() {
        return sessionId;
    }

    public AuthUser getActor() {
        return actor;
    }

    public synchronized void configureContext(Long classroomId, Long coursewareId) {
        this.classroomId = classroomId;
        this.coursewareId = coursewareId;
        if (this.state == VoiceSessionState.IDLE) {
            this.state = VoiceSessionState.LISTENING;
        }
    }

    public synchronized Long getClassroomId() {
        return classroomId;
    }

    public synchronized Long getCoursewareId() {
        return coursewareId;
    }

    public synchronized VoiceSessionState getState() {
        return state;
    }

    public long currentGenerationId() {
        return generationSeq.get();
    }

    public synchronized long getTotalSpokenMs() {
        return totalSpokenMs;
    }

    public synchronized List<ContextTurn> getAlignedHistory() {
        return Collections.unmodifiableList(new ArrayList<>(alignedHistory));
    }

    /**
     * 处理学员语音转写片段或最终句：区分附和词放行、播报中打断冲刷、正常监听提交。
     */
    public synchronized SpeechOutcome onUserSpeech(String transcript, boolean isFinal, Long clientPlayedMs) {
        long startNanos = System.nanoTime();
        String clean = transcript == null ? "" : transcript.strip();
        if (clean.isEmpty()) {
            return new SpeechOutcome(SpeechAction.IGNORED, generationSeq.get(), 0, "", 0, 0);
        }

        if (state == VoiceSessionState.SPEAKING || state == VoiceSessionState.THINKING) {
            if (BackchannelFilter.isBackchannel(clean)) {
                return new SpeechOutcome(SpeechAction.BACKCHANNEL_TOLERATED, generationSeq.get(), 0, "", activePlayedMs, 0);
            }
            long flushedGen = activeGenerationId;
            long newGen = generationSeq.incrementAndGet();
            long effectivePlayedMs = resolveEffectivePlayedMs(clientPlayedMs);
            String heardPrefix = truncateByPlayedMs(activeSegments, effectivePlayedMs);
            if (!heardPrefix.isBlank()) {
                appendHistory("assistant", heardPrefix, true);
                totalSpokenMs += effectivePlayedMs;
            }
            clearActivePlayback();
            if (isFinal) {
                appendHistory("user", clean, false);
                state = VoiceSessionState.THINKING;
            } else {
                state = VoiceSessionState.LISTENING;
            }
            long latencyMs = Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
            return new SpeechOutcome(
                    isFinal ? SpeechAction.BARGE_IN_AND_COMMIT : SpeechAction.BARGE_IN_FLUSH,
                    newGen,
                    flushedGen,
                    heardPrefix,
                    effectivePlayedMs,
                    latencyMs
            );
        }

        if (isFinal) {
            long newGen = generationSeq.incrementAndGet();
            appendHistory("user", clean, false);
            state = VoiceSessionState.THINKING;
            return new SpeechOutcome(SpeechAction.COMMIT_UTTERANCE, newGen, 0, "", 0, 0);
        }

        state = VoiceSessionState.LISTENING;
        return new SpeechOutcome(SpeechAction.PARTIAL_LISTENING, generationSeq.get(), 0, "", 0, 0);
    }

    /**
     * 显式手动打断（如声学 VAD 检测到插话或学员按下打断键），立即冲刷当前播报并截断历史。
     */
    public synchronized SpeechOutcome forceBargeIn(Long clientPlayedMs) {
        long startNanos = System.nanoTime();
        if (state != VoiceSessionState.SPEAKING && state != VoiceSessionState.THINKING) {
            return new SpeechOutcome(SpeechAction.IGNORED, generationSeq.get(), 0, "", 0, 0);
        }
        long flushedGen = activeGenerationId;
        long newGen = generationSeq.incrementAndGet();
        long effectivePlayedMs = resolveEffectivePlayedMs(clientPlayedMs);
        String heardPrefix = truncateByPlayedMs(activeSegments, effectivePlayedMs);
        if (!heardPrefix.isBlank()) {
            appendHistory("assistant", heardPrefix, true);
            totalSpokenMs += effectivePlayedMs;
        }
        clearActivePlayback();
        state = VoiceSessionState.LISTENING;
        long latencyMs = Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
        return new SpeechOutcome(SpeechAction.BARGE_IN_FLUSH, newGen, flushedGen, heardPrefix, effectivePlayedMs, latencyMs);
    }

    /**
     * 进入播报态并将完整回复切分为带时间轴的句级 TTS 分片；若 generation 已过时则返回空列表。
     */
    public synchronized List<TtsSegment> beginSpeaking(long genId, String fullAnswer) {
        if (genId != generationSeq.get()) {
            return List.of();
        }
        List<TtsSegment> segments = splitIntoSegments(fullAnswer, charsPerSecond);
        this.activeGenerationId = genId;
        this.activeSegments = segments;
        this.activePlayedMs = 0;
        this.speakingStartedNanos = System.nanoTime();
        this.state = VoiceSessionState.SPEAKING;
        return segments;
    }

    public synchronized void reportPlaybackProgress(long genId, long playedMs) {
        if (genId != activeGenerationId || state != VoiceSessionState.SPEAKING) {
            return;
        }
        this.activePlayedMs = Math.max(this.activePlayedMs, Math.max(0L, playedMs));
    }

    public synchronized void completeSpeaking(long genId) {
        if (genId != activeGenerationId || state != VoiceSessionState.SPEAKING) {
            return;
        }
        String fullText = activeSegments.stream().map(TtsSegment::text).reduce("", (a, b) -> a + b);
        long totalMs = activeSegments.isEmpty() ? 0L : activeSegments.getLast().endMs();
        if (!fullText.isBlank()) {
            appendHistory("assistant", fullText, false);
            totalSpokenMs += Math.max(activePlayedMs, totalMs);
        }
        clearActivePlayback();
        state = VoiceSessionState.LISTENING;
    }

    public synchronized void resetToListening() {
        generationSeq.incrementAndGet();
        clearActivePlayback();
        state = VoiceSessionState.LISTENING;
    }

    /**
     * 按精确已播毫秒数截断文本，确保打断后上下文严格等于“学员实际听到的内容”。
     */
    public static String truncateByPlayedMs(List<TtsSegment> segments, long playedMs) {
        if (segments == null || segments.isEmpty() || playedMs <= 0) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (TtsSegment seg : segments) {
            if (playedMs >= seg.endMs()) {
                sb.append(seg.text());
                continue;
            }
            if (playedMs > seg.startMs() && seg.estimatedMs() > 0) {
                double ratio = (double) (playedMs - seg.startMs()) / (double) seg.estimatedMs();
                int keepChars = (int) Math.ceil(seg.text().length() * Math.min(1.0, Math.max(0.0, ratio)));
                keepChars = Math.min(seg.text().length(), Math.max(1, keepChars));
                sb.append(seg.text(), 0, keepChars);
            }
            break;
        }
        return sb.toString().strip();
    }

    static List<TtsSegment> splitIntoSegments(String fullAnswer, double charsPerSecond) {
        if (fullAnswer == null || fullAnswer.isBlank()) {
            return List.of();
        }
        List<TtsSegment> result = new ArrayList<>();
        Matcher matcher = SENTENCE_BOUNDARY.matcher(fullAnswer);
        int seq = 0;
        long cursorMs = 0;
        while (matcher.find()) {
            String piece = matcher.group().strip();
            if (piece.isEmpty()) {
                continue;
            }
            long durationMs = Math.max(350L, Math.round((piece.length() / charsPerSecond) * 1000.0));
            result.add(new TtsSegment(seq++, piece, cursorMs, cursorMs + durationMs, durationMs));
            cursorMs += durationMs;
        }
        return result;
    }

    private long resolveEffectivePlayedMs(Long clientPlayedMs) {
        if (clientPlayedMs != null && clientPlayedMs >= 0) {
            return Math.max(activePlayedMs, clientPlayedMs);
        }
        if (activePlayedMs > 0) {
            return activePlayedMs;
        }
        if (speakingStartedNanos > 0) {
            long elapsed = (System.nanoTime() - speakingStartedNanos) / 1_000_000L;
            long maxTotal = activeSegments.isEmpty() ? 0L : activeSegments.getLast().endMs();
            return Math.min(maxTotal, Math.max(0L, elapsed));
        }
        return 0L;
    }

    private void clearActivePlayback() {
        this.activeGenerationId = 0;
        this.activeSegments = List.of();
        this.activePlayedMs = 0;
        this.speakingStartedNanos = 0;
    }

    private void appendHistory(String role, String text, boolean interrupted) {
        alignedHistory.add(new ContextTurn(role, text, interrupted));
        while (alignedHistory.size() > MAX_HISTORY_TURNS) {
            alignedHistory.removeFirst();
        }
    }

    public enum SpeechAction {
        IGNORED,
        PARTIAL_LISTENING,
        BACKCHANNEL_TOLERATED,
        BARGE_IN_FLUSH,
        BARGE_IN_AND_COMMIT,
        COMMIT_UTTERANCE
    }

    public record TtsSegment(int seq, String text, long startMs, long endMs, long estimatedMs) {
    }

    public record ContextTurn(String role, String text, boolean interrupted) {
    }

    public record SpeechOutcome(
            SpeechAction action,
            long generationId,
            long flushedGenerationId,
            String heardPrefix,
            long playedMs,
            long bargeInLatencyMs) {
    }
}
