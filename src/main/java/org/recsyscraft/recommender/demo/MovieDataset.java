package org.recsyscraft.recommender.demo;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Immutable startup data; preferences and exclusion sets both use the complete ratings file.
 */
@Component
@Profile("demo")
public final class MovieDataset {

    public static final class Movie {

        private final String id, title;

        private final int year;

        private final List<String> genres;

        Movie(String id, String title, int year, List<String> genres) {
            this.id = id;
            this.title = title;
            this.year = year;
            this.genres = List.copyOf(genres);
        }

        public String id() {
            return id;
        }

        public String title() {
            return title;
        }

        public int year() {
            return year;
        }

        public List<String> genres() {
            return genres;
        }
    }

    private final Map<String, Movie> movies;
    private final Map<String, Set<String>> rated;
    private final Map<String, Map<String, Double>> preferences;
    private final Map<String, Double> popularity;
    private final String version;
    private final int ratingCount;

    public MovieDataset(@Value("${rsengine.demo.data-path:classpath:movie-demo/data}") String directory) {
        try {
            String base = directory.replace('\\', '/');
            if (!base.startsWith("classpath:") && !base.startsWith("file:")) {
                base = "file:" + base;
            }

            base = base.replaceAll("/+$", "") + "/";
            ObjectMapper mapper = new ObjectMapper().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                    .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            Map<String, List<JsonNode>> records = new LinkedHashMap<>();
            for (String name : List.of("movies", "users", "ratings")) {
                byte[] bytes;
                try (InputStream input = new DefaultResourceLoader().getResource(
                        base + name + ".jsonl").getInputStream()) {
                    bytes = input.readAllBytes();
                }

                digest.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.length).array());
                digest.update(bytes);
                List<JsonNode> lines = new ArrayList<>();
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(new ByteArrayInputStream(
                        bytes), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (line.isBlank()) {
                            throw new IllegalArgumentException("Blank data record: " + name);
                        }

                        JsonNode record = mapper.readTree(line);
                        if (record == null || !record.isObject()) {
                            throw new IllegalArgumentException("Expected data object");
                        }

                        lines.add(record);
                    }
                }

                if (lines.isEmpty()) {
                    throw new IllegalArgumentException("Empty dataset file: " + name);
                }

