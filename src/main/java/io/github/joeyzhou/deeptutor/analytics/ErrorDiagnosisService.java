package io.github.joeyzhou.deeptutor.analytics;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import io.github.joeyzhou.deeptutor.academic.AcademicAccessGuard;
import io.github.joeyzhou.deeptutor.academic.AuthUser;
import io.github.joeyzhou.deeptutor.common.DeepTutorProperties;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 教学错因自动归类服务：
 * 支持挂载纯 CPU ONNX 轻量错因分类小模型（./models/socratic-error-classifier.onnx）；
 * 未挂载外部权重时基于通用语义特征进行 5 类教学错因归类，支撑大班课精准讲评。
 */
@Service
public class ErrorDiagnosisService {

    private static final Logger log = LoggerFactory.getLogger(ErrorDiagnosisService.class);
    private static final int FEATURE_DIM = 256;

    private final ErrorDiagnosisMapper diagnosisMapper;
    private final AcademicAccessGuard accessGuard;
    private final Clock clock;
    private final OrtEnvironment ortEnv;
    private final OrtSession ortSession;
    private final String inputName;
    private final String classifierMode;

    public ErrorDiagnosisService(
            ErrorDiagnosisMapper diagnosisMapper,
            AcademicAccessGuard accessGuard,
            DeepTutorProperties properties,
            Clock clock) {
        this.diagnosisMapper = diagnosisMapper;
        this.accessGuard = accessGuard;
        this.clock = clock;

        Path modelPath = Path.of(properties.getBilling().getErrorModelPath()).toAbsolutePath().normalize();
        OrtEnvironment env = null;
        OrtSession session = null;
        String resolvedInput = null;
        String mode = "HEURISTIC_PEDAGOGY";

        if (Files.isRegularFile(modelPath)) {
            try {
                env = OrtEnvironment.getEnvironment();
                OrtSession.SessionOptions opts = new OrtSession.SessionOptions();
                opts.setIntraOpNumThreads(2);
                session = env.createSession(modelPath.toString(), opts);
                resolvedInput = session.getInputNames().iterator().next();
                mode = "ONNX_ERROR_CLASSIFIER";
                log.info("Loaded CPU ONNX pedagogical error classifier from {}", modelPath);
            } catch (OrtException | RuntimeException ex) {
                log.warn("Failed to load ONNX error classifier at {}, using heuristic fallback: {}",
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

    public ErrorDiagnosisEntity diagnoseAndRecord(
            Long institutionId,
            Long classroomId,
            Long studentId,
            Long turnId,
            String topicName,
            String question) {
        Classification cls = classify(question);
        ErrorDiagnosisEntity entity = new ErrorDiagnosisEntity();
        entity.setInstitutionId(institutionId);
        entity.setClassroomId(classroomId);
        entity.setStudentId(studentId);
        entity.setTurnId(turnId);
        entity.setTopicName(topicName == null || topicName.isBlank() ? "综合知识点" : topicName);
        entity.setErrorCategory(cls.category().name());
        entity.setConfidence(BigDecimal.valueOf(cls.confidence()).setScale(3, RoundingMode.HALF_UP));
        entity.setCreatedAt(LocalDateTime.now(clock));
        diagnosisMapper.insert(entity);
        return entity;
    }

    public ClassroomDiagnosisSummary getClassroomSummary(AuthUser actor, Long classroomId) {
        accessGuard.requireClassroomAccess(actor, classroomId);
        List<ErrorDiagnosisEntity> rows = diagnosisMapper.selectList(new LambdaQueryWrapper<ErrorDiagnosisEntity>()
                .eq(ErrorDiagnosisEntity::getInstitutionId, actor.institutionId())
                .eq(ErrorDiagnosisEntity::getClassroomId, classroomId));

        Map<ErrorCategory, Integer> counts = new EnumMap<>(ErrorCategory.class);
        for (ErrorCategory c : ErrorCategory.values()) {
            counts.put(c, 0);
        }
        for (ErrorDiagnosisEntity row : rows) {
            try {
                ErrorCategory cat = ErrorCategory.valueOf(row.getErrorCategory());
                counts.merge(cat, 1, Integer::sum);
            } catch (IllegalArgumentException ignored) {
                // 忽略未知分类
            }
        }
        List<CategoryStat> stats = counts.entrySet().stream()
                .map(e -> new CategoryStat(e.getKey().name(), e.getKey().label(), e.getValue()))
                .sorted(Comparator.comparingInt(CategoryStat::count).reversed())
                .toList();
        return new ClassroomDiagnosisSummary(classroomId, classifierMode, rows.size(), stats);
    }

    Classification classify(String question) {
        if (ortSession != null && ortEnv != null && inputName != null && question != null && !question.isBlank()) {
            Classification onnxResult = runOnnx(question);
            if (onnxResult != null) {
                return onnxResult;
            }
        }
        String text = question == null ? "" : question.toLowerCase(Locale.ROOT);
        if (containsAny(text, "负号", "符号", "算错", "约分", "移项", "sign", "minus", "calculate", "arithmetic")) {
            return new Classification(ErrorCategory.CALCULATION_SLIP, 0.84);
        }
        if (containsAny(text, "公式", "定理", "判别式", "对称轴", "顶点", "formula", "theorem", "discriminant", "vertex", "axis")) {
            return new Classification(ErrorCategory.FORMULA_MISUSE, 0.82);
        }
        if (containsAny(text, "步骤", "下一步", "怎么推", "推导", "变到", "step", "derive", "factor", "how to")) {
            return new Classification(ErrorCategory.STEP_SKIP, 0.79);
        }
        if (containsAny(text, "条件", "已知", "题意", "读不懂", "given", "condition", "word problem")) {
            return new Classification(ErrorCategory.READING_OMISSION, 0.78);
        }
        return new Classification(ErrorCategory.CONCEPT_CONFUSION, 0.74);
    }

    private Classification runOnnx(String question) {
        float[] features = hashFeatures(question);
        long[] shape = new long[]{1, FEATURE_DIM};
        try (OnnxTensor tensor = OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(features), shape);
             OrtSession.Result result = ortSession.run(Map.of(inputName, tensor))) {
            Object raw = result.get(0).getValue();
            float[] logits = null;
            if (raw instanceof float[][] matrix && matrix.length > 0) {
                logits = matrix[0];
            } else if (raw instanceof float[] vec) {
                logits = vec;
            }
            if (logits == null || logits.length == 0) {
                return null;
            }
            int bestIdx = 0;
            for (int i = 1; i < logits.length && i < ErrorCategory.values().length; i++) {
                if (logits[i] > logits[bestIdx]) {
                    bestIdx = i;
                }
            }
            double conf = Math.min(0.99, Math.max(0.50, logits[bestIdx]));
            return new Classification(ErrorCategory.values()[bestIdx], conf);
        } catch (OrtException | RuntimeException ex) {
            log.debug("ONNX error diagnosis skipped: {}", ex.getMessage());
            return null;
        }
    }

    private static float[] hashFeatures(String text) {
        float[] vec = new float[FEATURE_DIM];
        String norm = text.toLowerCase(Locale.ROOT).strip();
        int n = Math.max(1, norm.length());
        for (int i = 0; i < norm.length(); i++) {
            int end = Math.min(norm.length(), i + 3);
            int bucket = Math.floorMod(norm.substring(i, end).hashCode(), FEATURE_DIM);
            vec[bucket] += 1.0f / n;
        }
        return vec;
    }

    private static boolean containsAny(String text, String... terms) {
        for (String t : terms) {
            if (text.contains(t)) {
                return true;
            }
        }
        return false;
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

    public enum ErrorCategory {
        CONCEPT_CONFUSION("概念理解"),
        FORMULA_MISUSE("公式运用"),
        CALCULATION_SLIP("符号与计算"),
        READING_OMISSION("审题条件"),
        STEP_SKIP("推导衔接");

        private final String label;

        ErrorCategory(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    record Classification(ErrorCategory category, double confidence) {
    }

    public record CategoryStat(String category, String label, int count) {
    }

    public record ClassroomDiagnosisSummary(
            Long classroomId,
            String classifierMode,
            int totalSamples,
            List<CategoryStat> distribution) {
    }
}
