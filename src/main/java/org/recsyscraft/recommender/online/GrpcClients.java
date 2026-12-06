package org.recsyscraft.recommender.online;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;

import org.recsyscraft.feature.api.v1.EntityFeatures;
import org.recsyscraft.feature.api.v1.FeatureServiceGrpc;
import org.recsyscraft.feature.api.v1.GetFeaturesRequest;
import org.recsyscraft.feature.api.v1.LookupStatus;
import org.recsyscraft.recommender.engine.Deadline;
import org.recsyscraft.recommender.prediction.v1.Candidate;
import org.recsyscraft.recommender.prediction.v1.ModelSelector;
import org.recsyscraft.recommender.prediction.v1.PredictRequest;
import org.recsyscraft.recommender.prediction.v1.PredictionServiceGrpc;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import javax.annotation.PreDestroy;

/**
 * Channels are shared; derived stubs carry a deadline for each RPC.
 */
@Configuration
@Profile("online")
public class GrpcClients {

    private final List<ManagedChannel> channels = new ArrayList<>();

    private ManagedChannel channel(String target) {
        ManagedChannel ch = ManagedChannelBuilder.forTarget(target).usePlaintext()
                .maxInboundMessageSize(4 * 1024 * 1024).build();
        channels.add(ch);

        return ch;
    }

    static long budget(Deadline deadline, long cap) {
        deadline.check();

        return Math.min(deadline.remainingNanos(), TimeUnit.MILLISECONDS.toNanos(cap));
    }

    @Bean
    public FeatureClient featureClient(ObjectMapper json,
            @Value("${rsengine.online.feature-target:localhost:9090}") String target,
            @Value("${rsengine.online.feature-timeout-ms:100}") long cap) {
        if (cap <= 0) {
            throw new IllegalArgumentException("Invalid feature timeout");
        }

        var stub = FeatureServiceGrpc.newBlockingStub(channel(target));
        RpcGuard guard = new RpcGuard();

        return (uid, ids, version, trace, deadline) -> {
            if (ids.size() > 1000 || new HashSet<>(ids).size() != ids.size()) {
                throw new IllegalArgumentException("Invalid feature batch");
            }

            var response = guard.call(() -> stub.withDeadlineAfter(budget(deadline, cap),
                            TimeUnit.NANOSECONDS)
                    .getFeatures(GetFeaturesRequest.newBuilder().setUid(uid).addAllMovieIds(ids)
                            .setFeatureVersion(version).setTraceId(trace).build()));
            deadline.check();
            if (!response.getFeatureVersion().equals(version) || !response.getTraceId()
                    .equals(trace) || response.getMoviesCount() != ids.size()
                    || response.hasUser() != !uid.isEmpty()) {
                throw new IllegalStateException("Feature response contract mismatch");
            }

            Map<String, Map<String, Object>> result = new LinkedHashMap<>();
            if (!uid.isEmpty()) {
                decode(json, response.getUser(), uid, result);
            }

            for (int i = 0; i < ids.size(); i++) {
                decode(json, response.getMovies(i), ids.get(i), result);
            }

            return Collections.unmodifiableMap(result);
        };
    }

