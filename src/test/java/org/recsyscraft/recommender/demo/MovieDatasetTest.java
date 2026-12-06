package org.recsyscraft.recommender.demo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

class MovieDatasetTest {

    @TempDir Path directory;

    MovieDataset sample() {
        return new MovieDataset("classpath:movie-demo/data");
    }

    void copy() throws Exception {
        for (String name : List.of("movies", "users", "ratings")) {
            Files.copy(
                    Path.of("src/main/resources/movie-demo/data/" + name + ".jsonl"),
                    directory.resolve(name + ".jsonl"));
        }
    }

    @Test
    void fullHistoryIsImmutableAndIncludesRatingsOlderThanRecentTwenty() {
        MovieDataset data = sample();
        assertEquals(10, data.userCount());
        assertEquals(50, data.movies().size());
        assertEquals(418, data.ratingCount());
        assertEquals(43, data.rated("u_1").size());
        assertTrue(data.rated("u_1").contains("m_001"));
        assertThrows(UnsupportedOperationException.class, () -> data.rated("u_1").clear());
        assertThrows(
                UnsupportedOperationException.class, () -> data.movie("m_001").genres().clear());
        assertThrows(UnsupportedOperationException.class, () -> data.movies().clear());
    }

    @Test
    void versionIsIndependentOfLocationAndPreferencesComeFromRatings() throws Exception {
        copy();
        MovieDataset a = sample(), b = new MovieDataset(directory.toString());
        assertEquals(a.version(), b.version());
        List<String> ratings = Files.readAllLines(directory.resolve("ratings.jsonl"));
        // Change u_1's Sci-Fi history, not a persona label or cached profile.
        for (int i = 0; i < ratings.size(); i++) {
            com.fasterxml.jackson.databind.JsonNode row =
                    new com.fasterxml.jackson.databind.ObjectMapper().readTree(ratings.get(i));
            if (row.path("uid").asText().equals("u_1")
                    && a.movie(row.path("movie_id").asText()).genres().contains("Sci-Fi")) {
                ((com.fasterxml.jackson.databind.node.ObjectNode) row).put("rating", 0.5);
                ratings.set(i, row.toString());
            }
        }

        Files.write(directory.resolve("ratings.jsonl"), ratings);
        MovieDataset changed = new MovieDataset(directory.toString());
        assertNotEquals(a.version(), changed.version());
        assertTrue(
                changed.preference("u_1", changed.movie("m_001"))
                        < a.preference("u_1", a.movie("m_001")));
    }

    @Test
    void duplicateAndUnknownRatingReferencesRejectStartupData() throws Exception {
        copy();
        Path ratings = directory.resolve("ratings.jsonl");
        String valid = Files.readString(ratings);
        Files.writeString(ratings, valid + valid.lines().findFirst().orElseThrow() + "\n");
        assertThrows(IllegalArgumentException.class, () -> new MovieDataset(directory.toString()));
        Files.writeString(ratings, valid.replace("m_030", "missing_movie"));
        assertThrows(IllegalArgumentException.class, () -> new MovieDataset(directory.toString()));
    }

    @Test
    void invalidScoresDuplicateJsonKeysAndLegacyUserAliasAreRejected() throws Exception {
        copy();
        Path ratings = directory.resolve("ratings.jsonl");
        String valid = Files.readString(ratings);
        for (String invalid :
                List.of(
                        valid.replace("5.0", "9.0"),
                        valid.replace("\"uid\":", "\"uid\":\"duplicate\",\"uid\":"),
                        valid.replace("\"uid\"", "\"user_id\""))) {
            Files.writeString(ratings, invalid);
            assertThrows(
                    IllegalArgumentException.class, () -> new MovieDataset(directory.toString()));
        }
    }
}
