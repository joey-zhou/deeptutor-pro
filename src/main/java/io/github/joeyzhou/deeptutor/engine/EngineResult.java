package io.github.joeyzhou.deeptutor.engine;

import java.util.List;

public record EngineResult(
        String answer,
        String engineMode,
        long promptTokens,
        long completionTokens,
        String detectedTopic,
        List<TutorCitation> citations) {
}
