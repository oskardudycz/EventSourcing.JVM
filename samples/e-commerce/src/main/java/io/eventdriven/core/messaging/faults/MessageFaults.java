package io.eventdriven.core.messaging.faults;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

public class MessageFaults {
    public record MessageMatch(Class<?> type, @Nullable String customerId) {
        public static MessageMatch of(Class<?> type, String customerId) {
            return new MessageMatch(type, customerId);
        }

        public static MessageMatch everyMessage() {
            return new MessageMatch(Object.class, null);
        }

        public boolean matches(Object message, Optional<String> customerId) {
            return type.isInstance(message)
                    && (this.customerId == null
                            || customerId.filter(this.customerId::equals).isPresent());
        }
    }

    public sealed interface Fault {
        MessageMatch match();
    }

    public record RemoveTraceContext(MessageMatch match) implements Fault {}

    public record DeliverTwice(MessageMatch match) implements Fault {}

    public record Delay(MessageMatch match, Duration by) implements Fault {}

    public record SlowHandling(MessageMatch match, Duration by) implements Fault {}

    public record FailEveryPublish(MessageMatch match, Duration lasting) implements Fault {}

    private final Supplier<OffsetDateTime> now;
    private final Map<Fault, OffsetDateTime> switchedOnUntil = new ConcurrentHashMap<>();

    public MessageFaults(Supplier<OffsetDateTime> now) {
        this.now = now;
    }

    public OffsetDateTime now() {
        return now.get();
    }

    public void switchOn(Fault fault) {
        switchedOnUntil.put(
                fault,
                fault instanceof FailEveryPublish failing ? now.get().plus(failing.lasting()) : OffsetDateTime.MAX);
    }

    public void switchOffEverything() {
        switchedOnUntil.clear();
    }

    public void switchOff(Fault fault) {
        switchedOnUntil.remove(fault);
    }

    public boolean isOn(Fault fault) {
        var until = switchedOnUntil.get(fault);

        return until != null && now.get().isBefore(until);
    }

    List<Fault> hitting(Object message, Optional<String> customerId) {
        return switchedOnUntil.keySet().stream()
                .filter(this::isOn)
                .filter(fault -> fault.match().matches(message, customerId))
                .toList();
    }
}
