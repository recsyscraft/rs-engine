package org.recsyscraft.recommender.application;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.recsyscraft.recommender.engine.ProcessorFactory;
import org.recsyscraft.recommender.processors.VarietyProcessor;
import org.recsyscraft.recommender.traffic.TrafficSplitter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = {"rsengine.debug-enabled=true", "rsengine.input-fields=user_age_days"})
@AutoConfigureMockMvc
class RsEngineIntegrationTest {

    @Autowired MockMvc mvc;

    @Autowired TrafficSplitter traffic;

    @Autowired org.recsyscraft.recommender.configuration.ConfigLoader configurations;

    @Autowired ProcessorFactory processors;

    @Autowired VarietyProcessor variety;

    @Test
    void springManagedInstancesAndNormalProtocol() throws Exception {
        assertTrue(configurations.isReady());
        assertSame(variety, processors.getProcessor("variety_processor"));
        assertSame(
                variety,
                configurations.current().chain("default").getNodes().get(0).getProcessor());
        mvc.perform(get("/recommend").param("uid", "user").header("X-Trace-Id", "trace-123"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.code").value("OK"))
                .andExpect(jsonPath("$.data.items").isArray())
                .andExpect(jsonPath("$.data.total").value(0))
                .andExpect(jsonPath("$.meta.trace_id").value("trace-123"))
                .andExpect(header().string("X-Trace-Id", "trace-123"))
                .andExpect(jsonPath("$.meta.request_id").isNotEmpty())
                .andExpect(jsonPath("$.debug").doesNotExist())
                .andExpect(jsonPath("$.meta.config_versions.chain").isNotEmpty());
    }

    @Test
    void forcedTrafficUsesActualMembershipTypedParametersAndSelectedPlan() throws Exception {
        mvc.perform(
                        get("/recommend")
                                .param("uid", "user")
                                .param("debug", "true")
                                .param("exp", "algo_deep,ui_new")
                                .param("user_age_days", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.meta.chain").value("experimental"))
                .andExpect(jsonPath("$.meta.forced").value(true))
                .andExpect(jsonPath("$.meta.experiment_ids[0]").value("algo_deep"))
                .andExpect(jsonPath("$.meta.experiment_ids[1]").value("ui_new"))
                .andExpect(jsonPath("$.debug.parameters.recall_count").value(300))
                .andExpect(jsonPath("$.debug.parameters.onboarding").value(true))
                .andExpect(jsonPath("$.debug.parameter_sources.algo_type.type").value("EXPERIMENT"))
                .andExpect(
                        jsonPath("$.debug.parameter_sources.launcher_version.type")
                                .value("LAUNCH_LAYER"))
                .andExpect(jsonPath("$.debug.assignments[0].bucket").isEmpty())
                .andExpect(jsonPath("$.debug.execution_events[0].name").value("default_processor"));
    }

    @Test
    void debugOverrideDoesNotRewriteEffectiveSource() throws Exception {
        mvc.perform(
                        get("/recommend")
                                .param("uid", "u")
                                .param("debug", "true")
                                .param("exp", "algo_deep")
                                .param("chain", "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.meta.chain").value("default"))
                .andExpect(jsonPath("$.debug.parameters.chain").value("experimental"))
                .andExpect(jsonPath("$.debug.parameter_sources.chain.type").value("EXPERIMENT"))
                .andExpect(jsonPath("$.debug.execution_overrides.chain").value("default"));
    }

    @Test
    void formPostAndAnonymousBaselineWork() throws Exception {
        mvc.perform(
                        post("/recommend")
                                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                                .param("debug", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.meta.experiment_ids").isEmpty())
                .andExpect(
                        jsonPath("$.debug.parameter_sources.algo_type.type").value("LAUNCH_LAYER"));
    }

    @Test
    void sameUserCanChooseIndependentScene() throws Exception {
        mvc.perform(
                        get("/recommend")
                                .param("uid", "user")
                                .param("scene", "related")
                                .param("debug", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.meta.scene").value("related"))
                .andExpect(jsonPath("$.meta.chain").value("related"))
                .andExpect(jsonPath("$.debug.parameters.related_mode").value(true));
    }

    @Test
    void sceneAndForcedErrorsHaveExplicitHttpCodes() throws Exception {
        mvc.perform(get("/recommend").param("scene", "missing"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("UNKNOWN_SCENE"))
                .andExpect(jsonPath("$.trace_id").isNotEmpty())
                .andExpect(jsonPath("$.request_id").isNotEmpty())
                .andExpect(jsonPath("$.data").doesNotExist());
        mvc.perform(get("/recommend").param("debug", "true").param("exp", "missing"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("UNKNOWN_EXPERIMENT"));
        mvc.perform(get("/recommend").param("debug", "true").param("exp", "algo_base,algo_deep"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_FORCED_EXPERIMENTS"));
    }

    @Test
    void limitDefaultsAndSceneMaximumAreEnforced() throws Exception {
        mvc.perform(get("/recommend").param("scene", "related").param("limit", "51"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        mvc.perform(get("/recommend").param("limit", "0")).andExpect(status().isBadRequest());
    }

    @Test
    void unknownFieldsAndRepeatedParametersAreRejected() throws Exception {
        mvc.perform(get("/recommend").param("uid", "a", "b"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        mvc.perform(get("/recommend").param("user_id", "alias")).andExpect(status().isBadRequest());
        mvc.perform(
                        post("/recommend?uid=a")
                                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                                .param("uid", "b"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void unsupportedBodiesAndBadTraceHeadersRemainCorrelated() throws Exception {
        mvc.perform(post("/recommend").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"))
                .andExpect(jsonPath("$.trace_id").isNotEmpty());
        mvc.perform(get("/recommend").header("X-Trace-Id", "bad trace"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        mvc.perform(get("/recommend").header("X-Trace-Id", "one", "two"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void overridesRequireDebugAndUnknownOverrideIs400() throws Exception {
        mvc.perform(get("/recommend").param("chain", "default"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("DEBUG_DISABLED"));
        mvc.perform(get("/recommend").param("debug", "true").param("renderer", "missing"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("UNKNOWN_OVERRIDE"));
    }

    @Test
    void versionAndHealthAreIndependentOfRecommendationInputs() throws Exception {
        mvc.perform(get("/version").param("scene", "missing"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.service").value("rs-engine"));
        mvc.perform(get("/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY"));
        assertNull(configurations.current().chain("version"));
    }

    @Test
    void methodAndAcceptErrorsKeepTheirHttpMeaning() throws Exception {
        mvc.perform(put("/recommend"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));
        mvc.perform(get("/recommend").accept(MediaType.TEXT_PLAIN))
                .andExpect(status().isNotAcceptable())
                .andExpect(jsonPath("$.code").value("NOT_ACCEPTABLE"));
    }
}
