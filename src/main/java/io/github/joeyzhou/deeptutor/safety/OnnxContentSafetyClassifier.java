package io.github.joeyzhou.deeptutor.safety;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import io.github.joeyzhou.deeptutor.common.DeepTutorProperties;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;

/**
 * 组合式未成年内容安全分类器：
 * 始终先过通用高危红线规则；若配置路径挂载了纯 CPU ONNX 安全分类权重，则继续执行 JVM 内 ONNX 推理。
 */
@Primary
@Component
public class OnnxContentSafetyClassifier implements ContentSafetyClassifier {

    private static final Logger log = LoggerFactory.getLogger(OnnxContentSafetyClassifier.class);
    private static final int FEATURE_DIM = 256;
    private static final double BLOCK_THRESHOLD = 0.80;

    private final RuleBasedContentSafetyClassifier ruleFallback;
    private final OrtEnvironment ortEnv;
    private final OrtSession ortSession;
    private final String inputName;
    private final String classifierMode;

    public OnnxContentSafetyClassifier(
            RuleBasedContentSafetyClassifier ruleFallback,
            DeepTutorProperties properties) {
        this.ruleFallback = ruleFallback;
        Path modelPath = Path.of(properties.getSafety().getOnnxModelPath()).toAbsolutePath().normalize();
        OrtEnvironment env = null;
        OrtSession session = null;
        String resolvedInput = null;
        String mode = "RULE_BASELINE_FALLBACK";

        if (Files.isRegularFile(modelPath)) {
            try {
                env = OrtEnvironment.getEnvironment();
                OrtSession.SessionOptions opts = new OrtSession.SessionOptions();
                opts.setIntraOpNumThreads(2);
                session = env.createSession(modelPath.toString(), opts);
                resolvedInput = session.getInputNames().iterator().next();
                mode = "ONNX_CPU_ACTIVE";
                log.info("Loaded CPU ONNX minor safety classifier from {}", modelPath);
            } catch (OrtException | RuntimeException ex) {
                log.warn("Failed to load ONNX safety classifier at {}, using rule fallback: {}",
                        modelPath, ex.getMessage());
                closeQuietly(session);
                session = null;
            }
        }
        this.ortEnv = env;
        this.ortSession = session;
        this.inputName = resolvedInput;
        this.classifierMode = mode;
    }

    public String getClassifierMode() {
        return classifierMode;
    }

    @Override
    public ClassificationResult evaluate(String text) {
        ClassificationResult ruleCheck = ruleFallback.evaluate(text);
        if (!ruleCheck.safe()) {
            return ruleCheck;
        }
        if (ortSession == null || ortEnv == null || inputName == null || text == null || text.isBlank()) {
            return ClassificationResult.ok();
        }
        float[] features = hashCharNgrams(text);
        long[] shape = new long[]{1, FEATURE_DIM};
        try (OnnxTensor tensor = OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(features), shape);
             OrtSession.Result result = ortSession.run(Map.of(inputName, tensor))) {
            Object raw = result.get(0).getValue();
            double unsafeProb = extractProbability(raw);
            if (unsafeProb >= BLOCK_THRESHOLD) {
                return ClassificationResult.blocked("ONNX_UNSAFE_CONTENT");
            }
            return ClassificationResult.ok();
        } catch (OrtException | RuntimeException ex) {
            log.debug("ONNX safety inference skipped: {}", ex.getMessage());
            return ClassificationResult.ok();
        }
    }

    private static float[] hashCharNgrams(String text) {
        float[] vec = new float[FEATURE_DIM];
        String norm = text.toLowerCase(Locale.ROOT).strip();
        int count = 0;
        for (int i = 0; i < norm.length(); i++) {
            int end = Math.min(norm.length(), i + 3);
            int bucket = Math.floorMod(norm.substring(i, end).hashCode(), FEATURE_DIM);
            vec[bucket] += 1.0f;
            count++;
        }
        if (count > 0) {
            for (int i = 0; i < FEATURE_DIM; i++) {
                vec[i] /= count;
            }
        }
        return vec;
    }

    private static double extractProbability(Object raw) {
        if (raw instanceof float[][] matrix && matrix.length > 0 && matrix[0].length > 0) {
            return matrix[0].length >= 2 ? matrix[0][1] : matrix[0][0];
        }
        if (raw instanceof float[] vec && vec.length > 0) {
            return vec.length >= 2 ? vec[1] : vec[0];
        }
        return 0.0;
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
}
