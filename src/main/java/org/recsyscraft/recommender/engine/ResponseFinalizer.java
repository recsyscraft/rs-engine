package org.recsyscraft.recommender.engine;

import org.recsyscraft.recommender.contracts.ApiCode;
import org.recsyscraft.recommender.contracts.RecommendedItem;
import org.recsyscraft.recommender.model.Document;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * All execution outcomes meet here before rendering. Preserves order and applies limit once.
 */
@Component
public class ResponseFinalizer {

    private static final org.slf4j.Logger logger = org.slf4j.LoggerFactory.getLogger(
            ResponseFinalizer.class);

    private final OutputValidator validator;
    private final Set<String> fields;

    public ResponseFinalizer(OutputValidator validator,
            @Value("${rsengine.output-fields:title,genres,year}") String fields) {
        this.validator = validator;
        Set<String> allowed = new HashSet<>();
        for (String field : fields.split(",")) {
            String name = field.trim();
            if (name.isEmpty() || Set.of("id", "score", "code", "meta", "debug").contains(name)) {
                throw new IllegalArgumentException("Invalid output whitelist");
            }

            allowed.add(name);
        }

        this.fields = Set.copyOf(allowed);
    }

    public FinalizedResult finalizeResult(ExecutionContext context,
            ExecutionOutcome outcome,
            Result result) {
        if (outcome.getStatus() == ExecutionOutcome.Status.FAILED) {
            return new FinalizedResult(outcome, List.of());
        }

        try {
            validator.validate(result);
            List<RecommendedItem> items = new ArrayList<>();
            for (Document doc : result.getDocumentList()) {
                if (items.size() >= context.getLimit()) {
                    break;
                }

                Map<String, Object> selected = new LinkedHashMap<>();
                doc.getFields().forEach((key, value) -> {
                    if (fields.contains(key)) {
                        selected.put(key, value);
                    }
                });
                if (context.isDebugEnabled()) {
                    Map<String, Object> diagnostic = new LinkedHashMap<>();
                    for (String key : List.of("recall_sources", "recall_scores", "ranking_debug")) {
                        Object value = doc.getFields().get(key);
                        if (value != null) {
                            diagnostic.put(key.equals("ranking_debug") ? "ranking" : key, value);
                        }
                    }
                    if (!diagnostic.isEmpty()) {
                        selected.put("debug", diagnostic);
                    }
                }
                items.add(new RecommendedItem(doc.getId(), doc.getScore(), selected));
            }

            return new FinalizedResult(outcome, items);
        } catch (RuntimeException e) {
            logger.warn("OUTPUT_VALIDATION trace_id={} reason={}",
                    context.getMetadata().getTraceId(),
                    e.getMessage());

            return new FinalizedResult(ExecutionOutcome.failed(ApiCode.EXECUTION_FAILED,
                    "output validation failed"), List.of());
        }
    }
}
