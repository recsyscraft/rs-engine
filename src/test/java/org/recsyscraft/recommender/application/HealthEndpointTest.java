package org.recsyscraft.recommender.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import org.junit.jupiter.api.Test;

class HealthEndpointTest {

    @Test
    void unhealthyServiceReturns503WithoutExecutingRecommendation() {
        RecommendationService service = mock(RecommendationService.class);
        RsEngineController controller = new RsEngineController(service);
        assertEquals(503, controller.health().getStatusCodeValue());
        assertEquals("NOT_READY", controller.health().getBody().get("status"));
        assertEquals("rs-engine", controller.version().get("service"));
        verify(service, times(2)).isReady();
        verifyNoMoreInteractions(service);
    }
}
