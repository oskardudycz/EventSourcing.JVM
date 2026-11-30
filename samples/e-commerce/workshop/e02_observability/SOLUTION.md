# Exercise 2: Observability, the solution

Words from the kit's list used here: [correlation id and causation id](../README.md#correlation-id-and-causation-id), [trace context](../README.md#trace-context), [outbox pattern](../README.md#outbox-pattern), [dead letter](../README.md#dead-letter).

## 1. What the dashboards and alerts say about Ben

**What you find**

Nothing. Ben's order completed, so the [Purchases](http://localhost:3000/d/purchases) dashboard counts it like any other, and none of the [alert rules](http://localhost:3000/alerting/list) fires. Every message was handled, and every number the dashboards and alerts watch is normal.

To catch Ben's case, an alert would have to watch for something like "a span that takes a message from `payments-responses` and has no parent". Nobody writes that alert before they have seen the problem.

**Why**

Dashboards and alerts answer questions you thought of in advance: the alerts in [observability/alerting/ecommerce.yaml](../../observability/alerting/ecommerce.yaml) watch for failing payments, refused captures, money lost, a broken checkout, views falling behind, dead letters, failing commands and HTTP errors. Ben's case isn't one of them. A question you didn't think of in advance needs the traces, where you can ask it after the fact. That is why support found Ben's case, and no alert did.

