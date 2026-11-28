# Exercise 2: Correlation, the solution

## 1. The ids of one purchase

- **Two correlation ids**, apart from the products you added (each **Add to cart** starts its own):
  - **Check out** starts the first one. `ShoppingCartCheckedOut`, `OrderPlaced`, `PaymentAuthorizationRequested`, `StockReserved` and `OrderStockReserved` carry it, as do the commands in between, `PlaceOrder`, `AuthorizePayment` and `ReserveStock`.
  - **Pay now** starts the second one with `CheckoutSessionCreated`. `PaymentAuthorized`, `OrderPaymentAuthorized`, `OrderConfirmed` and what follows carry it.
- **Causation:** each event's `causationId` is the id of the message that caused it. For an event that a command appended, that's the command's id. The commands aren't stored: they travel on the bus. Their ids are on the spans, as `messaging.message.id` of the span that handled them. A message that starts a flow has its causation id equal to its correlation id.
- **The third id:** the sandbox page's request publishes `ConfirmPaymentAuthorization` with a new correlation id, because it's a request from outside, which knows nothing of your purchase. The outer `handle ConfirmPaymentAuthorization` span, in the trace of that request, carries it. The handler then changes the payment stream, and a command from outside the application takes over the ids of the last event of the stream it changes. So the nested span under `command.handle` carries **Pay now**'s id, and so do the events it appends. That keeps the purchase's flow together, even though the provider started a new request.

## 2. The ticket: Ben's broken trace

- Ben's purchase has **two more traces** than a normal one. One starts at `orders-payments-responses process`, the consumer that took his `PaymentAuthorized` from `payments-responses`, with `handle PaymentAuthorized` under it. The other starts the same way, with `handle PaymentCaptured`. In a normal purchase, these consumer spans sit under the `payments-responses send` span of the forwarder that published the message.
- **The ids hold.** In `message_metadata`, `OrderPaymentAuthorized` has the same correlation id as `PaymentAuthorized`, and its causation id points to the command that the answer caused. On the broker, Ben's records still carry `messageId` and `baggage`, which holds `correlationId`, `causationId` and `customerId`.
- **What is missing:** on `payments-responses`, Ben's records have no `traceparent` header. Another customer's records have it. So the consumer starts a new trace.
- On RabbitMQ, the consumer spans of Ben's answers have no parent, while another customer's have the `payments-responses send` span as their parent.
- **Absorbed.** The sample carries its own correlation and causation ids in the message metadata, apart from the trace context. One can break while the other holds. A trace is a debugging aid, and a broken `traceparent` makes debugging harder, but the purchase completes, and the ids still tell you which messages belong together. Search Tempo by `{ span.messaging.message.correlation_id = "<id>" }` and you find all the pieces of Ben's payment.

Why it happens here: the scenario drops `traceparent` on the bus for Ben's payment answers. In real systems the same happens when a message passes a component that doesn't propagate the trace context: an older client library, a bridge between brokers, a batch job, an outbox relay that doesn't copy the headers.

## Ask the agent

- **The chain:** with Postgres MCP Pro, `select message_type, message_id, message_metadata->>'correlationId', message_metadata->>'causationId' from messages where stream_id in (...) order by global_position`. With Grafana MCP, `search_tempo_traces` by `messaging.message.correlation_id`, for the commands' ids. A good answer names both correlation ids and says that the commands are only on the spans. A wrong one invents stored `PlaceOrder` or `AuthorizePayment` events, or misses the **Pay now** id because it read only the checkout's trace.
- **The ticket:** Grafana MCP finds Ben's traces by correlation id and shows that the extra ones start at the consumer. Kafbat MCP (`getTopicMessagesV2` on `payments-responses`, filtered by Ben's payment id `urn:ecommerce:payment:de5ea32a-c6a2-45b7-8ad2-c8dec11c76d1-1`) shows no `traceparent` on Ben's records, and `baggage` and `messageId` still there. On RabbitMQ the agent can't read the consumed messages: the RabbitMQ server sees only what's still in a queue. It can only point at the consumer spans without a parent, and should say that it can't prove where the header got lost.
