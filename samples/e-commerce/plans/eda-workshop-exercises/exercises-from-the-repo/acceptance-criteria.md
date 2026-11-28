# Acceptance criteria of the exercises

Draft after Q14 in `../qa.md`, corrected after Q36 against Oskar's feedback and the code (checked on 28 November 2026). Exercises and order from `outline.md`. Paths are relative to `samples/e-commerce`; code paths are under `src/main/java/io/eventdriven/`.

Each criterion is Given / When / Then:

- **Given**: the setup and the conditions before the exercise.
- **When**: what is run, and what fault the scenario injects.
- **Then**: what attendees observe, how they diagnose it, and how it is fixed. "Absorbed" means the sample handles the fault and attendees explain which mechanism held. "To fix" means something has to change.

Rules for every scenario (`../qa.md`, after Q36):

- A scenario breaks things **at the edges** only: the bus, the event store and its database, the sandboxes, time. It doesn't change the sample's code. Ways to break the code itself may come as a follow-up.
- Where the sample absorbs a fault, the criterion asks attendees why nothing broke and what was good.
- Every fault, symptom and mechanism below is taken from the code or the README. Where something isn't confirmed yet, the criterion says "to verify".
- Each scenario can be reproduced on demand, and each way of finding the issue that the criterion lists is a tested scenario too (after Q30).

Marked **[new]**: things the sample doesn't have yet (see "What the sample needs" at the end).

## Common setup

- Start with Docker only: `docker compose --profile workshop up` in `samples/e-commerce` **[new]**. Scenario: `WORKSHOP_SCENARIO=<exercise> docker compose --profile workshop up -d app` **[new]**.
- Start with a JDK: `./gradlew workshop -Pscenario=<exercise>` (`-Pbus=rabbitmq` for RabbitMQ), which runs the app and the shopper from the local code and the rest from the same Compose services (Q31) **[new]**.
- Kafka by default, RabbitMQ with `MESSAGING_BUS=rabbitmq`; every scenario works on both (Q24). Where the brokers differ, the criterion gives both: a Kafka dead-letter topic is `<queue>-dlt` (`core/messaging/kafka/KafkaMessageBus.java:460`), a RabbitMQ dead-letter queue is `<queue>-dlq` (`core/messaging/rabbitmq/RabbitMQMessageBus.java:441`).
- Browser tools: shop <http://localhost:8080/shop>, Swagger, Springwolf, the sandbox pages, Grafana <http://localhost:3000>, EventCatalog **[new as a container]**, Kafbat UI **[new]** or the RabbitMQ management UI, pgAdmin (Compose service `pgadmin`). Whether pgAdmin is the easiest way to query and view the data is open (`../qa.md`, corrections after Q35).
- The workshop profile uses the PostgreSQL event store (Q23): events are rows of `messages`, with `message_metadata` holding `correlationId`, `causationId`, `traceId` and `spanId`. KurrentDB and its UI are an option.
- Stream names: `ShoppingCart-<id>`, `Order-<id>`, `Payment-<id>`, `Shipment-<id>`. Subscription checkpoints: table `processor_checkpoints` (`processor_id`, `last_processed_position`, `last_processed_transaction_id`).
- A store subscription runs its handler and saves its checkpoint in one database transaction. When the transaction fails, it rolls back, and after a back-off the subscription reads its checkpoint again and delivers the same event again (`core/subscriptions/SubscriptionCheckpoints.java`, `core/eventstore/postgresql/PostgreSQLSubscription.java:144`). The back-off starts again when it runs out, so a subscription never gives up (`PostgreSQLSubscription.java:156`).
- The sandboxes are the one adapter of `PaymentGateway` and `FulfillmentService`. A fault is switched on for one id by a test, a scenario or a person on the sandbox page (Q32) **[new]**.
- The shopper **[new]** runs background customers and the scenario's named customers. The login makes the customer id from the name, so the ids are the same on every machine. Each fault hits one named customer; the others shop normally.
- Agents: attendees may ask an agent with MCP servers in every exercise, and check its answer against a span, an event or a catalog page. Which MCP servers is open (`../mcp-options/findings.md`).

