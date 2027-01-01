package io.github.joeyzhou.deeptutor.courseware;

import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/**
 * 纯 Apache-2.0 确定性分片索引器：
 * 为每段教材 BBox 生成词元指纹与 32 维 L2 归一化特征哈希向量，支持单文档增量写入与精准清理。
 */
public final class LocalChunkIndexer {

    public static final String MODEL_NAME = "local-hash-v1";
    public static final int VECTOR_DIM = 32;

    private LocalChunkIndexer() {
    }

    public static ChunkIndexData build(String textContent) {
        Set<String> tokens = CoursewareCitationRetriever.tokenize(textContent);
        TreeSet<String> sorted = new TreeSet<>(tokens);
        StringBuilder fp = new StringBuilder();
        for (String token : sorted) {
            if (fp.length() + token.length() + 1 > 480) {
                break;
            }
            if (!fp.isEmpty()) {
                fp.append('|');
            }
            fp.append(token);
        }

        double[] vec = new double[VECTOR_DIM];
        for (String token : tokens) {
            int hash = Math.floorMod(token.hashCode(), VECTOR_DIM);
            double sign = ((token.hashCode() >>> 1) & 1) == 0 ? 1.0 : -1.0;
            vec[hash] += sign;
        }
        double norm = 0.0;
        for (double v : vec) {
            norm += v * v;
        }
        norm = Math.sqrt(norm);
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < VECTOR_DIM; i++) {
            double val = norm > 0.0 ? Math.round((vec[i] / norm) * 10000.0) / 10000.0 : 0.0;
            if (i > 0) {
                json.append(',');
            }
            json.append(String.format(Locale.ROOT, "%.4f", val));
        }
        json.append(']');

        return new ChunkIndexData(fp.toString(), json.toString(), MODEL_NAME, VECTOR_DIM);
    }

    public record ChunkIndexData(
            String tokenFingerprint,
            String embeddingJson,
            String embeddingModel,
            int vectorDim) {
    }
}
