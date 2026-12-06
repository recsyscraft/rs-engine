package org.recsyscraft.recommender.application;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class DebugDisabledIntegrationTest {

    @Autowired MockMvc mvc;

    @Test
    void reloadEndpointIsAbsentByDefault() throws Exception {
        mvc.perform(
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
                                "/development/config/reload"))
                .andExpect(status().isNotFound());
    }

    @Test
    void serverDisabledDebugReturns403AndOrdinarySuccessHidesDiagnostics() throws Exception {
        mvc.perform(get("/recommend").param("debug", "true"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("DEBUG_DISABLED"));
        mvc.perform(get("/recommend"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.debug").doesNotExist());
    }
}
