package org.recsyscraft.recommender.renderers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;
import org.recsyscraft.recommender.contracts.ApiCode;
import org.recsyscraft.recommender.contracts.ApiResponse;
import org.recsyscraft.recommender.engine.DefaultOutputValidator;
import org.recsyscraft.recommender.engine.Execution;
import org.recsyscraft.recommender.engine.ExecutionContext;
import org.recsyscraft.recommender.engine.ExecutionOutcome;
import org.recsyscraft.recommender.engine.FinalizedResult;
import org.recsyscraft.recommender.engine.Request;
import org.recsyscraft.recommender.engine.ResponseFinalizer;
import org.recsyscraft.recommender.engine.Result;
import org.recsyscraft.recommender.engine.TestPlans;
import org.recsyscraft.recommender.model.Document;

import java.util.List;
import java.util.Map;

class RendererTest {

    private ExecutionContext context() {
        return new ExecutionContext(
                new Request(), new Execution(TestPlans.plan("test", new JsonRenderer())));
    }

    @Test
    void dtoPreservesEncodingTypesAndOnlyWhitelistedFields() throws Exception {
        ExecutionContext ctx = context();
        Document doc = new Document("id\"");
        doc.setScore(.9);
        doc.setField("title", "中文\"\n");
        doc.setField("genres", List.of("a", "b"));
        doc.setField("year", 5000000000L);
        doc.setField("private_feature", "hidden");
        Result result = new Result();
        result.appendDoc(doc);
        result.setTotalHits(99);

        FinalizedResult finalized =
                new ResponseFinalizer(new DefaultOutputValidator(), "title,genres,year")
                        .finalizeResult(ctx, ExecutionOutcome.success(), result);
        ApiResponse response = new JsonRenderer().render(ctx, finalized);
        var json = new ObjectMapper().readTree(new ObjectMapper().writeValueAsBytes(response));
        assertEquals("id\"", json.at("/data/items/0/id").asText());
        assertEquals("中文\"\n", json.at("/data/items/0/title").asText());
        assertEquals(5000000000L, json.at("/data/items/0/year").asLong());
        assertTrue(json.at("/data/items/0/genres").isArray());
        assertTrue(json.at("/data/items/0/private_feature").isMissingNode());
        assertEquals(1, json.at("/data/total").asInt());
        assertTrue(json.at("/debug").isMissingNode());
    }

    @Test
    void diagnosticFieldsAreControlledAndProfileIsTopLevel() throws Exception {
        for (boolean enabled : List.of(false, true)) {
            ExecutionContext ctx = org.mockito.Mockito.spy(context());
            org.mockito.Mockito.doReturn(enabled).when(ctx).isDebugEnabled();
            ctx.setRecallProfile(Map.of("rated_count", 12));
            Document doc = new Document("m1");
            doc.setScore(.5);
            doc.setField("recall_sources", List.of("popular", "vector"));
            doc.setField("recall_scores", Map.of("popular", .8, "vector", .4));
            doc.setField(
                    "ranking_debug",
                    Map.of("model", "popularity_fallback", "prediction", .5, "fallback", true));
            Result result = new Result();
            result.appendDoc(doc);
            ApiResponse response =
                    new JsonRenderer()
                            .render(
                                    ctx,
                                    new ResponseFinalizer(new DefaultOutputValidator(), "title")
                                            .finalizeResult(
                                                    ctx, ExecutionOutcome.success(), result));
            var json = new ObjectMapper().valueToTree(response);
            assertEquals(enabled, json.has("user_profile"));
            assertEquals(enabled, json.at("/data/items/0").has("debug"));
            if (enabled) {
                assertEquals(12, json.at("/user_profile/rated_count").asInt());
                assertEquals(2, json.at("/data/items/0/debug/recall_sources").size());
                assertTrue(json.at("/data/items/0/debug/ranking/fallback").asBoolean());
                assertTrue(json.at("/data/items/0/debug/ranking/features").isMissingNode());
            }
        }
    }

    @Test
    void successfulEmptyListAndErrorsHaveDistinctShapes() {
        ExecutionContext ctx = context();
        ApiResponse success =
                new JsonRenderer()
                        .render(ctx, new FinalizedResult(ExecutionOutcome.success(), List.of()));
        assertEquals(0, success.getData().getTotal());
        ApiResponse failure =
                new JsonRenderer()
                        .render(
                                ctx,
                                new FinalizedResult(
                                        ExecutionOutcome.failed(ApiCode.EXECUTION_FAILED, "failed"),
                                        List.of()));
        assertEquals(ApiCode.EXECUTION_FAILED, failure.getCode());
        assertNull(failure.getData());
        assertNull(failure.getMeta());
        assertNotNull(failure.getTraceId());
    }
}
