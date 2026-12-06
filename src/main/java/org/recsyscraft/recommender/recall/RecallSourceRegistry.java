package org.recsyscraft.recommender.recall;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import javax.annotation.PreDestroy;

/**
 * Per-source bounded pools and rolling circuit breakers prevent a stuck source exhausting others.
 */
@Component
public final class RecallSourceRegistry {

    static final class Circuit {

        private final int window, minCalls;

        private final double threshold;

        private final long cooldown;

        private final Deque<Boolean> results = new ArrayDeque<>();

        private long openedAt;

        private boolean open, probing;

        Circuit(int window, int minCalls, double threshold, long cooldown) {
            this.window = window;
            this.minCalls = minCalls;
            this.threshold = threshold;
            this.cooldown = cooldown;
        }

        synchronized Boolean acquire(long now) {
            if (!open) {
                return false;
            }

            if (now - openedAt < cooldown || probing) {
                return null;
            }

            probing = true;

            return true;
        }

        synchronized void record(boolean success, long now, boolean probe) {
            if (open) {
                // An earlier in-flight call does not reset an open circuit.
                if (!probe) {
                    return;
                }

                probing = false;
                if (success) {
                    open = false;
                    results.clear();
                } else {
                    openedAt = now;
                    return;
                }
            }

            results.addLast(success);
            if (results.size() > window) {
                results.removeFirst();
            }

            if (results.size() >= minCalls
                    && results.stream().filter(value -> !value).count() / (double) results.size()
                    >= threshold) {
                open = true;
                openedAt = now;
            }
        }
    }

    static final class Entry {

        final RecallSource source;

        final ThreadPoolExecutor pool;

        final Circuit circuit;

        Entry(RecallSource source, int threads, int queue, Circuit circuit) {
            this.source = source;
            this.circuit = circuit;
            java.util.concurrent.atomic.AtomicInteger sequence = new java.util.concurrent.atomic.AtomicInteger();
            pool = new ThreadPoolExecutor(threads,
                    threads,
                    0,
                    TimeUnit.MILLISECONDS,
                    new ArrayBlockingQueue<>(queue),
                    task -> {
                        Thread worker = new Thread(task,
                                "recall-" + source.getName() + "-" + sequence.incrementAndGet());
                        worker.setDaemon(true);

                        return worker;
                    },
                    new ThreadPoolExecutor.AbortPolicy());
        }
    }

    private final Map<String, Entry> entries;
    private final List<RecallFilter> filters;

    public RecallSourceRegistry(List<RecallSource> sources,
            List<RecallFilter> filters,
            @Value("${rsengine.recall.threads-per-source:2}") int threads,
            @Value("${rsengine.recall.queue-per-source:16}") int queue,
            @Value("${rsengine.recall.circuit.window:100}") int window,
            @Value("${rsengine.recall.circuit.min-calls:10}") int minCalls,
            @Value("${rsengine.recall.circuit.error-rate:0.2}") double errorRate,
            @Value("${rsengine.recall.circuit.cooldown-ms:30000}") long cooldownMillis) {
        if (threads < 1 || queue < 1 || minCalls < 1 || window < minCalls || !Double.isFinite(
                errorRate) || errorRate <= 0 || errorRate > 1 || cooldownMillis < 1
                || cooldownMillis > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Invalid recall runtime configuration");
        }

        Map<String, RecallSource> validated = new LinkedHashMap<>();
        for (RecallSource source : sources) {
            requireName(source.getName());
            if (validated.putIfAbsent(source.getName(), source) != null) {
                throw new IllegalArgumentException("Duplicate recall source: " + source.getName());
            }
        }

        Map<String, Entry> registry = new LinkedHashMap<>();
        validated.forEach((name, source) -> registry.put(name,
                new Entry(source,
                        threads,
                        queue,
                        new Circuit(window,
                                minCalls,
                                errorRate,
                                TimeUnit.MILLISECONDS.toNanos(cooldownMillis)))));
        entries = Map.copyOf(registry);
        this.filters = List.copyOf(filters);
    }

    public static String requireName(String name) {
        if (name == null || name.length() > 128 || name.contains("..") || !name.matches(
                "[A-Za-z0-9_][A-Za-z0-9_.-]*")) {
            throw new IllegalArgumentException("Invalid recall source name");
        }

        return name;
    }

    public boolean contains(String name) {
        return entries.containsKey(name);
    }

    Entry get(String name) {
        return entries.get(name);
    }

    boolean accepts(RecallRequest request, RecallItem item) {
        if (request.getExcludedIds().contains(item.getId())) {
            return false;
        }

        return filters.stream().allMatch(filter -> filter.accepts(request, item));
    }

    @PreDestroy
    public void close() {
        entries.values().forEach(entry -> entry.pool.shutdownNow());
    }
}
