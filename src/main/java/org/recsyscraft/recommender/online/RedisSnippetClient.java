package org.recsyscraft.recommender.online;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.lettuce.core.KeyValue;
import io.lettuce.core.RedisClient;
import io.lettuce.core.api.StatefulRedisConnection;

import org.recsyscraft.recommender.contracts.JsonValues;
import org.recsyscraft.recommender.engine.Deadline;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import javax.annotation.PreDestroy;

/**
 * Reads display snippets from one Redis HASH: field = movie_id, value = JSON payload.
 *
 * <p>One HMGET returns every snippet for the request, so the extra latency is a single round trip
 * regardless of page size. The hash is written by feeder's LoadSnippets.
 */
@Component
@Profile("online")
public class RedisSnippetClient implements SnippetClient {

    private final RedisClient client;
    private final StatefulRedisConnection<String, String> connection;
    private final String key;
    private final ObjectMapper json = new ObjectMapper();
    private final TypeReference<Map<String, Object>> payloadType = new TypeReference<Map<String, Object>>() {
    };

    public RedisSnippetClient(@Value("${rsengine.online.redis-uri:redis://localhost:6379/0}") String uri,
            @Value("${rsengine.online.snippet-key:rs:ml1m:v1:snippets}") String key) {
        this.key = key;
        client = RedisClient.create(uri);
        try {
            connection = client.connect();
        } catch (RuntimeException ex) {
            client.shutdown();
            throw ex;
        }
    }

    public Map<String, Map<String, Object>> fetch(List<String> ids,
            String trace,
            Deadline deadline) {
        if (ids.isEmpty()) {
            return Map.of();
        }

        deadline.check();
        var future = connection.async().hmget(key, ids.toArray(new String[0]));
        List<KeyValue<String, String>> values;
        try {
            values = future.get(deadline.remainingNanos(), TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Snippet fetch interrupted", e);
        } catch (Exception e) {
            throw new IllegalStateException("Snippet fetch failed: " + e.getMessage(), e);
        } finally {
            if (!future.isDone()) {
                future.cancel(true);
            }
        }

        deadline.check();
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        for (KeyValue<String, String> entry : values) {
            // Lettuce's KeyValue.getValue() throws when the field is absent (nil reply),
            // so presence must be checked explicitly.
            if (!entry.hasValue()) {
                continue;
            }

            try {
                Map<String, Object> payload = json.readValue(entry.getValue(), payloadType);
                out.put(entry.getKey(), JsonValues.freezeMap(payload));
            } catch (Exception e) {
                throw new IllegalStateException(
                        "Malformed snippet for " + entry.getKey() + ": " + e.getMessage(), e);
            }
        }

        return out;
    }

    @PreDestroy
    public void close() {
        connection.close();
        client.shutdown();
    }
}
