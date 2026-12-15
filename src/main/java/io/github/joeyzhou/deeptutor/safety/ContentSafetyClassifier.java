package io.github.joeyzhou.deeptutor.safety;

/**
 * 未成年内容安全分类器 SPI：默认提供轻量规则基线，可无缝挂载纯 CPU ONNX 安全分类模型。
 */
public interface ContentSafetyClassifier {

    ClassificationResult evaluate(String text);

    record ClassificationResult(boolean safe, String category) {
        public static ClassificationResult ok() {
            return new ClassificationResult(true, "SAFE");
        }

        public static ClassificationResult blocked(String category) {
            return new ClassificationResult(false, category);
        }
    }
}
