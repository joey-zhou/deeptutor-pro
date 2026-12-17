package io.github.joeyzhou.deeptutor.voice;

import io.github.joeyzhou.deeptutor.common.DeepTutorProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * OpenAI 协议兼容的云端 ASR/TTS 实现：
 * 原生兼容 OpenAI、阿里百炼 OpenAI 兼容网关、SiliconFlow 及自建 Faster-Whisper / Kokoro 服务。
 */
@Component
public class OpenAiCompatibleSpeechProvider implements SpeechProvider {

    private static final Logger log = LoggerFactory.getLogger(OpenAiCompatibleSpeechProvider.class);
    private static final String UNCONFIGURED_PLACEHOLDER = "demo-not-configured";

    private final DeepTutorProperties properties;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;
    private final String fallbackOpenAiBaseUrl;
    private final String fallbackOpenAiApiKey;

    public OpenAiCompatibleSpeechProvider(
            DeepTutorProperties properties,
            ObjectMapper objectMapper,
            @Value("${spring.ai.openai.base-url:https://api.openai.com}") String fallbackOpenAiBaseUrl,
            @Value("${spring.ai.openai.api-key:}") String fallbackOpenAiApiKey) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.fallbackOpenAiBaseUrl = fallbackOpenAiBaseUrl;
        this.fallbackOpenAiApiKey = fallbackOpenAiApiKey;

        int timeoutSec = Math.max(3, properties.getVoice().getSpeechTimeoutSeconds());
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(Math.min(5, timeoutSec)));
        factory.setReadTimeout(Duration.ofSeconds(timeoutSec));
        this.restClient = RestClient.builder()
                .requestFactory(factory)
                .build();
    }

    @Override
    public boolean isAsrAvailable() {
        return properties.getVoice().isEnabled()
                && properties.getVoice().isAsrEnabled()
                && hasUsableKey(resolveAsrApiKey());
    }

    @Override
    public boolean isTtsAvailable() {
        return properties.getVoice().isEnabled()
                && properties.getVoice().isTtsEnabled()
                && hasUsableKey(resolveTtsApiKey());
    }

    @Override
    public String configuredTtsVoice() {
        return properties.getVoice().getTtsVoice();
    }

    @Override
    public Optional<String> transcribePcm16(byte[] pcm16Le, String language) {
        if (!isAsrAvailable() || pcm16Le == null || pcm16Le.length < PcmAudioCodec.BYTES_PER_MS * 150) {
            return Optional.empty();
        }
        String endpoint = resolveEndpoint(resolveAsrBaseUrl(), "/v1/audio/transcriptions");
        byte[] wavBytes = PcmAudioCodec.wrapPcm16AsWav(pcm16Le, PcmAudioCodec.SAMPLE_RATE);

        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new ByteArrayResource(wavBytes) {
            @Override
            public String getFilename() {
                return "utterance.wav";
            }
        });
        body.add("model", properties.getVoice().getAsrModel());
        String lang = (language != null && !language.isBlank()) ? language : properties.getVoice().getAsrLanguage();
        if (lang != null && !lang.isBlank()) {
            body.add("language", lang);
        }

        try {
            String raw = restClient.post()
                    .uri(endpoint)
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .header("Authorization", "Bearer " + resolveAsrApiKey().strip())
                    .body(body)
                    .retrieve()
                    .body(String.class);
            if (raw == null || raw.isBlank()) {
                return Optional.empty();
            }
            JsonNode json = objectMapper.readTree(raw);
            String text = json.path("text").asString("").strip();
            return text.isBlank() ? Optional.empty() : Optional.of(text);
        } catch (RuntimeException ex) {
            log.warn("Cloud ASR request failed ({}): {}", endpoint, ex.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public Optional<SynthesizedAudio> synthesizeSentence(String text) {
        if (!isTtsAvailable() || text == null || text.isBlank()) {
            return Optional.empty();
        }
        String endpoint = resolveEndpoint(resolveTtsBaseUrl(), "/v1/audio/speech");
        String format = normalizeFormat(properties.getVoice().getTtsFormat());

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", properties.getVoice().getTtsModel());
        payload.put("input", text.strip());
        payload.put("voice", properties.getVoice().getTtsVoice());
        payload.put("response_format", format);

        try {
            byte[] audio = restClient.post()
                    .uri(endpoint)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", "Bearer " + resolveTtsApiKey().strip())
                    .body(payload)
                    .retrieve()
                    .body(byte[].class);
            if (audio == null || audio.length == 0) {
                return Optional.empty();
            }
            return Optional.of(new SynthesizedAudio(audio, mimeTypeFor(format)));
        } catch (RuntimeException ex) {
            log.warn("Cloud TTS synthesis failed ({}), client will fall back to browser speech: {}",
                    endpoint, ex.getMessage());
            return Optional.empty();
        }
    }

    private String resolveAsrBaseUrl() {
        String custom = properties.getVoice().getAsrBaseUrl();
        return (custom != null && !custom.isBlank()) ? custom : fallbackOpenAiBaseUrl;
    }

    private String resolveAsrApiKey() {
        String custom = properties.getVoice().getAsrApiKey();
        return (custom != null && !custom.isBlank()) ? custom : fallbackOpenAiApiKey;
    }

    private String resolveTtsBaseUrl() {
        String custom = properties.getVoice().getTtsBaseUrl();
        return (custom != null && !custom.isBlank()) ? custom : fallbackOpenAiBaseUrl;
    }

    private String resolveTtsApiKey() {
        String custom = properties.getVoice().getTtsApiKey();
        return (custom != null && !custom.isBlank()) ? custom : fallbackOpenAiApiKey;
    }

    static String resolveEndpoint(String baseUrl, String v1Path) {
        String clean = (baseUrl == null || baseUrl.isBlank() ? "https://api.openai.com" : baseUrl.strip())
                .replaceAll("/+$", "");
        // 兼容用户填写已带 /v1 后缀的网关地址（如百炼 compatible-mode/v1）
        if (clean.endsWith("/v1") && v1Path.startsWith("/v1/")) {
            return clean + v1Path.substring(3);
        }
        return clean + v1Path;
    }

    private static boolean hasUsableKey(String key) {
        return key != null && !key.isBlank() && !UNCONFIGURED_PLACEHOLDER.equalsIgnoreCase(key.strip());
    }

    private static String normalizeFormat(String format) {
        if (format == null || format.isBlank()) {
            return "mp3";
        }
        String lower = format.strip().toLowerCase(Locale.ROOT);
        return switch (lower) {
            case "wav", "opus", "aac", "flac", "mp3" -> lower;
            default -> "mp3";
        };
    }

    private static String mimeTypeFor(String format) {
        return switch (format) {
            case "wav" -> "audio/wav";
            case "opus" -> "audio/ogg";
            case "aac" -> "audio/aac";
            case "flac" -> "audio/flac";
            default -> "audio/mpeg";
        };
    }
}
