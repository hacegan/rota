package dev.rota.bootstrap;

import dev.rota.application.UnitOfWork;

import java.util.Objects;
import java.util.function.Supplier;

/** P27: {@link UnitOfWork} (the database transaction) behind the {@link StorageCircuitBreaker}. */
public final class CircuitBreakingUnitOfWork implements UnitOfWork {

    private final UnitOfWork delegate;
    private final StorageCircuitBreaker breaker;

    public CircuitBreakingUnitOfWork(UnitOfWork delegate, StorageCircuitBreaker breaker) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.breaker = Objects.requireNonNull(breaker, "breaker");
    }

    @Override
    public <T> T run(Supplier<T> work) {
        return breaker.call(() -> delegate.run(work));
    }
}
