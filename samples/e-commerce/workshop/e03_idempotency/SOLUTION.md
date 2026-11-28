# Exercise 3: Idempotency, the solution

Every case here is absorbed. The question is which mechanism absorbs it.

## 1. Duplicates you sent

1. **The same command again.** The `command.handle` span shows the same version before and after (for a confirmed order, `3` and `3`), `eventdriven.command.event_count` is `0`, and the order stream gets nothing. The order's decider looks at the state: the payment is already authorized, so recording the authorization again decides no events. Nothing is appended, so nothing downstream happens again. Idempotency comes from the state, not from remembering message ids.
2. **A double click.** Both clicks open the same checkout session. The payment id comes from the order id, and the session id from the payment id, so asking for the session again finds the one that exists. The provider sees one payment.
3. **A late cancel.** `202 Accepted`, and the order stream gets nothing new. `202` means "received, the order decides": the endpoint sends `CancelOrder`, and the order, already confirmed and on its way to the warehouse, decides nothing. An error would tell the customer that the request was wrong, but it wasn't: the order is in the middle of the process, and the order page shows what happened.
4. **A late answer about an old payment.** The order appends nothing. It keeps the id of its current payment, and ignores answers about any other. The retried payment is the current one now, so a failure of the first one changes nothing.
5. **The same checkout again.** Still one order. The saga derives the order id from the cart id, so the second `PlaceOrder` lands on the existing order stream, and the decider decides nothing for an order that is already placed. With a random order id, the duplicate would place a second order: a second payment request, a second stock reservation, and in the end a second package and a second charge.

## 2. The ticket: was anyone charged twice?

- Chloe's `PaymentAuthorized` reached the orders module **twice**: two `handle PaymentAuthorized` spans under `orders-payments-responses process`, with the same `messaging.message.id`. On `payments-responses` there are two records with one `messageId`.
- The orders module handled **two** `RecordOrderPaymentAuthorization` commands. The first went from version `1` to `3`, appending `OrderPaymentAuthorized` and `OrderConfirmed`. The second stayed at `3` and appended nothing.
- Her payment stream has **one** `PaymentCaptured`.
- **Nobody was charged twice:**

  ```sql
  select stream_id, count(*) from messages
  where message_type like '%PaymentCaptured'
  group by stream_id having count(*) > 1;
  ```

  returns no rows. The capture happens once per payment, because the order asks for it once: the second authorization appended nothing, so it caused nothing.

Why it happens here: the scenario makes the bus deliver Chloe's `PaymentAuthorized` twice. A broker does the same after a consumer crashes before it commits its offset or acks the message.

## 3. The contrast

The cart answers `412 Precondition Failed` to a command with an old version in `If-Match`. A person sent it, looking at an old cart: the person has to see that the cart changed and decide again. The order's commands come from other modules and the provider, which send again until it worked, so the order absorbs what it has already seen. Absorb what machines send again; refuse what a person decided on stale data.

## Ask the agent

- **Proving nothing changed:** `select max(stream_position) from messages where stream_id = 'Order-<customer id>-1'`, before and after, with Postgres MCP Pro; `search_tempo_traces` for `command.handle` of `RecordOrderPaymentAuthorization` on that stream with Grafana MCP, showing equal versions. TraceQL can't compare two attributes of one span, so the agent lists the spans and compares the values itself.
- **The ticket:** the query above with Postgres MCP Pro, `getTopicMessagesV2` on `payments-responses` with Chloe's payment id (`urn:ecommerce:payment:38175f0f-7049-4aba-8680-f257beb0ac19-1`), showing two records with one `messageId`, and the two spans with Grafana MCP. A good answer says "delivered twice, handled twice, captured once" and shows each part.
