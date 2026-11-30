# Incident 02: the solution

Words from the kit's list used here: [at-least-once delivery](../../README.md#at-least-once-delivery), [idempotent handling](../../README.md#idempotent-handling).

The customer is Noah. His case is the same as Chloe's in [exercise 3](../../e03_idempotency/SOLUTION.md#2-duplicates-nobody-noticed).

## What happened

The broker delivered Noah's `PaymentAuthorized` to the orders module twice. Brokers do that: they promise at-least-once delivery, so a message is never lost but sometimes comes twice. The orders module handled both copies. The first recorded the authorization and confirmed the order. The second found the payment already authorized, so it recorded nothing. Noah was charged once.

## How you can see it

- **Tempo:** two spans named `handle PaymentAuthorized` for Noah's order, with the same `messaging.message.id`. The same message came twice.
- **Kafbat UI:** two records of Noah's `PaymentAuthorized` on `payments-responses`, with the same `messageId`.
- **pgweb:** Noah's order stream has `OrderPaymentAuthorized` once. His payment stream has `PaymentCaptured` once. `PaymentCaptured` is the charge, so there was one charge.

## Does anything need to change?

**No.** The order decides what to do from what it has already recorded. When the second copy came, the payment was already authorized, so there was nothing new to record, and nothing new happened after it. That is idempotent handling: handling the same message again changes nothing.

## Asking the agent

With only the `grafana` server, the agent can read traces, metrics, logs and alerts. That shows two deliveries of one message. It doesn't show what was charged: the charge is a stored event, and the `grafana` server can't read the event store.

With all four servers, the agent can also read Noah's payment stream with the `postgres` server, and the two copies on Kafka with the `kafbat` server.

Check its answers against these facts:

- The charge is `PaymentCaptured`, and Noah's payment stream has one.
- Two deliveries of `PaymentAuthorized` don't mean two charges: the second one recorded nothing in the order stream.
