package dev.rota.application;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Per-request context (P27): today only the correlation id that the gateway (or the client) sends as
 * X-Correlation-Id. Carried in a {@link ScopedValue} (final since JDK 25; no preview flag), bound once per
 * request and immutable while bound.
 * <p>
 * ScopedValue bindings are NOT inherited by threads of an executor (only by StructuredTaskScope, which is
 * still preview in JDK 27 and therefore not used, VERSIONS.md P27 d). Code that hands work to another
 * thread captures {@link #current()} and re-binds it there with {@link #callWith}; SolverPool and the BFF
 * fan-out do exactly that, and their tests check it.
 */
public record RequestContext(String correlationId) {

    public static final ScopedValue<RequestContext> CURRENT = ScopedValue.newInstance();

    private static final Pattern ID = Pattern.compile("[A-Za-z0-9-]{8,64}");

    public RequestContext {
        Objects.requireNonNull(correlationId, "correlationId");
        if (!ID.matcher(correlationId).matches()) {
            throw new IllegalArgumentException("correlation id must match [A-Za-z0-9-]{8,64}");
        }
    }

    /** A valid incoming id, or null (callers then generate one). */
    public static String validOrNull(String candidate) {
        return candidate != null && ID.matcher(candidate).matches() ? candidate : null;
    }

    public static Optional<RequestContext> current() {
        return CURRENT.isBound() ? Optional.of(CURRENT.get()) : Optional.empty();
    }

    /** Runs {@code work} with {@code context} bound (or unbound when null), on the calling thread. */
    public static <T> T callWith(RequestContext context, Supplier<T> work) {
        if (context == null) {
            return work.get();
        }
        return ScopedValue.where(CURRENT, context).call(work::get);
    }
}
