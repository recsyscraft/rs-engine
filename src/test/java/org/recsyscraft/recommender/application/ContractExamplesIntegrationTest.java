package org.recsyscraft.recommender.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;
import org.recsyscraft.recommender.engine.Request;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/** The complete documented configuration now boots through the real application wiring. */
@SpringBootTest(
        properties = {
            "rsengine.chain.config-path=file:docs/contracts/v1/examples/chains",
            "rsengine.scenes.config-path=file:docs/contracts/v1/examples"
        })
class ContractExamplesIntegrationTest {

    @Autowired RecommendationService service;

    @Test
    void documentedScenesExperimentsAndNodePlansRunTogether() throws Exception {
        Request request = new Request();
        request.set("uid", "example-user");
        org.recsyscraft.recommender.contracts.ApiResponse response = service.recommend(request);
        assertEquals(org.recsyscraft.recommender.contracts.ApiCode.OK, response.getCode());
        assertEquals("demo", response.getMeta().get("scene"));
        assertNotNull(response.getData());
        assertNull(response.getDebug());
    }
}
