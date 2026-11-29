# Exercise 3: Idempotency

## From your own work

Has a message ever arrived twice in a system you work on, or has someone clicked twice? What happened, and how did you find out?

## Why

Chloe pays for her order, and the orders module gets the payment provider's answer twice. Was she charged twice? Will she get two packages? Finance asks, and "it should be fine" is not an answer. A system that does the work again for each copy of a message charges twice, ships twice, or ends in a state nobody can explain.

Copies are normal: "Duplication in distributed systems is not a bug; it is an expected side effect of ensuring reliability and fault tolerance" ([Deduplication in Distributed Systems](https://event-driven.io/en/deduplication-in-distributed-systems/)). A broker keeps its promise of [at-least-once delivery](../README.md#at-least-once-delivery): when a consumer crashes before it acknowledges a message, the broker delivers it again. A sender resends after a timeout. A person clicks twice. Exactly-once delivery isn't on offer, so the receiver has to make a copy harmless: [idempotent handling](../README.md#idempotent-handling). How the shop does that, case by case, is what you find out.

Background reading: [Idempotent Command Handling](https://event-driven.io/en/idempotent_command_handling/) and the [Idempotency guide](https://event-driven.io/en/guides/idempotency/).

## What you'll learn

- Why a message comes twice, and why the receiver has to deal with it.
- How to prove from evidence whether a copy changed anything.
- When a repeat must not be ignored.

## Start

Start the workshop with the scenario `idempotency`:

```shell
WORKSHOP_SCENARIO=idempotency docker compose --profile workshop up
```

Or, with a JDK, run the shop and the shopper from your local code, next to the same services:

```shell
./gradlew workshop -Pscenario=idempotency
```

| Customer | Id | Shops |
| --- | --- | --- |
| Chloe | `38175f0f-7049-4aba-8680-f257beb0ac19` | 30 seconds after the shopper starts: buys, pays, and the shopper sends her package |

## Tasks

Use your own purchases for task 1. Springwolf UI (<http://localhost:8080/springwolf/asyncapi-ui.html>) has a **Publish** button on each message: edit the example payload and publish it on the bus. The ids are URNs, for example `urn:ecommerce:order:<customer id>-1` and `urn:ecommerce:payment:<customer id>-1`. Times are ISO dates, such as `2026-11-28T10:00:00Z`.

### 1. Send duplicates yourself

Each case shows what the shop does with a copy of something it has already handled.

1. **The same command again.** Buy and pay, so the order is confirmed. Then publish `RecordOrderPaymentAuthorization` with your order id and payment id. Find its `command.handle` span in Tempo, for example with `{ span.eventdriven.command.type = "RecordOrderPaymentAuthorization" && span.eventdriven.stream.name = "Order-<customer id>-1" }`. Compare `eventdriven.stream.version.before` and `eventdriven.stream.version.after`. Did the order stream get a new event? Why, or why not?
2. **A double click.** Check out a new cart. On the order page, click **Pay now**, go back, and click it again. Do you get two checkout sessions?
3. **A late cancel.** Take a confirmed order and call `CancelOrder` in Swagger UI (<http://localhost:8080/swagger-ui/index.html>). What does it answer? Does the order stream get anything new? Why does the endpoint answer that, and not an error?
4. **A late answer about an old payment.** Check out and don't pay. After 5 minutes the payment times out, and the order page offers **Retry payment**. Retry, pay the new payment, and then publish `PaymentFailed` on `payments-responses` with the *first* payment's id. What does the order do?
5. **The same checkout again.** Check out a cart, then publish its `ShoppingCartCheckedOut` again. You can copy the payload from the cart's record on `shopping_carts-external` in Kafbat UI: the stored event in pgweb has only the cart's id, and the message needs the products and the total too. How many orders do you have? What would happen if the order id were random?

<details>
<summary>Hint</summary>

Compare the two version attributes of the span, and the stream's last `stream_position` before and after. For the double click, look at the payment stream. For the old payment, compare the `paymentId` in the order's latest events with the one you published.

</details>

### 2. Duplicates nobody noticed

This task shows how to prove from evidence that a duplicate changed nothing.

1. Look at Chloe's purchase. How many times did the orders module get her `PaymentAuthorized`? With which message ids?
2. How many `RecordOrderPaymentAuthorization` commands did it handle, and what did each append?
3. How many times was her payment captured?

<details>
<summary>Hint</summary>

Search Tempo for `handle PaymentAuthorized` spans of her order, and compare their `messaging.message.id`. A payment is charged by `PaymentCaptured`; count those per payment stream in pgweb.

</details>

### 3. A contrast: a person's stale command

This task shows when a repeat must not be ignored.

In Swagger UI, add a product to a cart, then call `RemoveProductItemFromShoppingCart` or `CheckOutShoppingCart` with an old version in `If-Match`. Why does the cart answer an error here, when the order quietly ignored the duplicates above?

<details>
<summary>Hint</summary>

Who sent each command, and who has to decide what happens next?

</details>

## The ticket

> **Finance:** "The broker had a few hiccups this morning. Was anyone charged twice?"

Answer it for Chloe and for every payment, with evidence, and say whether anything needs to change.

## Ask the agent

Ask it:

> I published `RecordOrderPaymentAuthorization` again for order `<customer id>-1`, then `PaymentFailed` for its old payment, then `ShoppingCartCheckedOut` again. Prove that nothing changed.

Then ask it the ticket:

> Finance asks if anyone was charged twice. Answer from evidence.

Compare its answers with what you found: for each claim, did it name the span, row, message or log line behind it?

## Wrap up

Agree in your group:

- for each case of task 1: what made the copy harmless, and what shows it;
- your answer for Finance, and the query behind it;
- in a system you work on: which message would do harm if it came twice, and what would stop it.

## Solution

[SOLUTION.md](./SOLUTION.md)
