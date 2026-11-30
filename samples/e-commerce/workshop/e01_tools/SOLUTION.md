# Exercise 1: Tools, the solution

Words from the kit's list used here: [correlation id and causation id](../README.md#correlation-id-and-causation-id), [trace context](../README.md#trace-context), [store subscription and checkpoint](../README.md#store-subscription-and-checkpoint), [revision and global position](../README.md#revision-and-global-position).

## 1. One purchase in every tool

**What you find**

- **Tempo:** two traces, **Check out** and **Pay now**. Every click is its own request and starts its own trace, but the query finds only the traces with a span on your order's stream. The checkout trace goes from the cart's `ShoppingCartCheckedOut` to the orders module, which places the order, and on to the payment and shipment modules, which get `AuthorizePayment` and `ReserveStock`. The **Pay now** trace is the longer one. The payment on the sandbox page and **Send** on the warehouse page start short traces of their own, but each sends a command from outside the shop to a stream that already has events: the payment's and the shipment's. Such a command continues the trace and the correlation id of the last event in that stream. So the authorization, the confirmation, the package sent, the capture and the completed order are all in the **Pay now** trace. `{ span.customerId = "<customer id>" }` finds every trace of yours, the **Add to cart** ones too. On Kafka, a span named `<queue> process`, such as `orders-payments-responses process`, is a module taking a message from the broker. It sits under the `payments-responses send` span that put the message there.
- **pgweb:** the events of the four streams in `messages`, ordered by `global_position`. First the products added to the cart and `ShoppingCartCheckedOut`. Then `OrderPlaced`, `PaymentAuthorizationRequested`, `StockReserved` and `OrderStockReserved`. After **Pay now**: `CheckoutSessionCreated`, `PaymentAuthorized`, `OrderPaymentAuthorized`, `OrderConfirmed` and `FulfillmentRequested`. After **Send**: the package sent, the payment captured, and the order completed. The two flows run side by side, so if you clicked **Pay now** right after the checkout, `CheckoutSessionCreated` can come before `OrderStockReserved`. Each event's `message_metadata` holds the correlation id, the causation id, the customer id, and the trace and span ids.
- **Kafbat UI:** your messages on `shopping_carts-external` (the cart's `ShoppingCartCheckedOut` for the other modules), `orders-internal` (the commands the orders module sends to itself), `payments-requests`, `payments-responses`, `shipments-requests` and `shipments-responses`. Each message's headers carry its id in `messageId`, its type in `__TypeId__` and the trace context in `traceparent`. The correlation id, the causation id and the customer id are each in a header of their own, `correlationId`, `causationId` and `customerId`, and again in `baggage`, the trace context's values.
- **The views:** your order is in `order_status`, as **Completed**, with the carrier and the tracking number, and in `customer_order`. `processor_checkpoints` has one row per store subscription, such as `order-statuses` and `payments-external`, with how far each one has read. A subscription reads only the event types it handles, so its checkpoint stays at the last of those. A checkpoint behind the store's last position isn't lag when no event of its types came after it.
- **Purchases dashboard:** the completed orders and the revenue grow, but they count every customer, the shopper's customers too. Nothing on it says which order is yours.
- **RabbitMQ:** the management UI shows the queues and how many messages wait in each. It doesn't show your purchase's messages: RabbitMQ deletes a message once it is consumed. Afterwards, only the spans show them.

**Why**

Each tool answers a different question. The dashboard tells you *how many* orders completed, across all customers. The traces tell you *how* each request went through the modules. The stored events tell you *what* the shop recorded, and in which order. The broker shows the messages between the modules. The checkpoints tell you how far each reader of the event store has got.

The spans carry business details because the sample adds them: the stream name, the command type and the stream's version before and after each command, and the ids from each message. The dashboard counts orders when their events are stored, so the count doesn't go up again when a reader handles an event twice.

In the code: the business details on the spans come from [CommandHandler.java:120-145](../../src/main/java/io/eventdriven/core/commands/CommandHandler.java#L120-L145) and [MessageContext.java:152-159](../../src/main/java/io/eventdriven/core/messaging/MessageContext.java#L152-L159). The dashboard's order counts come from the events counted at each append in [EventStoreObservations.java:84-93](../../src/main/java/io/eventdriven/core/eventstore/EventStoreObservations.java#L84-L93), and the revenue from [OrderMetrics.java:59](../../src/main/java/io/eventdriven/ecommerce/orders/OrderMetrics.java#L59).

Read more: [When Logs and metrics are not enough](https://event-driven.io/en/when-logs-and-metrics-arent-enough/) on metrics compared with traces, and [Why to measure and make our system observable?](https://event-driven.io/en/why-to-measure-and-make-our-system/) on measuring what answers a business question.

## 2. Answer from the documentation only

**What you find**

1. **Who reads `PaymentFailed`?** The orders module. In EventCatalog, the event's page lists the orders service as a consumer. In Springwolf, the orders document has `PaymentFailed` as a message it receives on `orders-payments-responses`.
2. **Which queue is bound to `payments-responses`, and with which pattern?** `orders-payments-responses`, with the pattern `ecommerce.order.*`. Springwolf's orders document says so in the channel's description: "Bound to `payments-responses` with `ecommerce.order.*`." EventCatalog's channel page says the same.
3. **Which team owns shipments?** The team `shipments`. In EventCatalog, the shipments service lists it as the owner, and **Teams** › **Shipments** describes it.
4. **What does *capture* mean in payments?** Taking the money that was held. The shop captures a payment only after the package has left, so it never charges for products it didn't send. It's in EventCatalog, in the payments domain's ubiquitous language.
5. **Which endpoint cancels an order, and what does it answer?** `POST /customers/{customerId}/orders/{orderId}/cancel`, which Swagger UI lists as `CancelOrder`. It answers `202 Accepted`: the request was received, and the order decides later whether it can cancel. The order page shows the result.

**Why**

The messages between modules are a public API, like the web API, so they are documented where other teams can find them. The documents are generated from the code: Springwolf builds one AsyncAPI document per module from the code that sends and receives messages, springdoc builds the OpenAPI document of the web API, and the build turns both into EventCatalog. So the catalog says what the code does. The teams and the ubiquitous language are written by hand.

In the code: the build steps that fetch the documents and build EventCatalog are in [build.gradle:236-270](../../build.gradle#L236-L270). The sample's README explains them in [Documenting the messages](../../README.md#documenting-the-messages).

Read more: [Documenting Event-Driven Architecture with EventCatalog](https://event-driven.io/en/documenting-event-driven-architecture/).

## 3. The agent can't change anything

**What you find**

- The Grafana server runs with `--disable-write`, so it has no tools that create or change dashboards, alerts or incidents.
- The Postgres server runs in restricted mode and logs in as a database user that can only read. "Add a table" ends with an error.
- Kafbat UI's cluster is read-only. Asking it to create a topic ends with "This cluster is in read-only mode."
- The RabbitMQ server runs without its tools that change anything, so it can't publish, create or delete. One way to change something is left: reading a message with the `ackmode` `ack_requeue_false` removes it from the queue. The agent's instructions in `AGENTS.md` tell it to use `ack_requeue_true`, which puts the message back.

## Asking the agent

**Finding your purchase in every server.** Each server shows one part:

- The `grafana` server finds the traces with the same TraceQL query you used in Tempo.
- The `postgres` server reads the events of the four streams from `messages`, the views such as `order_status`, and `processor_checkpoints`. The payment and shipment ids are in the order's events.
- The `kafbat` server reads your messages, with their headers, on the six topics. On RabbitMQ, the `rabbitmq` server shows only the queues and how many messages wait in them, because your purchase's messages were consumed and deleted.

**The purchase flow, step by step.** Check its answer against these facts:

- The customer is charged when the payment is captured, after the package was sent. The payment stream has `PaymentAuthorized` after **Pay now**, which only holds the money, and `PaymentCaptured` after `PackageWasSent`. The sample's README explains why in [Reserve first, charge last](../../README.md#reserve-first-charge-last).
- The modules don't call each other. Every step between them goes through the broker, and the spans show the message in between.
- On RabbitMQ, no server can list the purchase's messages afterwards. Only the spans show them.
- Every step should name the call that showed it. For a step without one, ask "which call showed you that?".
