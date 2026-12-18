package com.hmdp.common.web;

import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import javax.servlet.FilterChain;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * D5 RequestIdFilter 单测：合法透传、非法/缺失生成 UUID、写入 MDC 与响应头、请求结束清理 MDC。
 */
class RequestIdFilterTest {

    private final RequestIdFilter filter = new RequestIdFilter();

    @Test
    void validIncomingRequestIdIsPropagatedToMdcAndResponseHeader() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Request-Id", "req-12345678");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> mdcDuringChain = new AtomicReference<>();
        FilterChain chain = (req, res) -> mdcDuringChain.set(MDC.get(RequestIdFilter.MDC_KEY));

        filter.doFilter(request, response, chain);

        assertEquals("req-12345678", mdcDuringChain.get());
        assertEquals("req-12345678", response.getHeader("X-Request-Id"));
        assertNull(MDC.get(RequestIdFilter.MDC_KEY));
    }

    @Test
    void invalidOrMissingRequestIdGeneratesUuidAndCleansMdc() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Request-Id", "bad request id!"); // 含空格与感叹号，不合法
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> mdcDuringChain = new AtomicReference<>();
        FilterChain chain = (req, res) -> mdcDuringChain.set(MDC.get(RequestIdFilter.MDC_KEY));

        filter.doFilter(request, response, chain);

        String header = response.getHeader("X-Request-Id");
        assertNotNull(header);
        assertEquals(36, header.length());
        assertEquals(header, mdcDuringChain.get());
        assertNotEquals("bad request id!", header);
        assertNull(MDC.get(RequestIdFilter.MDC_KEY));
    }

    @Test
    void mdcIsCleanedEvenWhenDownstreamThrows() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = (req, res) -> {
            throw new IllegalStateException("boom");
        };
        assertThrows(IllegalStateException.class, () -> filter.doFilter(request, response, chain));
        assertNull(MDC.get(RequestIdFilter.MDC_KEY));
    }
}
