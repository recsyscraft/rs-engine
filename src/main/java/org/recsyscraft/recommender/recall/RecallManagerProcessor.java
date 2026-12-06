package org.recsyscraft.recommender.recall;

import org.recsyscraft.recommender.engine.BudgetExceededException;
import org.recsyscraft.recommender.engine.ExecutionContext;
import org.recsyscraft.recommender.engine.Processor;
import org.recsyscraft.recommender.engine.Result;
import org.recsyscraft.recommender.model.Document;
import org.recsyscraft.recommender.util.TimeUtils;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Parallel source scheduling followed by deterministic merge, filtering and a global cap.
 */
@Component
public final class RecallManagerProcessor extends Processor {

    private static final org.slf4j.Logger logger = org.slf4j.LoggerFactory.getLogger(
            RecallManagerProcessor.class);

    private final RecallSourceRegistry registry;

    public RecallManagerProcessor(RecallSourceRegistry registry) {
        this.registry = registry;
    }

    public String getName() {
        return "recall_manager";
    }

    public void validateConfig(Map<String, Object> config) {
        settings(config);
    }

    private static final class Source {

        final String name, sizeParameter, enabledParameter;
        final int size, timeout;

        Source(Map<?, ?> value) {
            if (!Set.of("name", "size", "timeout_ms", "size_parameter", "enabled_parameter")
                    .containsAll(value.keySet())) {
                throw new IllegalArgumentException("Unknown recall source setting");
            }

            name = RecallSourceRegistry.requireName((String) value.get("name"));
            size = integer(value.get("size"), 0, 10000);
            timeout = integer(value.get("timeout_ms"), 1, Integer.MAX_VALUE);
            sizeParameter = optionalName(value.get("size_parameter"));
            enabledParameter = optionalName(value.get("enabled_parameter"));
        }

        private String optionalName(Object value) {
            return value == null ? null : RecallSourceRegistry.requireName((String) value);
        }
    }

    private List<Source> settings(Map<String, Object> config) {
        // timeout_ms is owned by ChainNode, and is present only during execution.
        if (!Set.of("sources", "max_candidates", "blocked_ids", "timeout_ms")
                .containsAll(config.keySet())) {
            throw new IllegalArgumentException("Unknown recall manager setting");
        }

        integer(config.get("max_candidates"), 1, 10000);
        Object blocked = config.get("blocked_ids");
        if (blocked != null && (!(blocked instanceof List<?>) || ((List<?>) blocked).stream()
                .anyMatch(id -> !(id instanceof String) || ((String) id).isBlank()))) {
            throw new IllegalArgumentException("Invalid blocked_ids");
        }

        Object raw = config.get("sources");
        if (!(raw instanceof List<?>) || ((List<?>) raw).isEmpty()) {
            throw new IllegalArgumentException("Missing recall sources");
        }

        List<Source> sources = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (Object value : (List<?>) raw) {
            if (!(value instanceof Map<?, ?>)) {
                throw new IllegalArgumentException("Invalid recall source settings");
            }

            Source source = new Source((Map<?, ?>) value);
            if (!registry.contains(source.name) || !names.add(source.name)) {
                throw new IllegalArgumentException(
                        "Unknown or duplicate recall source: " + source.name);
            }

            sources.add(source);
        }

        return sources;
    }

    private static int integer(Object value, int min, int max) {
        if (!(value instanceof Number)) {
            throw new IllegalArgumentException("Expected recall integer");
        }

        int number;
        try {
            number = new java.math.BigDecimal(value.toString()).intValueExact();
        } catch (ArithmeticException error) {
            throw new IllegalArgumentException("Invalid recall integer", error);
        }

        if (number < min || number > max) {
            throw new IllegalArgumentException("Recall integer out of range");
        }

        return number;
    }

    private static final class Call {

        final Source config;

        final RecallSourceRegistry.Entry entry;

        final RecallRequest request;

        Future<List<RecallItem>> future;

        String status;

        boolean probe;

        final long started;

        volatile long finished;

        Call(Source config, RecallSourceRegistry.Entry entry, RecallRequest request) {
            this.config = config;
            this.entry = entry;
            this.request = request;
            this.started = request.getDeadline().nanoTime();
        }
    }

