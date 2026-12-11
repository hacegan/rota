package dev.rota.gateway;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.servlet.function.RequestPredicates;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;

import static org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions.route;
import static org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions.http;

/**
 * The gateway's routes and edge filters, only under Spring profile {@code gateway} (P27). One route:
 * {@code /api/**} -> {@code rota.gateway.api-uri} (default http://127.0.0.1:8080). Everything else is 404.
 * Properties (application.properties): {@code rota.gateway.max-request-bytes}, {@code .rate-limit.requests},
 * {@code .rate-limit.window}, {@code .rate-limit.fail-open}, {@code .breaker.window}, {@code .breaker.failure-rate},
 * {@code .breaker.open-wait}. Startup fails if the gateway would listen on or forward to a non-loopback host.
 * UNVERIFIED (QUESTIONS.md P27 G1): Gateway Server WebMVC 5.0.x names GatewayRouterFunctions.route,
 * HandlerFunctions.http(), BeforeFilterFunctions.uri(URI).
 */
@Configuration(proxyBeanMethods = false)
@Profile("gateway")
public class GatewayConfiguration {

    @Bean
    CircuitBreaker apiCircuitBreaker(@Value("${rota.gateway.breaker.window:10}") int window,
                                     @Value("${rota.gateway.breaker.failure-rate:50}") float failureRate,
                                     @Value("${rota.gateway.breaker.open-wait:PT15S}") String openWait) {
        return CircuitBreaker.of("rota-api", CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(window)
                .minimumNumberOfCalls(window)
                .failureRateThreshold(failureRate)
                .waitDurationInOpenState(Duration.parse(openWait))
                .build());
    }

    @Bean
    RedisRateLimiter redisRateLimiter(StringRedisTemplate redis,
                                      @Value("${rota.gateway.rate-limit.requests:100}") long requests,
                                      @Value("${rota.gateway.rate-limit.window:PT60S}") String window,
                                      @Value("${rota.gateway.rate-limit.fail-open:true}") boolean failOpen) {
        return new RedisRateLimiter(redis, requests, Duration.parse(window), failOpen, Clock.systemUTC());
    }

    /** A Filter bean: Spring Boot registers it for every request, ordered by {@link EdgeServletFilter#getOrder()}. */
    @Bean
    EdgeServletFilter edgeServletFilter(RedisRateLimiter redisRateLimiter,
                                        @Value("${rota.gateway.max-request-bytes:65536}") long maxRequestBytes,
                                        @Value("${server.address:}") String serverAddress) {
        Loopback.requireHost(serverAddress, "server.address");
        return new EdgeServletFilter(maxRequestBytes, redisRateLimiter);
    }

    @Bean
    RouterFunction<ServerResponse> rotaApiRoute(@Value("${rota.gateway.api-uri:http://127.0.0.1:8080}") String apiUri,
                                                CircuitBreaker apiCircuitBreaker) {
        URI target = Loopback.requireUri(apiUri, "rota.gateway.api-uri");
        return route("rota-api")
                .route(RequestPredicates.path("/api/**"), http())
                .filter(new UpstreamFilter(target, apiCircuitBreaker))
                .build();
    }
}
