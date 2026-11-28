package io.eventdriven.testing.eventstore;

import io.eventdriven.core.eventstore.EventStore;
import io.eventdriven.core.messaging.MessageContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;

/**
 * Wraps the application's event store in a {@link FailingSubscriptionsEventStore}. It wraps before
 * {@link RecordedEventsConfiguration} does, so the {@link RecordingEventStore} stays the outer one.
 */
public class FailingSubscriptionsConfiguration {
    @Bean
    FailingSubscriptions failingSubscriptions() {
        return new FailingSubscriptions();
    }

    @Bean
    static WrappingEventStore failingSubscriptionsEventStore(
            ObjectProvider<FailingSubscriptions> failingSubscriptions, ObjectProvider<MessageContext> context) {
        return new WrappingEventStore(failingSubscriptions, context);
    }

    record WrappingEventStore(
            ObjectProvider<FailingSubscriptions> failingSubscriptions, ObjectProvider<MessageContext> context)
            implements BeanPostProcessor, Ordered {
        @Override
        public Object postProcessAfterInitialization(Object bean, String beanName) {
            return bean instanceof EventStore store
                            && !(bean instanceof FailingSubscriptionsEventStore)
                            && !(bean instanceof RecordingEventStore)
                    ? new FailingSubscriptionsEventStore(store, failingSubscriptions.getObject(), context.getObject())
                    : bean;
        }

        @Override
        public int getOrder() {
            return Ordered.LOWEST_PRECEDENCE;
        }
    }
}
