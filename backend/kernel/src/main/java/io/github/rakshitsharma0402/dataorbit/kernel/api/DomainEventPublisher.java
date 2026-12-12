package io.github.rakshitsharma0402.dataorbit.kernel.api;

/**
 * Writes domain events to the transactional outbox (specification 02, section 3). It takes part in
 * the caller's database transaction, so an event exists only if the change it describes commits.
 */
public interface DomainEventPublisher {

    /**
     * Adds the event to the outbox in the current transaction.
     *
     * @throws IllegalStateException    if no transaction is active
     * @throws IllegalArgumentException if the event's data is larger than 16 KiB
     */
    void publish(DomainEvent event);
}
