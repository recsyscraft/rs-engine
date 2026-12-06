package org.recsyscraft.recommender.engine;

import org.recsyscraft.recommender.contracts.ExecutionEvent;
import org.recsyscraft.recommender.util.TimeUtils;

import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * Index-based recursive execution with cooperative global/parent/node budgets.
 */
public final class Execution {

    private static final org.slf4j.Logger logger = org.slf4j.LoggerFactory.getLogger(Execution.class);

    private final ChainPlan plan;

    public Execution(ChainPlan plan) {
        this.plan = Objects.requireNonNull(plan);
    }

    public ChainPlan getPlan() {
        return plan;
    }

    public int execute(ExecutionContext context, Result result) {
        if (context.getNodeInvocationOrNull() != null) {
            throw new IllegalStateException("Execution already active");
        }

        return invoke(context, result, 0);
    }

    public int executeNext(ExecutionContext context, Result result) {
        NodeInvocation current = context.getNodeInvocation();
        if (current.getPlan() != plan) {
            throw new IllegalStateException("Different plan");
        }

        current.nextCalled = true;
        context.getDeadline().check();

        return invoke(context, result, current.getIndex() + 1);
    }

    private int invoke(ExecutionContext context, Result result, int index) {
        if (context.getExecution() != this) {
            throw new IllegalArgumentException("Different executor");
        }

        if (index >= plan.getNodes().size()) {
            return 0;
        }

        NodeInvocation previous = context.getNodeInvocationOrNull();
        NodeInvocation current = new NodeInvocation(plan, index);
        Deadline parent = context.getDeadline();

        Object timeout = current.getConfig().get("timeout_ms");
        Deadline deadline = timeout == null ? parent : parent.child(((Number) timeout).longValue());
        context.setNodeInvocation(current);
        context.setDeadline(deadline);
        long start = deadline.nanoTime();
        long accounted = context.accountedSelfNanos;
        String status = "FAILED";
        try {
            deadline.check();
            int code = plan.getNodes().get(index).getProcessor().process(context, result);
            if (code == 0) {
                deadline.check();
            }

            status = code != 0 ? "FAILED"
                    : !current.nextCalled && index < plan.getNodes().size() - 1 ? "SHORT_CIRCUITED"
                            : "SUCCESS";

            return code;
        } catch (BudgetExceededException e) {
            status = "DEADLINE_EXCEEDED";
            throw e;
        } finally {
            long inclusive = Math.max(0, deadline.nanoTime() - start);
            long self = Math.max(0, inclusive - (context.accountedSelfNanos - accounted));
            context.accountedSelfNanos += self;
            context.setProcessTime(current.getNodeId(), TimeUnit.NANOSECONDS.toMillis(inclusive));
            context.addExecutionEvent(new ExecutionEvent(current.getNodeId(),
                    current.getName(),
                    status,
                    inclusive,
                    self));
            logger.debug("NODE trace_id={} node={} name={} status={} inclusive_ms={} self_ms={}",
                    context.getMetadata().getTraceId(),
                    current.getNodeId(),
                    current.getName(),
                    status,
                    TimeUtils.nanosToMillis(inclusive),
                    TimeUtils.nanosToMillis(self));
            context.setDeadline(parent);
            context.setNodeInvocation(previous);
        }
    }
}