---

## 1. `tools`

### AC 1.1: Find one purchase in every tool

- **Given** the workshop profile runs with no scenario, and the shopper runs.
- **When** the attendee logs in under their own name, adds two products, checks out, pays with 4242 4242 4242 4242 and clicks **Send** on the sandbox warehouse.
- **Then** the order page shows **Completed** with "Sandbox Express". The attendee finds the same purchase:
  - in Tempo, by `{ span.eventdriven.stream.name = "Order-<order id>" }`;
  - as the rows of the streams `ShoppingCart-…`, `Order-…`, `Payment-…`, `Shipment-…` in `messages`;
  - on the broker: Kafka topics or RabbitMQ exchanges `orders-internal`, `payments-requests`, `payments-responses`, `shipments-requests`, `shipments-responses`;
  - as rows in the views and in `processor_checkpoints`;
  - on the **Purchases** dashboard, as one more order completed.
- The attendee says what each tool shows that the others don't.

### AC 1.2: Answer questions from the documentation only

- **Given** EventCatalog, Springwolf and Swagger are open, and the code is not.
- **When** the attendee answers:
  - who reads `PaymentFailed`;
  - which queue binds `payments-responses`, and with which pattern;
  - which team owns shipments;
  - what *capture* means in payments;
  - which endpoint cancels an order, and what it answers.
- **Then** the answers are:
  - the orders module;
  - `orders-payments-responses` with `ecommerce.order.*` (`orders/OrdersConfig.java:52`, `:90`);
  - the team `shipments` (`eventcatalog/domains/shipments/services/shipments-service/index.mdx`, `owners`);
  - the entry in `eventcatalog/domains/payments/ubiquitous-language.mdx`;
  - `POST /customers/{customerId}/orders/{orderId}/cancel`, which answers `202` (`orders/OrdersController.java:65`).
- Each answer points to the page it came from.

### AC 1.3: Check what the agent says

- **Given** an agent with the chosen MCP servers and the EventCatalog files.
- **When** the attendee asks it to explain the purchase flow of their own order.
- **Then** the attendee marks each claim as confirmed or wrong, using a span, an event or a catalog page. One fact to check it against: the capture comes only after the package was sent (README, "The order completes once the package was sent and the customer was charged").

---

## 2. `correlation`

### AC 2.1: Two correlation ids in one purchase

- **Given** the attendee's completed purchase from AC 1.1.
- **When** the attendee reads `correlationId` and `causationId` of the order's events in `message_metadata`, and `messaging.message.correlation_id` and `messaging.message.causation_id` on the `handle …` spans in Tempo.
- **Then** the attendee finds two correlation ids:
  - one from **Check out**, shared by `ShoppingCartCheckedOut`, `PlaceOrder`, `OrderPlaced`, `AuthorizePayment` and `ReserveStock`;
  - one from **Pay now**, continued by the provider's `ConfirmPaymentAuthorization`, because commands from outside the application take over the ids of the last event in the stream they change (README, "Seeing what happens").
- Each message's causation id is the id of the message before it.
- Absorbed by design: `MessageContext` keeps the ids in the tracing baggage, and the stores and brokers carry them (README).

### AC 2.2: Find where the trace breaks

- **Given** `WORKSHOP_SCENARIO=correlation`. The bus drops the trace context from messages on `payments-responses` for customer `Ben` **[new]**.
- **When** the shopper buys as `Ben`.
- **Then** Ben's purchase shows as two traces: the trace of Pay now stops before `handle PaymentAuthorized`, and a new trace starts there.
- The attendee diagnoses it:
  - the `correlationId` and `causationId` in `message_metadata` and in the message headers still link the messages;
  - the trace context header is missing on `payments-responses`, in Kafbat UI or the RabbitMQ management UI.
