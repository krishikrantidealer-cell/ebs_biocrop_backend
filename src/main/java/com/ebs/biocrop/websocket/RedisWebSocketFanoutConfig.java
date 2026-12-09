package com.ebs.biocrop.websocket;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

import java.nio.charset.StandardCharsets;

/**
 * Subscribes every backend instance to the Redis WebSocket fan-out channel
 * so broadcasts reach admins/users regardless of which Cloud Run instance they connected to.
 */
@Configuration
public class RedisWebSocketFanoutConfig implements MessageListener {

    private static final Logger log = LoggerFactory.getLogger(RedisWebSocketFanoutConfig.class);
    public static final String WS_FANOUT_CHANNEL = "ebs:ws:fanout";

    private final RealtimeWebSocketHandler handler;
    private final ObjectMapper objectMapper;

    public RedisWebSocketFanoutConfig(RealtimeWebSocketHandler handler, ObjectMapper objectMapper) {
        this.handler = handler;
        this.objectMapper = objectMapper;
    }

    @Bean
    public RedisMessageListenerContainer wsFanoutListenerContainer(
            @Autowired(required = false) RedisConnectionFactory connectionFactory) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        if (connectionFactory != null) {
            container.setConnectionFactory(connectionFactory);
            container.addMessageListener(this, new ChannelTopic(WS_FANOUT_CHANNEL));
        }
        return container;
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        try {
            String json = new String(message.getBody(), StandardCharsets.UTF_8);
            JsonNode root = objectMapper.readTree(json);
            String op = root.path("op").asText("");
            String target = root.path("target").asText("");
            String event = root.path("event").asText("");
            Object data = root.has("data") ? objectMapper.treeToValue(root.get("data"), Object.class) : null;

            switch (op) {
                case "ALL" -> handler.broadcastEvent(event, data);
                case "USER" -> handler.sendToUser(target, event, data);
                case "ROLE" -> handler.sendToRole(target, event, data);
                case "DISCONNECT" -> handler.disconnectUser(target);
                default -> log.debug("[WS Fanout] Unknown op: {}", op);
            }
        } catch (Exception ex) {
            log.warn("[WS Fanout] Failed to process Redis message: {}", ex.getMessage());
        }
    }
}