Read more: [Making your system observability predictable](https://event-driven.io/en/making-your-system-observability/), which says "Predefined dashboards showing metrics are great for tracking known unknowns", and [When Logs and metrics are not enough](https://event-driven.io/en/when-logs-and-metrics-arent-enough/).

## 2. Follow the ids of your purchase

**What you find**

- **Two correlation ids,** leaving out the products you added, because each **Add to cart** starts its own.
  - **Check out** starts the first. `ShoppingCartCheckedOut`, `OrderPlaced`, `PaymentAuthorizationRequested`, `StockReserved` and `OrderStockReserved` share it, and so do the commands between them: `PlaceOrder`, `AuthorizePayment` and `ReserveStock`.
  - **Pay now** starts the second, with `CheckoutSessionCreated`. `PaymentAuthorized`, `OrderPaymentAuthorized`, `OrderConfirmed` and everything after them share it.
  - The order is confirmed by whichever answer comes last, the payment's or the stock's, and `OrderConfirmed` and everything after it take that answer's id. If you paid before the stock was reserved, they carry the checkout's id instead. Ben's purchase shows that: his payment was authorized before his stock was reserved.
- **The causation ids:** each event's causation id is the id of the message that caused it, and none of those messages is in the database. An event stored by a handler points to the command it handled. Commands aren't stored: they only travel over the broker. You find their ids in [Tempo][tempo], as `messaging.message.id` on the span that handled them (`{ span.messaging.message.id = "<causation id>" }`), and on the broker, as `messageId`. A command in turn points to the message that caused it, often a record on another module's channel, such as the `ShoppingCartCheckedOut` on `shopping_carts-external` that caused `PlaceOrder`. That record has its own `messageId` and points to the stored event it was sent for. So a chain goes stored event, record on the broker, command, stored event. The first message of a flow, stored by an HTTP request, has the same causation id as its correlation id.
- **The id that is in none of your events:** when you pay on the sandbox page, the provider's page sends `ConfirmPaymentAuthorization` with a new correlation id, because it's a request from outside that knows nothing about your purchase. The `handle ConfirmPaymentAuthorization` span in the sandbox page's trace carries that id. The handler then changes your payment's stream. A command from outside takes over the trace and the ids of the last event in the stream it changes, so the second `handle ConfirmPaymentAuthorization` span sits in the **Pay now** trace, under the span that stored `CheckoutSessionCreated`. It, and the events it stores, carry **Pay now**'s id. **Send** on the warehouse page works the same way: its span carries the request's own id, and the events it causes carry the id of the shipment stream's last event.

**Why**

Each message points back to the one that caused it, and all of them carry the correlation id of the click that started the flow. Only the events are stored:

```mermaid
flowchart LR
    Checkout["Check out:<br/>HTTP request"] --> Cart[("ShoppingCartCheckedOut<br/>stored event")]
    Cart --> Record[["ShoppingCartCheckedOut<br/>record on shopping_carts-external"]]
    Record --> Place[["PlaceOrder<br/>command on orders-internal"]]
    Place --> Placed[("OrderPlaced<br/>stored event")]
```

Each arrow is a causation id, read backwards: `OrderPlaced`'s causation id is `PlaceOrder`'s message id, and so on. The first event's causation id is its own correlation id.

While a message is handled, the shop keeps its correlation and causation ids in OpenTelemetry's *baggage*: values that travel with the trace context. Every event stored and every message sent during that time takes its ids from there. Spring Boot does the rest from its configuration: it sends the fields named in `management.tracing.baggage.remote-fields` with each message, as headers, and puts the fields in `tag-fields` on each span, as attributes. That is why the broker's records carry `correlationId`, `causationId` and `customerId` headers, and why Tempo finds a span by `span.customerId`. A command from outside takes over the ids of the stream it changes, so the provider's confirmation joins your purchase's flow instead of starting a new one.

The baggage settings are in [application.properties:63-67](../../src/main/resources/application.properties#L63-L67). Docs: [Spring Boot: Baggage](https://docs.spring.io/spring-boot/reference/actuator/tracing.html#actuator.micrometer-tracing.baggage).

In the code: the ids pass through [MessageContext.java:64-85](../../src/main/java/io/eventdriven/core/messaging/MessageContext.java#L64-L85), and a command from outside takes over the stream's ids in [CommandHandler.java:178-183](../../src/main/java/io/eventdriven/core/commands/CommandHandler.java#L178-L183). The sample's README explains it in [Seeing what happens: traces, metrics and logs](../../README.md#seeing-what-happens-traces-metrics-and-logs).

Read more: [Set up OpenTelemetry with Event Sourcing and Marten](https://event-driven.io/en/set_up_opentelemetry_wtih_event_sourcing_and_marten/), which uses the same ids with another event store.

## 3. Ben's broken trace

**What you find**

- Ben's purchase, found with [`{ span.customerId = "de5ea32a-c6a2-45b7-8ad2-c8dec11c76d1" }`][ben], has **two traces that a normal one doesn't have**, and they don't start with an HTTP request. One starts at `orders-payments-responses process`, where the orders module took Ben's `PaymentAuthorized` from the broker. The other starts the same way, for `PaymentCaptured`. In a normal purchase, these spans sit under the `payments-responses send` span that put the message on the broker.
- **The ids are still there.** In `message_metadata`, `OrderPaymentAuthorized` has the same correlation id as `PaymentAuthorized`, and its causation id points to the command the answer caused. On the broker, in [Kafbat UI](http://localhost:8090), Ben's messages still have `messageId`, the `correlationId`, `causationId` and `customerId` headers, and `baggage` with the same ids.
- **What is missing:** Ben's messages on [`payments-responses`](http://localhost:8090/ui/clusters/e-commerce/all-topics/payments-responses/messages), found with `de5ea32a-c6a2-45b7-8ad2-c8dec11c76d1-1` in **Search**, have no `traceparent` header. Other customers' messages have it. Without it, the orders module can't join its span to the trace the message came from, so it starts a new trace.
- **On RabbitMQ:** the spans that took Ben's answers from the queue, named `orders-payments-responses receive`, have no parent and start the two extra traces. Another customer's have the `payments-responses send` span as their parent.
- **One query for all of Ben's spans:** the spans of his requests and messages carry the customer id, so `{ span.customerId = "de5ea32a-c6a2-45b7-8ad2-c8dec11c76d1" }` finds them, in every trace. It misses one trace: the payment on the sandbox page, because the provider's request knows nothing about the customer. Its events are found anyway, in the **Pay now** trace.

**Why**

The shop sends two things with each message: the trace context, in the `traceparent` header, and its own correlation and causation ids, in `baggage` and in the stored events. They travel apart, so one can break while the other holds. Here, the scenario removes `traceparent` from Ben's payment answers. In real systems, the same happens when a message is sent or passed on by something that doesn't copy the trace context: an older version of the module that sends it, an older client library, a bridge between two brokers, a batch job, or an outbox that doesn't copy the headers.

In the code: the brokers copy `traceparent` into each message's headers in [KafkaMessageBus.java:169-171](../../src/main/java/io/eventdriven/core/messaging/kafka/KafkaMessageBus.java#L169-L171) and [RabbitMQMessageBus.java:552](../../src/main/java/io/eventdriven/core/messaging/rabbitmq/RabbitMQMessageBus.java#L552), unless the scenario removed it with [MessageContext.java `withoutTraceContext`](../../src/main/java/io/eventdriven/core/messaging/MessageContext.java#L131).

## The ticket

Nothing needs to change. Ben's trace fell apart because two of his messages lost their `traceparent` header on the way. The trace is a tool for finding out what happened, and losing it makes that harder. But the purchase completed, and the correlation and causation ids still link every message of it. Searching Tempo by Ben's customer id or by his correlation ids finds every piece.

## Asking the agent

**The chain of your purchase.** The `postgres` server shows the events of your four streams with their correlation and causation ids. The commands aren't stored, so their ids come from the spans, through the `grafana` server.

Check its answer against these facts:

- There are two correlation ids, one from **Check out** and one from **Pay now**, plus one for each **Add to cart**.
- `PlaceOrder`, `AuthorizePayment` and the other commands are not in the database. An answer that shows them as stored events has nothing behind it.

**Ben's extra traces.** The `grafana` server shows that each extra trace starts at a span without a parent. On Kafka, the `kafbat` server shows Ben's messages on `payments-responses` without `traceparent`.

Check its answer against these facts:

- The missing header is `traceparent`. `messageId` and `baggage` are still there.
- No message was lost: the stored events show every step, and the order completed.
- On RabbitMQ, the `rabbitmq` server only sees messages still in a queue, so it can't show Ben's headers. The answer can point to the spans without a parent, and should say it can't show where the header was lost.

[tempo]: http://localhost:3000/explore?schemaVersion=1&orgId=1&panes=%7B%22a%22%3A%7B%22datasource%22%3A%22tempo%22%2C%22queries%22%3A%5B%7B%22refId%22%3A%22A%22%2C%22datasource%22%3A%7B%22type%22%3A%22tempo%22%2C%22uid%22%3A%22tempo%22%7D%2C%22query%22%3A%22%22%2C%22queryType%22%3A%22traceql%22%2C%22limit%22%3A20%2C%22tableType%22%3A%22traces%22%7D%5D%2C%22range%22%3A%7B%22from%22%3A%22now-6h%22%2C%22to%22%3A%22now%22%7D%7D%7D
[ben]: http://localhost:3000/explore?schemaVersion=1&orgId=1&panes=%7B%22a%22%3A%7B%22datasource%22%3A%22tempo%22%2C%22queries%22%3A%5B%7B%22refId%22%3A%22A%22%2C%22datasource%22%3A%7B%22type%22%3A%22tempo%22%2C%22uid%22%3A%22tempo%22%7D%2C%22query%22%3A%22%7B%20span.customerId%20%3D%20%5C%22de5ea32a-c6a2-45b7-8ad2-c8dec11c76d1%5C%22%20%7D%22%2C%22queryType%22%3A%22traceql%22%2C%22limit%22%3A20%2C%22tableType%22%3A%22traces%22%7D%5D%2C%22range%22%3A%7B%22from%22%3A%22now-6h%22%2C%22to%22%3A%22now%22%7D%7D%7D