- Why the correlation held: the sample carries its own ids in its own headers (`correlationId`, `causationId`, `messageId`), apart from the trace context. One can break while the other holds.
- To fix: the scenario is switched off. The tests that catch it are in exercise 9 (AC 9.2).

---

## 3. `idempotency`

In this exercise the attendee is the outside world: they send the duplicates and late messages themselves, through Springwolf and the shop. Every criterion is absorbed, and the attendee explains why.

### AC 3.1: A command sent twice

- **Given** an order of the attendee that waits for the payment.
- **When** the attendee publishes `RecordOrderPaymentAuthorization` with the order's `paymentId` twice in Springwolf.
- **Then** the first creates `OrderPaymentAuthorized`. The second `command.handle` span shows `eventdriven.stream.version.before` equal to `eventdriven.stream.version.after`, and no event appended.
- Why nothing broke: the decider decides no events for a state that already has the authorization (`Order.recordPaymentAuthorization`, quoted in the README).

### AC 3.2: Double clicks and late actions by a person

- **Given** an order that waits for the payment.
- **When** the attendee clicks **Pay now**, goes back, and clicks **Pay now** again. Then, after the order is confirmed, the attendee calls the cancel endpoint in Swagger.
- **Then:**
  - both Pay now clicks open the same Checkout Session, so one payment can't be authorized twice (README, "Where the steps come from");
  - the cancel after the confirmation answers `202`, and the order stream gets nothing new.
- The attendee explains why a `202` and not an error: the order is in the middle of the process, and the customer sees the result on the order page.

### AC 3.3: A late answer about an old payment

- **Given** an order whose first payment failed and that the customer paid again with **Retry payment**.
- **When** the attendee publishes `PaymentFailed` for the first `paymentId` in Springwolf.
- **Then** the order appends nothing.
- Why nothing broke: `RecordOrderPaymentFailure` carries the `paymentId`, and the order ignores answers about any payment but its current one (README, "When a step fails").

### AC 3.4: The same checkout twice

- **Given** a cart that was checked out.
- **When** the attendee publishes the external `ShoppingCartCheckedOut` of that cart again in Springwolf.
- **Then** there is still one order.
- Why nothing broke: the saga derives the order id from the cart id (`Order.Id.derivedFrom(event.cartId().value())`, `orders/OrderSaga.java:43`), so it sends the same `PlaceOrder`, and the order appends nothing.
- The attendee explains what a random order id would do: two orders, shipped and billed twice.

### AC 3.5: Duplicates nobody noticed

- **Given** `WORKSHOP_SCENARIO=idempotency`. The bus delivers every `PaymentAuthorized` of customer `Chloe` twice **[new]**.
- **When** the shopper buys as `Chloe`.
- **Then** the shop works, and the ticket asks: "Finance asks if anyone was charged twice."
- The attendee proves the duplicates came and were absorbed:
  - two `handle PaymentAuthorized` spans with the same `messaging.message.id`;
  - two `RecordOrderPaymentAuthorization` commands, the second with no appended event;
  - one `PaymentCaptured` per payment in `messages`.
- Why nothing broke: derived ids and idempotent deciders.
- Contrast: the cart answers a person's stale command with an error, `412` when the version in `If-Match` is old (README, "The web API"), because a person has to see it.

---

## 4. `delivery-guarantees`

### AC 4.1: At-least-once after a failed checkpoint

- **Given** `WORKSHOP_SCENARIO=delivery-guarantees`. The database transaction of the store subscription `payments-external` fails once, after its forwarder published `PaymentAuthorized` for customer `Dan` and before the checkpoint is saved **[new]**.
- **When** the shopper buys as `Dan`.
- **Then** `PaymentAuthorized` is published twice with the same message id, and the second handling in the orders module appends nothing.
- The attendee sees:
  - the error on the `payments-external` subscription, in Loki ("Subscription 'payments-external' failed; it continues from its checkpoint") and in the span;
  - two `forward PaymentExternalEventForwarder` spans for the same event;
  - the two publications on the broker.
