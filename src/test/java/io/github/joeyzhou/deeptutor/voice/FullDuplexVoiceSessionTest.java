package io.github.joeyzhou.deeptutor.voice;

import io.github.joeyzhou.deeptutor.academic.AudienceType;
import io.github.joeyzhou.deeptutor.academic.AuthUser;
import io.github.joeyzhou.deeptutor.academic.RoleType;
import io.github.joeyzhou.deeptutor.common.DeepTutorProperties;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class FullDuplexVoiceSessionTest {

    @Test
    void toleratesBackchannelsFlushesOnBargeInAndTruncatesContextByPlayedMs() {
        AuthUser student = new AuthUser(10L, 1L, "student_1", "陈同学", RoleType.STUDENT, AudienceType.AUDIENCE_ADULT);
        FullDuplexVoiceSession session = new FullDuplexVoiceSession("ws-1", student, 5.0);
        session.configureContext(100L, 200L);
        assertThat(session.getState()).isEqualTo(VoiceSessionState.LISTENING);

        // 1. 学员提交首个问题 -> 进入 THINKING 并生成 generation 1
        FullDuplexVoiceSession.SpeechOutcome commit = session.onUserSpeech("抛物线顶点公式怎么配？", true, null);
        assertThat(commit.action()).isEqualTo(FullDuplexVoiceSession.SpeechAction.COMMIT_UTTERANCE);
        assertThat(commit.generationId()).isEqualTo(1L);
        assertThat(session.getState()).isEqualTo(VoiceSessionState.THINKING);

        // 2. 私教开始播报三句回复
        String fullAnswer = "先看教材第二页顶点式定义。把二次项系数提到括号外面。再配方补上一次项系数一半的平方。";
        List<FullDuplexVoiceSession.TtsSegment> segments = session.beginSpeaking(1L, fullAnswer);
        assertThat(segments).hasSize(3);
        assertThat(session.getState()).isEqualTo(VoiceSessionState.SPEAKING);

        // 3. 播报中收到“嗯嗯 / 好的 / 明白 / uh-huh”等附和词 -> 放行不打断，generation 不变
        assertThat(BackchannelFilter.isBackchannel("嗯嗯")).isTrue();
        assertThat(BackchannelFilter.isBackchannel("好的。")).isTrue();
        assertThat(BackchannelFilter.isBackchannel("uh-huh")).isTrue();
        assertThat(BackchannelFilter.isBackchannel("等等，为什么提系数？")).isFalse();

        FullDuplexVoiceSession.SpeechOutcome ack = session.onUserSpeech("嗯嗯，好的", false, 1500L);
        assertThat(ack.action()).isEqualTo(FullDuplexVoiceSession.SpeechAction.BACKCHANNEL_TOLERATED);
        assertThat(session.currentGenerationId()).isEqualTo(1L);
        assertThat(session.getState()).isEqualTo(VoiceSessionState.SPEAKING);

        // 4. 客户端汇报已播完第 1 句并播到第 2 句一半时，学员真实插话打断
        long midSecondSentenceMs = segments.get(1).startMs() + segments.get(1).estimatedMs() / 2;
        session.reportPlaybackProgress(1L, midSecondSentenceMs);

        FullDuplexVoiceSession.SpeechOutcome bargeIn = session.onUserSpeech("等等，第二步负号为什么变了？", true, midSecondSentenceMs);
        assertThat(bargeIn.action()).isEqualTo(FullDuplexVoiceSession.SpeechAction.BARGE_IN_AND_COMMIT);
        assertThat(bargeIn.flushedGenerationId()).isEqualTo(1L);
        assertThat(bargeIn.generationId()).isEqualTo(2L);
        assertThat(bargeIn.playedMs()).isEqualTo(midSecondSentenceMs);
        assertThat(bargeIn.bargeInLatencyMs()).isLessThan(100L);

        // 已播截断文本必须完整包含第 1 句、仅包含第 2 句前半段、且绝不包含未播出的第 3 句
        assertThat(bargeIn.heardPrefix()).contains("先看教材第二页顶点式定义。");
        assertThat(bargeIn.heardPrefix()).doesNotContain("再配方补上一次项系数一半的平方");

        // 过期的 generation 1 无法再进入播报
        assertThat(session.beginSpeaking(1L, "过时回复")).isEmpty();

        // 对齐历史中准确记录：user(1) -> assistant(截断, interrupted=true) -> user(2)
        List<FullDuplexVoiceSession.ContextTurn> history = session.getAlignedHistory();
        assertThat(history).hasSize(3);
        assertThat(history.get(1).role()).isEqualTo("assistant");
        assertThat(history.get(1).interrupted()).isTrue();
        assertThat(history.get(1).text()).isEqualTo(bargeIn.heardPrefix());
        assertThat(history.get(2).text()).isEqualTo("等等，第二步负号为什么变了？");
    }

    @Test
    void detectsSpeechActivityAndSilenceEndpointFromPcmFrames() {
        DeepTutorProperties props = new DeepTutorProperties();
        props.getVoice().setTurnModelPath("./target/non-existent-voice-edge.onnx");
        props.getVoice().setSilenceCommitMs(400);
        props.getVoice().setVadRmsThreshold(0.02);

        AcousticEndpointDetector detector = new AcousticEndpointDetector(props);
        assertThat(detector.getDetectorMode()).isEqualTo("ACOUSTIC_RMS_FALLBACK");

        AcousticEndpointDetector.EndpointTracker tracker = detector.newTracker();
        byte[] loudFrame = synthesizeTonePcm16(3200, 10000);   // 100ms loud frame
        byte[] silentFrame = synthesizeTonePcm16(3200, 0);     // 100ms silent frame

        // 尚未说话前的静音帧不触发判停
        assertThat(detector.analyzePcm16(silentFrame, 100, tracker).turnComplete()).isFalse();

        // 说话活跃帧不判停
        AcousticEndpointDetector.FrameDecision active = detector.analyzePcm16(loudFrame, 100, tracker);
        assertThat(active.speechActive()).isTrue();
        assertThat(active.turnComplete()).isFalse();

        // 持续静音累计达到 400ms 时精准触发判停
        assertThat(detector.analyzePcm16(silentFrame, 150, tracker).turnComplete()).isFalse();
        assertThat(detector.analyzePcm16(silentFrame, 150, tracker).turnComplete()).isFalse();
        AcousticEndpointDetector.FrameDecision end = detector.analyzePcm16(silentFrame, 150, tracker);
        assertThat(end.speechActive()).isFalse();
        assertThat(end.turnComplete()).isTrue();
    }

    private static byte[] synthesizeTonePcm16(int sampleCount, int amplitude) {
        byte[] pcm = new byte[sampleCount * 2];
        for (int i = 0; i < sampleCount; i++) {
            short val = (short) Math.round(amplitude * Math.sin(2.0 * Math.PI * 440.0 * i / 16000.0));
            pcm[i * 2] = (byte) (val & 0xFF);
            pcm[i * 2 + 1] = (byte) ((val >> 8) & 0xFF);
        }
        return pcm;
    }
}
