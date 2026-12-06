package org.recsyscraft.recommender.demo;

import org.recsyscraft.recommender.contracts.ApiCode;
import org.recsyscraft.recommender.contracts.ApiResponse;
import org.recsyscraft.recommender.contracts.RecommendedItem;
import org.recsyscraft.recommender.engine.ExecutionContext;
import org.recsyscraft.recommender.engine.FinalizedResult;
import org.recsyscraft.recommender.engine.Renderer;
import org.recsyscraft.recommender.renderers.JsonRenderer;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Adds business explanations only to explicitly requested diagnostics.
 */
@Component
@Profile("demo")
public final class MovieDemoRenderer extends Renderer {

    private final MovieDataset data;
    private final JsonRenderer json;

    public MovieDemoRenderer(MovieDataset data, JsonRenderer json) {
        this.data = data;
        this.json = json;
    }

    public String getName() {
        return "movie_demo_renderer";
    }

    public ApiResponse render(ExecutionContext context, FinalizedResult result) {
        ApiResponse response = json.render(context, result);
        if (response.getCode() != ApiCode.OK || !context.isDebugEnabled()) {
            return response;
        }

        Map<String, Object> debug = new LinkedHashMap<>(response.getDebug());
        String uid = context.getOriginalParameters().getOrDefault("uid", "");
        List<Map<String, Object>> scores = new ArrayList<>();
        for (RecommendedItem item : result.getItems()) {
            scores.add(Map.of("id",
                    item.getId(),
                    "popularity",
                    data.popularity(item.getId()),
                    "preference",
                    data.preference(uid, data.movie(item.getId())),
                    "score",
                    item.getScore()));
        }

        Map<String, Object> explanation = new LinkedHashMap<>();
        if (context.getProperty("movie_demo") instanceof Map<?, ?>) {
            ((Map<?, ?>) context.getProperty("movie_demo")).forEach((key, value) -> explanation.put(
                    (String) key,
                    value));
        }

        explanation.put("preference_weight",
                context.getParameters().getDouble("preference_weight", 0.6));
        explanation.put("returned", result.getItems().size());
        explanation.put("scores", scores);
        debug.put("movie_demo", explanation);

        return ApiResponse.success(response.getData().getItems(), response.getMeta(), debug)
                .withUserProfile(response.getUserProfile());
    }
}
