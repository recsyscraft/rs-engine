package org.recsyscraft.recommender.application;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.Set;

/**
 * Explicit extension point for teaching condition/business input fields.
 */
@Component
public class InputPolicy {

    private static final Set<String> BASE_ALLOWED_FIELDS = Set.of("uid",
            "scene",
            "limit",
            "debug",
            "exp",
            "chain",
            "renderer");

    private static final Set<String> FORBIDDEN_FIELDS = Set.of("user_id", "request_id", "trace_id");
    private static final String FIELD_NAME_PATTERN = "[A-Za-z0-9_][A-Za-z0-9_.-]*";
    private final Set<String> fields;

    public InputPolicy(@Value("${rsengine.input-fields:}") String businessFields) {
        Set<String> allowed = new HashSet<>(BASE_ALLOWED_FIELDS);
        parseAndValidateBusinessFields(businessFields, allowed);
        this.fields = Set.copyOf(allowed);
    }

    private void parseAndValidateBusinessFields(String businessFields, Set<String> allowed) {
        if (businessFields == null || businessFields.isBlank()) {
            return;
        }

        for (String part : businessFields.split(",")) {
            String fieldName = part.trim();
            if (fieldName.isEmpty()) {
                continue;
            }

            validateField(fieldName);
            allowed.add(fieldName);
        }
    }

    private void validateField(String fieldName) {
        if (FORBIDDEN_FIELDS.contains(fieldName)) {
            throw new IllegalArgumentException(
                    "Declared input field [" + fieldName + "] is forbidden, cannot be added");
        }

        if (!fieldName.matches(FIELD_NAME_PATTERN)) {
            throw new IllegalArgumentException(
                    "Invalid declared input field [" + fieldName + "], illegal name format");
        }
    }

    public boolean accepts(String field) {
        return fields.contains(field);
    }
}
