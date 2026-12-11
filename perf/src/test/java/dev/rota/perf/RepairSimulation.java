package dev.rota.perf;

import io.gatling.javaapi.core.ScenarioBuilder;
import io.gatling.javaapi.core.Simulation;
import io.gatling.javaapi.http.HttpProtocolBuilder;

import static io.gatling.javaapi.core.CoreDsl.constantUsersPerSec;
import static io.gatling.javaapi.core.CoreDsl.global;
import static io.gatling.javaapi.core.CoreDsl.scenario;
import static io.gatling.javaapi.http.HttpDsl.http;
import static io.gatling.javaapi.http.HttpDsl.status;

/** P27 repair path: POST /api/rosters/repair?fixture=sick (minimal-change sick-call repair). */
public class RepairSimulation extends Simulation {

    private final HttpProtocolBuilder protocol = http.baseUrl(PerfTargets.baseUrl()).acceptHeader("application/json");

    private final ScenarioBuilder repair = scenario("repair")
            .exec(http("repair sick").post("/api/rosters/repair?fixture=sick").check(status().is(201)));

    {
        setUp(repair.injectOpen(constantUsersPerSec(PerfTargets.rate("repair")).during(PerfTargets.duration("repair"))))
                .protocols(protocol)
                .assertions(
                        global().responseTime().percentile(95.0).lt(PerfTargets.p95("repair")),
                        global().successfulRequests().percent().gte(PerfTargets.minSuccessPercent()));
    }
}
