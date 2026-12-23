package com.cloudcockpit.gateway.ws;

import com.cloudcockpit.gateway.AgentJwtVerifier;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.web.reactive.HandlerMapping;
import org.springframework.web.reactive.handler.SimpleUrlHandlerMapping;
import org.springframework.web.reactive.socket.WebSocketHandler;
import org.springframework.web.reactive.socket.server.support.HandshakeWebSocketService;
import org.springframework.web.reactive.socket.server.support.WebSocketHandlerAdapter;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Gắn AgentWebSocketHandler vào /api/v1/agent/ws, ưu tiên trước các route của Spring Cloud Gateway.
 * JWT được kiểm tra TRƯỚC khi nâng cấp lên WebSocket: sai/thiếu -> HTTP 401, không mở kết nối.
 */
@Configuration
public class WebSocketConfig {

    private static final Logger log = LoggerFactory.getLogger(WebSocketConfig.class);

    @Bean
    HandlerMapping agentWebSocketMapping(AgentWebSocketHandler handler) {
        SimpleUrlHandlerMapping mapping = new SimpleUrlHandlerMapping();
        mapping.setUrlMap(Map.of(AgentWebSocketHandler.PATH, handler));
        mapping.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return mapping;
    }

    @Bean
    WebSocketHandlerAdapter webSocketHandlerAdapter(AgentJwtVerifier verifier) {
        return new WebSocketHandlerAdapter(new AuthenticatingWebSocketService(verifier));
    }

    static class AuthenticatingWebSocketService extends HandshakeWebSocketService {

        private final AgentJwtVerifier verifier;

        AuthenticatingWebSocketService(AgentJwtVerifier verifier) {
            this.verifier = verifier;
        }

        @Override
        public Mono<Void> handleRequest(ServerWebExchange exchange, WebSocketHandler handler) {
            try {
                verifier.verifyHeader(exchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION));
            } catch (AgentJwtVerifier.InvalidTokenException e) {
                log.debug("Rejected WebSocket handshake: {}", e.getMessage());
                return com.cloudcockpit.gateway.AgentAuthFilter.unauthorized(exchange.getResponse(), e.getMessage());
            }
            return super.handleRequest(exchange, handler);
        }
    }
}
