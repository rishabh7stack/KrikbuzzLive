
package com.krikbuzz.config;

import com.krikbuzz.handler.CricketWebSocketHandler;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

import java.util.Arrays;
import java.util.List;

@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {

    private final CricketWebSocketHandler cricketWebSocketHandler;

    @Value("${app.websocket.allowed-origins:http://localhost:5173}")
    private String allowedOrigins;

    public WebSocketConfig(
            CricketWebSocketHandler cricketWebSocketHandler) {

        this.cricketWebSocketHandler = cricketWebSocketHandler;
    }

    @Override
    public void registerWebSocketHandlers(
            WebSocketHandlerRegistry registry) {

        List<String> origins = Arrays.stream(
                        allowedOrigins.split(",")
                )
                .map(String::trim)
                .filter(origin -> !origin.isBlank())
                .toList();

        registry.addHandler(
                        cricketWebSocketHandler,
                        "/ws"
                )
                .setAllowedOriginPatterns(
                        origins.toArray(new String[0])
                );
    }
}
