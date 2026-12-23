package com.cloudcockpit.gateway;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param secret          khóa chung với server (cockpit.gateway.secret), gửi trong header X-Gateway-Secret
 * @param sessionKey      khóa HMAC base64 (>= 32 byte) kiểm tra JWT của agent, giống cockpit.gateway.session-key
 * @param notifyChannel   kênh Redis server publish UUID provider khi có command mới
 * @param trustedProxies  số proxy tin cậy đứng trước gateway (tailscale serve, Caddy) để lấy IP thật từ X-Forwarded-For
 * @param pingInterval    chu kỳ gửi WebSocket ping giữ kết nối
 * @param clockSkew       độ lệch đồng hồ cho phép khi kiểm tra hạn JWT
 */
@ConfigurationProperties(prefix = "gateway")
public record GatewayProperties(String secret, String sessionKey, String notifyChannel, int trustedProxies,
                                Duration pingInterval, Duration clockSkew) {

    public GatewayProperties {
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException("Thiếu gateway.secret (biến môi trường GATEWAY_SECRET)");
        }
        if (sessionKey == null || sessionKey.isBlank()) {
            throw new IllegalStateException("Thiếu gateway.session-key (biến môi trường AGENT_SESSION_KEY)");
        }
        if (notifyChannel == null || notifyChannel.isBlank()) {
            notifyChannel = "cockpit:agent:commands";
        }
        if (trustedProxies < 0) {
            trustedProxies = 0;
        }
        if (pingInterval == null) {
            pingInterval = Duration.ofSeconds(25);
        }
        if (clockSkew == null) {
            clockSkew = Duration.ofSeconds(30);
        }
    }
}
