package dev.rota.bff;

import dev.rota.application.GetRoster;
import dev.rota.application.RepairSickCall;
import dev.rota.application.SolveRoster;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import java.time.Duration;

/**
 * GraphQL BFF (P22, ADR 0009), only under Spring profile {@code bff}. The resolver is a bean only here;
 * the schema location, the /graphql path and GraphiQL are switched on only by application-bff.properties.
 * Without the profile there is no schema on Spring Boot's default location, so no GraphQL endpoint exists.
 */
@Configuration(proxyBeanMethods = false)
@Profile("bff")
public class BffConfiguration {

    @Bean
    RosterGraphQlController rosterGraphQlController(SolveRoster solveRoster, RepairSickCall repairSickCall,
                                                    GetRoster getRoster,
                                                    @Value("${rota.bff.fan-out-timeout:PT5S}") String fanOutTimeout) {
        return new RosterGraphQlController(solveRoster, repairSickCall, getRoster,
                new RosterFanOut(getRoster, Duration.parse(fanOutTimeout)));
    }
}
