package org.recsyscraft.recommender.online;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.fail;

import org.junit.jupiter.api.Test;
import org.recsyscraft.recommender.engine.Execution;
import org.recsyscraft.recommender.engine.ExecutionContext;
import org.recsyscraft.recommender.engine.Processor;
import org.recsyscraft.recommender.engine.Request;
import org.recsyscraft.recommender.engine.Result;
import org.recsyscraft.recommender.engine.TestPlans;
import org.recsyscraft.recommender.model.Document;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

class SnippetAssemblyTest {

    static Processor recall(List<Document> docs) {
        return new Processor() {

            public String getName() {
                return "recall";
            }

            public int process(ExecutionContext context, Result result) {
                docs.forEach(result::appendDoc);
                result.setTotalHits(docs.size());

                return 0;
            }
        };
    }

    static ExecutionContext context(List<Processor> processors) {
        return new ExecutionContext(new Request(), new Execution(TestPlans.plan(processors)));
    }

    static Document doc(String id, double score) {
        Document doc = new Document(id);
        doc.setScore(score);
        doc.setField("title", "feature-title");
        doc.setField("genres", List.of("Drama"));

        return doc;
    }

    @Test
    void snippetOverwritesDisplayFieldsAndKeepsOrderAndScore() {
        SnippetClient client =
                (ids, trace, deadline) ->
                        Map.of(
                                "m_1",
                                Map.of(
                                        "title",
                                        "Toy Story",
                                        "year",
                                        1995,
                                        "genres",
                                        List.of("Animation"),
                                        "tmdb_id",
                                        862,
                                        "imdb_id",
                                        "tt0114709"),
                                "m_2",
                                Map.of("title", "Jumanji", "tmdb_id", 8844));
        var ctx =
                context(
                        List.of(
                                new SnippetProcessor(client),
                                recall(List.of(doc("m_1", 0.9), doc("m_2", 0.4)))));
        Result result = new Result();
        assertEquals(0, ctx.getExecution().execute(ctx, result));

        assertEquals(
                List.of("m_1", "m_2"),
                result.getDocumentList().stream()
                        .map(Document::getId)
                        .collect(java.util.stream.Collectors.toList()));
        assertEquals(0.9, result.getDocumentList().get(0).getScore());
        assertEquals(0.4, result.getDocumentList().get(1).getScore());

        Document first = result.getDocumentList().get(0);
        assertEquals("Toy Story", first.getFieldAsString("title"));
        assertEquals(1995, first.getFieldAsInt("year"));
        assertEquals(862, first.getFieldAsInt("tmdb_id"));
        assertEquals("tt0114709", first.getFieldAsString("imdb_id"));
        assertEquals(List.of("Animation"), first.getFields().get("genres"));

        Document second = result.getDocumentList().get(1);
        assertEquals("Jumanji", second.getFieldAsString("title"));
        assertEquals(8844, second.getFieldAsInt("tmdb_id"));
        // No snippet field -> the pipeline's own value survives.
        assertEquals(List.of("Drama"), second.getFields().get("genres"));
    }

    @Test
    void missingSnippetKeepsCandidatesAndPipelineFields() {
        SnippetClient client = (ids, trace, deadline) -> Map.of();
        var ctx = context(List.of(new SnippetProcessor(client), recall(List.of(doc("m_1", 0.5)))));
        Result result = new Result();
        assertEquals(0, ctx.getExecution().execute(ctx, result));

        assertEquals(1, result.getHits());
        assertEquals("feature-title", result.getDocumentList().get(0).getFieldAsString("title"));
        assertFalse(result.getDocumentList().get(0).hasField("tmdb_id"));
    }

    @Test
    void snippetServiceFailureNeverFailsTheRequest() {
        SnippetClient client =
                (ids, trace, deadline) -> {
                    throw new IllegalStateException("redis down");
                };
        var ctx =
                context(
                        List.of(
                                new SnippetProcessor(client),
                                recall(List.of(doc("m_1", 0.5), doc("m_2", 0.3)))));
        Result result = new Result();
        assertEquals(0, ctx.getExecution().execute(ctx, result));

        assertEquals(2, result.getHits());
        assertEquals(0.5, result.getDocumentList().get(0).getScore());
    }

    @Test
    void reservedAndNullSnippetFieldsAreIgnored() throws Exception {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("id", "hijacked");
        payload.put("score", 9.9);
        payload.put("tmdb_id", 11);
        payload.put("imdb_id", null);
        SnippetClient client = (ids, trace, deadline) -> Map.of("m_1", payload);
        var ctx = context(List.of(new SnippetProcessor(client), recall(List.of(doc("m_1", 0.5)))));
        Result result = new Result();
        assertEquals(0, ctx.getExecution().execute(ctx, result));

        Document delivered = result.getDocumentList().get(0);
        assertEquals("m_1", delivered.getId());
        assertEquals(0.5, delivered.getScore());
        assertEquals(11, delivered.getFieldAsInt("tmdb_id"));
        assertFalse(delivered.hasField("imdb_id"));
    }

    @Test
    void downstreamFailureSkipsSnippetFetch() {
        SnippetClient client =
                (ids, trace, deadline) -> {
                    fail("snippet client must not be called when the chain fails");

                    return Map.of();
                };
        Processor failure =
                new Processor() {

                    public String getName() {
                        return "fail";
                    }

                    public int process(ExecutionContext c, Result r) {
                        return -9;
                    }
                };
        var ctx = context(List.of(new SnippetProcessor(client), failure));
        assertEquals(-9, ctx.getExecution().execute(ctx, new Result()));
    }
}
