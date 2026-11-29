# Exercise 4: Delivery guarantees, the solution

Words from the kit's list used here: [at-least-once delivery](../README.md#at-least-once-delivery), [idempotent handling](../README.md#idempotent-handling), [outbox pattern](../README.md#outbox-pattern), [store subscription and checkpoint](../README.md#store-subscription-and-checkpoint), [dead letter](../README.md#dead-letter), [revision and global position](../README.md#revision-and-global-position), [correlation id and causation id](../README.md#correlation-id-and-causation-id).

## 1. Dan's authorization comes twice

**What you find**

- `payments-responses` has **two** messages of Dan's `PaymentAuthorized`, with the **same** `messageId`.
- Loki shows "Subscription 'payments-external' failed; it continues from its checkpoint in … ms". The store subscription `payments-external` reads the payment module's events and sends its answers to the other modules. It had already sent Dan's `PaymentAuthorized` when its transaction failed, before it could save its checkpoint. So it read the same event again from its old checkpoint, and sent it again.
- Both `forward PaymentExternalEventForwarder` spans succeeded. The failure came after the handler, when the transaction was committed. The store subscription's `handle PaymentAuthorized` span, the parent of the first forward span, has the error, and the log says what the subscription did next.
- The orders module handled two `RecordOrderPaymentAuthorization` commands. The first stored `OrderPaymentAuthorized`, and `OrderConfirmed` too if his stock was already reserved: for example from version `0` to `1`, or from `1` to `3`. The second has the same version before and after, and stored nothing.

**Why it did no harm**

The subscription sends the message first and saves its checkpoint after. If it fails in between, it sends the message again rather than lose it: that is at-least-once delivery. The message's id comes from the stored event, so the copy has the same id. And the orders module's handling is idempotent, as exercise 3 showed: the second copy stored nothing. At-least-once delivery plus idempotent handling has the same effect as delivering exactly once. Nothing needs to change.

