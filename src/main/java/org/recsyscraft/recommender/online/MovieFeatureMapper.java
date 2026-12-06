package org.recsyscraft.recommender.online;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Matches train_rank.py, including its genre spelling and explicit zero rules.
 */
public final class MovieFeatureMapper {

    public static final List<String> GENRES = List.of("Action",
            "Adventure",
            "Animation",
            "Children",
            "Comedy",
            "Crime",
            "Documentary",
            "Drama",
            "Fantasy",
            "Film-Noir",
            "Horror",
            "Musical",
            "Mystery",
            "Romance",
            "Sci-Fi",
            "Thriller",
            "War",
            "Western");

    public static final List<String> NAMES;

    /**
     * Raw MovieLens data keeps "Children's" in movie genres and in user top_genres, while the
     * training pipeline (and therefore genre_pref / this GENRES list) uses "Children". Canonicalize
     * the raw spelling before matching against an index built on GENRES.
     */
    private static final Map<String, String> GENRE_ALIASES = Map.of("Children's", "Children");

    public static String canonicalGenre(String genre) {
        return GENRE_ALIASES.getOrDefault(genre, genre);
    }

    static {
        List<String> names = new ArrayList<>(List.of("age_bucket",
                "gender_m",
                "user_rated_count",
                "user_avg_rating"));
        GENRES.forEach(g -> names.add("pref_" + g));
        names.addAll(List.of("movie_year",
                "movie_rating_count",
                "movie_avg_rating",
                "movie_stddev",
                "movie_popularity",
                "genre_match_count",
                "genre_match_ratio",
                "user_genre_pref_sum",
                "user_avg_vs_movie_avg",
                "era_match"));
        NAMES = List.copyOf(names);
    }

    private MovieFeatureMapper() {
    }

    public static double number(Map<String, Object> values, String key) {
        Object value = values.get(key);
        if (!(value instanceof Number) || !Double.isFinite(((Number) value).doubleValue())) {
            throw new IllegalArgumentException("Invalid numeric feature: " + key);
        }

        return ((Number) value).doubleValue();
    }

    public static Set<String> strings(Object value) {
        if (!(value instanceof List<?>)) {
            throw new IllegalArgumentException("Expected string array");
        }

        Set<String> result = new LinkedHashSet<>();
        for (Object item : (List<?>) value) {
            if (!(item instanceof String)) {
                throw new IllegalArgumentException("Expected string element");
            }

            result.add((String) item);
        }

        return result;
    }

    @SuppressWarnings("unchecked")
    public static List<Float> row(Map<String, Object> user, Map<String, Object> movie) {
        if (!(user.get("genre_pref") instanceof Map)) {
            throw new IllegalArgumentException("Missing genre preferences");
        }

        Map<String, Object> prefs = (Map<String, Object>) user.get("genre_pref");
        Object gender = user.get("gender");
        if (!(gender instanceof String)) {
            throw new IllegalArgumentException("Invalid gender");
        }

        List<Double> values = new ArrayList<>(List.of(number(user, "age_bucket"),
                gender.equals("M") ? 1.0 : 0.0,
                number(user, "rated_count"),
                number(user, "avg_rating")));
        GENRES.forEach(g -> values.add(number(prefs, g)));
        double year = movie.get("year") == null ? 0 : number(movie, "year");
        values.addAll(List.of(year,
                number(movie, "rating_count"),
                number(movie, "avg_rating"),
                number(movie, "rating_stddev"),
                number(movie, "popularity_score")));
        Set<String> top = strings(user.get("top_genres")), genres = strings(movie.get("genres"));
        long matches = genres.stream().filter(top::contains).count();
        double sum = genres.stream().mapToDouble(g -> prefs.containsKey(g) ? number(prefs, g) : 0)
                .sum();
        Set<String> eras = strings(user.getOrDefault("fav_eras", List.of()));
        double era = year != 0 && eras.contains(((int) year / 10 * 10) + "s") ? 1 : 0;
        values.addAll(List.of((double) matches,
                genres.isEmpty() ? 0.0 : (double) matches / genres.size(),
                sum,
                number(user, "avg_rating") - number(movie, "avg_rating"),
                era));
        List<Float> row = new ArrayList<>();
        for (double value : values) {
            float fp32 = (float) value;
            if (!Float.isFinite(fp32)) {
                throw new IllegalArgumentException("Feature overflow");
            }

            row.add(fp32);
        }

        return List.copyOf(row);
    }
}
