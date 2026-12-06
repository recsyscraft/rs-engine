package org.recsyscraft.recommender.demo;

import org.recsyscraft.recommender.engine.ExecutionContext;
import org.recsyscraft.recommender.engine.Processor;
import org.recsyscraft.recommender.engine.Result;
import org.recsyscraft.recommender.model.Document;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Filters complete history before the shortlist; unknown users get popularity ordering.
 */
@Component
@Profile("demo")
public final class MovieRecallProcessor extends Processor {

    private final MovieDataset data;

    public MovieRecallProcessor(MovieDataset data) {
        this.data = data;
    }

    public String getName() {
        return "movie_recall";
    }

    public int process(ExecutionContext context, Result result) {
        String uid = context.getOriginalParameters().getOrDefault("uid", "");
        String mode = context.getParameters().getString("recall_mode", "preference");
        int count = context.getParameters().getInt("recall_count", 50);
        if (!Set.of("preference", "popular").contains(mode) || count < 1 || count > 50) {
            throw new IllegalArgumentException("Invalid demo recall parameters");
        }

        Set<String> rated = data.rated(uid);
        List<MovieDataset.Movie> candidates = new ArrayList<>();
        for (MovieDataset.Movie movie : data.movies()) {
            context.getDeadline().check();
            if (!rated.contains(movie.id())) {
                candidates.add(movie);
            }
        }

        Comparator<MovieDataset.Movie> order = Comparator.comparingDouble((MovieDataset.Movie movie) ->
                mode.equals("preference") ? data.preference(uid, movie)
                        : data.popularity(movie.id()));
        candidates.sort(order.reversed().thenComparing(MovieDataset.Movie::id));
        int eligible = candidates.size();
        List<Document> documents = candidates.stream().limit(count).map(movie -> {
            Document doc = new Document(movie.id());
            doc.setField("title", movie.title());
            doc.setField("year", movie.year());
            doc.setField("genres", movie.genres());

            return doc;
        }).collect(Collectors.toList());
        result.setDocList(documents);
        result.setTotalHits(eligible);
        context.setProperty("movie_demo",
                Map.of("data_version",
                        data.version(),
                        "known_user",
                        data.knownUser(uid),
                        "catalog_size",
                        data.movies().size(),
                        "rated_filtered",
                        rated.size(),
                        "eligible",
                        eligible,
                        "recalled",
                        documents.size(),
                        "recall_mode",
                        mode));

        return callNextProcessor(context, result);
    }
}