- Why nothing broke: the forwarder publishes before the checkpoint is stored, so a failure in between publishes again; a handler that runs again writes its messages with the same message ids, and the orders module's handlers are idempotent (README, "Delivering messages reliably"). The `PaymentSummaries` projection on the same subscription rolled back with the checkpoint.

### AC 4.2: The event store as the outbox when the broker is down

- **Given** the same scenario, and the shopper runs.
- **When** the trainer turns on "broker unreachable" at run time **[new]**: every publish fails for three minutes. Then the trainer runs `docker compose stop kafka` (or `rabbitmq`) for one minute and starts it again, to show the real client errors.
- **Then** customers can still check out, because the cart's append succeeds, but the orders don't appear.
- The attendee sees:
  - **Subscription lag** growing;
  - errors in the `forward …` spans and in Loki;
  - the events in `messages`, while the forwarders' checkpoints in `processor_checkpoints` stay put;
  - with the real outage: connection errors and the 10-second publish timeout (`messaging.kafka.publish-timeout`, `messaging.rabbitmq.publish-timeout`) in the logs.
- After the switch is off, or the broker is back, the lag drops to zero and every waiting order is placed.
- Why nothing was lost: the event store is the outbox, and a forwarder's checkpoint doesn't move until its publish succeeds.

### AC 4.3: A message the handler can't process

- **Given** the scenario makes the sandbox warehouse's stock check fail for a product that only customer `Eva` buys **[new]**.
- **When** the shopper buys as `Eva`.
- **Then** the handler of `ReserveStock` fails on every attempt, because `ShipmentFacade.reserveStock` asks the warehouse for the stock. Eva's order stays in Processing, and **Dead letters** fires.
- The attendee finds:
  - the retries with back-off in the trace (first interval `messaging.retry.initial-interval=1s`);
  - the message in `shipments-requests-dlt` (Kafka) or `shipments-requests-dlq` (RabbitMQ);
  - its queue and type on the **Dead letters** panel.
- To fix: the sandbox fault is turned off, and the attendee publishes the message again with Springwolf; the order continues.
- Contrast: a message that can't be read at all is dead-lettered at once, without retries (`MessageFailureStrategy.retryUnlessUnreadable`). Discussion: a dead-letter queue suits independent messages only.
- To verify: the number of retries before the dead letter (`failures.backOff()` in `KafkaMessageBus`, and the RabbitMQ equivalent).

### AC 4.4: An event a store subscription can't process

- **Given** the scenario makes the database write of the store subscription `order-statuses` fail every time for customer `Finn`'s `OrderConfirmed` **[new]**.
- **When** the shopper buys as `Finn`, then as others.
- **Then** the order status of every customer stops updating after Finn's event, not only Finn's, because one subscription handles them in order. **Views falling behind** fires.
- The attendee finds:
  - the error in the `project OrderStatuses` span and in Loki, repeating after each back-off;
  - the checkpoint of `order-statuses` in `processor_checkpoints` staying at the event before Finn's;
  - no dead-letter queue for store subscriptions.
- To fix: the fault is turned off, and the subscription catches up from its checkpoint.
- Discussion: why a subscription keeps the order, and what skipping the event would cost.

---

## 5. `concurrency-and-consistency`

### AC 5.1: Two tabs on one cart

- **Given** the attendee has a cart with two products, open in two browser tabs.
- **When** the attendee removes a product in tab 1, then clicks **Check out** in tab 2.
- **Then** the checkout is refused with `412 Precondition Failed`, because tab 2 sent the old version in `If-Match` (README, "The web API").
- The attendee sees the version in the `ETag` in Swagger.
- Why it's safe: optimistic concurrency with the expected version. A person's command isn't retried.
- To verify: whether this conflict shows on **Append conflicts**.