    private static void decode(ObjectMapper json,
            EntityFeatures entity,
            String id,
            Map<String, Map<String, Object>> out) {
        if (!entity.getId().equals(id)) {
            throw new IllegalStateException("Feature ID mismatch");
        }

        if (entity.getStatus() == LookupStatus.MISSING) {
            if (!entity.getFieldsJsonMap().isEmpty()) {
                throw new IllegalStateException("Missing entity has fields");
            }

            return;
        }

        if (entity.getStatus() != LookupStatus.FOUND) {
            throw new IllegalStateException("Unknown lookup status");
        }

        Map<String, Object> fields = new LinkedHashMap<>();
        try {
            for (var field : entity.getFieldsJsonMap().entrySet()) {
                Object value = json.readerFor(new TypeReference<Object>() {
                        })
                        .with(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                        .readValue(field.getValue());
                fields.put(field.getKey(), value);
            }

        } catch (java.io.IOException ex) {
            throw new IllegalStateException("Invalid feature JSON", ex);
        }

        out.put(id, FeatureClient.freeze(fields));
    }

    @Bean
    public PredictionClient predictionClient(@Value("${rsengine.online.prediction-target:localhost:50051}") String target,
            @Value("${rsengine.online.model-name:movie_gbdt}") String name,
            @Value("${rsengine.online.model-version:ml1m-v1}") String version,
            @Value("${rsengine.online.prediction-timeout-ms:100}") long cap,
            @Value("${rsengine.online.probability-output:high_rating_probability}") String output,
            ItemFeatureMapper mapper) {
        if (cap <= 0 || version.isBlank() || output.isBlank()) {
            throw new IllegalArgumentException(
                    "Explicit model version, output name and positive timeout required");
        }

        var stub = PredictionServiceGrpc.newBlockingStub(channel(target));
        var selector = ModelSelector.newBuilder().setName(name).setVersion(version).build();
        var metadata = stub.withDeadlineAfter(5, TimeUnit.SECONDS).getModelMetadata(selector);
        if (!metadata.getName().equals(name) || !metadata.getVersion().equals(version)
                || !metadata.getOutputNamesList().contains(output)
                || !metadata.getFeatureNamesList().equals(mapper.featureNames())) {
            throw new IllegalStateException("Unsupported model contract");
        }

        var contract = new PredictionClient.Contract(name,
                version,
                metadata.getFeatureNamesList(),
                metadata.getMaxBatchSize());
        RpcGuard guard = new RpcGuard();

        return new PredictionClient() {

            public Contract contract() {
                return contract;
            }

            public Map<String, Double> predict(String uid,
                    String requestId,
                    Map<String, List<Float>> rows,
                    Deadline deadline) {
                if (rows.isEmpty()) {
                    return Map.of();
                }

                if (rows.size() > contract.maxBatch) {
                    throw new IllegalArgumentException("Prediction batch too large");
                }

                var builder = PredictRequest.newBuilder().setUid(uid).setRequestId(requestId)
                        .setModel(selector).addAllFeatureNames(contract.features);
                rows.forEach((id, values) -> {
                    if (values.size() != contract.features.size() || values.stream()
                            .anyMatch(v -> v == null || Float.isInfinite(v))) {
                        throw new IllegalArgumentException("Invalid prediction row");
                    }

                    builder.addCandidates(Candidate.newBuilder().setItemId(id)
                            .addAllFeatures(values));
                });
                var request = builder.build();
                if (request.getSerializedSize() > 4 * 1024 * 1024) {
                    throw new IllegalArgumentException("Prediction message too large");
                }

                var response = guard.call(() -> stub.withDeadlineAfter(budget(deadline, cap),
                        TimeUnit.NANOSECONDS).predict(request));
                deadline.check();
                if (!response.getRequestId().equals(requestId) || !response.getModelName()
                        .equals(name) || !response.getModelVersion().equals(version)) {
                    throw new IllegalStateException("Prediction identity mismatch");
                }

                Map<String, Double> out = new LinkedHashMap<>();
                for (var prediction : response.getPredictionsList()) {
                    Double score = prediction.getPredictionsMap().get(output);
                    if (score == null || !Double.isFinite(score) || score < 0 || score > 1
                            || out.put(prediction.getItemId(), score) != null) {
                        throw new IllegalStateException("Invalid prediction output");
                    }
                }

                if (!out.keySet().equals(rows.keySet())) {
                    throw new IllegalStateException("Prediction coverage mismatch");
                }

                return Collections.unmodifiableMap(out);
            }
        };
    }

    @PreDestroy
    public void close() {
        for (ManagedChannel channel : channels) {
            channel.shutdown();
        }

        for (ManagedChannel channel : channels) {
            try {
                if (!channel.awaitTermination(2, TimeUnit.SECONDS)) {
                    channel.shutdownNow();
                }

            } catch (InterruptedException ex) {
                channel.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
    }
}
