package org.recsyscraft.recommender.online;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Complete rating membership loaded once; source user_id is translated at this boundary.
 */
@Component
@Profile("online")
public class MovieLensHistory implements CandidateExclusions {

    private final Map<String, Set<String>> history;

    public MovieLensHistory(ObjectMapper json, @Value("${rsengine.online.data-path}") String path)
            throws IOException {
        Map<String, Set<String>> data = new HashMap<>();
        try (BufferedReader reader = Files.newBufferedReader(Path.of(path, "ratings.jsonl"))) {
            String line;
            while ((line = reader.readLine()) != null) {
                var row = json.readTree(line);
                String uid = row.path("user_id").asText(), id = row.path("movie_id").asText();
                if (uid.isBlank() || id.isBlank()) {
                    throw new IOException("Invalid rating identity");
                }

                data.computeIfAbsent(uid, k -> new HashSet<>()).add(id);
            }
        }

        if (data.isEmpty()) {
            throw new IOException("Empty rating history");
        }

        Map<String, Set<String>> frozen = new HashMap<>();
        data.forEach((uid, ids) -> frozen.put(uid, Set.copyOf(ids)));
        history = Map.copyOf(frozen);
    }

    @Override
    public Set<String> excludedItems(String uid) {
        return history.getOrDefault(uid, Set.of());
    }
}
