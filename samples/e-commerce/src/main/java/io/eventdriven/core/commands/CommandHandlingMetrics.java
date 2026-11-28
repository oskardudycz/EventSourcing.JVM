package io.eventdriven.core.commands;

import java.util.List;

/**
 * Records a module's business metrics from the events its commands append. {@link CommandHandler} calls it once after
 * each successful append, so an event that a subscription gets again can't count twice.
 */
@FunctionalInterface
public interface CommandHandlingMetrics<Event> {
    void appended(String streamId, List<Event> pastEvents, List<Event> appendedEvents);
}
