package dev.rota.gateway;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.function.HandlerFilterFunction;
import org.springframework.web.servlet.function.HandlerFunction;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

import java.net.URI;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Per-route filter of the API route (P27): forwards the correlation id, points the request at the API, and
 * guards the call with a Resilience4j circuit breaker. Upstream 5xx and connection failures count as
 * failures; while OPEN the gateway answers 503 at once without touching the API.
 * <p>
 * NO retry, on purpose: one client request is at most one upstream attempt (retry amplification factor 1,
 * chaos drill 4). The client, which knows whether its request is idempotent, decides about retrying.
 */
public final class UpstreamFilter implements HandlerFilterFunction<ServerResponse, ServerResponse> {

    private final URI apiUri;
    private final CircuitBreaker breaker;

    public UpstreamFilter(URI apiUri, CircuitBreaker breaker) {
        this.apiUri = apiUri;
        this.breaker = breaker;
    }

    @Override
    public ServerResponse filter(ServerRequest request, HandlerFunction<ServerResponse> next) {
        Object correlationId = request.servletRequest().getAttribute(EdgeServletFilter.CORRELATION_ATTRIBUTE);
        ServerRequest forwarded = ServerRequest.from(request)
                .headers(h -> {
                    if (correlationId != null) {
                        h.set(EdgeServletFilter.CORRELATION_HEADER, correlationId.toString());
                    }
                })
                .build();
        forwarded = BeforeFilterFunctions.uri(apiUri).apply(forwarded);

        if (!breaker.tryAcquirePermission()) {
            return error(503, "upstream_circuit_open", "API circuit breaker is open; try again later");
        }
        long start = System.nanoTime();
        try {
            ServerResponse response = next.handle(forwarded);
            long took = System.nanoTime() - start;
            if (response.statusCode().is5xxServerError()) {
                breaker.onError(took, TimeUnit.NANOSECONDS, new UpstreamStatusException(response.statusCode().value()));
            } else {
                breaker.onSuccess(took, TimeUnit.NANOSECONDS);
            }
            return response;
        } catch (Exception e) {
            breaker.onError(System.nanoTime() - start, TimeUnit.NANOSECONDS, e);
            return error(502, "upstream_unreachable", "API not reachable");
        }
    }

    private static ServerResponse error(int status, String error, String message) {
        return ServerResponse.status(status).contentType(MediaType.APPLICATION_JSON)
                .header("Retry-After", "15")
                .body(Map.of("error", error, "message", message));
    }

    /** An upstream 5xx, recorded as a breaker failure. */
    static final class UpstreamStatusException extends RuntimeException {

        UpstreamStatusException(int status) {
            super("upstream status " + status);
        }
    }
}
