package org.recsyscraft.recommender.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.recsyscraft.recommender.configuration.ConfigLoader;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = "rsengine.reload-enabled=true")
@AutoConfigureMockMvc
class ConfigReloadIntegrationTest {

    @Autowired MockMvc mvc;

    @Autowired ConfigLoader loader;

    @Test
    void explicitReloadPublishesAndRecommendationReportsTheCapturedVersion() throws Exception {
        String previous = loader.current().version().get("release_version");
        mvc.perform(post("/development/config/reload"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED"));
        assertNotEquals(previous, loader.current().version().get("release_version"));
        mvc.perform(get("/recommend"))
                .andExpect(status().isOk())
                .andExpect(
                        jsonPath("$.meta.config_versions.content_version")
                                .value(loader.current().version().get("content_version")))
                .andExpect(
                        jsonPath("$.meta.config_versions.release_version")
                                .value(loader.current().version().get("release_version")));
    }

    @Test
    void rejectedReloadControllerKeepsOldVersion() throws Exception {
        ConfigLoader broken = org.mockito.Mockito.mock(ConfigLoader.class);
        org.mockito.Mockito.when(broken.current()).thenReturn(loader.current());
        org.mockito.Mockito.when(broken.reload())
                .thenThrow(new IllegalArgumentException("bad config"));
        org.springframework.http.ResponseEntity<java.util.Map<String, Object>> response =
                new ConfigReloadController(broken).reload();
        assertEquals(400, response.getStatusCodeValue());
        assertEquals("REJECTED", response.getBody().get("status"));
        assertEquals(loader.current().version(), response.getBody().get("config"));
    }
}
