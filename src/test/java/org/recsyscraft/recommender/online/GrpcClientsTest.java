package org.recsyscraft.recommender.online;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.grpc.BindableService;
import io.grpc.Server;
import io.grpc.ServerBuilder;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.recsyscraft.feature.api.v1.EntityFeatures;
import org.recsyscraft.feature.api.v1.FeatureServiceGrpc;
import org.recsyscraft.feature.api.v1.GetFeaturesRequest;
import org.recsyscraft.feature.api.v1.GetFeaturesResponse;
import org.recsyscraft.feature.api.v1.LookupStatus;
import org.recsyscraft.recommender.engine.Deadline;
import org.recsyscraft.recommender.prediction.v1.ModelMetadata;
import org.recsyscraft.recommender.prediction.v1.ModelSelector;
import org.recsyscraft.recommender.prediction.v1.PredictRequest;
import org.recsyscraft.recommender.prediction.v1.PredictResponse;
import org.recsyscraft.recommender.prediction.v1.Prediction;
import org.recsyscraft.recommender.prediction.v1.PredictionServiceGrpc;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

class GrpcClientsTest {

    private Server server;
    private final GrpcClients clients = new GrpcClients();

    private String target(BindableService service) throws Exception {
        server = ServerBuilder.forPort(0).addService(service).build().start();

        return "localhost:" + server.getPort();
    }

    // Functional checks include cold channel startup; latency is tested separately.
    private Deadline deadline() {
        return Deadline.afterMillis(System::nanoTime, 15000);
    }

    @AfterEach
    void close() throws Exception {
        clients.close();
        if (server != null) {
            server.shutdownNow();
            server.awaitTermination(2, TimeUnit.SECONDS);
        }
    }

    @Test
    void featureDecodesJsonAndPreservesMissingStatus() throws Exception {
        var client =
                clients.featureClient(
                        new ObjectMapper(),
                        target(
                                new FeatureServiceGrpc.FeatureServiceImplBase() {

                                    public void getFeatures(
                                            GetFeaturesRequest r,
                                            StreamObserver<GetFeaturesResponse> out) {
                                        out.onNext(
                                                GetFeaturesResponse.newBuilder()
                                                        .setFeatureVersion(r.getFeatureVersion())
                                                        .setTraceId(r.getTraceId())
                                                        .addMovies(
                                                                EntityFeatures.newBuilder()
                                                                        .setId("a")
                                                                        .setStatus(
                                                                                LookupStatus.FOUND)
                                                                        .putFieldsJson(
                                                                                "genres",
                                                                                "[\"Drama\"]"))
                                                        .addMovies(
                                                                EntityFeatures.newBuilder()
                                                                        .setId("b")
                                                                        .setStatus(
                                                                                LookupStatus
                                                                                        .MISSING))
                                                        .build());
                                        out.onCompleted();
                                    }
                                }),
                        10000);
        var result = client.fetch("", List.of("a", "b"), "v1", "trace", deadline());
        assertEquals(List.of("Drama"), result.get("a").get("genres"));
        assertFalse(result.containsKey("b"));
        assertThrows(UnsupportedOperationException.class, () -> result.get("a").put("x", 1));
    }

    @Test
    void featureRejectsMismatchedVersionAndMalformedJson() throws Exception {
        var client =
                clients.featureClient(
                        new ObjectMapper(),
                        target(
                                new FeatureServiceGrpc.FeatureServiceImplBase() {

                                    public void getFeatures(
                                            GetFeaturesRequest r,
                                            StreamObserver<GetFeaturesResponse> out) {
                                        out.onNext(
                                                GetFeaturesResponse.newBuilder()
                                                        .setFeatureVersion("v2")
                                                        .setTraceId(r.getTraceId())
                                                        .addMovies(
                                                                EntityFeatures.newBuilder()
                                                                        .setId("a")
                                                                        .setStatus(
                                                                                LookupStatus.FOUND)
                                                                        .putFieldsJson("x", "1 2"))
                                                        .build());
                                        out.onCompleted();
                                    }
                                }),
                        10000);
        assertThrows(
                IllegalStateException.class,
                () -> client.fetch("", List.of("a"), "v1", "trace", deadline()));
        assertThrows(
                IllegalStateException.class,
                () -> client.fetch("", List.of("a"), "v2", "trace", deadline()));
    }

    @Test
    void featureHonorsRpcDeadline() throws Exception {
        var client =
                clients.featureClient(
                        new ObjectMapper(),
                        target(
                                new FeatureServiceGrpc.FeatureServiceImplBase() {

                                    public void getFeatures(
                                            GetFeaturesRequest r,
                                            StreamObserver<GetFeaturesResponse> out) {}
                                }),
                        20);
        var error =
                assertThrows(
                        StatusRuntimeException.class,
                        () -> client.fetch("", List.of("a"), "v1", "trace", deadline()));
        assertEquals(Status.Code.DEADLINE_EXCEEDED, error.getStatus().getCode());
    }

    PredictionServiceGrpc.PredictionServiceImplBase prediction(boolean badCoverage, String output) {
        return new PredictionServiceGrpc.PredictionServiceImplBase() {

            public void getModelMetadata(ModelSelector r, StreamObserver<ModelMetadata> out) {
                out.onNext(
                        ModelMetadata.newBuilder()
                                .setName(r.getName())
                                .setVersion(r.getVersion())
                                .addAllFeatureNames(MovieFeatureMapper.NAMES)
                                .addOutputNames(output)
                                .setMaxBatchSize(1000)
                                .build());
                out.onCompleted();
            }

            public void predict(PredictRequest r, StreamObserver<PredictResponse> out) {
                assertEquals(MovieFeatureMapper.NAMES, r.getFeatureNamesList());
                out.onNext(
                        PredictResponse.newBuilder()
                                .setRequestId(r.getRequestId())
                                .setModelName(r.getModel().getName())
                                .setModelVersion(r.getModel().getVersion())
                                .addPredictions(
                                        Prediction.newBuilder()
                                                .setItemId(
                                                        badCoverage
                                                                ? "wrong"
                                                                : r.getCandidates(0).getItemId())
                                                .putPredictions(output, 0.75))
                                .build());
                out.onCompleted();
            }
        };
    }

    @Test
    void predictionPinsMetadataAndMapsOutputById() throws Exception {
        var client =
                clients.predictionClient(target(prediction(false, "alternate_probability")),
                        "movie_gbdt",
                        "ml1m-v1",
                        10000,
                        "alternate_probability",
                        new MovieFeatureMapper());
        assertEquals("ml1m-v1", client.contract().version);
        assertEquals(
                Map.of("a", 0.75),
                client.predict(
                        "u",
                        "req",
                        Map.of(
                                "a",
                                MovieFeatureMapper.row(
                                        OnlineChainTest.user(), OnlineChainTest.movie())),
                        deadline()));
    }

    @Test
    void predictionRejectsIncompleteResponse() throws Exception {
        var client =
                clients.predictionClient(target(prediction(true, "high_rating_probability")),
                        "movie_gbdt",
                        "ml1m-v1",
                        10000,
                        "high_rating_probability",
                        new MovieFeatureMapper());
        assertThrows(
                IllegalStateException.class,
                () ->
                        client.predict(
                                "u",
                                "req",
                                Map.of(
                                        "a",
                                        MovieFeatureMapper.row(
                                                OnlineChainTest.user(), OnlineChainTest.movie())),
                                deadline()));
    }
}
