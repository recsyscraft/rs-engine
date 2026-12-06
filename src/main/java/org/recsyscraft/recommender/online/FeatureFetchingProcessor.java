package org.recsyscraft.recommender.online;

import org.recsyscraft.recommender.engine.ExecutionContext;
import org.recsyscraft.recommender.engine.Processor;
import org.recsyscraft.recommender.engine.Result;
import org.recsyscraft.recommender.model.Document;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Component
@Profile("online")
public class FeatureFetchingProcessor extends Processor {

    private final FeatureClient client;

    private final ItemFeatureMapper mapper;

    public FeatureFetchingProcessor(FeatureClient client, ItemFeatureMapper mapper) {
        this.client = client;
        this.mapper = mapper;
    }

    public String getName() {
        return "feature_fetching";
    }

    public int process(ExecutionContext context, Result result) {
        int code = callNextProcessor(context, result);
        if (code != 0 || result.getHits() == 0) {
            return code;
        }

        OnlineState state = OnlineState.get(context);
        List<String> ids = result.getDocumentList().stream().map(Document::getId)
                .collect(Collectors.toList());
        Map<String, Map<String, Object>> itemFeatures;
        try {
            itemFeatures = client.fetch("",
                    ids,
                    state.featureVersion,
                    context.getMetadata().getTraceId(),
                    context.getDeadline());
        } catch (io.grpc.StatusRuntimeException ex) {
            ServingFallback.requireAllowed(context, ex);
            for (Document doc : result.getDocumentList()) {
                FeatureValues.number(doc.getFields(), "popularity_score");
            }

            state.popularityFallback = true;
            result.markDegraded("feature_rpc_popularity_fallback");

            return 0;
        }

        List<Document> kept = new ArrayList<>();
        Map<String, List<Float>> rows = new LinkedHashMap<>();
        for (Document doc : result.getDocumentList()) {
            context.getDeadline().check();
            var fields = itemFeatures.get(doc.getId());
            if (fields == null) {
                continue;
            }

            if (state.profile != null) {
                rows.put(doc.getId(), mapper.mapRow(state.profile, fields));
            }

            FeatureValues.number(fields, "popularity_score");
            mapper.validateItem(fields);
            fields.forEach(doc::setField);
            kept.add(doc);
        }

        if (kept.size() != ids.size()) {
            result.markDegraded("missing_movie_features");
        }

        state.rows = Collections.unmodifiableMap(rows);
        result.setDocList(kept);

        return 0;
    }
}
