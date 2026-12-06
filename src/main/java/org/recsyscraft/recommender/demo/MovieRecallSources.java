package org.recsyscraft.recommender.demo;

import org.recsyscraft.recommender.recall.RecallItem;
import org.recsyscraft.recommender.recall.RecallRequest;
import org.recsyscraft.recommender.recall.RecallSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * In-memory adapters demonstrate the same manager contract later used by remote services.
 */
@Configuration(proxyBeanMethods = false)
@Profile("demo")
public class MovieRecallSources {

    @Bean
    public RecallSource moviePopularSource(MovieDataset data) {
        return source(data, "movie_popular_source", false);
    }

    @Bean
    public RecallSource moviePreferenceSource(MovieDataset data) {
        return source(data, "movie_preference_source", true);
    }

    private RecallSource source(MovieDataset data, String name, boolean preference) {
        return new RecallSource() {

            public String getName() {
                return name;
            }

            public List<RecallItem> recall(RecallRequest request) {
                request.getDeadline().check();
                Comparator<MovieDataset.Movie> order = Comparator.comparingDouble(movie ->
                        preference ? data.preference(request.getUid(), movie)
                                : data.popularity(movie.id()));
                List<RecallItem> items = data.movies().stream()
                        .filter(movie -> !data.rated(request.getUid()).contains(movie.id()))
                        .filter(movie -> !request.getExcludedIds().contains(movie.id()))
                        .sorted(order.reversed().thenComparing(MovieDataset.Movie::id))
                        .limit(request.getSize()).map(movie -> new RecallItem(movie.id(),
                                preference ? data.preference(request.getUid(), movie)
                                        : data.popularity(movie.id()),
                                Map.of("title",
                                        movie.title(),
                                        "year",
                                        movie.year(),
                                        "genres",
                                        movie.genres()))).collect(Collectors.toList());
                request.getDeadline().check();

                return items;
            }
        };
    }
}
