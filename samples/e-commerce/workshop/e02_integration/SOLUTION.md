# Exercise 2: Integration, the solution

Words from the kit's list used here: [our facts and their rumours](../README.md#our-facts-and-their-rumours), [summary event](../README.md#summary-event), [store subscription and checkpoint](../README.md#store-subscription-and-checkpoint), [outbox pattern](../README.md#outbox-pattern), [channel, queue and routing key](../README.md#channel-queue-and-routing-key), [predictable ids](../README.md#predictable-ids), [correlation id and causation id](../README.md#correlation-id-and-causation-id).

## 1. What stays inside, what goes out

**What you find**

- Your payment stream, `Payment-<customer id>-1`, in [pgweb](http://localhost:8081), has five events: `PaymentAuthorizationRequested`, `CheckoutSessionCreated`, `PaymentAuthorized`, `PaymentCaptureRequested` and `PaymentCaptured`. Their `message_type` is `io.eventdriven.ecommerce.payments.PaymentEvent$…`.
- [`payments-responses`](http://localhost:8090/ui/clusters/e-commerce/all-topics/payments-responses/messages), searched for your `<customer id>-1`, has two of them: `PaymentAuthorized` and `PaymentCaptured`. Their `__TypeId__` is `io.eventdriven.ecommerce.payments.external.PaymentExternalEvent$…`: another class with the same name, in a package named `external`.
- The stored `PaymentAuthorized` has `paymentId`, `authorizedAt` and `captureBefore`. The published one has `referenceId`, `paymentId` and `authorizedAt`. `referenceId`, your order's id, `urn:ecommerce:order:<customer id>-1`, is only in the published one. `captureBefore`, the provider's deadline for the charge, is only in the stored one.
- The stored `ShoppingCartCheckedOut` has only `shoppingCartId` and `checkedOutAt`. The one on [`shopping_carts-external`](http://localhost:8090/ui/clusters/e-commerce/all-topics/shopping_carts-external/messages) has `cartId`, `customerId`, `productItems`, `totalPrice` and `checkedOutAt`: everything the orders module needs to place the order.

**Why**

Each module stores events for itself: its *internal*, or private, events. They name each step the module's own rules need, with the data those rules need, such as `captureBefore`, which only the payment's decider and its expiry worker use. What a module tells the others are its *external*, or public, events, a separate set of classes. They are the module's API, and they carry what a reader needs to act, no more.

Publishing the internal events instead would make every other module depend on how payments works inside. Renaming `CheckoutSessionCreated`, splitting `PaymentCaptured` in two or adding a step would break the readers. And readers would have to rebuild state they don't own, as the cart's case shows: from the cart's internal events, orders would have to add up the products and the total itself, and miss a removed product or a changed price. So the cart publishes one event with the result. The article calls this a *summary event*: "We should provide the Summary Event that will provide the complete information needed for other modules." Totals and prices stay computed in one place, the module that owns them.

Some internal events have no external event at all: nobody outside needs `PaymentAuthorizationRequested`, `CheckoutSessionCreated` or `PaymentCaptureRequested`. The orders module publishes no external events either: no other module reacts to an order, and "an external event that nobody reads is only a guess at what someone might need", as the sample's README puts it.

In the code: the internal events are [PaymentEvent.java](../../src/main/java/io/eventdriven/ecommerce/payments/PaymentEvent.java) and [ShoppingCartEvent.java](../../src/main/java/io/eventdriven/ecommerce/shoppingcarts/ShoppingCartEvent.java); the external ones are [PaymentExternalEvent.java](../../src/main/java/io/eventdriven/ecommerce/payments/external/PaymentExternalEvent.java) and [ShoppingCartExternalEvent.java](../../src/main/java/io/eventdriven/ecommerce/shoppingcarts/external/ShoppingCartExternalEvent.java). Each module declares its external events as a sealed interface, so a reader can switch over all of them. The sample's README explains it in [Internal and external events](../../README.md#internal-and-external-events).

Read more: [Internal and external events, or how to design event-driven API](https://event-driven.io/en/internal_external_events/) and [Events should be as small as possible, right?](https://event-driven.io/en/events_should_be_as_small_as_possible/).

## 2. Who builds the public event

**What you find**

- The spans `forward PaymentExternalEventForwarder` and `forward ShoppingCartExternalEventForwarder` published your payment's answers and your cart's checkout. Each sits under the `handle` span of one stored event, such as `handle PaymentAuthorized`. The cart's `project ShoppingCartSummaries` runs first under the same parent as its forward span, because the summary is updated from `ShoppingCartCheckedOut` too. The payment's `project PaymentSummaries` runs only under `handle PaymentAuthorizationRequested`, in the checkout's trace, long before the forward spans: that event is the only one with the `referenceId`, so it's the only one the summary needs. The `PaymentAuthorized` itself gets one `handle` span for each subscription that reads it, such as `project AuthorizedPayments` under one and the forward under another. "Subscription checkpoints" lists `payments-external` and `shopping-carts-external`: the store subscriptions that run both. The spans don't carry the subscription's name; the code below does.
- `referenceId` is in the table `payment_summary`: one row per payment, with its `payment_id_value` and its `reference_id`. The cart's customer, products and total are in `shopping_cart_summary`.
- A declined card's payment ends with `PaymentTimedOut` in its stream, and its answer on `payments-responses` is `PaymentFailed`, with `referenceId`, `paymentId` and `failedAt`. `PaymentAuthorizationExpired`, when the provider's hold runs out before the charge, and `PaymentCaptureFailed`, when the provider refuses the charge, become the same `PaymentFailed`.
- The sold-out product's shipment stores `ProductWasOutOfStock`, and the rejected one stores `FulfillmentRejected`. Both are published as `ShipmentFailed`, with a `reason`: `ProductsOutOfStock` or `FulfillmentRejected`. The first order says **Out of stock** and offers to cancel; the second is canceled, and its stock released.

**Why**

A module turns its internal events into external ones in a *forwarder*: a class that reads the module's stored events, builds the external event, and publishes it. Each module that others read has one:

```mermaid
flowchart LR
    Store[("messages:<br/>PaymentAuthorized<br/>paymentId, authorizedAt, captureBefore")]
    subgraph Sub["store subscription payments-external"]
        Summaries["PaymentSummaries<br/>(projection)"]
        Forwarder["PaymentExternalEventForwarder"]
    end
    View[("payment_summary<br/>payment_id → reference_id")]
    Channel[["payments-responses:<br/>PaymentAuthorized<br/>referenceId, paymentId, authorizedAt"]]
    Store --> Summaries --> View
    Store --> Forwarder
    View -. "referenceId" .-> Forwarder
    Forwarder --> Channel
```

1. **The events are stored first.** The facade only appends events; it never publishes. That makes the event store the module's [outbox](../README.md#outbox-pattern): the event and the fact that it has to be published are written in one append.
2. **One store subscription runs a summary projection and the forwarder, in that order.** For payments it's `payments-external`, set up in [PaymentsConfig.java:156](../../src/main/java/io/eventdriven/ecommerce/payments/PaymentsConfig.java#L156) as `eventStore.subscribe("payments-external", paymentSummaries, forwarder)`. Both get each event, so the summary is up to date when the forwarder reads it.
3. **The summary keeps what the external event needs and the internal one lacks.** The internal `PaymentAuthorized` has no `referenceId`, because the payment's rules never use it once the payment is requested. [PaymentSummaries](../../src/main/java/io/eventdriven/ecommerce/payments/external/PaymentSummaries.java#L33) stores it from `PaymentAuthorizationRequested`. The cart's [ShoppingCartSummaries](../../src/main/java/io/eventdriven/ecommerce/shoppingcarts/external/ShoppingCartSummaries.java) keeps the customer, the products and the total. The entity keeps only what its decider needs; the summary keeps what the module tells others.
4. **The forwarder maps and publishes.** [PaymentExternalEventForwarder.java:56-60](../../src/main/java/io/eventdriven/ecommerce/payments/external/PaymentExternalEventForwarder.java#L56-L60) turns the internal `PaymentAuthorized` into the external one, with the `referenceId` from the summary ([:110-115](../../src/main/java/io/eventdriven/ecommerce/payments/external/PaymentExternalEventForwarder.java#L110-L115)). Three internal failures go through one method, [publishFailure](../../src/main/java/io/eventdriven/ecommerce/payments/external/PaymentExternalEventForwarder.java#L106-L108), to one `PaymentFailed`. The cart's forwarder, [ShoppingCartExternalEventForwarder.java:42-54](../../src/main/java/io/eventdriven/ecommerce/shoppingcarts/external/ShoppingCartExternalEventForwarder.java#L42-L54), checks first that the summary has reached the event it forwards ([:56-63](../../src/main/java/io/eventdriven/ecommerce/shoppingcarts/external/ShoppingCartExternalEventForwarder.java#L56-L63)), so it never sends a total from before the last change. The shipments' is [ShipmentExternalEventForwarder.java:81-108](../../src/main/java/io/eventdriven/ecommerce/shipments/external/ShipmentExternalEventForwarder.java#L81-L108).
5. **The checkpoint is saved after the publish.** A crash in between sends the event again rather than losing it, so the reader gets each external event at least once.

Why `PaymentFailed` carries no reason and `ShipmentFailed` does: the external event carries what the reader needs to decide. The order handles a timed-out, an expired and a refused payment the same way, so a reason would only invite readers to depend on payments' internals. A shipment that failed for lack of stock and one the warehouse rejected need different handling: the order cancels with a different reason, and after a rejection it still has stock reserved to release. Inside each module, the failures stay separate events, because the module itself does need to tell them apart.

In the code: the subscriptions are set up in [ShoppingCartsConfig.java:93](../../src/main/java/io/eventdriven/ecommerce/shoppingcarts/ShoppingCartsConfig.java#L93), [PaymentsConfig.java:156](../../src/main/java/io/eventdriven/ecommerce/payments/PaymentsConfig.java#L156) and [ShipmentsConfig.java:124](../../src/main/java/io/eventdriven/ecommerce/shipments/ShipmentsConfig.java#L124). The sample's README explains the summaries in [The projections behind the external events](../../README.md#the-projections-behind-the-external-events) and the outbox in [Delivering messages reliably](../../README.md#delivering-messages-reliably).

Read more: [Internal and external events, or how to design event-driven API](https://event-driven.io/en/internal_external_events/), which builds the same handler: "Takes the internal event. Loads additional data. Builds enriched external events from internal events and loaded data. Forwards it to messaging tooling."

## 3. How a message finds its queue

**What you find**

- Your payment's answers on `payments-responses` have the **Key** `ecommerce.order.<customer id>-1`: your order id, `urn:ecommerce:order:<customer id>-1`, without `urn:` and with dots.
- `orders-payments-responses` holds copies of the records on `payments-responses` whose key starts with `ecommerce.order.`, your two among them. The consumer group `orders-payments-responses-payments-responses-routing` reads `payments-responses` and writes the copies; the group `orders-payments-responses` reads the copies and hands them to the orders module.
- `payments-requests` has your order's `AuthorizePayment` and, later, its `CapturePayment`, both with the key `ecommerce.payment.<customer id>-1`, made from the payment's id: payments' commands are routed by the payment they are about. Its queue has no topic of its own: the group `payments-requests` reads the channel's topic directly.
- `payments-internal` has `ConfirmPaymentAuthorization` and `ConfirmPaymentCapture`, sent by the sandbox payment provider. The provider runs inside the shop and confirms a capture right away, so the `ConfirmPaymentCapture` send span sits under `react CaptureGatewayClient`, the payments module's call to the provider; and, for other payments, `TimeOutPayment` from the payments module's workers. They are commands to the payments module from outside the shop or from its own workers, not its internal events.
- On RabbitMQ, the exchange `payments-responses` has one binding: the queue `orders-payments-responses`, with the routing key `ecommerce.order.*`. The exchange `payments-requests` binds the queue `payments-requests` with `#`.
- For a refunds module, payments would change nothing. Refunds would send its requests with its own URN as `referenceId`, such as `urn:ecommerce:refund:42`, and bind its own queue to `payments-responses` with `ecommerce.refund.*`.

**Why**

A module publishes to a *channel*, which it owns, and reads from a *queue*, which it owns too, bound to a channel with a pattern of routing keys. The sender doesn't know who reads; each reader decides what it wants. Each module has up to three channels: `<module>-requests` for the commands others send it, `<module>-responses` or `<module>-external` for its external events, and `<module>-internal` for commands from its own workers and from the outside systems it wraps.

```mermaid
flowchart LR
    Saga["OrderSaga"] -- "AuthorizePayment<br/>key ecommerce.payment.C-1" --> Req[["payments-requests"]]
    Req -- "#" --> PQ["queue payments-requests"] --> Payments["payments module"]
    Provider["payment provider"] -- "ConfirmPaymentAuthorization" --> Int[["payments-internal"]]
    Int -- "#" --> PIQ["queue payments-internal"] --> Payments
    Payments -- "PaymentAuthorized<br/>key ecommerce.order.C-1" --> Resp[["payments-responses"]]
    Resp -- "ecommerce.order.*" --> OQ["queue orders-payments-responses"] --> Orders["orders module"]
```

**How an answer finds the module that asked.** Payments never knows that a payment is for an order. The request carries a `referenceId`, a URN of whatever asked: `urn:ecommerce:order:<customer id>-1`. Payments keeps it and puts it on every answer, and the bus makes the routing key from it: `ecommerce.order.<customer id>-1`, in [Urns.java:33-35](../../src/main/java/io/eventdriven/core/identifiers/Urns.java#L33-L35) and [PaymentsConfig.java:55-57](../../src/main/java/io/eventdriven/ecommerce/payments/PaymentsConfig.java#L55-L57). Orders binds its queue with `ecommerce.order.*`, in [OrdersConfig.java:89-97](../../src/main/java/io/eventdriven/ecommerce/orders/OrdersConfig.java#L89-L97), so it gets the answers about orders and nothing else. A new requester binds its own pattern; payments stays as it is. This is the article's point: "The payment module processes generic payment requests and publishes responses using the correlation ID for routing. It never needs to know whether a payment is for an order, reimbursement, or subscription." The sample calls that field `referenceId`, because its *correlation id* already means something else: the id of one flow. The ids are [predictable](../README.md#predictable-ids) too: the payment id is computed from the order id, `urn:ecommerce:payment:<customer id>-1`, in [Payment.java:106-113](../../src/main/java/io/eventdriven/ecommerce/payments/Payment.java#L106-L113), and the provider gets it as its session id, so its confirmation comes back with an id the shop already knows.

**The same topology on each broker.** The modules declare channels, queues and patterns once, as beans; each bus builds them its own way:

- **RabbitMQ** has routing built in. A channel is a topic exchange and a queue a quorum queue, bound with the pattern, in [RabbitMQMessageBus.java:340-356](../../src/main/java/io/eventdriven/core/messaging/rabbitmq/RabbitMQMessageBus.java#L340-L356). The exchange matches each message's routing key against the bindings and puts a copy in each matching queue.
- **Kafka** has no routing. A channel is a topic, and the routing key is the record's key, in [KafkaMessageBus.java:237](../../src/main/java/io/eventdriven/core/messaging/kafka/KafkaMessageBus.java#L237). A queue bound with `#` takes every record, so it's just a consumer group on the channel's topic. A queue bound with a narrower pattern gets a topic of its own, and a routing consumer that reads the channel's topic and copies each matching record there, in [KafkaMessageBus.java:443-454](../../src/main/java/io/eventdriven/core/messaging/kafka/KafkaMessageBus.java#L443-L454) and [KafkaMessageBus.java:474-506](../../src/main/java/io/eventdriven/core/messaging/kafka/KafkaMessageBus.java#L474-L506). The key also picks the partition, so the messages of one order stay in order.

The shop uses one broker at a time, chosen with `messaging.bus`. The modules only see the `MessageBus` interface, so nothing in them changes with the broker.

**And the `-internal` channels?** The article also gives each module an internal channel, for "modules that are part of our context or managed by our team", which "can get our internal, granular events". The shop has no such second module in any team, so no internal event is published at all; the module's own projections, workers and saga read its internal events from the event store, through store subscriptions. Its `-internal` channels carry commands instead: the outside systems' answers, such as the provider's confirmation, and the workers' commands, such as `TimeOutPayment`. They are internal in the sense that only the module itself reads them.

In the code: the routes, channels and queues of each module are in [PaymentsConfig.java:50-87](../../src/main/java/io/eventdriven/ecommerce/payments/PaymentsConfig.java#L50-L87), [ShipmentsConfig.java:41-81](../../src/main/java/io/eventdriven/ecommerce/shipments/ShipmentsConfig.java#L41-L81) and [OrdersConfig.java:66-97](../../src/main/java/io/eventdriven/ecommerce/orders/OrdersConfig.java#L66-L97). The sample's README explains them in [Channels and queues](../../README.md#channels-and-queues), with the full table of channels and queues.

Read more: [Predictable Identifiers: Enabling True Module Autonomy](https://event-driven.io/en/predictable-identifiers-enabling/), which builds the same routing with a RabbitMQ topic exchange.

## The ticket

Don't add the customer and the products to `PaymentCaptured`. Payments doesn't know them: it knows an amount and a `referenceId`, and that is what keeps it usable for any requester. Adding them would make payments depend on orders, and every new need of every reader would land in payments' event. Reading payments' internal events is worse: loyalty would depend on how payments works inside, break on every change, and still not find the customer or the products, because payments never stores them.

What loyalty needs is "an order was paid", with its customer and products. That fact belongs to the orders module, which records `OrderPaymentCaptured` and knows the customer and the products. Orders publishes no external events today, because nobody needed one. Loyalty is the first reader, so orders would add an external event, such as `OrderPaid`, with what loyalty needs, a forwarder with its summary, and a channel `orders-external` that loyalty binds its own queue to.

## Asking the agent

**Which events stayed in, which went out.** The `postgres` server reads the payment's stream in `messages`; the `kafbat` server reads `payments-responses` with the records' `__TypeId__` headers; the `grafana` server finds the `forward PaymentExternalEventForwarder` spans. On RabbitMQ, the `rabbitmq` server can't show delivered messages, so the agent has to use the spans.

Check its answer against these facts:

- `PaymentAuthorizationRequested`, `CheckoutSessionCreated` and `PaymentCaptureRequested` stayed in the payments module: they are in `messages`, and nothing on `payments-responses` has their `message_id` as its `causationId`.
- `PaymentAuthorized` and `PaymentCaptured` were published, each by a `forward PaymentExternalEventForwarder` span under the `handle` span of the stored event, and each record's `causationId` is that stored event's `message_id`.
- The published events are a different class, `PaymentExternalEvent`, in the `__TypeId__` header. They carry `referenceId`, which the stored `PaymentAuthorized` and `PaymentCaptured` don't, and the published `PaymentAuthorized` has no `captureBefore`.
- The forwarder takes `referenceId` from the `payment_summary` table. No span shows that read, so an answer that says so has to point at the table's row or the code, not at a span.

**How `PaymentAuthorized` got to orders.** The `kafbat` server shows the record's key on `payments-responses`, its copy on `orders-payments-responses`, and the two consumer groups; on RabbitMQ, the `rabbitmq` server shows the queue `orders-payments-responses` and its binding.

Check its answer against these facts:

- The channel is `payments-responses`.
- The queue is `orders-payments-responses`.
- The routing key is `ecommerce.order.<customer id>-1`, the record's key on Kafka. It is made from the `referenceId`, `urn:ecommerce:order:<customer id>-1`, not from the payment id.
- The binding is `ecommerce.order.*`.
- On Kafka, the consumer group `orders-payments-responses-payments-responses-routing` copies the record, with its key and headers, to the topic `orders-payments-responses`, and the consumer group `orders-payments-responses` reads it from there. On RabbitMQ, the exchange `payments-responses` puts the message into the queue, with no copy and no extra consumer.

## Wrap up

- A module keeps its internal events to itself and publishes external events, separate classes built for their readers. A forwarder builds them from the stored events and a summary, in a store subscription, after the events are stored.
- Payments and shipments never mention an order: they take a `referenceId` URN and route their answers by it. A new requester needs no change in them.
- The loyalty team gets an external event from the module that owns the fact, orders, not more fields in payments' events or payments' internal events.
