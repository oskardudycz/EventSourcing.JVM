# Exercise 1: Tools, the solution

## 1. One purchase in every tool

- **Tempo** finds the purchase with `{ span.eventdriven.stream.name = "Order-<customer id>-1" }`. Each request you made starts its own trace: each **Add to cart**, **Check out**, **Pay now**, the payment on the sandbox page and **Send** on the warehouse page. The checkout trace holds the whole chain from `ShoppingCartCheckedOut` to `PlaceOrder`, `AuthorizePayment` and `ReserveStock`. On Kafka, a span named `<queue> process`, for example `orders-payments-responses process`, is a consumer that took the message from the broker, under the `payments-responses send` span that published it.
- **pgweb** shows the four streams in `messages`. The events come in `global_position` order: the products added to the cart, `ShoppingCartCheckedOut`, `OrderPlaced`, `PaymentAuthorizationRequested`, `StockReserved`, `OrderStockReserved`, then after **Pay now** `CheckoutSessionCreated`, `PaymentAuthorized`, `OrderPaymentAuthorized`, `OrderConfirmed` and `FulfillmentRequested`, and after **Send** the package and the capture, ending with the order completed. `message_metadata` holds `correlationId`, `causationId`, `customerId`, `traceId` and `spanId`.
- **Kafbat UI** has the purchase on `orders-internal` (the commands the orders module sends itself), `payments-requests` and `payments-responses`, `shipments-requests` and `shipments-responses`. Each record's headers carry `messageId`, the type in `__TypeId__`, `traceparent`, and `baggage` with `correlationId`, `causationId` and `customerId`.
- **The views**: the order is in `order_status` (Completed, with carrier and tracking number) and `customer_order`. `processor_checkpoints` has one row per store subscription, such as `order-statuses` and `payments-external`, with the position it read up to.
- **Purchases** counts one more completed order, and the revenue grows by its amount.

On RabbitMQ, the management UI shows the queues and how many messages wait in them. A message that was consumed is gone, so you can't read your purchase's messages there afterwards. Only the spans show them.

## 2. From the documentation only

1. **Who reads `PaymentFailed`?** The orders module. EventCatalog: the event's page under the payments domain lists the orders service as a consumer, and the orders service's page lists it under what it receives. Springwolf: in the orders document, `PaymentFailed` is a receive operation on `orders-payments-responses`.
2. **Which queue binds `payments-responses`, and with which pattern?** `orders-payments-responses`, with `ecommerce.order.*`. Springwolf: the channel's description in the orders document says "Bound to `payments-responses` with `ecommerce.order.*`." EventCatalog shows the same on the channel's page.
3. **Which team owns shipments?** The team `shipments`. EventCatalog: the shipments service and its entities list it as owner, and **Teams** › **Shipments** describes it.
4. **What does *capture* mean in payments?** Charging the held money. The shop captures the payment only after the package left, so it never charges for products it didn't send. EventCatalog: the payments domain's ubiquitous language.
5. **Which endpoint cancels an order?** `POST /customers/{customerId}/orders/{orderId}/cancel`, and it answers `202 Accepted`. Swagger UI: the orders group, `CancelOrder`. `202`, because the order decides on the cancel later, in the middle of its process; the order page shows the result.

## 3. Every server refuses a write

- Grafana MCP runs with `--disable-write`, so it has no tools that create or change dashboards, alerts or incidents.
- Postgres MCP Pro runs in restricted mode and logs in as a user that can only read: "Add a table" ends with an error.
- Kafbat UI's cluster is read-only: "This cluster is in read-only mode."
- The RabbitMQ server runs without its mutative tools, so it has no tool to publish, create or delete. It can still consume a message if the agent reads with `ackmode` `ack_requeue_false`; the agent's instructions say to use `ack_requeue_true`, which puts the message back.

## Ask the agent

The agent should find the same as you, and say which call gave what:

- `search_tempo_traces` with the order's TraceQL returns the traces of the purchase.
- `execute_sql` on `messages` with the four stream ids returns their events in `global_position` order. It reads the payment and shipment ids from `OrderPlaced` or from the order's later events, then the views and `processor_checkpoints`.
- `getTopicMessagesV2` on each of the five channels, filtered by the order id, returns the records with their headers. On RabbitMQ the RabbitMQ server only shows the queues and their depths: the purchase's messages were consumed and are gone.

When it explains the flow, check each step against a span or an event. A common wrong claim is "the customer is charged when the order is placed" or "when the payment is authorized". The payment stream shows `PaymentAuthorized` after **Pay now**, which only holds the money, and `PaymentCaptured` only after `PackageWasSent`: the capture comes after the package left. Another is to describe the cart or the order as calling the payment module directly; the spans show the messages on the broker in between.
