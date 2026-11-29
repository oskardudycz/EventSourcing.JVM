package io.eventdriven.core.documentation;

import io.eventdriven.core.messaging.MessageBus;
import io.eventdriven.core.messaging.MessageContext;
import io.github.springwolf.core.controller.PublishingBaseController;
import io.github.springwolf.core.controller.PublishingPayloadCreator;
import io.github.springwolf.core.controller.dtos.MessageDto;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("${springwolf.path.base:/springwolf}/plugin/" + InMemoryBindings.protocol)
public class InMemoryPublishingController extends PublishingBaseController {
    private final MessageBus messageBus;
    private final MessageContext context;

    public InMemoryPublishingController(
            PublishingPayloadCreator publishingPayloadCreator, MessageBus messageBus, MessageContext context) {
        super(publishingPayloadCreator);
        this.messageBus = messageBus;
        this.context = context;
    }

    @Override
    protected boolean isEnabled() {
        return true;
    }

    @Override
    protected void publishMessage(String topic, MessageDto message, Object payload) {
        try (var _ = idsFrom(message.getHeaders() != null ? message.getHeaders() : Map.of())) {
            messageBus.publish(List.of(payload));
        }
    }

    private MessageContext.Scope idsFrom(Map<String, MessageDto.HeaderValue> headers) {
        var correlationId = valueOf(headers, MessageContext.CORRELATION_ID);
        var customerId = valueOf(headers, MessageContext.CUSTOMER_ID);

        if (correlationId == null) return customerId != null ? context.forCustomer(customerId) : () -> {};

        return context.publishing(
                correlationId,
                Objects.requireNonNullElse(valueOf(headers, MessageContext.CAUSATION_ID), correlationId),
                customerId);
    }

    private static @Nullable String valueOf(Map<String, MessageDto.HeaderValue> headers, String name) {
        var value = headers.get(name);

        return value != null
                        && value.stringValue() != null
                        && !value.stringValue().isBlank()
                ? value.stringValue()
                : null;
    }
}