### AC 5.2: Answers in the reverse order, and a cancel during the authorization

- **Given** `WORKSHOP_SCENARIO=concurrency-and-consistency`. The bus delays `StockReserved` for customer `Gaby` by 20 seconds, so the payment authorization arrives first **[new]**. The shopper clicks **Cancel order** for customer `Hugo` when Hugo's authorization arrives **[new]**.
- **When** the shopper buys as `Gaby` and `Hugo`.
- **Then:**
  - Gaby's order is confirmed once both reservations are in, in either order;
  - Hugo's order ends either canceled with the payment canceled, or confirmed with the cancel ignored, never in between;
  - version conflicts on the `Order-…` streams show on **Append conflicts**, and `command.handle` spans repeat.
- Why nothing broke: `CommandHandler` retries a conflict, which is safe because the deciders are idempotent (README, "Two handlers can also append to the same stream at the same moment"), and the order waits for both answers.

### AC 5.3: A slow view

- **Given** the scenario slows the database write of the store subscription `order-statuses` by 2 seconds for customer `Ida`'s events **[new]**.
- **When** the attendee checks out as `Ida` and calls `GET /customers/{customerId}/orders/{orderId}` in Swagger right after, then again with the `ETag` in `If-None-Match`.
- **Then:**
  - the first call answers `503` with `Retry-After` once the view is more than a second behind (README, "If something goes wrong");
  - later calls answer the order with an `ETag`, then `304 Not Modified` until something changes;
  - the shop page says "Your order is being placed" and updates itself (README, "The web API").
- The attendee finds `LongPolling` and `ConditionalRead`, and the lag on **Subscription lag**.
- Why it's safe: long polling on the server, with a deadline. Discussion: why not blind retries on the client.

---

## 6. `compensation-and-deadlines`

### AC 6.1: Out of stock and a rejected fulfillment

- **Given** no scenario; the attendee shops by hand.
- **When** the attendee buys **Limited edition trail shoes**, which is out of stock from the start (`shop/DemoProducts.java`). Then the attendee pays another order and clicks **Reject** on the sandbox warehouse.
- **Then:**
  - the first order records the shipment failure but is canceled only once the payment has answered: after the attendee pays, it is canceled at once with `CancelPayment`; if nobody pays, it is canceled when the payment times out, with nothing to cancel;
  - the second order is canceled with both `CancelPayment` and `ReleaseStock`;
  - `OrderCanceled` in `messages` carries `paymentStatus` and `shipmentStatus`, and the saga only reads them.
- Why it's right: the order decides what to release.
- Checked in the code and tests: `OrderDecider.progress` returns nothing while the shipment failed and the payment is `Pending` or `Retrying`, and cancels once the payment answers. Tests: `PurchaseTests.productsOutOfStockAreRecordedAtCheckoutWhileThePaymentIsStillPending`, `PurchaseTests.productsOutOfStockWaitForThePaymentThenCancelTheOrderAndTheHoldWithoutCharging`, `OrderTests.anOutOfStockShipmentWithTheCardAlreadyAuthorizedCancelsAndCancelsThatHold`, `OrderTests.bothParticipantsFailingCancelsTheOrderOnce`. Not found: an `OrderTests` case for out of stock while the first payment is pending, and one for out of stock first, then the payment timing out.

### AC 6.2: The provider refuses the capture

- **Given** `WORKSHOP_SCENARIO=compensation-and-deadlines`. The sandbox payment gateway refuses the capture for customer `Jan` **[new]**.
- **When** the shopper buys as `Jan`, and the warehouse sends the package.
- **Then** `CaptureGatewayClient` publishes `FailPaymentCapture(UnexpectedError)` (`payments/capture/CaptureGatewayClient.java:45`), and Jan's order stays unpaid after the package left. **Capture failed** fires.
- The attendee finds `PaymentCaptureFailed`, then `PaymentFailed` to the order and `OrderPaymentFailed` with its `dueAt`, and **Retry payment** on the order page.
- Paying again captures at once, and the order completes. If nobody pays by `dueAt`, `UnpaidOrdersWorker` closes it with `OrderClosedUnpaid`, and **Money lost** fires (README).

