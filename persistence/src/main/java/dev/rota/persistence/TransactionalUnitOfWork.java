package dev.rota.persistence;

import dev.rota.application.UnitOfWork;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * {@link UnitOfWork} as one database transaction (profile {@code postgres}). The roster
 * repository's and the outbox writer's own transaction templates join it (PROPAGATION_REQUIRED),
 * so the roster rows and the outbox row commit or roll back together. A runtime exception from the
 * work rolls back and is rethrown.
 */
public final class TransactionalUnitOfWork implements UnitOfWork {

    private final TransactionTemplate transactions;

    public TransactionalUnitOfWork(TransactionTemplate transactions) {
        this.transactions = Objects.requireNonNull(transactions, "transactions");
    }

    @Override
    public <T> T run(Supplier<T> work) {
        Objects.requireNonNull(work, "work");
        return transactions.execute(status -> work.get());
    }
}
