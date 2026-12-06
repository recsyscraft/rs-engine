package org.recsyscraft.recommender.application;

import org.recsyscraft.recommender.configuration.ConfigLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Development only: explicitly opt in; bind the development server to loopback.
 */
@RestController
@ConditionalOnProperty(name = "rsengine.reload-enabled", havingValue = "true")
public class ConfigReloadController {

    private final Logger logger = LoggerFactory.getLogger(ConfigReloadController.class);
    private final ConfigLoader loader;

    public ConfigReloadController(ConfigLoader loader) {
        this.loader = loader;
    }

    @GetMapping("/development/config")
    public Map<String, String> version() {
        return loader.current().version();
    }

    @PostMapping("/development/config/reload")
    public ResponseEntity<Map<String, Object>> reload() {
        try {
            return ResponseEntity.ok(Map.of("status",
                    "PUBLISHED",
                    "config",
                    loader.reload().version()));
        } catch (IllegalArgumentException error) {
            logger.warn("Configuration reload rejected", error);

            return ResponseEntity.badRequest()
                    .body(Map.of("status", "REJECTED", "config", loader.current().version()));
        }
    }
}
