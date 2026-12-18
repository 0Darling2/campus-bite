package com.hmdp.common.web;

import com.hmdp.common.auth.AuthHeaders;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 下游服务链路 RequestId 过滤器（D5，§8B.8）。
 * <p>
 * 网关的 RequestIdFilter 已保证转发请求带合法 X-Request-Id；服务侧再兜底一次：
 * <ul>
 *   <li>合法（[A-Za-z0-9_-]{8,64}）则沿用，否则生成 UUID；</li>
 *   <li>放入 SLF4J MDC 的 requestId，日志 pattern 通过 %X{requestId} 输出，便于按 requestId 串联全链路日志；</li>
 *   <li>回写响应头 X-Request-Id，异常响应也能凭响应头对账；</li>
 *   <li>请求结束 finally 清理 MDC，避免线程池复用导致 requestId 串号。</li>
 * </ul>
 * 通过 @Component 注册，由各服务 scanBasePackages 中的 com.hmdp.common.web 自动装配。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestIdFilter extends OncePerRequestFilter {

    public static final String MDC_KEY = "requestId";
    private static final Pattern VALID = Pattern.compile("[A-Za-z0-9_-]{8,64}");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String incoming = request.getHeader(AuthHeaders.REQUEST_ID);
        String requestId = (incoming != null && VALID.matcher(incoming).matches())
                ? incoming : UUID.randomUUID().toString();
        MDC.put(MDC_KEY, requestId);
        response.setHeader(AuthHeaders.REQUEST_ID, requestId);
        try {
            filterChain.doFilter(request, response);
        } finally {
            MDC.remove(MDC_KEY);
        }
    }
}
