package org.recsyscraft.recommender.application;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.recsyscraft.recommender.contracts.ApiResponse;
import org.recsyscraft.recommender.engine.ExecutionContext;
import org.recsyscraft.recommender.engine.FinalizedResult;
import org.recsyscraft.recommender.engine.NanoClock;
import org.recsyscraft.recommender.engine.Processor;
import org.recsyscraft.recommender.engine.ProcessorFactory;
import org.recsyscraft.recommender.engine.RenderFactory;
import org.recsyscraft.recommender.engine.Renderer;
import org.recsyscraft.recommender.engine.Result;
import org.recsyscraft.recommender.model.Document;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.atomic.AtomicLong;

@SpringBootTest(
        classes = {RsEngineApplication.class, ExecutionHttpIntegrationTest.Fixtures.class},
        properties = "rsengine.debug-enabled=true")
@AutoConfigureMockMvc
class ExecutionHttpIntegrationTest {

    @Autowired MockMvc mvc;

    @Autowired ProcessorFactory processors;

    @Autowired RenderFactory renderers;

    @Autowired RecommendationService service;

    @TempDir Path directory;

    @TestConfiguration(proxyBeanMethods = false)
    static class Fixtures {

        @Bean
        AtomicLong controlledTime() {
            return new AtomicLong();
        }

        @Bean
        @Primary
        NanoClock controlledClock(AtomicLong controlledTime) {
            return controlledTime::get;
        }

        @Bean
        Processor httpProbe(AtomicLong controlledTime) {
            return new Processor() {

                public String getName() {
                    return "http_probe";
                }

                public void validateConfig(java.util.Map<String, Object> config) {
                    if (!config.keySet().equals(java.util.Set.of("mode"))
                            || !(config.get("mode") instanceof String)) {
                        throw new IllegalArgumentException("Invalid probe config");
                    }
                }

                public int process(ExecutionContext ctx, Result result) {
                    String mode = (String) ctx.getNodeConfig().get("mode");
                    Document first = new Document("one");
                    first.setScore(.5);
                    first.setField("title", "中文标题");
                    first.setField("private_feature", "secret");
                    result.appendDoc(first);
                    result.appendDoc(new Document("two"));
                    switch (mode) {
                        case "exception":
                            throw new IllegalStateException("private stack detail");
                        case "error":
                            return -7;
                        case "invalid":
                            first.setScore(Double.NaN);

                            return 0;
                        case "budget":
                            controlledTime.addAndGet(3_000_000);

                            return 0;
                        case "degraded":
                            result.markDegraded("test fallback");

                            return 0;
                        default:
                            return 0;
                    }
                }
            };
        }

        @Bean
        Renderer brokenRenderer() {
            return new Renderer() {

                public String getName() {
                    return "broken_renderer";
                }

                public ApiResponse render(ExecutionContext context, FinalizedResult result) {
                    throw new IllegalStateException("private rendering detail");
                }
            };
        }
    }

    private void plan(String mode) throws Exception {
        Files.writeString(
                directory.resolve("probe.json"),
                "{\"schema_version\":1,\"name\":\"probe\",\"renderer\":\"json_renderer\",\"processors\":[{\"name\":\"http_probe\",\"config\":{\"mode\":\""
                        + mode
                        + "\",\"timeout_ms\":2}}]}");
        for (String name : java.util.List.of("default", "experimental", "related")) {
            Files.copy(
                    Path.of("src/main/resources/chains/" + name + ".json"),
                    directory.resolve(name + ".json"),
                    StandardCopyOption.REPLACE_EXISTING);
        }

        org.recsyscraft.recommender.configuration.ConfigLoader loader =
                new org.recsyscraft.recommender.configuration.ConfigLoader(
                        processors, renderers, "classpath:", directory.toString());
        loader.reload();
        org.springframework.test.util.ReflectionTestUtils.setField(
                service, "configurations", loader);
    }

    @Test
    void normalItemsAreLimitedAndOnlyWhitelistedFieldsReachHttp() throws Exception {
        plan("success");
        mvc.perform(
                        get("/recommend")
                                .param("debug", "true")
                                .param("chain", "probe")
                                .param("limit", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value("one"))
                .andExpect(jsonPath("$.data.items[0].title").value("中文标题"))
                .andExpect(jsonPath("$.data.items[0].private_feature").doesNotExist());
    }

    @Test
    void processorErrorsExceptionsAndBadOutputAre500AndNeverReturnPartialCandidates()
            throws Exception {
        for (String mode : java.util.List.of("exception", "error", "invalid")) {
            plan(mode);
            mvc.perform(
                            get("/recommend")
                                    .param("debug", "true")
                                    .param("chain", "probe")
                                    .header("X-Trace-Id", "failure-trace"))
                    .andExpect(status().isInternalServerError())
                    .andExpect(jsonPath("$.code").value("EXECUTION_FAILED"))
                    .andExpect(jsonPath("$.data").doesNotExist())
                    .andExpect(jsonPath("$.trace_id").value("failure-trace"));
        }
    }

    @Test
    void nodeBudgetExhaustionIs504WithCorrelatedError() throws Exception {
        plan("budget");
        mvc.perform(get("/recommend").param("debug", "true").param("chain", "probe"))
                .andExpect(status().isGatewayTimeout())
                .andExpect(jsonPath("$.code").value("DEADLINE_EXCEEDED"))
                .andExpect(jsonPath("$.trace_id").isNotEmpty())
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    @Test
    void declaredDegradationIs200AndRenderingFailureIs500() throws Exception {
        plan("degraded");
        mvc.perform(get("/recommend").param("debug", "true").param("chain", "probe"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.meta.status").value("DEGRADED"))
                .andExpect(jsonPath("$.meta.degradation_reason").value("test fallback"));
        mvc.perform(
                        get("/recommend")
                                .param("debug", "true")
                                .param("chain", "probe")
                                .param("renderer", "broken_renderer"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("RENDER_FAILED"))
                .andExpect(jsonPath("$.data").doesNotExist());
    }
}
