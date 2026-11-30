package dev.rota.application;

import java.util.function.Supplier;

/**
 * Runs work atomically: everything written inside (roster + its events) commits together or not
 * at all. PostgreSQL: one database transaction. In memory: just runs the work.
 */
public interface UnitOfWork {

    <T> T run(Supplier<T> work);

    /** No transaction: for the in-memory store (nothing to roll back). */
    static UnitOfWork direct() {
        return new UnitOfWork() {
            @Override
            public <T> T run(Supplier<T> work) {
                return work.get();
            }
        };
    }
}
