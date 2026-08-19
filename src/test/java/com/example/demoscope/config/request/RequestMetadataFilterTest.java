package com.example.demoscope.config.request;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.demoscope.common.request.RequestMetadataContextHolder;
import com.example.demoscope.domain.request.RequestMetadata;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class RequestMetadataFilterTest {

    private static final Clock CLOCK = Clock.fixed(
            Instant.parse("2026-08-19T01:00:00Z"),
            ZoneOffset.UTC);

    @Test
    void exposesOneRequestIdInContextAttributeAndResponseHeader()
            throws Exception {
        RequestMetadataFilter filter = new RequestMetadataFilter(CLOCK);
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<RequestMetadata> duringChain = new AtomicReference<>();

        filter.doFilter(request, response, (ignoredRequest, ignoredResponse) ->
                duringChain.set(RequestMetadataContextHolder.current()
                        .orElseThrow()));

        String requestId = duringChain.get().requestId();
        assertEquals(
                requestId,
                request.getAttribute(RequestMetadataFilter.REQUEST_ID_ATTRIBUTE));
        assertEquals(
                requestId,
                response.getHeader(RequestMetadataFilter.REQUEST_ID_HEADER));
        assertTrue(RequestMetadataContextHolder.current().isEmpty());
    }

    @Test
    void ignoresCallerSuppliedRequestIdAndGeneratesPerRequestValue()
            throws Exception {
        RequestMetadataFilter filter = new RequestMetadataFilter(CLOCK);
        String first = filterOnce(filter, "caller-controlled");
        String second = filterOnce(filter, "caller-controlled");

        assertNotEquals("caller-controlled", first);
        assertNotEquals(first, second);
    }

    private String filterOnce(RequestMetadataFilter filter, String supplied)
            throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(RequestMetadataFilter.REQUEST_ID_HEADER, supplied);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, (ignoredRequest, ignoredResponse) -> {
        });
        return response.getHeader(RequestMetadataFilter.REQUEST_ID_HEADER);
    }
}
