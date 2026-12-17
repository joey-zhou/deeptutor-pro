package io.github.joeyzhou.deeptutor.voice;

import io.github.joeyzhou.deeptutor.common.ApiResponse;
import io.github.joeyzhou.deeptutor.common.DeepTutorProperties;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/voice")
public class VoiceController {

    private final DeepTutorProperties properties;
    private final AcousticEndpointDetector endpointDetector;
    private final SpeechProvider speechProvider;

    public VoiceController(
            DeepTutorProperties properties,
            AcousticEndpointDetector endpointDetector,
            SpeechProvider speechProvider) {
        this.properties = properties;
        this.endpointDetector = endpointDetector;
        this.speechProvider = speechProvider;
    }

    @GetMapping("/capabilities")
    public ApiResponse<Map<String, Object>> capabilities() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("enabled", properties.getVoice().isEnabled());
        data.put("wsPath", "/ws/voice");
        data.put("detectorMode", endpointDetector.getDetectorMode());
        data.put("asrMode", speechProvider.asrMode());
        data.put("ttsMode", speechProvider.ttsMode());
        data.put("ttsVoice", speechProvider.configuredTtsVoice());
        data.put("pcmSampleRate", PcmAudioCodec.SAMPLE_RATE);
        data.put("silenceCommitMs", properties.getVoice().getSilenceCommitMs());
        data.put("bargeInMinSpeechMs", properties.getVoice().getBargeInMinSpeechMs());
        data.put("supportsBargeIn", true);
        data.put("supportsBackchannelTolerance", true);
        return ApiResponse.ok(data);
    }
}
