package io.github.joeyzhou.deeptutor.voice;

import io.github.joeyzhou.deeptutor.common.ApiResponse;
import io.github.joeyzhou.deeptutor.common.DeepTutorProperties;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/voice")
public class VoiceController {

    private final DeepTutorProperties properties;
    private final AcousticEndpointDetector endpointDetector;

    public VoiceController(DeepTutorProperties properties, AcousticEndpointDetector endpointDetector) {
        this.properties = properties;
        this.endpointDetector = endpointDetector;
    }

    @GetMapping("/capabilities")
    public ApiResponse<Map<String, Object>> capabilities() {
        return ApiResponse.ok(Map.of(
                "enabled", properties.getVoice().isEnabled(),
                "wsPath", "/ws/voice",
                "detectorMode", endpointDetector.getDetectorMode(),
                "silenceCommitMs", properties.getVoice().getSilenceCommitMs(),
                "supportsBargeIn", true,
                "supportsBackchannelTolerance", true
        ));
    }
}
