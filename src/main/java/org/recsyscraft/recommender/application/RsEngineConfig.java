package org.recsyscraft.recommender.application;

import org.recsyscraft.recommender.configuration.ConfigLoader;
import org.recsyscraft.recommender.engine.NanoClock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.annotation.PostConstruct;

/**
 * Initial failure aborts startup; subsequent reloads retain the previous serving snapshot.
 */
@Configuration
public class RsEngineConfig {

    private final ConfigLoader configurations;

    public RsEngineConfig(ConfigLoader configurations) {
        this.configurations = configurations;
    }

    @Bean
    public NanoClock monotonicClock() {
        return System::nanoTime;
    }

    @PostConstruct
    public void init() {
        configurations.reload();
    }
}