### AC 6.3: A warehouse that never answers

- **Given** the workshop profile sets a short authorization hold, for example 3 minutes **[new]**, and the shopper never decides on customer `Kim`'s package on the sandbox warehouse **[new]**.
- **When** the shopper buys and pays as `Kim`.
- **Then** Kim's order stays in Processing. After `captureBefore`, `AuthorizationExpiryWorker` sends `ExpirePaymentAuthorization`, the order is canceled, and the products are released.
- The attendee finds the worker's span soon after `captureBefore` in `PaymentAuthorized`, and the reason in `OrderCanceled`.
- Why nothing waits forever: deadlines and workers.

---

## 7. `versioning`

Version 1.1 (Q15). Needs a real v2 of one external event and one stored event in the sample.

### AC 7.1: An old message shape on the bus

- **Given** the sample has a v2 of one external event, with a mapping from v1 in `MessageMapping` **[new]**.
- **When** the attendee publishes a v1 message from a prepared example or in Springwolf.
- **Then** the receiving module reads it as v2 and the process continues.
- With the mapping removed (scenario switch **[new]**), the message can't be read, is dead-lettered at once with `UnreadableMessageException`, and **Dead letters** fires.
- To fix: register the old name with a transformation.

### AC 7.2: An old stored event

- **Given** a stream holds events written in the v1 shape **[new]**.
- **When** the stream is read to handle the next command.
- **Then** the event store reads the old event as the current class through the same mapping. Without the mapping, the read fails and names the type.

### AC 7.3: The contract test catches the change

- **Given** a JDK.
- **When** the attendee renames a field in an external event and runs `./gradlew test --tests '*ContractTests'`.
- **Then** the Strictland test fails with the difference and writes `.snap.received.json`. The attendee decides: accept the snapshot and add a mapping for the old shape, or keep the old shape.
- For attendees without a JDK, the trainer shows this.

---

## 8. `incidents`

Each incident is started by alias (`incident-NN`) and comes with a symptom ticket only. An incident is an edge fault from exercises 2 to 6, or the one below.

### AC 8.1: Revenue higher than the captured money

Proposed in Q36, not answered yet.

- **Given** `WORKSHOP_SCENARIO=incident-NN`. The database transaction of the store subscription `order-metrics` fails once, after `OrderMetrics` handled customer `Lea`'s `OrderPaymentCaptured` **[new]**.
- **When** the shopper buys as `Lea`, and the attendee gets the ticket "Revenue on the dashboard is higher than the money we captured."
- **Then** the **Revenue** panel counts Lea's amount twice. Every view, order page and event is right.
- The attendee finds:
  - the **Revenue** panel (`ecommerce.order.revenue`) against the amounts of the `PaymentCaptured` events in `messages`;
  - two `react OrderMetrics` spans for the same event, and the subscription's error and restart in Loki.
- Why revenue broke: `OrderMetrics` records into a Micrometer meter in memory (`orders/OrderMetrics.java:66`), which the rollback doesn't undo, so the second delivery records again.
- Why the views didn't break: a projection writes its document in the same transaction as the checkpoint, so it rolled back too, and its version check skips a repeated event (`core/projections/Projection.java`).
- Discussion: every handler has to survive a redelivery. Resetting the checkpoint would replay the events and add to the meter again; the options are to make the reactor skip what it already counted, or to treat the metric as approximate and reconcile it against the events.

### AC 8.2: The agent against the evidence

- **Given** any incident, and an agent with the chosen MCP servers.
- **When** the attendee asks the agent the ticket's question.
- **Then** the attendee checks each claim of its answer against the evidence and notes which claims were wrong or not backed by data.

---

