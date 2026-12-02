package dev.rota.bootstrap;

import dev.rota.jobs.Jobs;
import dev.rota.saga.SagaStore;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import io.micrometer.observation.ObservationPredicate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;
import org.springframework.http.server.observation.ServerRequestObservationContext;

/**
 * P16 observability, only under Spring profile {@code obs}. Actuator, the Prometheus registry,
 * tracing and OTLP export are Spring Boot auto-configuration, switched on by
 * application-obs.properties (and off in application.properties). This class only adds Rota's own
 * meters; domain, application, jobs and saga stay free of Micrometer.
 * <ul>
 *   <li>solve / repair duration and unassigned seats: {@link MeteredSchedulingPort}, primary over
 *       the plain solver adapter, so every use case (sync, jobs, saga) is measured;</li>
 *   <li>{@code rota.jobs.dlq.depth}: gauge over {@link Jobs#deadLetterDepth()} (profile jobs too);</li>
 *   <li>{@code rota.saga.compensations}: counter over compensated sagas in PostgreSQL (profile saga too).</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
@Profile("obs")
public class ObservabilityConfiguration {

    @Bean
    @Primary
    MeteredSchedulingPort meteredSchedulingPort(SolverSchedulingAdapter schedulingAdapter, MeterRegistry registry) {
        return new MeteredSchedulingPort(schedulingAdapter, registry);
    }

    /** Registered by the actuator metrics auto-configuration; meters only for the profiles that are active. */
    @Bean
    MeterBinder rotaAsyncMeters(ObjectProvider<Jobs> jobs, ObjectProvider<SagaStore> sagaStore) {
        return registry -> {
            jobs.ifAvailable(j -> Gauge.builder("rota.jobs.dlq.depth", j, Jobs::deadLetterDepth)
                    .description("Job messages in the dead-letter queue rota.jobs.dlq")
                    .register(registry));
            // rows are never deleted, so the count only grows: a counter, not a gauge
            sagaStore.ifAvailable(s -> FunctionCounter.builder("rota.saga.compensations", s, SagaStore::compensatedCount)
                    .description("Sagas that ended COMPENSATED or COMPENSATION_FAILED")
                    .register(registry));
        };
    }

    /** No traces or HTTP metrics for /actuator (the Prometheus scrape would flood Tempo every 5 s). */
    @Bean
    ObservationPredicate rotaSkipActuatorObservations() {
        return (name, context) -> !(context instanceof ServerRequestObservationContext request
                && request.getCarrier().getRequestURI().startsWith("/actuator"));
    }
}
