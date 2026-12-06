package org.recsyscraft.recommender.traffic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;
import org.recsyscraft.recommender.engine.Request;

class RequestContextAdapterTest {

    @Test
    void readsUserIdentityFromUidParameter() {
        Request request = new Request();
        request.set("uid", "user-123");
        RequestContextAdapter context = new RequestContextAdapter(request);
        assertEquals("user-123", context.getUid());
        assertSame(request, context.getRequest());
    }

    @Test
    void missingUserIdentityIsAnonymous() {
        assertEquals("", new RequestContextAdapter(new Request()).getUid());
    }
}
