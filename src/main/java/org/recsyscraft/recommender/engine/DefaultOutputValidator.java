package org.recsyscraft.recommender.engine;

import org.recsyscraft.recommender.contracts.JsonValues;
import org.recsyscraft.recommender.model.Document;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.Set;

@Component
public class DefaultOutputValidator implements OutputValidator {

    public void validate(Result result) {
        Set<String> ids = new HashSet<>();
        for (Document doc : result.getDocumentList()) {
            if (doc == null || doc.getId() == null || doc.getId().isBlank() || !ids.add(doc.getId())
                    || !Double.isFinite(doc.getScore())) {
                throw new IllegalArgumentException("Invalid or duplicate candidate");
            }

            if (doc.getFields().containsKey("id") || doc.getFields().containsKey("score")) {
                throw new IllegalArgumentException("Reserved candidate field");
            }

            JsonValues.freezeMap(doc.getFields());
        }
    }
}
