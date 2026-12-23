package com.cloudcockpit.gateway;

import java.net.InetSocketAddress;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.cloud.gateway.support.ipresolver.XForwardedRemoteAddressResolver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import reactor.core.publisher.Mono;

/** Khóa đếm cho RequestRateLimiter (Redis). */
@Configuration
public class RateLimitConfig {

    /**
     * IP thật của máy gọi. Gateway đứng sau tailscale serve (và Caddy ở bản đóng gói),
     * nên lấy từ X-Forwarded-For, chỉ tin đúng số proxy cấu hình ở gateway.trusted-proxies.
     */
    @Bean
    @Primary
    KeyResolver clientAddressKeyResolver(GatewayProperties properties) {
        XForwardedRemoteAddressResolver resolver = properties.trustedProxies() > 0
                ? XForwardedRemoteAddressResolver.maxTrustedIndex(properties.trustedProxies())
                : null;
        return exchange -> {
            InetSocketAddress address = resolver != null
                    ? resolver.resolve(exchange)
                    : exchange.getRequest().getRemoteAddress();
            return Mono.justOrEmpty(address)
                    .map(a -> "ip:" + (a.getAddress() != null ? a.getAddress().getHostAddress() : a.getHostString()))
                    .defaultIfEmpty("ip:unknown");
        };
    }

    /** Theo từng agent (UUID provider do AgentAuthFilter gắn vào sau khi kiểm tra JWT). */
    @Bean
    KeyResolver agentKeyResolver() {
        return exchange -> Mono.justOrEmpty(exchange.<String>getAttribute(AgentAuthFilter.PROVIDER_ATTRIBUTE))
                .map(provider -> "agent:" + provider);
    }
}
