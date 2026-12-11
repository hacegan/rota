package dev.rota.perf;

import io.gatling.javaapi.core.ScenarioBuilder;
import io.gatling.javaapi.core.Simulation;
import io.gatling.javaapi.http.HttpProtocolBuilder;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import static io.gatling.javaapi.core.CoreDsl.constantUsersPerSec;
import static io.gatling.javaapi.core.CoreDsl.global;
import static io.gatling.javaapi.core.CoreDsl.scenario;
import static io.gatling.javaapi.http.HttpDsl.http;
import static io.gatling.javaapi.http.HttpDsl.status;

/**
 * P27 read path: GET /api/rosters/{id}. One roster is solved once in before() (not measured), then read
 * at the configured rate.
 */
public class ReadSimulation extends Simulation {

    private static volatile String rosterPath;

    private final HttpProtocolBuilder protocol = http.baseUrl(PerfTargets.baseUrl()).acceptHeader("application/json");

    private final ScenarioBuilder read = scenario("read")
            .exec(http("read roster").get(session -> rosterPath).check(status().is(200)));

    {
        setUp(read.injectOpen(constantUsersPerSec(PerfTargets.rate("read")).during(PerfTargets.duration("read"))))
                .protocols(protocol)
                .assertions(
                        global().responseTime().percentile(95.0).lt(PerfTargets.p95("read")),
                        global().successfulRequests().percent().gte(PerfTargets.minSuccessPercent()));
    }

    @Override
    public void before() {
        try {
            HttpResponse<String> solved = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build().send(
                    HttpRequest.newBuilder(URI.create(PerfTargets.baseUrl() + "/api/rosters/solve?fixture=mini"))
                            .timeout(Duration.ofSeconds(120)).POST(HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.ofString());
            rosterPath = solved.headers().firstValue("Location")
                    .orElseThrow(() -> new IllegalStateException("seed solve returned " + solved.statusCode() + " without Location"));
        } catch (Exception e) {
            throw new IllegalStateException("seed solve failed against " + PerfTargets.baseUrl(), e);
        }
    }
}
