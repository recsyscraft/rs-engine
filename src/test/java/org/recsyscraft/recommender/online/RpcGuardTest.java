package org.recsyscraft.recommender.online;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.fail;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;

import org.junit.jupiter.api.Test;

class RpcGuardTest {

    @Test
    void repeatedUnavailableOpensCircuitWithoutCallingBackendAgain() {
        RpcGuard guard = new RpcGuard();
        for (int i = 0; i < 5; i++) {
            assertThrows(
                    StatusRuntimeException.class,
                    () ->
                            guard.call(
                                    () -> {
                                        throw Status.UNAVAILABLE.asRuntimeException();
                                    }));
        }

        assertThrows(
                StatusRuntimeException.class,
                () ->
                        guard.call(
                                () -> {
                                    fail("Circuit must prevent RPC");

                                    return 1;
                                }));
    }

    @Test
    void contractErrorsDoNotOpenCircuit() {
        RpcGuard guard = new RpcGuard();
        for (int i = 0; i < 10; i++) {
            assertThrows(
                    StatusRuntimeException.class,
                    () ->
                            guard.call(
                                    () -> {
                                        throw Status.INVALID_ARGUMENT.asRuntimeException();
                                    }));
        }

        assertEquals(7, guard.call(() -> 7));
    }
}
