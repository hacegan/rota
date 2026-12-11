package dev.rota.perf;

import io.gatling.javaapi.core.ScenarioBuilder;
import io.gatling.javaapi.core.Simulation;
import io.gatling.javaapi.http.HttpProtocolBuilder;

import static io.gatling.javaapi.core.CoreDsl.constantUsersPerSec;
import static io.gatling.javaapi.core.CoreDsl.global;
import static io.gatling.javaapi.core.CoreDsl.scenario;
import static io.gatling.javaapi.http.HttpDsl.http;
import static io.gatling.javaapi.http.HttpDsl.status;

/** P27 solve path: POST /api/rosters/solve?fixture=mini (CPU-bound, through the bounded solver pool). */
public class SolveSimulation extends Simulation {

    private final HttpProtocolBuilder protocol = http.baseUrl(PerfTargets.baseUrl()).acceptHeader("application/json");

    private final ScenarioBuilder solve = scenario("solve")
            .exec(http("solve mini").post("/api/rosters/solve?fixture=mini").check(status().is(201)));

    {
        setUp(solve.injectOpen(constantUsersPerSec(PerfTargets.rate("solve")).during(PerfTargets.duration("solve"))))
                .protocols(protocol)
                .assertions(
                        global().responseTime().percentile(95.0).lt(PerfTargets.p95("solve")),
                        global().successfulRequests().percent().gte(PerfTargets.minSuccessPercent()));
    }
}
