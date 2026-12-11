package dev.rota.gateway;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * First thing every request meets at the edge (P27, profile gateway), in this order:
 * <ol>
 *   <li>security headers on EVERY response (also on 404 / 413 / 429 / 503);</li>
 *   <li>correlation id: a valid X-Correlation-Id is kept, anything else is replaced by a new UUID; it is
 *       echoed on the response and handed to the route (UpstreamFilter forwards it to the API);</li>
 *   <li>request size: a declared body over the limit is 413; a body without Content-Length
 *       (chunked) on POST/PUT/PATCH is 411, so the limit cannot be bypassed by streaming;</li>
 *   <li>rate limit per client (X-Client-Id if well formed, else the remote address) in Redis: 429 with
 *       Retry-After when exceeded.</li>
 * </ol>
 * Rejections never reach the API.
 */
public final class EdgeServletFilter extends OncePerRequestFilter implements Ordered {

    public static final String CORRELATION_HEADER = "X-Correlation-Id";
    public static final String CORRELATION_ATTRIBUTE = EdgeServletFilter.class.getName() + ".correlationId";

    private static final Pattern CORRELATION = Pattern.compile("[A-Za-z0-9-]{8,64}");
    private static final Pattern CLIENT = Pattern.compile("[A-Za-z0-9._-]{1,40}");
    private static final Set<String> BODY_METHODS = Set.of("POST", "PUT", "PATCH");

    private final long maxRequestBytes;
    private final RedisRateLimiter rateLimiter;

    public EdgeServletFilter(long maxRequestBytes, RedisRateLimiter rateLimiter) {
        this.maxRequestBytes = maxRequestBytes;
        this.rateLimiter = rateLimiter;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        securityHeaders(response);
        String incoming = request.getHeader(CORRELATION_HEADER);
        String correlationId = incoming != null && CORRELATION.matcher(incoming).matches() ? incoming : UUID.randomUUID().toString();
        request.setAttribute(CORRELATION_ATTRIBUTE, correlationId);
        response.setHeader(CORRELATION_HEADER, correlationId);

        long length = request.getContentLengthLong();
        if (length > maxRequestBytes) {
            reject(response, 413, "payload_too_large", "request body over " + maxRequestBytes + " bytes");
            return;
        }
        String transferEncoding = request.getHeader("Transfer-Encoding");
        if (length < 0 && BODY_METHODS.contains(request.getMethod()) && transferEncoding != null
                && transferEncoding.toLowerCase().contains("chunked")) {
            reject(response, 411, "length_required", "request body must declare Content-Length");
            return;
        }

        String client = request.getHeader("X-Client-Id");
        RedisRateLimiter.Decision decision = rateLimiter.check(client != null && CLIENT.matcher(client).matches()
                ? "id:" + client : "ip:" + request.getRemoteAddr());
        response.setHeader("X-RateLimit-Limit", Long.toString(decision.limit()));
        response.setHeader("X-RateLimit-Remaining", Long.toString(decision.remaining()));
        if (decision.degraded()) {
            response.setHeader("X-RateLimit-Status", "degraded");
        }
        if (!decision.allowed()) {
            response.setHeader("Retry-After", Long.toString(decision.retryAfterSeconds()));
            reject(response, 429, "rate_limited", "too many requests; retry after " + decision.retryAfterSeconds() + " s");
            return;
        }
        chain.doFilter(request, response);
    }

    /** Before every other filter of the gateway. */
    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 10;
    }

    static void securityHeaders(HttpServletResponse response) {
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("X-Frame-Options", "DENY");
        response.setHeader("Referrer-Policy", "no-referrer");
        response.setHeader("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'");
        response.setHeader("Permissions-Policy", "geolocation=(), camera=(), microphone=()");
        response.setHeader("Cache-Control", "no-store");
        // No Strict-Transport-Security: the gateway serves plain HTTP on loopback; HSTS belongs to a TLS edge.
    }

    static void reject(HttpServletResponse response, int status, String error, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.getWriter().write("{\"error\":\"" + error + "\",\"message\":\"" + message.replace("\"", "'") + "\"}");
    }
}