## 9. `tests`

### AC 9.1: A test checks the trace

- **Given** a JDK and Docker, and the Compose Grafana running.
- **When** the attendee runs one `PurchaseTests` scenario, for example `theProvidersConfirmationConfirmsTheOrderAndRequestsFulfillmentInThePayNowTrace`, on Kafka.
- **Then** the test passes, and its trace shows in Grafana (the tests send telemetry to the Compose Grafana when it runs). The attendee reads `expectTrace` and `expectCorrelatedTrace` against that trace.

### AC 9.2: The test that fails, and the one that doesn't

- **Given** the trace context dropped as in AC 2.2, turned on in the test setup.
- **When** the attendee runs the scenario with `expectCorrelatedTrace` and `expectCausation`.
- **Then** `expectCorrelatedTrace` fails, because the spans no longer form one tree, while `expectCausation` passes, because the ids are still right. The attendee explains why both checks exist.

### AC 9.3: A browser test that troubleshoots

- **Given** a JDK, Docker and Chromium (`./gradlew e2eTest`).
- **When** the attendee runs `ShopTelemetryInBrowserTests`.
- **Then** the test shops in Chromium and finds the purchase in Grafana as one trace, as metrics and as logs.
- For attendees without a JDK, the trainer shows this.

---

## What the sample needs

- The `workshop` Compose profile (the app image, the shopper, EventCatalog as a static site, Kafbat UI, pgAdmin), and `./gradlew workshop` (Q31).
- The scenario switch: `WORKSHOP_SCENARIO` at start, a run-time switch for some faults, aliases `incident-NN`.
- Edge faults, keyed on message type and customer:
  - on the bus: drop the trace context, deliver twice, delay, fail every publish for a time;
  - on the event store's database: fail a subscription's transaction once after its handler ran, fail a subscription's write every time, slow a subscription's write;
  - in the sandboxes, as the one adapter of their ports: refuse a capture, fail the stock check for a product, plus the faults of today's test fakes (`PaymentProvider`, `Warehouse`), which they replace (Q32);
  - time: settable deadlines in the workshop profile (payment validity, authorization hold, payment terms).
- The shopper: background customers and named customers per scenario.
- Version 1.1: a real v2 of one external event and one stored event, with mappings from v1.
- MCP servers and agent helpers: open (`../mcp-options/findings.md`).

## Changes from the draft after Q14

- **Faults moved to the edges.** AC 4.3 (a handler failing), 4.4 (a view failing), 5.3 (a slowed view) and 8.1 (a projection counting twice) changed the sample's code. They now break the sandbox's stock check (4.3) or the database of a store subscription (4.4, 5.3, 8.1).
- **AC 4.1** said the forwarder "fails once after it published". The forwarder runs in the store subscription's transaction, so the edge is that transaction failing after the publish.
- **AC 8.1** was wrong about the code: Revenue is a meter recorded by the reactor `OrderMetrics`, not a projection, and its fix (reset the checkpoint) would add the revenue again.
- **"Why nothing broke"** added wherever the sample absorbs the fault (2.2, 3.x, 4.1, 4.2, 5.x, 6.x, 8.1).
- **RabbitMQ variants** added: `<queue>-dlq`, the management UI, `messaging.rabbitmq.publish-timeout`.
- **Smaller corrections:** AC 3.5's contrast said `409, 412`; `409` is "Prices changed", so only `412` remains. AC 1.3's invented wrong claim is removed. AC 3.2 no longer clicks Cancel "before the order is confirmed", which describes no checked behaviour. AC 6.3 is a warehouse nobody answers, which is what the sandbox does without a person. AC 8.2 no longer depends on a timeline tool.
- **Common setup** now has the Gradle way (Q31), the sandboxes as the one adapter (Q32), and the store subscription's transaction and retry behaviour from the code.
- **Agents and MCP servers** are open in every criterion, and pgAdmin stays as a browser tool, with its ease of use open.
