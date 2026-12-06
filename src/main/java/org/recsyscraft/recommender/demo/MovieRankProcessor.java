package org.recsyscraft.recommender.demo;

import org.recsyscraft.recommender.engine.ExecutionContext;
import org.recsyscraft.recommender.engine.Processor;
import org.recsyscraft.recommender.engine.Result;
import org.recsyscraft.recommender.model.Document;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.Comparator;

/**
 * Deterministic teaching score, not a trained prediction model.
 */
@Component
@Profile("demo")
public final class MovieRankProcessor extends Processor {

    private final MovieDataset data;

    public MovieRankProcessor(MovieDataset data) {
        this.data = data;
    }

    public String getName() {
        return "movie_rank";
    }

    public int process(ExecutionContext context, Result result) {
        String uid = context.getOriginalParameters().getOrDefault("uid", "");
        double weight = context.getParameters().getDouble("preference_weight", 0.6);
        if (!Double.isFinite(weight) || weight < 0 || weight > 1) {
            throw new IllegalArgumentException("Invalid preference_weight");
        }

        for (Document doc : result.getDocumentList()) {
            context.getDeadline().check();
            MovieDataset.Movie movie = data.movie(doc.getId());
            if (movie == null) {
                throw new IllegalArgumentException("Unknown recalled movie");
            }

            doc.setScore(weight * data.preference(uid, movie)
                    + (1 - weight) * data.popularity(movie.id()));
        }

        result.getDocumentList().sort(Comparator.comparingDouble(Document::getScore).reversed()
                .thenComparing(Document::getId));

        return callNextProcessor(context, result);
    }
}
