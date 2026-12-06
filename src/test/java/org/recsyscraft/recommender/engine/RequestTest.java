package org.recsyscraft.recommender.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

import java.util.Map;

class RequestTest {

    @Test
    void parameterSourcesHaveConsistentLookupAndMergePriority() {
        Request request = new Request();
        request.setConfigParam("key", "config");
        assertEquals("config", request.get("key"));
        request.getPostParams().put("key", "post");
        assertEquals("post", request.get("key"));
        request.set("key", "query");
        assertEquals("query", request.get("key"));
        assertEquals("query", request.getAllParams().get("key"));
        Map<String, String> snapshot = request.getAllParams();
        snapshot.put("key", "changed");
        assertEquals("query", request.get("key"));
    }

    @Test
    void layerOverridesGlobalAndMalformedNumbersFallBackToGlobal() {
        Request request = new Request();
        request.set("count", "12");
        request.setConfigParam("phase3", "count", "24");
        assertEquals(24, request.getByLayer("phase3", "count", 1));
        request.set("phase3.count", "invalid");
        assertEquals(12, request.getByLayer("phase3", "count", 1));
        request.set("ratio", "0.5");
        request.set("phase3.ratio", "0.25");
        assertEquals(0.25, request.getByLayer("phase3", "ratio", 1.0));
    }

    @Test
    void missingAndInvalidNumbersUseDefaultsWhileEmptyStringRemainsExplicit() {
        Request request = new Request();
        assertEquals("", request.get("missing"));
        assertEquals(7, request.getInt("missing", 7));
        request.set("number", "2147483648");
        assertEquals(7, request.getInt("number", 7));
        request.set("number", "garbage");
        assertEquals(0.5, request.getDouble("number", 0.5));
        request.setConfigParam("empty", "configured");
        request.set("empty", "");
        assertEquals("", request.get("empty", "default"));
    }

    @Test
    void metadataIsIsolatedFromParametersAndRequests() {
        Request first = new Request(), second = new Request();
        first.setAttribute("private", new Object());
        assertNotNull(first.getAttribute("private"));
        assertNull(second.getAttribute("private"));
        assertFalse(first.getAllParams().containsKey("private"));
    }
}
