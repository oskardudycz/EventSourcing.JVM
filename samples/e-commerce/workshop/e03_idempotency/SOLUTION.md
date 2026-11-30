# Exercise 3: Idempotency, the solution

Words from the kit's list used here: [at-least-once delivery](../README.md#at-least-once-delivery), [idempotent handling](../README.md#idempotent-handling), [predictable ids](../README.md#predictable-ids), [store subscription and checkpoint](../README.md#store-subscription-and-checkpoint).

In every case of this exercise, nothing needs to change. What differs is what made the copy harmless.

## 1. Send duplicates yourself

1. **The same command again.** The `command.handle` span shows the same stream version before and after, for example `3` and `3`, and `eventdriven.command.event_count` is `0`. The order stream gets no new event. The order looks at what it has already recorded: the payment is already authorized, so recording the authorization again gives no new events. Nothing is stored, so nothing happens after it either. The order doesn't keep a list of the message ids it has handled. It decides from its own state.

   In the code: [OrderDecider.java `recordPaymentAuthorization`](../../src/main/java/io/eventdriven/ecommerce/orders/OrderDecider.java#L47), and with no events, [CommandHandler.java:133-140](../../src/main/java/io/eventdriven/core/commands/CommandHandler.java#L133-L140) stores nothing. Read more: [Idempotent Command Handling](https://event-driven.io/en/idempotent_command_handling/), on deciding no events as the safe default, and on keeping a list of handled ids as the general fallback, with its costs.

2. **A double click.** Both clicks open the same checkout session. The payment's id comes from the order's id, and the session's id from the payment's id. So the second click asks for a session that already exists, and gets it. The provider sees one payment. The payment records a new session only when it has no open one.

   In the code: [PaymentDecider.java:38-42](../../src/main/java/io/eventdriven/ecommerce/payments/PaymentDecider.java#L38-L42). Read more: [Predictable Identifiers: Enabling True Module Autonomy](https://event-driven.io/en/predictable-identifiers-enabling/), where the id works as an idempotency key.

3. **A late cancel.** `CancelOrder` answers `202 Accepted`, and the order stream gets nothing new. `202` means "received; the order decides". The endpoint sends `CancelOrder` to the order, and the order, already confirmed and on its way to the warehouse, decides to do nothing. An error would tell the customer that the request was wrong, but it wasn't: the order had moved on, and the order page shows where it stands.

   Read more: [Idempotent Command Handling](https://event-driven.io/en/idempotent_command_handling/): "even if we're designing the business logic or backend code, we should always consider user experience".

4. **A late answer about an old payment.** The order records nothing. It keeps the id of its current payment and ignores answers about any other. After the retry, the new payment is the current one, so a failure of the first payment changes nothing. The retry gets its own id, made from the order's id and the attempt number, so the order can tell an answer about an older attempt from an answer about the current one.

   In the code: [OrderDecider.java:109-113](../../src/main/java/io/eventdriven/ecommerce/orders/OrderDecider.java#L109-L113), the retry in [OrderDecider.java `retryPayment`](../../src/main/java/io/eventdriven/ecommerce/orders/OrderDecider.java#L129), and the attempt's id in [Payment.java:110-111](../../src/main/java/io/eventdriven/ecommerce/payments/Payment.java#L110-L111).

5. **The same checkout again.** You still have one order. The order's id comes from the cart's id, so the second `PlaceOrder` goes to the order that already exists, and an order that is already placed decides nothing. With a random order id, the copy would place a second order: a second payment request, a second stock reservation, and in the end a second package and a second charge.

   In the code: [OrderSaga.java:43](../../src/main/java/io/eventdriven/ecommerce/orders/OrderSaga.java#L43) and [Order.java:210](../../src/main/java/io/eventdriven/ecommerce/orders/Order.java#L210). The sample's README explains it in [Where the steps come from](../../README.md#where-the-steps-come-from).

## 2. Duplicates nobody noticed

**What you find**

- The orders module got Chloe's `PaymentAuthorized` **twice**: two `handle PaymentAuthorized` spans under `orders-payments-responses process`, with the same `messaging.message.id`. The trace has three more spans with that name, under the `command.handle` span of `ConfirmPaymentAuthorization`: the payments module's views `PendingPayments` and `AuthorizedPayments` and the store subscription `payments-external` handle the stored event once each. On `payments-responses`, there are two messages with the same `messageId`.
- It handled **two** `RecordOrderPaymentAuthorization` commands. The first stored `OrderPaymentAuthorized`, and `OrderConfirmed` too if her stock was already reserved: for example from version `0` to `1`, or from `1` to `3`. The second has the same version before and after, and stored nothing.
- Chloe's payment stream has **one** `PaymentCaptured`. That is the charge.

**Why**

The scenario makes the broker deliver Chloe's `PaymentAuthorized` twice. Real brokers do the same when a consumer crashes after handling a message but before telling the broker it is done. That is at-least-once delivery: "the broker fulfils its promise of at-least-once delivery" ([Deduplication in Distributed Systems](https://event-driven.io/en/deduplication-in-distributed-systems/)). The second copy stored nothing, so it caused nothing: the order asked for the charge once.

## 3. A contrast: a person's stale command

The cart answers `412 Precondition Failed`. The command came from a person who was looking at an old version of the cart. That person has to see that the cart changed and decide again, so the shop refuses the command instead of ignoring it.

The order's commands come from other modules and from the provider. Those send again until it works, so the order quietly ignores what it has already handled. The rule: ignore what a machine sends again; refuse what a person decided from an old view.

In the code: the `412` comes from [ApiExceptionHandler.java:26-29](../../src/main/java/io/eventdriven/ecommerce/ApiExceptionHandler.java#L26-L29). When two machines conflict, [CommandHandler.java:31](../../src/main/java/io/eventdriven/core/commands/CommandHandler.java#L31) retries the command against the new state, where it decides nothing. Exercise 5 comes back to `If-Match`.

## The ticket

Nobody was charged twice. This query finds every payment with more than one charge, and it returns no rows:

```sql
select stream_id, count(*) from messages
where message_type like '%PaymentCaptured'
group by stream_id having count(*) > 1;
```

Chloe's authorization came twice, and the order handled it twice, but the second time it stored nothing, so her payment was captured once. Nothing needs to change.

## Asking the agent

**Proving that nothing changed.** The `postgres` server shows the order stream's last `stream_position` before and after, and the orders of the cart. The `grafana` server shows the `command.handle` spans with their versions. TraceQL can't compare two attributes of one span, so the agent has to list the spans and compare the versions itself.

Check its answer against these facts:

- For each copy you sent, the stream's last position didn't change, and the span's version before equals its version after.
- You still have one order for the cart.

**Finance's question.** The `postgres` server can run the query above over every payment. The `kafbat` server shows Chloe's two messages with one `messageId`, and the `grafana` server the two `handle PaymentAuthorized` spans.

Check its answer against these facts:

- Finance asked about everyone, so the answer needs a query over every payment stream, not only Chloe's.
- The charge is `PaymentCaptured`. Two deliveries of `PaymentAuthorized` are not two charges.
- The sample keeps no list of handled message ids. The second copy stored nothing because the order was already authorized.
