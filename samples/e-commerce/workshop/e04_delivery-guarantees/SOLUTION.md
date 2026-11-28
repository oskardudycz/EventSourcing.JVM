# Exercise 4: Delivery guarantees, the solution

## 1. Dan's authorization comes twice: at-least-once delivery

- `payments-responses` has **two** records of Dan's `PaymentAuthorized`, with the **same** `messageId`.
- Loki shows "Subscription 'payments-external' failed; it continues from its checkpoint in … ms". The store subscription `payments-external` runs the forwarder that publishes the payments module's answers. Its transaction failed *after* the forwarder had published, before the checkpoint was saved. The subscription rolled back and delivered the same event again, so the forwarder published again.
- The two `forward PaymentExternalEventForwarder` spans both succeeded. The failure is in the log, not in a span: it happened after the handler, when the transaction committed.
- The orders module handled two `RecordOrderPaymentAuthorization` commands. The first appended `OrderPaymentAuthorized` and `OrderConfirmed`; the second, at the same version, appended nothing.
- **Absorbed.** The forwarder publishes before the checkpoint is stored, so a crash in between publishes again instead of losing the message. The message id comes from the stored event, so the second publication has the same id. And the orders module's handlers are idempotent ([exercise 3](../e03_idempotency/)). At-least-once delivery plus idempotent handlers gives the effect of exactly once.

## 2. The broker is unreachable: the event store as the outbox

- **Checking out works** (`202`): the cart appends `ShoppingCartCheckedOut` to the event store, which doesn't need the broker. The order doesn't appear, because the forwarder `shopping-carts-external` can't publish the event to the orders module. Paying on the sandbox page fails: the provider's confirmation is published on the bus, and the page shows an error. The saga's commands can't go out either.
- **Subscription lag** grows for the forwarders, such as `shopping-carts-external`, and **Views falling behind** fires for them after a minute, naming the subscription.
- Loki shows the publish errors and each forwarder's "failed; it continues from its checkpoint".
- `messages` has your `ShoppingCartCheckedOut`. In "Subscription checkpoints", the forwarders' `last_processed_position` stays the same a minute later, while `last_position_in_store` grows with every checkout.
- After the switch is off, the forwarders retry from their checkpoints, publish everything that waited, every waiting order is placed, and the lag drops.
- **Absorbed.** A forwarder's checkpoint moves only after its publish succeeded, so the events wait in the store until the broker is back. Nothing is lost, and nothing is published twice except after a failure like Dan's.
- With `docker compose stop kafka`, the client's own errors show in the logs: Kafka sends fail after about 4 seconds (the publish timeout of 10 seconds, shared between waiting for the broker and the delivery), and the consumers lose their connection. When the broker is back, the orders are placed the same way.

## 3. Eva's reservation ends in a dead letter: retries and dead letters

- The `ReserveStock` of Eva's order was handled **three times**: the first attempt and two retries with back-off, the first retry after about 1 second, the second about 2 seconds later. Each failed, because the warehouse's stock check failed for her.
- After the last attempt it went to `shipments-requests-dlt` on Kafka, with the exception in the `kafka_dlt-exception-message` header. On RabbitMQ it is in `shipments-requests-dlq`, and only the `x-death` header says why (rejected, from which queue, how often), without the exception text.
- **Dead letters** fired at once. Eva's order stays in **Processing**: paid, but nobody reserved the products.
- After the fault is off, publishing the same `ReserveStock` again reserves the stock, and her order goes on to be confirmed.
- **To fix:** nothing in the code. The outside failure had to stop, and someone had to send the message again. A dead letter is right for a message that doesn't depend on the order of others, like this reservation: setting it aside lets the other customers' messages through. A message that can't even be read is dead-lettered at once, without retries, because retrying can't help. For messages whose order matters, such as the events of one stream, a dead letter would break the order, which is why the store subscriptions don't have one (next task).

## 4. Finn's event stops the order statuses: order over availability

- New orders stay at "Your order is being placed", and `GetOrderStatus` answers `503` with `Retry-After` while the view is behind: the order status view stopped, for everyone after Finn.
- **Subscription lag** grows for `order-statuses`, **Views falling behind** fires for it, and Loki shows its error after each back-off.
- The `order-statuses` checkpoint stays just before Finn's event. The first event after it, in `(transaction_id, global_position)` order, is Finn's `OrderConfirmed`:

  ```sql
  select m.stream_id, m.message_type
  from messages m join processor_checkpoints c on c.processor_id = 'order-statuses'
  where (m.transaction_id, m.global_position)
        > (c.last_processed_transaction_id::text::xid8, c.last_processed_position)
  order by m.transaction_id, m.global_position
  limit 1;
  ```

- After the fault is off, the subscription goes on from its checkpoint, catches up, and every order status is right.
- **To fix:** the failure has to stop. A store subscription keeps the order of the events, because a view is built from them in order: an order's status after `OrderConfirmed` depends on the events before it. Skipping Finn's event would give a view that silently misses his confirmation, and maybe an order that never shows as confirmed, with nothing to tell anyone. Stopping is loud: the lag, the alert and the log show exactly where it stands. That's why a store subscription has no dead-letter queue.

## Ask the agent

- *Dan:* `query_loki_logs` with `{service_name="e-commerce"} |= "payments-external"`, the `payments-external` row of `processor_checkpoints`, and `getTopicMessagesV2` on `payments-responses` filtered by Dan's payment id `urn:ecommerce:payment:91f764fc-d6d1-4d77-8778-cea8806936de-1`, showing two records with one `messageId`. A good answer explains that the failure came after the publish and before the checkpoint.
- *The outage:* the forwarders' checkpoints against `select max(global_position) from messages`, twice, a minute apart; `query_prometheus` on `eventdriven_subscription_lag_max_milliseconds`; the publish errors in Loki. After the outage, `getConsumerGroupsPage` with its `consumerLag`, or the RabbitMQ queue depths. Watch for an agent that says events were lost: the head moved, so they were stored.
- *Eva:* `getTopicMessagesV2` on `shipments-requests-dlt`, with the reason in `kafka_dlt-exception-message`. On RabbitMQ, `rabbitmq_broker_get_messages` on `shipments-requests-dlq` with `ackmode` `ack_requeue_true`, where `x-death` says that the message was rejected, but not why.
- *Finn:* the `order-statuses` lag and error with Grafana MCP, and the query above with Postgres MCP Pro, which returns `Order-d71184be-e623-4535-a812-00c73266270d-<n>` and `OrderConfirmed`.
