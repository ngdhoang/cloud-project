package com.cloudcockpit.gateway.ws;

import com.cloudcockpit.gateway.AgentJwtVerifier;
import com.cloudcockpit.gateway.AgentJwtVerifier.AgentIdentity;
import com.cloudcockpit.gateway.GatewayProperties;
import java.time.Duration;
import java.time.Instant;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.socket.CloseStatus;
import org.springframework.web.reactive.socket.WebSocketHandler;
import org.springframework.web.reactive.socket.WebSocketMessage;
import org.springframework.web.reactive.socket.WebSocketSession;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

/**
 * GET /api/v1/agent/ws (WSS). Kênh một chiều gateway -> agent:
 * - {"type":"hello"} ngay khi kết nối
 * - {"type":"command_available"} khi server báo có command mới cho provider này
 * - WebSocket ping mỗi gateway.ping-interval để giữ kết nối qua proxy
 *
 * Agent vẫn lấy command bằng POST /commands/claim; tin nhắn ở đây chỉ để đánh thức agent ngay thay vì chờ
 * lượt hỏi định kỳ. Kết nối bị đóng (mã 4001) khi JWT hết hạn để agent kết nối lại bằng JWT mới.
 */
@Component
public class AgentWebSocketHandler implements WebSocketHandler {

    public static final String PATH = "/api/v1/agent/ws";
    static final CloseStatus SESSION_EXPIRED = new CloseStatus(4001, "Session expired");
    private static final String HELLO = "{\"type\":\"hello\"}";

    private final AgentSessions sessions;
    private final AgentJwtVerifier verifier;
    private final GatewayProperties properties;

    public AgentWebSocketHandler(AgentSessions sessions, AgentJwtVerifier verifier, GatewayProperties properties) {
        this.sessions = sessions;
        this.verifier = verifier;
        this.properties = properties;
    }

    @Override
    public Mono<Void> handle(WebSocketSession session) {
        // JWT đã được kiểm tra trước khi nâng cấp (WebSocketConfig); lấy lại danh tính từ header bắt tay
        AgentIdentity identity;
        try {
            identity = verifier.verifyHeader(session.getHandshakeInfo().getHeaders().getFirst(HttpHeaders.AUTHORIZATION));
        } catch (AgentJwtVerifier.InvalidTokenException e) {
            return session.close(CloseStatus.POLICY_VIOLATION);
        }

        Sinks.Many<String> sink = Sinks.many().unicast().onBackpressureBuffer();
        AgentSessions.Registration registration = sessions.register(identity.providerId(), sink);

        Flux<WebSocketMessage> outbound = Flux.merge(
                Flux.just(HELLO).concatWith(sink.asFlux()).map(session::textMessage),
                Flux.interval(properties.pingInterval())
                        .map(tick -> session.pingMessage(factory -> factory.wrap(new byte[0]))));

        Duration untilExpiry = Duration.between(Instant.now(), identity.expiresAt());
        Mono<Void> expiry = Mono.delay(untilExpiry.isNegative() ? Duration.ZERO : untilExpiry)
                .then(session.close(SESSION_EXPIRED));

        // Kết thúc khi: agent ngắt (receive hoàn tất), gửi lỗi, hoặc JWT hết hạn
        return Mono.firstWithSignal(session.send(outbound), session.receive().then(), expiry)
                .doFinally(signal -> registration.close());
    }
}
