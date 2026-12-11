package dev.rota.bootstrap;

import dev.rota.application.Roster;
import dev.rota.application.RosterRepository;

import java.util.Objects;
import java.util.Optional;

/** P27: {@link RosterRepository} behind the {@link StorageCircuitBreaker} (profiles postgres,resilience). */
public final class CircuitBreakingRosterRepository implements RosterRepository {

    private final RosterRepository delegate;
    private final StorageCircuitBreaker breaker;

    public CircuitBreakingRosterRepository(RosterRepository delegate, StorageCircuitBreaker breaker) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.breaker = Objects.requireNonNull(breaker, "breaker");
    }

    @Override
    public String nextId() {
        return breaker.call(delegate::nextId);
    }

    @Override
    public void save(Roster roster) {
        breaker.call(() -> {
            delegate.save(roster);
            return null;
        });
    }

    @Override
    public Optional<Roster> findById(String id) {
        return breaker.call(() -> delegate.findById(id));
    }
}
