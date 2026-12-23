package com.cloudcockpit.gateway.ws;

import com.cloudcockpit.gateway.GatewayProperties;
import java.time.Duration;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.redis.connection.ReactiveRedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.ReactiveRedisMessageListenerContainer;
import org.springframework.stereotype.Component;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.util.retry.Retry;

/**
 * Nghe kênh Redis server publish khi có command mới (nội dung = UUID provider) rồi báo agent qua WebSocket.
 * Mất kết nối Redis thì tự đăng ký lại; trong lúc đó agent vẫn tự claim định kỳ.
 */
@Component
public class CommandNotificationListener {

    private static final Logger log = LoggerFactory.getLogger(CommandNotificationListener.class);

    private final ReactiveRedisConnectionFactory connectionFactory;
    private final AgentSessions sessions;
    private final GatewayProperties properties;
    private Disposable subscription;

    public CommandNotificationListener(ReactiveRedisConnectionFactory connectionFactory, AgentSessions sessions,
                                       GatewayProperties properties) {
        this.connectionFactory = connectionFactory;
        this.sessions = sessions;
        this.properties = properties;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        // Tạo container trong Flux.using: Redis chưa chạy lúc khởi động cũng chỉ là lỗi để retry, không làm sập gateway
        subscription = Flux.using(
                        () -> new ReactiveRedisMessageListenerContainer(connectionFactory),
                        container -> container.receive(ChannelTopic.of(properties.notifyChannel())),
                        ReactiveRedisMessageListenerContainer::destroy)
                .doOnSubscribe(s -> log.info("Listening for new commands on Redis channel {}", properties.notifyChannel()))
                .doOnError(e -> log.warn("Redis subscription failed: {}", e.getMessage()))
                .retryWhen(Retry.backoff(Long.MAX_VALUE, Duration.ofSeconds(1)).maxBackoff(Duration.ofSeconds(30)))
                .subscribe(message -> dispatch(message.getMessage()));
    }

    void dispatch(String payload) {
        UUID providerId;
        try {
            providerId = UUID.fromString(payload.trim());
        } catch (IllegalArgumentException e) {
            log.warn("Ignoring invalid command notification: {}", payload);
            return;
        }
        int sent = sessions.notifyCommandAvailable(providerId);
        log.debug("Command available for {} -> {} connection(s)", providerId, sent);
    }

    @jakarta.annotation.PreDestroy
    public void stop() {
        if (subscription != null) {
            subscription.dispose();
        }
    }
}
