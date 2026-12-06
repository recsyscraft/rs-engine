package org.recsyscraft.recommender.online;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;

import java.util.concurrent.Semaphore;
import java.util.function.Supplier;

/**
 * Immediate admission and a consecutive-failure circuit, scoped to one remote client.
 */
final class RpcGuard {

    private final Semaphore slots = new Semaphore(32);
    private int failures;
    private long openedAt;
    private boolean open, probing;

    synchronized boolean enter() {
        if (!open) {
            return false;
        }

        if (probing || System.nanoTime() - openedAt < java.util.concurrent.TimeUnit.SECONDS.toNanos(
                30)) {
            throw Status.UNAVAILABLE.withDescription("Serving circuit open").asRuntimeException();
        }

        probing = true;

        return true;
    }

    synchronized void complete(boolean probe, boolean success, boolean transientFailure) {
        if (probe) {
            probing = false;
            if (success) {
                open = false;
                failures = 0;
            } else {
                open = true;
                openedAt = System.nanoTime();
            }

        } else if (!open) {
            if (success) {
                failures = 0;
            } else if (transientFailure && ++failures >= 5) {
                open = true;
                openedAt = System.nanoTime();
            }
        }
    }

    <T> T call(Supplier<T> action) {
        if (!slots.tryAcquire()) {
            throw Status.RESOURCE_EXHAUSTED.withDescription("Serving client admission limit")
                    .asRuntimeException();
        }

        boolean entered = false, probe = false, success = false, transientFailure = false;
        try {
            probe = enter();
            entered = true;
            T value = action.get();
            success = true;

            return value;
        } catch (StatusRuntimeException ex) {
            Status.Code c = ex.getStatus().getCode();
            transientFailure = c == Status.Code.UNAVAILABLE || c == Status.Code.RESOURCE_EXHAUSTED
                    || c == Status.Code.DEADLINE_EXCEEDED;
            throw ex;
        } finally {
            if (entered) {
                complete(probe, success, transientFailure);
            }

            slots.release();
        }
    }
}
