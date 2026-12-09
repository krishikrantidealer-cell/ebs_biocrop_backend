package com.ebs.biocrop.websocket;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Multi-instance WebSocketService that fans out events across all Cloud Run instances
 * via Redis Pub/Sub when Redis is available, with automatic local-handler fallback.
 */
@Service
public class WebSocketServiceImpl implements WebSocketService {

    private static final Logger log = LoggerFactory.getLogger(WebSocketServiceImpl.class);

    private final RealtimeWebSocketHandler handler;
    private final ObjectMapper objectMapper;
    private final StringRedisTemplate redisTemplate;

    public WebSocketServiceImpl(
            RealtimeWebSocketHandler handler,
            ObjectMapper objectMapper,
            @Autowired(required = false) StringRedisTemplate redisTemplate) {
        this.handler = handler;
        this.objectMapper = objectMapper;
        this.redisTemplate = redisTemplate;
    }

    @Override
    public void broadcast(String eventName, Object data) {
        if (!publish("ALL", "", eventName, data)) {
            handler.broadcastEvent(eventName, data);
        }
    }

    @Override
    public void sendToUser(String userId, String eventName, Object data) {
        if (!publish("USER", userId, eventName, data)) {
            handler.sendToUser(userId, eventName, data);
        }
    }

    @Override
    public void sendToRole(String role, String eventName, Object data) {
        if (!publish("ROLE", role, eventName, data)) {
            handler.sendToRole(role, eventName, data);
        }
    }

    @Override
    public void disconnectUser(String userId) {
        if (!publish("DISCONNECT", userId, "", null)) {
            handler.disconnectUser(userId);
        }
    }

    @Override
    public int getActiveSessionCount() {
        return handler.getActiveSessionCount();
    }

    private boolean publish(String op, String target, String eventName, Object data) {
        if (redisTemplate == null) return false;
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("op", op);
            if (target != null) payload.put("target", target);
            if (eventName != null) payload.put("event", eventName);
            if (data != null) payload.put("data", data);
            redisTemplate.convertAndSend(
                    RedisWebSocketFanoutConfig.WS_FANOUT_CHANNEL,
                    objectMapper.writeValueAsString(payload)
            );
            return true;
        } catch (Exception ex) {
            log.debug("[WS Fanout] Redis publish failed, falling back to local handler: {}", ex.getMessage());
            return false;
        }
    }
}
