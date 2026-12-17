package io.github.joeyzhou.deeptutor.voice;

import jakarta.websocket.server.ServerContainer;
import org.springframework.boot.web.servlet.ServletContextInitializer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

@Configuration
@EnableWebSocket
public class VoiceWebSocketConfig implements WebSocketConfigurer {

    private final VoiceWebSocketHandler voiceWebSocketHandler;

    public VoiceWebSocketConfig(VoiceWebSocketHandler voiceWebSocketHandler) {
        this.voiceWebSocketHandler = voiceWebSocketHandler;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(voiceWebSocketHandler, "/ws/voice")
                .setAllowedOriginPatterns("*");
    }

    /**
     * 仅在真实 Servlet WebSocket 容器存在时放宽文本/二进制帧上限，避免 MockMvc 单测报错。
     */
    @Bean
    public ServletContextInitializer voiceWebSocketBufferConfigurer() {
        return servletContext -> {
            Object attr = servletContext.getAttribute(ServerContainer.class.getName());
            if (attr instanceof ServerContainer container) {
                container.setDefaultMaxBinaryMessageBufferSize(128 * 1024);
                container.setDefaultMaxTextMessageBufferSize(1024 * 1024);
            }
        };
    }
}
