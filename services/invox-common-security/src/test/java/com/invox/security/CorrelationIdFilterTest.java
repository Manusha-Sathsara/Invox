package com.invox.security;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CorrelationIdFilterTest {

    private final CorrelationIdFilter filter = new CorrelationIdFilter();

    @AfterEach
    void cleanMdc() {
        MDC.clear();
    }

    @Test
    void echoesValidIncomingCorrelationIdAndPopulatesThenClearsMdc() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/invoices");
        request.addHeader(CorrelationIdFilter.HEADER, "req_2026.12-abc123");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> observedInChain = new AtomicReference<>();

        FilterChain chain = (req, res) -> observedInChain.set(MDC.get(CorrelationIdFilter.MDC_KEY));

        filter.doFilter(request, response, chain);

        assertThat(observedInChain.get()).isEqualTo("req_2026.12-abc123");
        assertThat(response.getHeader(CorrelationIdFilter.HEADER)).isEqualTo("req_2026.12-abc123");
        assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isNull();
    }

    @Test
    void generatesUuidWhenIncomingCorrelationIdIsMissing() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/invoices");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> observedInChain = new AtomicReference<>();

        FilterChain chain = (req, res) -> observedInChain.set(MDC.get(CorrelationIdFilter.MDC_KEY));

        filter.doFilter(request, response, chain);

        String headerValue = response.getHeader(CorrelationIdFilter.HEADER);
        assertThat(headerValue).isNotBlank();
        assertThat(UUID.fromString(headerValue)).isNotNull();
        assertThat(observedInChain.get()).isEqualTo(headerValue);
        assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isNull();
    }

    @Test
    void replacesInvalidOrCrlfInjectedCorrelationIdWithFreshUuid() throws Exception {
        String[] invalidValues = {
                "bad\r\nX-Injected: evil",
                "trailing-newline\n",
                "has spaces",
                "a".repeat(65),
                "bad/slash",
                "   "
        };

        for (String invalid : invalidValues) {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/invoices");
            request.addHeader(CorrelationIdFilter.HEADER, invalid);
            MockHttpServletResponse response = new MockHttpServletResponse();
            AtomicReference<String> observedInChain = new AtomicReference<>();

            FilterChain chain = (req, res) -> observedInChain.set(MDC.get(CorrelationIdFilter.MDC_KEY));

            filter.doFilter(request, response, chain);

            String headerValue = response.getHeader(CorrelationIdFilter.HEADER);
            assertThat(headerValue).isNotBlank().isNotEqualTo(invalid);
            assertThat(UUID.fromString(headerValue)).isNotNull();
            assertThat(observedInChain.get()).isEqualTo(headerValue);
            assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isNull();
        }
    }

    @Test
    void clearsMdcWhenFilterChainThrows() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/invoices");
        request.addHeader(CorrelationIdFilter.HEADER, "corr-on-error-1");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> observedInChain = new AtomicReference<>();

        FilterChain throwingChain = (req, res) -> {
            observedInChain.set(MDC.get(CorrelationIdFilter.MDC_KEY));
            throw new RuntimeException("boom");
        };

        assertThatThrownBy(() -> filter.doFilter(request, response, throwingChain))
                .isInstanceOf(RuntimeException.class)
                .hasMessage("boom");

        assertThat(observedInChain.get()).isEqualTo("corr-on-error-1");
        assertThat(response.getHeader(CorrelationIdFilter.HEADER)).isEqualTo("corr-on-error-1");
        assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isNull();
    }
}
