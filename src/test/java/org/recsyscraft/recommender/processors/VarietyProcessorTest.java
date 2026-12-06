package org.recsyscraft.recommender.processors;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.recsyscraft.recommender.engine.Execution;
import org.recsyscraft.recommender.engine.ExecutionContext;
import org.recsyscraft.recommender.engine.Processor;
import org.recsyscraft.recommender.engine.Request;
import org.recsyscraft.recommender.engine.Result;
import org.recsyscraft.recommender.engine.TestPlans;
import org.recsyscraft.recommender.model.Document;
import org.recsyscraft.recommender.model.UserProfile;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

class VarietyProcessorTest {

    private final VarietyProcessor processor = new VarietyProcessor();

    private Document doc(String id, double score, String category) {
        Document doc = new Document(id);
        doc.setScore(score);
        doc.setField("main_category", category);

        return doc;
    }

    private ExecutionContext context(Request request) {
        return new ExecutionContext(
                request, new Execution(TestPlans.plan(Collections.singletonList(processor))));
    }

    private int process(ExecutionContext context, Result result) {
        return context.getExecution().execute(context, result);
    }

    private Result result(Document... docs) {
        Result result = new Result();
        result.setDocList(Arrays.asList(docs));

        return result;
    }

    private List<String> ids(Result result) {
        return result.getDocumentList().stream().map(Document::getId).collect(Collectors.toList());
    }

    private Request request(String... pairs) {
        Request request = new Request();
        for (int i = 0; i < pairs.length; i += 2) {
            request.set(pairs[i], pairs[i + 1]);
        }

        return request;
    }

    @Test
    void categoryPenaltyChangesRankingAndProducesAdjustedScores() {
        Result result = result(doc("a", 1, "x"), doc("b", .95, "x"), doc("c", .7, "y"));
        assertEquals(0, process(context(request("diversity_category_penalty", "0.5")), result));
        assertEquals(Arrays.asList("a", "c", "b"), ids(result));
        assertEquals(
                .475, result.getDocumentList().get(2).getFieldAsDouble("diversity_score"), 1e-12);
    }

    @Test
    void slidingWindowRemovesExpiredCategoryPenalty() {
        Result result =
                result(doc("a", 1, "x"), doc("b", .95, "x"), doc("c", .7, "y"), doc("d", .6, "z"));
        process(
                context(
                        request(
                                "diversity_category_penalty",
                                "0.5",
                                "diversity_sliding_window",
                                "1")),
                result);
        assertEquals(Arrays.asList("a", "c", "b", "d"), ids(result));
        assertEquals(
                .95, result.getDocumentList().get(2).getFieldAsDouble("diversity_score"), 1e-12);
    }

    @Test
    void limitStopsRerankingAndPreservesRemainingCandidates() {
        Result result =
                result(doc("a", 1, "x"), doc("b", .95, "x"), doc("c", .7, "y"), doc("d", .6, "z"));
        process(
                context(request("diversity_category_penalty", "0.5", "diversity_doc_limit", "2")),
                result);
        assertEquals(Arrays.asList("a", "c", "b", "d"), ids(result));
        assertEquals(
                .95, result.getDocumentList().get(2).getFieldAsDouble("diversity_score"), 1e-12);
    }

    @Test
    void disabledDiversityLeavesDownstreamResultsUntouched() {
        Result result = result(doc("a", 1, "x"), doc("b", .95, "x"), doc("c", .7, "y"));
        process(context(request("phase3.diversity", "false")), result);
        assertEquals(Arrays.asList("a", "b", "c"), ids(result));
        assertFalse(result.getDocumentList().get(0).hasField("diversity_score"));
    }

    @Test
    void newUserCanSkipDiversity() {
        Result result = result(doc("a", 1, "x"), doc("b", .95, "x"));
        ExecutionContext ctx = context(request("enable_newuser_diversity", "false"));
        UserProfile profile = new UserProfile();
        profile.setNewUser(true);
        ctx.setProperty(UserProfile.class.getName(), profile);
        process(ctx, result);
        assertFalse(result.getDocumentList().get(0).hasField("diversity_score"));
    }