    public int process(ExecutionContext context, Result result) {
        List<Source> sources = settings(context.getNodeConfig());
        Set<String> excluded = new HashSet<>(context.getPullHistory());
        excluded.addAll(context.getRecallExclusions());
        Object blocked = context.getNodeConfig().get("blocked_ids");
        if (blocked instanceof List<?>) {
            for (Object id : (List<?>) blocked) {
                excluded.add((String) id);
            }
        }

        List<Call> calls = new ArrayList<>();
        // Resolve every typed override before launching work, so invalid requests have no side
        // effects.
        for (Source source : sources) {
            int size = source.sizeParameter == null ? source.size
                    : context.getParameters().getInt(source.sizeParameter, source.size);
            if (size < 0 || size > 10000) {
                throw new IllegalArgumentException("Invalid source quota");
            }

            boolean enabled = source.enabledParameter == null || context.getParameters()
                    .getBoolean(source.enabledParameter, true);
            if (!enabled || size == 0) {
                continue;
            }

            RecallRequest request = new RecallRequest(context.getOriginalParameters(),
                    context.getParameters(),
                    excluded,
                    context.getDeadline().child(source.timeout),
                    context.getMetadata().getTraceId(),
                    context.getMetadata().getRequestId(),
                    size,
                    context.getRecallProfile());
            calls.add(new Call(source, registry.get(source.name), request));
        }

        Map<String, Document> merged = new LinkedHashMap<>();
        Map<String, Map<String, Double>> scores = new LinkedHashMap<>();
        List<Map<String, Object>> events = new ArrayList<>();
        int successes = 0, failures = 0;
        try {
            for (Call call : calls) {
                Boolean permit = call.entry.circuit.acquire(call.request.getDeadline().nanoTime());
                if (permit == null) {
                    call.status = "CIRCUIT_OPEN";
                    continue;
                }

                call.probe = permit;
                try {
                    call.future = call.entry.pool.submit(() -> {
                        Map<String, String> previous = MDC.getCopyOfContextMap();
                        MDC.put("trace_id", call.request.getTraceId());
                        MDC.put("request_id", call.request.getRequestId());
                        try {
                            call.request.getDeadline().check();
                            List<RecallItem> items = List.copyOf(call.entry.source.recall(call.request));
                            call.request.getDeadline().check();
                            // Snapshot validation occurs in the worker before
                            // success is reported.
                            return items;
                        } finally {
                            call.finished = call.request.getDeadline().nanoTime();
                            if (previous == null) {
                                MDC.clear();
                            } else {
                                MDC.setContextMap(previous);
                            }
                        }
                    });
                } catch (RejectedExecutionException error) {
                    call.status = "REJECTED";
                    call.entry.circuit.record(false,
                            call.request.getDeadline().nanoTime(),
                            call.probe);
                }
            }

            for (Call call : calls) {
                List<RecallItem> items = List.of();
                if (call.future != null) {
                    try {
                        // A completed result was already checked against its deadline in the
                        // worker.
                        items = call.future.isDone() ? call.future.get()
                                : call.future.get(call.request.getDeadline().remainingNanos(),
                                        TimeUnit.NANOSECONDS);
                        call.status = "OK";
                        successes++;
                        call.entry.circuit.record(true,
                                call.request.getDeadline().nanoTime(),
                                call.probe);
                    } catch (TimeoutException error) {
                        call.status = "TIMEOUT";
                        call.future.cancel(true);
                        call.entry.pool.purge();
                    } catch (ExecutionException error) {
                        call.status =
                                error.getCause() instanceof BudgetExceededException ? "TIMEOUT"
                                        : "FAILED";
                    } catch (InterruptedException error) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException("Recall interrupted", error);
                    }

                    if (!"OK".equals(call.status)) {
                        call.entry.circuit.record(false,
                                call.request.getDeadline().nanoTime(),
                                call.probe);
                    }
                }

                if (!"OK".equals(call.status)) {
                    failures++;
                }

                Set<String> unique = new HashSet<>();
                int accepted = 0;
                for (RecallItem item : items) {
                    if (accepted >= call.request.getSize()) {
                        break;
                    }

                    if (!unique.add(item.getId()) || !registry.accepts(call.request, item)) {
                        continue;
                    }

                    accepted++;
                    Document document = merged.get(item.getId());
                    if (document == null) {
                        document = new Document(item.getId());
                        item.getFields().forEach(document::setField);
                        document.setScore(item.getScore());
                        merged.put(item.getId(), document);
                        scores.put(item.getId(), new LinkedHashMap<>());
                    } else {
                        document.setScore(Math.max(document.getScore(), item.getScore()));
                    }

                    scores.get(item.getId()).put(call.config.name, item.getScore());
                }

                double elapsedMs = TimeUtils.nanosToMillis(Math.max(0,
                        (call.finished == 0 ? call.request.getDeadline().nanoTime() : call.finished)
                                - call.started));
                events.add(Map.of("name",
                        call.config.name,
                        "status",
                        call.status,
                        "received",
                        items.size(),
                        "accepted",
                        accepted,
                        "elapsed_ms",
                        elapsedMs));
                logger.info("RECALL_SOURCE trace_id={} name={} status={} received={} accepted={}"
                                + " elapsed_ms={}",
                        call.request.getTraceId(),
                        call.config.name,
                        call.status,
                        items.size(),
                        accepted,
                        elapsedMs);
            }

        } finally {
            for (Call call : calls) {
                if (call.future != null) {
                    // An interrupted caller must release an acquired recovery probe as well.
                    if (call.status == null) {
                        call.entry.circuit.record(false,
                                call.request.getDeadline().nanoTime(),
                                call.probe);
                    }

                    if (!call.future.isDone()) {
                        call.future.cancel(true);
                        call.entry.pool.purge();
                    }
                }
            }
        }

        context.setProperty("recall_events", List.copyOf(events));
        if (failures > 0 && successes == 0) {
            context.getDeadline().check();
            throw new IllegalStateException("All active recall sources failed");
        }

        int cap = integer(context.getNodeConfig().get("max_candidates"), 1, 10000);
        List<Document> candidates = new ArrayList<>();
        for (Document document : merged.values()) {
            Map<String, Double> values = scores.get(document.getId());
            document.setField("recall_sources", List.copyOf(values.keySet()));
            document.setField("recall_scores", Map.copyOf(values));
            if (candidates.size() < cap) {
                candidates.add(document);
            }
        }

        result.setDocList(candidates);
        result.setTotalHits(merged.size());
        if (failures > 0) {
            result.markDegraded("partial recall source failure");
        }

        return callNextProcessor(context, result);
    }
}
