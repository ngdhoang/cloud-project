package com.cloudcockpit.gateway;

import java.nio.charset.StandardCharsets;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Xác thực mọi request agent trước khi chuyển tới server (chạy trước RequestRateLimiter).
 *
 * - Luôn xoá X-Gateway-Secret / X-Agent-Provider do phía ngoài gửi lên (không cho giả mạo).
 * - /register, /session: giữ nguyên Authorization (enrollment token / access token), server tự kiểm tra.
 * - Các endpoint còn lại: bắt buộc JWT agent hợp lệ, thay Authorization bằng X-Agent-Provider.
 * - Mọi request được gắn X-Gateway-Secret để server biết đã đi qua gateway.
 */
@Component
public class AgentAuthFilter implements GlobalFilter, Ordered {

    public static final String GATEWAY_SECRET_HEADER = "X-Gateway-Secret";
    public static final String PROVIDER_HEADER = "X-Agent-Provider";
    /** Thuộc tính exchange chứa UUID provider, dùng cho rate limit theo agent. */
    public static final String PROVIDER_ATTRIBUTE = AgentAuthFilter.class.getName() + ".provider";

    static final Set<String> PUBLIC_PATHS = Set.of("/api/v1/agent/register", "/api/v1/agent/session");

    private static final Logger log = LoggerFactory.getLogger(AgentAuthFilter.class);

    private final AgentJwtVerifier verifier;
    private final GatewayProperties properties;

    public AgentAuthFilter(AgentJwtVerifier verifier, GatewayProperties properties) {
        this.verifier = verifier;
        this.properties = properties;
    }

    @Override
    public int getOrder() {
        return -100;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        String path = request.getPath().pathWithinApplication().value();

        if (PUBLIC_PATHS.contains(path)) {
            ServerHttpRequest forwarded = request.mutate().headers(headers -> {
                headers.remove(PROVIDER_HEADER);
                headers.set(GATEWAY_SECRET_HEADER, properties.secret());
            }).build();
            return chain.filter(exchange.mutate().request(forwarded).build());
        }

        AgentJwtVerifier.AgentIdentity identity;
        try {
            identity = verifier.verifyHeader(request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION));
        } catch (AgentJwtVerifier.InvalidTokenException e) {
            log.debug("Rejected {} {}: {}", request.getMethod(), path, e.getMessage());
            return unauthorized(exchange.getResponse(), e.getMessage());
        }

        String provider = identity.providerId().toString();
        exchange.getAttributes().put(PROVIDER_ATTRIBUTE, provider);
        ServerHttpRequest forwarded = request.mutate().headers(headers -> {
            headers.remove(HttpHeaders.AUTHORIZATION);
            headers.set(PROVIDER_HEADER, provider);
            headers.set(GATEWAY_SECRET_HEADER, properties.secret());
        }).build();
        return chain.filter(exchange.mutate().request(forwarded).build());
    }

    /** Cùng định dạng lỗi với server ({"code","message"}) để agent đọc được. */
    public static Mono<Void> unauthorized(ServerHttpResponse response, String message) {
        response.setStatusCode(HttpStatus.UNAUTHORIZED);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        String body = "{\"code\":\"UNAUTHORIZED\",\"message\":\"" + message.replace("\"", "'") + "\"}";
        DataBuffer buffer = response.bufferFactory().wrap(body.getBytes(StandardCharsets.UTF_8));
        return response.writeWith(Mono.just(buffer));
    }
}
