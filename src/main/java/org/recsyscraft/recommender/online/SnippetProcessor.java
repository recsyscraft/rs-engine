package org.recsyscraft.recommender.online;

import org.recsyscraft.recommender.engine.ExecutionContext;
import org.recsyscraft.recommender.engine.Processor;
import org.recsyscraft.recommender.engine.Result;
import org.recsyscraft.recommender.model.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Assembles the final delivery payload: the chain only decides <em>which</em> movies and in which
 * order, this node fills in <em>what to show</em> for each of them.
 *
 * <p>Runs last on unwind (it is the outermost chain node), after ranking and re-ranking have fixed
 * the list. Snippet values overwrite the pipeline's own display fields, so a new response field is
 * a snippet-data change - no redeploy of the ranking path, no new feature in Redis/ES/Milvus.
 *
 * <p>A missing snippet or an unavailable Redis degrades the presentation only: it never drops a
 * candidate, never changes a score, and never fails the request.
 */
@Component
@Profile("online")
public class SnippetProcessor extends Processor {

    private static final Logger logger = LoggerFactory.getLogger(SnippetProcessor.class);

    /**
     * Reserved by {@link org.recsyscraft.recommender.contracts.RecommendedItem}.
     */
    private static final List<String> RESERVED = List.of("id", "score");

    private final SnippetClient client;

    public SnippetProcessor(SnippetClient client) {
        this.client = client;
    }

    public String getName() {
        return "snippet_assembly";
    }

    public int process(ExecutionContext context, Result result) {
        int code = callNextProcessor(context, result);
        if (code != 0 || result.getHits() == 0) {
            return code;
        }

        List<String> ids = new ArrayList<>();
        for (Document doc : result.getDocumentList()) {
            ids.add(doc.getId());
        }

        Map<String, Map<String, Object>> snippets;
        try {
            snippets = client.fetch(ids, context.getMetadata().getTraceId(), context.getDeadline());
        } catch (RuntimeException ex) {
            logger.warn("SNIPPET_FALLBACK trace_id={} reason={}",
                    context.getMetadata().getTraceId(),
                    ex.getMessage());

            return 0;
        }

        int missing = 0;
        for (Document doc : result.getDocumentList()) {
            context.getDeadline().check();
            Map<String, Object> snippet = snippets.get(doc.getId());
            if (snippet == null) {
                missing++;
                continue;
            }

            for (Map.Entry<String, Object> field : snippet.entrySet()) {
                String name = field.getKey();
                if (RESERVED.contains(name) || field.getValue() == null) {
                    continue;
                }

                doc.setField(name, field.getValue());
            }
        }

        if (missing > 0) {
            logger.debug("SNIPPET_PARTIAL trace_id={} missing={}/{}",
                    context.getMetadata().getTraceId(),
                    missing,
                    ids.size());
        }

        return 0;
    }
}
