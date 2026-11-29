package io.eventdriven.testing.messaging;

import static org.awaitility.Awaitility.await;

import io.eventdriven.core.messaging.faults.FaultyMessageBus;
import io.eventdriven.testing.api.ApiE2ESpecification.TestAction;
import io.eventdriven.testing.api.ApiE2ESpecification.TestStep;
import java.time.Duration;

public final class HeldMessages {
    private static final Duration atMost = Duration.ofSeconds(30);
    private static final Duration pollInterval = Duration.ofMillis(50);

    private HeldMessages() {}

    public static TestStep theMessageIsDelayed(FaultyMessageBus bus) {
        return (TestAction)
                () -> await().atMost(atMost).pollInterval(pollInterval).until(() -> bus.delayedMessages() == 1);
    }

    public static TestStep theHandlerIsHeld(FaultyMessageBus bus) {
        return (TestAction)
                () -> await().atMost(atMost).pollInterval(pollInterval).until(() -> bus.heldHandlers() == 1);
    }
}
