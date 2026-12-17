package io.github.joeyzhou.deeptutor.voice;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import io.github.joeyzhou.deeptutor.common.DeepTutorProperties;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * 声学端点判停器：
 * 当 ./models/voice-edge-clean.onnx（100% Clean-Room Apache-2.0 权重）存在时启用纯 CPU ONNX Runtime 推理；
 * 未放置外部模型权重时平滑回退至 16kHz PCM 能量与静音时长判停，确保单仓零配置独立运行。
 */
@Component
public class AcousticEndpointDetector {

    private static final Logger log = LoggerFactory.getLogger(AcousticEndpointDetector.class);

    private final DeepTutorProperties properties;
    private final OrtEnvironment ortEnv;
    private final OrtSession ortSession;
    private final String inputName;
    private final String detectorMode;

    public AcousticEndpointDetector(DeepTutorProperties properties) {
        this.properties = properties;
        Path modelPath = Path.of(properties.getVoice().getTurnModelPath()).toAbsolutePath().normalize();
        OrtEnvironment env = null;
        OrtSession session = null;
        String resolvedInput = null;
        String mode = "ACOUSTIC_RMS_FALLBACK";

        if (Files.isRegularFile(modelPath)) {
            try {
                env = OrtEnvironment.getEnvironment();
                OrtSession.SessionOptions opts = new OrtSession.SessionOptions();
                opts.setIntraOpNumThreads(2);
                session = env.createSession(modelPath.toString(), opts);
                resolvedInput = session.getInputNames().iterator().next();
                mode = "ONNX_VOICE_EDGE";
                log.info("Loaded clean-room ONNX voice turn model from {}", modelPath);
            } catch (OrtException | RuntimeException ex) {
                log.warn("Failed to initialize ONNX voice turn model at {}, using RMS fallback: {}",
                        modelPath, ex.getMessage());
                closeQuietly(session);
                session = null;
            }
        }
        this.ortEnv = env;
        this.ortSession = session;
        this.inputName = resolvedInput;
        this.detectorMode = mode;
    }

    public String getDetectorMode() {
        return detectorMode;
    }

    public EndpointTracker newTracker() {
        return new EndpointTracker(
                properties.getVoice().getVadRmsThreshold(),
                properties.getVoice().getSilenceCommitMs()
        );
    }

    /**
     * 对 16kHz 16-bit 小端 PCM 音频帧执行语音活跃与停顿判停评估。
     */
    public FrameDecision analyzePcm16(byte[] pcm16Le, int frameDurationMs, EndpointTracker tracker) {
        float[] samples = decodePcm16(pcm16Le);
        double rms = computeRms(samples);
        boolean speechActive = rms >= tracker.rmsThreshold;

        if (ortSession != null && ortEnv != null && inputName != null && samples.length > 0) {
            Double onnxProb = runOnnxTurnProbability(samples);
            if (onnxProb != null) {
                // ONNX 端点模型输出“用户已说完”概率 >= 0.72 时直接触发自然判停
                boolean onnxComplete = tracker.hadSpeech && onnxProb >= 0.72;
                tracker.update(speechActive, frameDurationMs);
                long consecutiveSpeech = tracker.consecutiveSpeechMs;
                long trailingSilence = tracker.trailingSilenceMs;
                if (onnxComplete) {
                    tracker.reset();
                }
                return new FrameDecision(speechActive, onnxComplete, round4(rms), trailingSilence, consecutiveSpeech, detectorMode);
            }
        }

        boolean turnComplete = tracker.update(speechActive, frameDurationMs);
        long trailingSilence = tracker.trailingSilenceMs;
        long consecutiveSpeech = tracker.consecutiveSpeechMs;
        if (turnComplete) {
            tracker.reset();
        }
        return new FrameDecision(speechActive, turnComplete, round4(rms), trailingSilence, consecutiveSpeech, detectorMode);
    }

    private Double runOnnxTurnProbability(float[] samples) {
        long[] shape = new long[]{1, samples.length};
        try (OnnxTensor tensor = OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(samples), shape);
             OrtSession.Result result = ortSession.run(Map.of(inputName, tensor))) {
            Object raw = result.get(0).getValue();
            if (raw instanceof float[][] matrix && matrix.length > 0 && matrix[0].length > 0) {
                return (double) matrix[0][0];
            }
            if (raw instanceof float[] vec && vec.length > 0) {
                return (double) vec[0];
            }
            return null;
        } catch (OrtException | RuntimeException ex) {
            log.debug("ONNX voice frame inference skipped, falling back to RMS: {}", ex.getMessage());
            return null;
        }
    }

    static float[] decodePcm16(byte[] pcm16Le) {
        if (pcm16Le == null || pcm16Le.length < 2) {
            return new float[0];
        }
        int count = pcm16Le.length / 2;
        float[] samples = new float[count];
        for (int i = 0; i < count; i++) {
            int low = pcm16Le[i * 2] & 0xFF;
            int high = pcm16Le[i * 2 + 1];
            short sample = (short) ((high << 8) | low);
            samples[i] = sample / 32768.0f;
        }
        return samples;
    }

    static double computeRms(float[] samples) {
        if (samples.length == 0) {
            return 0.0;
        }
        double sumSq = 0.0;
        for (float s : samples) {
            sumSq += (double) s * s;
        }
        return Math.sqrt(sumSq / samples.length);
    }

    private static double round4(double v) {
        return Math.round(v * 10_000.0) / 10_000.0;
    }

    private static void closeQuietly(OrtSession session) {
        if (session != null) {
            try {
                session.close();
            } catch (OrtException ignored) {
                // 忽略清理异常
            }
        }
    }

    @PreDestroy
    void shutdown() {
        closeQuietly(ortSession);
    }

    public static final class EndpointTracker {
        private final double rmsThreshold;
        private final long silenceCommitMs;
        private boolean hadSpeech;
        private long trailingSilenceMs;
        private long consecutiveSpeechMs;

        EndpointTracker(double rmsThreshold, long silenceCommitMs) {
            this.rmsThreshold = rmsThreshold;
            this.silenceCommitMs = silenceCommitMs;
        }

        boolean update(boolean speechActive, int frameDurationMs) {
            int safeDuration = Math.max(10, frameDurationMs);
            if (speechActive) {
                hadSpeech = true;
                trailingSilenceMs = 0;
                consecutiveSpeechMs += safeDuration;
                return false;
            }
            consecutiveSpeechMs = 0;
            if (!hadSpeech) {
                return false;
            }
            trailingSilenceMs += safeDuration;
            return trailingSilenceMs >= silenceCommitMs;
        }

        void reset() {
            hadSpeech = false;
            trailingSilenceMs = 0;
            consecutiveSpeechMs = 0;
        }
    }

    public record FrameDecision(
            boolean speechActive,
            boolean turnComplete,
            double rmsEnergy,
            long trailingSilenceMs,
            long consecutiveSpeechMs,
            String detectorMode) {
    }
}
