package dev.rota.bootstrap;

import dev.rota.application.RequestContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

/**
 * P27 (profile resilience): binds a {@link RequestContext} for the whole request in a {@link ScopedValue}.
 * The correlation id comes from X-Correlation-Id (set by the gateway, or by a client) when it is well formed,
 * else a new one is made; it is echoed on the response. The binding ends with the request: nothing can
 * leak into the next request served by the same thread.
 */
public final class RequestContextFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Correlation-Id";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String id = RequestContext.validOrNull(request.getHeader(HEADER));
        RequestContext context = new RequestContext(id != null ? id : UUID.randomUUID().toString());
        response.setHeader(HEADER, context.correlationId());
        try {
            ScopedValue.where(RequestContext.CURRENT, context).call(() -> {
                chain.doFilter(request, response);
                return null;
            });
        } catch (IOException | ServletException | RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new ServletException(e);
        }
    }
}
