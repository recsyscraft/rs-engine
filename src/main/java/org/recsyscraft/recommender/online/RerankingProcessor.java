package org.recsyscraft.recommender.online;

import org.recsyscraft.recommender.engine.ExecutionContext;
import org.recsyscraft.recommender.engine.Processor;
import org.recsyscraft.recommender.engine.Result;
import org.recsyscraft.recommender.model.Document;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Greedy genre penalty reorders candidates without replacing model scores.
 */
@Component
@Profile("online")
public class RerankingProcessor extends Processor {

    public String getName() {
        return "reranking";
    }

    public int process(ExecutionContext context, Result result) {
        int code = callNextProcessor(context, result);
        if (code != 0 || result.getHits() == 0) {
            return code;
        }

        double penalty = context.getParameters().getDouble("rerank_genre_penalty", 0.02);
        if (!Double.isFinite(penalty) || penalty < 0 || penalty > 1) {
            throw new IllegalArgumentException("Invalid genre penalty");
        }

        if (penalty == 0) {
            return 0;
        }

        List<Document> remaining = new ArrayList<>(result.getDocumentList()), ordered = new ArrayList<>();
        Map<String, Integer> counts = new HashMap<>();
        while (!remaining.isEmpty()) {
            context.getDeadline().check();
            Document best = null;
            double bestUtility = Double.NEGATIVE_INFINITY;
            for (Document doc : remaining) {
                Set<String> genres = MovieFeatureMapper.strings(doc.getFields()
                        .getOrDefault("genres", List.of()));
                double repetitions = genres.stream().mapToInt(g -> counts.getOrDefault(g, 0)).sum();
                double utility = doc.getScore() - penalty * (genres.isEmpty() ? 0
                        : repetitions / genres.size());
                if (best == null || utility > bestUtility) {
                    best = doc;
                    bestUtility = utility;
                }
            }

            best.setField("rerank_utility", bestUtility);
            ordered.add(best);
            remaining.remove(best);
            for (String genre : MovieFeatureMapper.strings(best.getFields()
                    .getOrDefault("genres", List.of()))) {
                counts.merge(genre, 1, Integer::sum);
            }
        }

        result.setDocList(ordered);

        return 0;
    }
}
