package org.recsyscraft.recommender.online;

import org.recsyscraft.recommender.engine.ExecutionContext;
import org.recsyscraft.recommender.engine.Processor;
import org.recsyscraft.recommender.engine.Result;
import org.recsyscraft.recommender.model.Document;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
@Profile("online")
public class RankingProcessor extends Processor {

    private final PredictionClient client;

    private final ItemFeatureMapper mapper;

    public RankingProcessor(PredictionClient client, ItemFeatureMapper mapper) {
        this.client = client;
        this.mapper = mapper;
    }

    public String getName() {
        return "ranking";
    }

    public int process(ExecutionContext context, Result result) {
        int code = callNextProcessor(context, result);
        if (code != 0 || result.getHits() == 0) {
            return code;
        }

        OnlineState state = OnlineState.get(context);
        int topK = context.getParameters().getInt("ranking_top_k", 200);
        if (topK < 1 || topK > 1000) {
            throw new IllegalArgumentException("Invalid ranking_top_k");
        }

        Map<String, Double> scores = new HashMap<>();
        boolean fallback = state.profile == null || state.popularityFallback;
        PredictionClient.Contract contract = fallback ? null : client.contract();
        if (fallback) {
            for (Document doc : result.getDocumentList()) {
                scores.put(doc.getId(),
                        FeatureValues.number(doc.getFields(), "popularity_score"));
            }

        } else {
            if (!contract.features.equals(mapper.featureNames())) {
                throw new IllegalStateException("Feature contract mismatch");
            }

            try {
                Map<String, List<Float>> batch = new LinkedHashMap<>();
                for (var row : state.rows.entrySet()) {
                    batch.put(row.getKey(), row.getValue());
                    if (batch.size() == contract.maxBatch) {
                        scores.putAll(client.predict(state.uid,
                                context.getMetadata().getRequestId(),
                                batch,
                                context.getDeadline()));
                        batch.clear();
                    }
                }

                if (!batch.isEmpty()) {
                    scores.putAll(client.predict(state.uid,
                            context.getMetadata().getRequestId(),
                            batch,
                            context.getDeadline()));
                }

            } catch (io.grpc.StatusRuntimeException ex) {
                ServingFallback.requireAllowed(context, ex);
                scores.clear();
                for (Document doc : result.getDocumentList()) {
                    scores.put(doc.getId(),
                            FeatureValues.number(doc.getFields(), "popularity_score"));
                }

                fallback = true;
                result.markDegraded("prediction_rpc_popularity_fallback");
            }
        }

        if (scores.size() != result.getHits() || result.getDocumentList().stream()
                .anyMatch(d -> !scores.containsKey(d.getId())
                        || !Double.isFinite(scores.get(d.getId())))) {
            throw new IllegalStateException("Incomplete prediction batch");
        }

        context.getDeadline().check();
        for (Document doc : result.getDocumentList()) {
            double score = scores.get(doc.getId());
            if (context.isDebugEnabled()) {
                Map<String, Object> diagnostic = new LinkedHashMap<>();
                diagnostic.put("prediction", score);
                diagnostic.put("fallback", fallback);
                diagnostic.put("model",
                        fallback ? "popularity_fallback"
                                : contract.name + ":" + contract.version);
                if (!fallback) {
                    Map<String, Object> features = new LinkedHashMap<>();
                    List<Float> row = state.rows.get(doc.getId());
                    for (int i = 0; i < contract.features.size(); i++) {
                        features.put(contract.features.get(i), row.get(i));
                    }
                    diagnostic.put("features", features);
                }
                doc.setField("ranking_debug", diagnostic);
            }
            doc.setScore(score);
            doc.setField("ranking_prediction", score);
            doc.setField("ranking_model",
                    fallback ? "popularity_fallback"
                            : contract.name + ":" + contract.version);
        }

        result.getDocumentList().sort(Comparator.comparingDouble(Document::getScore).reversed());
        result.setDocList(new ArrayList<>(result.getDocumentList()
                .subList(0, Math.min(topK, result.getHits()))));

        return 0;
    }
}
