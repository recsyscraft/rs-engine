package org.recsyscraft.recommender.online;

import io.lettuce.core.RedisClient;
import io.lettuce.core.api.StatefulRedisConnection;

import org.recsyscraft.recommender.recall.RecallItem;
import org.recsyscraft.recommender.recall.RecallRequest;
import org.recsyscraft.recommender.recall.RecallSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import javax.annotation.PreDestroy;

/**
 * Bounded overfetch from a versioned popularity ZSET; full history filtering precedes quota.
 */
@Component
@Profile("online")
public class RedisPopularitySource implements RecallSource {

    private final RedisClient client;
    private final StatefulRedisConnection<String, String> connection;
    private final String key;

    public RedisPopularitySource(@Value("${rsengine.online.redis-uri:redis://localhost:6379/0}") String uri,
            @Value("${rsengine.online.popularity-key:rs:ml1m:v1:popularity}") String key) {
        this.key = key;
        client = RedisClient.create(uri);
        try {
            connection = client.connect();
        } catch (RuntimeException ex) {
            client.shutdown();
            throw ex;
        }
    }

    public String getName() {
        return "redis_popularity";
    }

    public List<RecallItem> recall(RecallRequest request) throws Exception {
        request.getDeadline().check();
        var future = connection.async().zrevrangeWithScores(key, 0, 9999);
        try {
            var entries = future.get(request.getDeadline().remainingNanos(), TimeUnit.NANOSECONDS);
            request.getDeadline().check();
            List<RecallItem> out = new ArrayList<>();
            for (var entry : entries) {
                if (request.getExcludedIds().contains(entry.getValue())) {
                    continue;
                }

                out.add(new RecallItem(entry.getValue(),
                        entry.getScore(),
                        Map.of("popularity_score", entry.getScore())));
                if (out.size() == request.getSize()) {
                    break;
                }
            }

            return out;
        } finally {
            if (!future.isDone()) {
                future.cancel(true);
            }
        }
    }

    @PreDestroy
    public void close() {
        connection.close();
        client.shutdown();
    }
}
