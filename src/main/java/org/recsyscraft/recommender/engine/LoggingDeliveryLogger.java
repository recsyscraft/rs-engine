package org.recsyscraft.recommender.engine;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class LoggingDeliveryLogger implements DeliveryLogger {

    private static final Logger logger = LoggerFactory.getLogger(LoggingDeliveryLogger.class);

    public void record(ExecutionContext context, FinalizedResult result) {
        logger.info(
                "DELIVERY request_id={} trace_id={} status={} items={}",
                context.getMetadata().getRequestId(),
                context.getMetadata().getTraceId(),
                result.getOutcome().getStatus(),
                result.getItems().size());
    }
}