In the code: the handler and the checkpoint share one transaction in [SubscriptionCheckpoints.java:33-45](../../src/main/java/io/eventdriven/core/subscriptions/SubscriptionCheckpoints.java#L33-L45), the message id comes from the event's id in [MessageContext.java:78-85](../../src/main/java/io/eventdriven/core/messaging/MessageContext.java#L78-L85), and a failed subscription logs and continues from its checkpoint in [PostgreSQLSubscription.java:150-157](../../src/main/java/io/eventdriven/core/eventstore/postgresql/PostgreSQLSubscription.java#L150-L157).

Read more: [Checkpointing the message processing](https://event-driven.io/en/checkpointing_message_processing/), on why a crash between the work and the checkpoint repeats the work, and [Outbox, Inbox patterns and delivery guarantees explained](https://event-driven.io/en/outbox_inbox_patterns_and_delivery_guarantees_explained/), on the three guarantees.

## 2. Eva's order stays in Processing

**What you find**

- The `ReserveStock` of Eva's order was handled **three times**: once, then again 1 to 1.5 seconds later, then again 1 to 3 seconds later. The wait doubles each time, from 1 second, and a random part, the jitter, keeps many failing messages from retrying at the same moment. Each try failed, because the warehouse's stock check failed for her.
- After the last try, it went to `shipments-requests-dlt` on Kafka, with the error message in the `kafka_dlt-exception-message` header. On RabbitMQ, it is in `shipments-requests-dlq`, and only its `x-death` header says what happened: rejected, from which queue, and how many times. RabbitMQ doesn't keep the error message.
- The alert **Dead letters** fired at once. Eva's order stays in **Processing**: she paid, but nobody reserved her products.
- After you turn the fault off and publish the same `ReserveStock` again, the stock is reserved, and her order is confirmed. After you send her package, the payment is captured, and her order completes.
- The events that your publish caused carry Eva's correlation id and her customer id, taken from the headers you gave. The trace is a new one, started by your request to Springwolf. Without the headers, Springwolf UI publishes the message as a new request with a new correlation id and no customer. The events after it, up to her completed order, would take those over, so a search by her correlation id or her customer id wouldn't find the end of her purchase. Whoever sends a dead letter again is part of the flow, and has to give the message the ids of the flow it belongs to.
- If the 10 minutes after her payment pass first, the provider's hold ends. The payment records `PaymentAuthorizationExpired`, the order records `OrderPaymentFailed` and `OrderCanceled`, and the shipment releases the stock. The same happens to your own order when nobody sends its package in time. Publishing `ReserveStock` after that changes nothing: the order is already canceled.

**Does anything need to change?**

Not in the code. The failure outside the shop had to stop, and someone had to send the message again. A dead letter is the right place for a message like this reservation, which doesn't depend on the order of other messages: setting it aside lets the other customers' messages through. A message that can't even be read goes to the dead letters at once, without retries, because retrying can't help. A dead letter has a deadline, though: the provider held Eva's money for 10 minutes only. A message set aside costs nothing only while someone handles it in time; after that, the sale is lost. For messages that must be handled in order, such as the events of one stream, a dead letter would break the order. That is why the store subscriptions don't have one: see task 4.

In the code: the retries and the dead letters are in [KafkaMessageBus.java:520-544](../../src/main/java/io/eventdriven/core/messaging/kafka/KafkaMessageBus.java#L520-L544) and [RabbitMQMessageBus.java:454-462](../../src/main/java/io/eventdriven/core/messaging/rabbitmq/RabbitMQMessageBus.java#L454-L462). On RabbitMQ, the message is rejected without being put back in its queue, in [RabbitMQMessageBus.java:421](../../src/main/java/io/eventdriven/core/messaging/rabbitmq/RabbitMQMessageBus.java#L421).

Read more: [Requeuing Roulette in Event-Driven Architecture and Messaging](https://event-driven.io/en/requeuing_roulette_in_messaging/), on why putting a message back in its queue breaks the order and can block the messages behind it, and [On rebuilding read models, Dead-Letter Queues and Why Letting Go is Sometimes the Answer](https://event-driven.io/en/rebuilding_read_models_skipping_events/), which builds the same kind of place for events that couldn't be handled: "essentially a Dead Letter Queue (DLQ)".

## 3. The broker is unreachable

**What you find**

- **You can check out.** The cart stores `ShoppingCartCheckedOut` in the event store, which doesn't need the broker. But the order doesn't appear: the store subscription `shopping-carts-external` can't send the event to the orders module. Paying on the sandbox page fails, because the provider's confirmation goes over the broker, and the page shows an error.
- **Subscription lag** grows for `shopping-carts-external`, the store subscription that sends the carts' events to the broker. The other `*-external` subscriptions have little to send: while no checkout reaches the orders module, no order is placed, and no payment or shipment starts. After a minute, the alert **Views falling behind** fires and names them.
- Loki shows the errors from sending, and each subscription's "failed; it continues from its checkpoint".
- `messages` has your `ShoppingCartCheckedOut`. When you run "Subscription checkpoints" twice, a minute apart, those subscriptions' `last_processed_position` stays the same, while `last_position_in_store` grows with every checkout.
- When the outage ends, the subscriptions continue from their checkpoints and send everything that waited. The waiting orders are placed, and the lag goes down. An order's `placedAt` is when the orders module placed it, after the outage, not when you checked out: the checkout is in the cart's `ShoppingCartCheckedOut`.
- If you stop the real broker with `docker compose stop kafka`, the Kafka client's own error shows in the logs: sending fails after 4 seconds, with "Expiring 1 record(s) for <topic>-<partition>:4000 ms has passed since batch creation". The consumers losing their connection doesn't show, because the client logs it as a warning, and the shop logs only the errors of its libraries. When the broker is back, the orders are placed the same way.

**Why nothing was lost**

A subscription moves its checkpoint only after it sent the message. While the broker is down, the events stay in the event store and wait. That is the outbox pattern, with the event store as the outbox: the shop stores the change and the message to send in one write, and sends later. Nothing needs to change.

The sample's README explains it in [Delivering messages reliably](../../README.md#delivering-messages-reliably). Read more: [Outbox, Inbox patterns and delivery guarantees explained](https://event-driven.io/en/outbox_inbox_patterns_and_delivery_guarantees_explained/).

## 4. Finn's event stops the order statuses

**What you find**

- Your new order's page stays at "Your order is being placed", and `OrderStatus` answers `503` with `Retry-After`. The order statuses stopped updating, for everyone after Finn. Your list of orders does show the new order: it's another view, `customer_order`, fed by its own subscription, `customer-orders`. Only the order statuses stopped.
- **Subscription lag** grows for `order-statuses`, **Views falling behind** fires for it, and Loki shows its error after each retry. The log line "is failed on the event at Checkpoint[…]" names the position of the event it waits on, Finn's; the checkpoint stored in `processor_checkpoints` is the position before it.
- The `order-statuses` checkpoint stays just before Finn's event. A subscription reads events in the order of `(transaction_id, global_position)`, and the first event after the checkpoint in that order is Finn's `OrderConfirmed`. This query finds it:

  ```sql
  select m.stream_id, m.message_type
  from messages m join processor_checkpoints c on c.processor_id = 'order-statuses'
  where (m.transaction_id, m.global_position)
        > (c.last_processed_transaction_id::text::xid8, c.last_processed_position)
  order by m.transaction_id, m.global_position
  limit 1;
  ```

- When you turn the fault off, the subscription continues from its checkpoint, catches up, and every order status is right.

**Does anything need to change?**

Yes: the failing write has to be fixed. Until it is, a reader that can't handle an event has two options, each with a cost:

- **Stop and retry it,** as the shop does. Every order status after Finn's waits, but the view is never wrong, and the lag, the alert and the log show where it stopped. After three failures on the same event, the subscription also reports itself as failed, in the metric `eventdriven_subscription_failed` and in the log.
- **Set the event aside, record that it was skipped, and process it later.** The other customers' statuses keep updating, but Finn's order is wrong until someone replays his event. That only works if someone watches what was set aside: "A DLQ is only helpful if it's monitored, processed, and understood why messages end up there. Otherwise, it's just a fancy way to lose data slowly rather than immediately." ([On rebuilding read models, Dead-Letter Queues and Why Letting Go is Sometimes the Answer](https://event-driven.io/en/rebuilding_read_models_skipping_events/))

The shop stops, because each order status is built from the events before it, in order. Skipping an event silently, with no record, isn't an option: the view would miss Finn's confirmation, and nothing would say so.

In the code: the order of reading is in [PostgreSQLSubscription.java:32-34](../../src/main/java/io/eventdriven/core/eventstore/postgresql/PostgreSQLSubscription.java#L32-L34).

Read more: [Checkpointing the message processing](https://event-driven.io/en/checkpointing_message_processing/).

## The ticket

The order pages stopped because the store subscription `order-statuses` can't write Finn's confirmed order, and it doesn't skip an event it can't handle. Every order status after Finn's waits behind it. The pages update again once the write works: the subscription then catches up from its checkpoint.

For the four tasks: Dan's copy, Eva's dead letter and the outage need no change in the code, although Eva's message had to be sent again by hand, within her payment's 10 minutes. Finn's case needs the failing write fixed.

## Asking the agent

**Why Dan's `PaymentAuthorized` came twice.** The `grafana` server shows the `payments-external` error in Loki. The `postgres` server shows that subscription's checkpoint. On Kafka, the `kafbat` server shows the two messages with one `messageId`. On RabbitMQ, the `grafana` server shows two spans that took the same message from the queue.

Check its answer against this fact: both forward spans succeeded. The failure came after them, when the transaction was committed, and the `handle PaymentAuthorized` span around the first one shows it.

**What happened to Eva's order.** On Kafka, the `kafbat` server reads the dead letter on `shipments-requests-dlt`, with the error message in its header. On RabbitMQ, the `rabbitmq` server reads it from `shipments-requests-dlq`, where only `x-death` says it was rejected, not why.

Check its answer against this fact: the servers can't send anything. You send the message again in Springwolf UI, after the fault is off.

**Why orders don't appear during the outage.** The `postgres` server shows the subscriptions' checkpoints against the highest `global_position` in `messages`, twice, a minute apart. The `grafana` server shows the lag and the errors. After the outage, the `kafbat` server shows the consumer lag, and the `rabbitmq` server the queue depths.

Check its answer against this fact: no event was lost. The newest events in `messages` kept growing while the checkpoints stood still, so the events were stored and waited.

**Why the order statuses stopped.** The `grafana` server shows the `order-statuses` lag and error. The `postgres` server runs the query above, which returns one of Finn's order streams, `Order-d71184be-e623-4535-a812-00c73266270d-<n>`, and `OrderConfirmed`.

Check its answer against this fact: skipping the event silently isn't a fix, because the view would miss Finn's confirmation and nothing would say so. Setting it aside is an option only with a record of the skip and someone who replays it.
