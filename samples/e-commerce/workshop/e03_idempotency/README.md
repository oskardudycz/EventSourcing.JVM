# Exercise 3: Idempotency

Brokers deliver a message at least once, so sometimes twice. People click twice. Answers come late, about a payment that was already replaced. A system that does the work again each time charges twice, ships twice, or ends in a state nobody can explain. This exercise lets you send the duplicates yourself, then asks you to prove that duplicates nobody noticed changed nothing.

Start the workshop with the scenario `idempotency`:

```shell
WORKSHOP_SCENARIO=idempotency docker compose --profile workshop up
```

## Named customers

| Customer | Id | Shops |
| --- | --- | --- |
| Chloe | `38175f0f-7049-4aba-8680-f257beb0ac19` | 30 seconds after the shopper starts: buys, pays, and the shopper sends her package |

## Goal

Explain, for each duplicate or late message, which part of the sample makes handling it again harmless, and back it with evidence.

## Tasks

### 1. Send duplicates yourself

Use your own purchases. Springwolf UI (<http://localhost:8080/springwolf/asyncapi-ui.html>) has a **Publish** button on each message: edit the example payload and publish it on the bus. The ids are URNs, for example `urn:ecommerce:order:<customer id>-1` and `urn:ecommerce:payment:<customer id>-1`. Times are ISO dates, such as `2026-11-28T10:00:00Z`.

1. **The same command again.** Buy and pay, so the order is confirmed. Then publish `RecordOrderPaymentAuthorization` with your order id and payment id. Find its `command.handle` span in Tempo, for example with `{ span.eventdriven.command.type = "RecordOrderPaymentAuthorization" && span.eventdriven.stream.name = "Order-<customer id>-1" }`. Compare `eventdriven.stream.version.before` and `eventdriven.stream.version.after`. Did the order stream get a new event? Why not?
2. **A double click.** Check out a new cart. On the order page, click **Pay now**, go back, and click it again. Do you get two checkout sessions?
3. **A late cancel.** Take a confirmed order and call `CancelOrder` in Swagger UI (<http://localhost:8080/swagger-ui/index.html>). What does it answer? Does the order stream get anything new? Why does the endpoint answer that, and not an error?
4. **A late answer about an old payment.** Check out and don't pay. After 5 minutes the payment times out, and the order page offers **Retry payment**. Retry, pay the new payment, and then publish `PaymentFailed` on `payments-responses` with the *first* payment's id. What does the order do?
5. **The same checkout again.** Check out a cart, then publish its `ShoppingCartCheckedOut` again. You can copy the payload from the event's `message_data` in pgweb. How many orders do you have? What would happen if the order id were random?

### 2. The ticket

> **Finance:** "The broker had a few hiccups this morning. Was anyone charged twice?"

1. Look at Chloe's purchase. How many times did the orders module get her `PaymentAuthorized`? With which message ids?
2. How many `RecordOrderPaymentAuthorization` commands did it handle, and what did each append?
3. How many times was her payment captured?
4. Answer the ticket, for Chloe and for every payment, with evidence.

### 3. A contrast

In Swagger UI, add a product to a cart, then call `RemoveProductItem` or `CheckOutShoppingCart` with an old version in `If-Match`. Why does the cart answer an error here, when the order quietly ignored the duplicates above?

## Ask the agent

Ask it:

> I published `RecordOrderPaymentAuthorization` again for order `<customer id>-1`, then `PaymentFailed` for its old payment, then `ShoppingCartCheckedOut` again. Prove that nothing changed.

It should read the order stream's last `stream_position` with Postgres MCP Pro before and after, and find the `command.handle` spans whose versions before and after are equal with Grafana MCP. Check that it compares positions, not just says "idempotent".

Then ask it the ticket:

> Finance asks if anyone was charged twice. Answer from evidence.

It should answer with Postgres MCP Pro (no payment stream has more than one `PaymentCaptured`), Kafbat MCP (two records with one `messageId` on `payments-responses` for Chloe's payment) and Grafana MCP (the two `handle PaymentAuthorized` spans). Watch for an answer that stops at "two deliveries, so two charges", or one that says "nobody" without a query behind it.