                records.put(name, lines);
            }

            Map<String, Movie> catalog = new TreeMap<>();
            for (JsonNode record : records.get("movies")) {
                fields(record, Set.of("movie_id", "title", "year", "genres"));
                String id = text(record, "movie_id");
                JsonNode year = record.path("year");
                if (!year.isIntegralNumber() || !year.canConvertToInt() || year.intValue() < 1800
                        || year.intValue() > 3000) {
                    throw new IllegalArgumentException("Invalid movie year");
                }

                JsonNode genres = record.path("genres");
                if (!genres.isArray() || genres.isEmpty()) {
                    throw new IllegalArgumentException("Missing movie genres");
                }

                List<String> names = new ArrayList<>();
                for (JsonNode genre : genres) {
                    if (!genre.isTextual() || genre.textValue().isBlank()
                            || names.contains(genre.textValue())) {
                        throw new IllegalArgumentException("Invalid movie genre");
                    }

                    names.add(genre.textValue());
                }

                if (catalog.putIfAbsent(id,
                        new Movie(id, text(record, "title"), year.intValue(), names)) != null) {
                    throw new IllegalArgumentException("Duplicate movie: " + id);
                }
            }

            Map<String, Set<String>> history = new TreeMap<>();
            Map<String, Map<String, double[]>> genreRatings = new TreeMap<>();
            for (JsonNode record : records.get("users")) {
                fields(record, Set.of("uid", "age_bucket", "gender", "occupation", "persona"));
                String uid = text(record, "uid");
                if (history.putIfAbsent(uid, new HashSet<>()) != null) {
                    throw new IllegalArgumentException("Duplicate uid: " + uid);
                }

                genreRatings.put(uid, new TreeMap<>());
            }

            Map<String, double[]> movieRatings = new TreeMap<>();
            for (JsonNode record : records.get("ratings")) {
                fields(record, Set.of("uid", "movie_id", "rating", "ts"));
                String uid = text(record, "uid"), id = text(record, "movie_id");
                if (!history.containsKey(uid) || !catalog.containsKey(id)) {
                    throw new IllegalArgumentException("Unknown rating reference");
                }

                JsonNode score = record.path("rating"), timestamp = record.path("ts");
                if (!score.isNumber() || !Double.isFinite(score.doubleValue())
                        || score.doubleValue() < 0.5 || score.doubleValue() > 5
                        || !timestamp.isIntegralNumber() || !timestamp.canConvertToLong()
                        || timestamp.longValue() < 0) {
                    throw new IllegalArgumentException("Invalid rating record");
                }

                if (!history.get(uid).add(id)) {
                    throw new IllegalArgumentException("Duplicate user/movie rating");
                }

                double value = score.doubleValue();
                add(movieRatings.computeIfAbsent(id, key -> new double[2]), value);
                for (String genre : catalog.get(id).genres()) {
                    add(genreRatings.get(uid).computeIfAbsent(genre, key -> new double[2]), value);
                }
            }

            int maxCount = movieRatings.values().stream().mapToInt(value -> (int) value[1]).max()
                    .orElse(1);
            Map<String, Double> popular = new TreeMap<>();
            catalog.keySet().forEach(id -> {
                double[] stats = movieRatings.get(id);
                popular.put(id,
                        stats == null ? 0.0
                                : 0.5 * stats[1] / maxCount + 0.5 * (stats[0] / stats[1]) / 5.0);
            });
            Map<String, Set<String>> frozenHistory = new TreeMap<>();
            Map<String, Map<String, Double>> frozenPreferences = new TreeMap<>();
            history.forEach((uid, ids) -> frozenHistory.put(uid, Set.copyOf(ids)));
            genreRatings.forEach((uid, values) -> {
                Map<String, Double> prefs = new TreeMap<>();
                values.forEach((genre, stats) -> prefs.put(genre, stats[0] / stats[1] / 5.0));
                frozenPreferences.put(uid, Map.copyOf(prefs));
            });
            movies = Collections.unmodifiableMap(catalog);
            rated = Map.copyOf(frozenHistory);
            preferences = Map.copyOf(frozenPreferences);
            popularity = Map.copyOf(popular);
            ratingCount = records.get("ratings").size();
            StringBuilder hash = new StringBuilder();
            for (byte value : digest.digest()) {
                hash.append(String.format("%02x", value & 255));
            }

            version = hash.toString();
        } catch (Exception error) {
            throw new IllegalArgumentException("Invalid movie demo dataset: " + directory, error);
        }
    }

    private static void add(double[] stats, double value) {
        stats[0] += value;
        stats[1]++;
    }

    private static void fields(JsonNode node, Set<String> allowed) {
        node.fieldNames().forEachRemaining(key -> {
            if (!allowed.contains(key)) {
                throw new IllegalArgumentException("Unknown data field: " + key);
            }
        });
    }

    private static String text(JsonNode node, String key) {
        JsonNode value = node.path(key);
        if (!value.isTextual() || value.textValue().isBlank()) {
            throw new IllegalArgumentException("Invalid " + key);
        }

        return value.textValue();
    }

    public Collection<Movie> movies() {
        return movies.values();
    }

    public Movie movie(String id) {
        return movies.get(id);
    }

    public Set<String> rated(String uid) {
        return rated.getOrDefault(uid, Set.of());
    }

    public boolean knownUser(String uid) {
        return rated.containsKey(uid);
    }

    public int userCount() {
        return rated.size();
    }

    public int ratingCount() {
        return ratingCount;
    }

    public String version() {
        return version;
    }

    public double popularity(String id) {
        return popularity.get(id);
    }

    public double preference(String uid, Movie movie) {
        Map<String, Double> prefs = preferences.get(uid);
        if (prefs == null || prefs.isEmpty()) {
            return popularity(movie.id());
        }

        return movie.genres().stream().mapToDouble(genre -> prefs.getOrDefault(genre, 0.5))
                .average().orElse(0.5);
    }
}
