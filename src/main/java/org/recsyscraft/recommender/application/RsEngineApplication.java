package org.recsyscraft.recommender.application;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Spring Boot entry point for RS Engine.
 *
 * <p>Spring Boot's embedded Tomcat receives HTTP requests; RsEngineController adapts parameters
 * and
 * RecommendationService coordinates allocation and execution.
 */
@SpringBootApplication(scanBasePackages = "org.recsyscraft.recommender")
public class RsEngineApplication {

    public static void main(String[] args) {
        SpringApplication.run(RsEngineApplication.class, args);
    }
}
