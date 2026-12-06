package org.recsyscraft.recommender.contracts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

class ApiResponseTest {

    @Test
    void nestedProtocolMapsAreCopiedAndArbitraryObjectsAreRejectedBeforeSerialization() {
        Map<String, Object> version = new HashMap<>(Map.of("chain", "v1"));
        Map<String, Object> meta = new HashMap<>(Map.of("config_versions", version));
        ApiResponse response = ApiResponse.success(List.of(), meta, null);
        version.clear();
        meta.clear();
        @SuppressWarnings("unchecked")
        Map<String, Object> frozen =
                (Map<String, Object>) response.getMeta().get("config_versions");
        assertEquals("v1", frozen.get("chain"));
        assertThrows(UnsupportedOperationException.class, frozen::clear);
        assertThrows(
                IllegalArgumentException.class,
                () -> ApiResponse.success(List.of(), Map.of("unknown", new Object()), null));
        Map<String, Object> cycle = new HashMap<>();
        cycle.put("self", cycle);
        assertThrows(
                IllegalArgumentException.class, () -> ApiResponse.success(List.of(), cycle, null));
    }
}
