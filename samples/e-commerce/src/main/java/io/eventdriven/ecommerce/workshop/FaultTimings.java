package io.eventdriven.ecommerce.workshop;

import java.time.Duration;

public record FaultTimings(Duration stockReservedDelay, Duration slowSend, Duration slowWrite) {
    public static FaultTimings noFaults() {
        return new FaultTimings(Duration.ZERO, Duration.ZERO, Duration.ZERO);
    }
}
