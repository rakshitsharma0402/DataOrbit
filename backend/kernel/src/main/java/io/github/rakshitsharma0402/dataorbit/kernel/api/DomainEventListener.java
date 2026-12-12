package io.github.rakshitsharma0402.dataorbit.kernel.api;

/**
 * Receives committed events from the outbox relay, in {@code sequence} order (specification 05,
 * section 5.3). Delivery is at least once: after a crash between delivery and marking, an event is
 * delivered again, so a listener must ignore an {@link PublishedEvent#eventId()} it has handled.
 * A listener that throws stops the batch; the event is delivered again later.
 */
public interface DomainEventListener {

    /** A short name for logs. */
    String name();

    /** Handles one event. */
    void on(PublishedEvent event);
}
