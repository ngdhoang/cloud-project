package com.cloudcockpit.gateway.ws;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Sinks;

/**
 * Danh sách WebSocket agent đang mở trên gateway này, theo UUID provider.
 * Một provider có thể có nhiều kết nối trong lúc chuyển giao (kết nối cũ chưa kịp đóng).
 */
@Component
public class AgentSessions {

    static final String COMMAND_AVAILABLE = "{\"type\":\"command_available\"}";

    private static final Logger log = LoggerFactory.getLogger(AgentSessions.class);

    private final Map<UUID, Set<Sinks.Many<String>>> sessions = new ConcurrentHashMap<>();

    /** Đăng ký một kết nối; gọi close() của kết quả khi kết nối đóng. */
    public Registration register(UUID providerId, Sinks.Many<String> sink) {
        sessions.computeIfAbsent(providerId, id -> ConcurrentHashMap.newKeySet()).add(sink);
        log.info("Agent {} connected ({} connection(s))", providerId, sessions.get(providerId).size());
        return () -> sessions.computeIfPresent(providerId, (id, sinks) -> {
            sinks.remove(sink);
            log.info("Agent {} disconnected", providerId);
            return sinks.isEmpty() ? null : sinks;
        });
    }

    /** Báo agent có command mới. Trả về số kết nối đã gửi được. */
    public int notifyCommandAvailable(UUID providerId) {
        Set<Sinks.Many<String>> sinks = sessions.get(providerId);
        if (sinks == null) {
            return 0;
        }
        int sent = 0;
        for (Sinks.Many<String> sink : sinks) {
            // Chỉ là tín hiệu đánh thức: gửi thất bại thì agent vẫn tự claim định kỳ
            if (sink.tryEmitNext(COMMAND_AVAILABLE).isSuccess()) {
                sent++;
            }
        }
        return sent;
    }

    public int connectedAgents() {
        return sessions.size();
    }

    @FunctionalInterface
    public interface Registration extends AutoCloseable {
        @Override
        void close();
    }
}