    @Test
    void videoAndArticleListsAreRankedSeparately() {
        Document video = doc("v", 1, "x");
        video.setField("type", "video");
        Result result = result(video, doc("a", .9, "x"));
        process(context(request("need_video_diversity", "false")), result);
        assertEquals(Arrays.asList("a", "v"), ids(result));
    }

    @Test
    void mediaGuaranteeDoesNotDuplicateSingleCandidate() {
        Document single = doc("a", 1, "x");
        single.setField("media_level", 10);
        Result result = result(single);
        process(context(request("diversity_media_count", "2")), result);
        assertEquals(Collections.singletonList("a"), ids(result));
        assertEquals(1, single.getFieldAsDouble("diversity_score"), 1e-12);
    }

    @Test
    void mediaGuaranteeMovesEligibleContentToFront() {
        Document media = doc("m", .5, "y");
        media.setField("media_level", 10);
        Result result = result(doc("a", 1, "x"), media, doc("b", .4, "z"));
        process(context(request("diversity_media_count", "1")), result);
        assertEquals(Arrays.asList("m", "a", "b"), ids(result));
    }

    @Test
    void categoryAndKeywordWithSameTextDoNotSharePenalty() {
        Document first = doc("a", 1, "shared"), second = doc("b", .9, "different");
        second.setWeightedField("vkeywords_v2", Map.of("shared", 1.0));
        Result result = result(first, second, doc("c", .6, "third"));
        process(context(request("diversity_category_penalty", "0.5")), result);
        assertEquals(Arrays.asList("a", "b", "c"), ids(result));
    }

    @Test
    void malformedCustomPenaltyDoesNotCrashRequest() {
        Result result = result(doc("a", 1, "x"), doc("b", .9, "y"));
        assertDoesNotThrow(
                () -> process(context(request("other_punish_keys", "field=:0.5:key")), result));
        assertEquals(2, result.getHits());
    }

    @Test
    void downstreamFailureIsReturnedWithoutReranking() {
        Processor failing =
                new Processor() {

                    public String getName() {
                        return "fail";
                    }

                    public int process(ExecutionContext ctx, Result result) {
                        return -19;
                    }
                };
        ExecutionContext ctx =
                new ExecutionContext(
                        new Request(),
                        new Execution(TestPlans.plan(Arrays.asList(processor, failing))));
        Result result = result(doc("a", 1, "x"));
        assertEquals(-19, process(ctx, result));
        assertFalse(result.getDocumentList().get(0).hasField("diversity_score"));
    }

    @Test
    void concurrentRequestsDoNotOverwritePersonalizedPenalty() throws Exception {
        CountDownLatch paused = new CountDownLatch(1), resume = new CountDownLatch(1);
        Document first =
                new Document("a") {

                    @Override
                    public String getFieldAsString(String name) {
                        paused.countDown();
                        try {
                            if (!resume.await(5, TimeUnit.SECONDS)) {
                                throw new AssertionError("request timed out");
                            }

                        } catch (InterruptedException ex) {
                            Thread.currentThread().interrupt();
                            throw new AssertionError(ex);
                        }

                        return super.getFieldAsString(name);
                    }
                };
        first.setScore(1);
        first.setField("main_category", "x");
        Result personalized = result(first, doc("b", .95, "x"), doc("c", .7, "y"));
        ExecutionContext ctx =
                context(request("diversity_cat_up_top_thres", "1", "diversity_cat_penalty", "0.1"));
        UserProfile profile = new UserProfile();
        profile.getCategoryWeights().put("x", 1.0);
        ctx.setProperty(UserProfile.class.getName(), profile);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<Integer> task = executor.submit(() -> process(ctx, personalized));
            assertTrue(paused.await(5, TimeUnit.SECONDS));
            process(context(new Request()), result(doc("other", 1, "other")));
            resume.countDown();
            assertEquals(0, task.get(5, TimeUnit.SECONDS));
            assertEquals(Arrays.asList("a", "c", "b"), ids(personalized));
        } finally {
            resume.countDown();
            executor.shutdownNow();
        }
    }
}
