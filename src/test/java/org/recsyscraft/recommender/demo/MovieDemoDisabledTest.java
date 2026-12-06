package org.recsyscraft.recommender.demo;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

@SpringBootTest(classes = org.recsyscraft.recommender.application.RsEngineApplication.class)
class MovieDemoDisabledTest {

    @Autowired ApplicationContext context;

    @Test
    void movieComponentsOnlyExistInDemoProfile() {
        assertTrue(context.getBeansOfType(MovieDataset.class).isEmpty());
        assertTrue(context.getBeansOfType(MovieRecallProcessor.class).isEmpty());
        assertTrue(context.getBeansOfType(MovieRankProcessor.class).isEmpty());
        assertTrue(context.getBeansOfType(MovieDemoRenderer.class).isEmpty());
    }
}
