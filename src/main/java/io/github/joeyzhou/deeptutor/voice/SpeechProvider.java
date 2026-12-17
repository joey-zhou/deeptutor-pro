package io.github.joeyzhou.deeptutor.voice;

import java.util.Optional;

/**
 * 可插拔云端语音识别（ASR）与语音合成（TTS）提供方接口：
 * 未配置外部凭据时平滑降级为浏览器本地模式，保持单仓零配置开箱体验。
 */
public interface SpeechProvider {

    String MODE_CLOUD = "CLOUD_OPENAI_COMPAT";
    String MODE_BROWSER_FALLBACK = "BROWSER_FALLBACK";

    boolean isAsrAvailable();

    boolean isTtsAvailable();

    default String asrMode() {
        return isAsrAvailable() ? MODE_CLOUD : MODE_BROWSER_FALLBACK;
    }

    default String ttsMode() {
        return isTtsAvailable() ? MODE_CLOUD : MODE_BROWSER_FALLBACK;
    }

    String configuredTtsVoice();

    Optional<String> transcribePcm16(byte[] pcm16Le, String language);

    Optional<SynthesizedAudio> synthesizeSentence(String text);

    record SynthesizedAudio(byte[] audioBytes, String mimeType) {
    }
}
