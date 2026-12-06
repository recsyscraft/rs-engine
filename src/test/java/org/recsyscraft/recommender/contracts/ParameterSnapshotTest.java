package org.recsyscraft.recommender.contracts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

class ParameterSnapshotTest {

    @Test
    void preservesTypesAndRejectsLossyReads() {
        ParameterSnapshot values =
                new ParameterSnapshot(
                        Map.of("count", 42, "on", true, "text", "42", "fraction", 1.5), Map.of());
        assertEquals(42, values.getInt("count", 0));
        assertEquals(42.0, values.getDouble("count", 0));
        assertTrue(values.getBoolean("on", false));
        assertEquals("42", values.getString("text", ""));
        assertEquals(7, values.getInt("missing", 7));
        assertThrows(ArithmeticException.class, () -> values.getInt("fraction", 0));
        assertThrows(IllegalArgumentException.class, () -> values.getInt("text", 0));
        assertThrows(IllegalArgumentException.class, () -> values.getString("count", ""));
        assertThrows(IllegalArgumentException.class, () -> values.getBoolean("text", false));
    }

    @Test
    void copiedValuesAndSourcesCannotBeChanged() {
        Map<String, Object> original = new HashMap<>(Map.of("count", 42));
        Map<String, ParamSource> sources = new HashMap<>(Map.of("count", ParamSource.defaults()));
        ParameterSnapshot values = new ParameterSnapshot(original, sources);
        original.clear();
        sources.clear();
        assertEquals(42, values.getInt("count", 0));
        assertEquals(ParamSource.Type.DEFAULT, values.getSource("count").getType());
        assertThrows(UnsupportedOperationException.class, () -> values.getParams().clear());
        assertThrows(UnsupportedOperationException.class, () -> values.getParamsSource().clear());
        assertThrows(
                IllegalArgumentException.class,
                () -> new ParameterSnapshot(Map.of("x", new Object()), Map.of()));
        assertThrows(
                IllegalArgumentException.class,
                () -> new ParameterSnapshot(Map.of(), Map.of("x", ParamSource.defaults())));
    }
}
