package com.campusflow.common.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class RequestIdFilterTest {

    private final RequestIdFilter filter = new RequestIdFilter();

    /** Runs the filter and returns the MDC request id seen while the request was being handled. */
    private String handle(MockHttpServletRequest request, MockHttpServletResponse response) throws Exception {
        AtomicReference<String> seen = new AtomicReference<>();
        filter.doFilter(request, response, new MockFilterChain() {
            @Override
            public void doFilter(jakarta.servlet.ServletRequest req, jakarta.servlet.ServletResponse res) {
                seen.set(MDC.get(RequestIdFilter.MDC_KEY));
            }
        });
        return seen.get();
    }

    @Test
    void reusesTheProxyRequestIdInLogsAndResponse() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/items");
        request.addHeader(RequestIdFilter.HEADER, "3f6c2a1e-9b7d-4c1e-8a2f-0d5e6b7c8a9f");
        MockHttpServletResponse response = new MockHttpServletResponse();

        String logged = handle(request, response);

        assertThat(logged).isEqualTo("3f6c2a1e-9b7d-4c1e-8a2f-0d5e6b7c8a9f");
        assertThat(response.getHeader(RequestIdFilter.HEADER)).isEqualTo(logged);
    }

    @Test
    void createsAnIdWhenNoneIsSent() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();

        String logged = handle(new MockHttpServletRequest("GET", "/api/items"), response);

        assertThat(logged).matches("[0-9a-f-]{36}");
        assertThat(response.getHeader(RequestIdFilter.HEADER)).isEqualTo(logged);
    }

    @Test
    void replacesAnIdThatCouldInjectTextIntoLogs() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/items");
        request.addHeader(RequestIdFilter.HEADER, "abc\nFAKE LOG LINE: admin logged in");

        String logged = handle(request, new MockHttpServletResponse());

        assertThat(logged).matches("[0-9a-f-]{36}");
    }

    @Test
    void clearsTheIdAfterTheRequest() throws Exception {
        handle(new MockHttpServletRequest("GET", "/api/items"), new MockHttpServletResponse());

        assertThat(MDC.get(RequestIdFilter.MDC_KEY)).isNull();
    }
}
