# Plan: EDA workshop exercises on the e-commerce sample

Revision: 2. Built from spec r4.

Spec: `spec.md`. Q&A: `qa.md`.

Order of work from Q49: first the four fixes in the sample (steps 1 to 4), then the setup as designed (steps 5 to 21), then the automation of every scenario and way of finding it (step 22). Paths are relative to `samples/e-commerce`; code is under `src/main/java/io/eventdriven/`, tests under `src/test/java/io/eventdriven/`.

## Terms

- **Store subscription:** a named reader of the event store's log, with its checkpoint in `processor_checkpoints`. It runs its handler and saves the checkpoint in one database transaction; on failure it rolls back and delivers the same event again.
- **Projection:** a handler on a store subscription that writes a view document, with a version check that skips an event its version has passed.
- **Reactor:** a handler on a store subscription with side effects: forwarders, the saga, gateway clients, and today `OrderMetrics`.
- **Edge fault:** a failure switched on at the bus, the event store's database, the sandboxes or time, never in the sample's own code.
- **Named customer:** a shopper customer with a fixed id from the scenario, whom a scenario's faults hit.
- **Scenario:** a named set of edge faults and named customers, picked with `WORKSHOP_SCENARIO`: one per exercise, plus `incident-01` to `incident-06`.
- **Sandbox:** the sample's own adapter of an outside system: `SandboxPaymentGateway` for `PaymentGateway`, `SandboxWarehouse` for `FulfillmentService`.
- **Shopper:** a program outside the app that shops through the HTTP API and the sandbox pages.
- **Test step:** a step in an `ApiE2ESpecification` test that the outside world does, including switching a fault on.
- **Scenario test:** an `ApiE2ESpecification` test that starts the app with `workshop.scenario=<name>`, plays or waits for the named customer, and checks the criterion's observable result.

## Rules for every step

TDD: a failing test first, then the code, then refactor. After each step `./gradlew build` and `./gradlew eventCatalogTest` pass and the output is pristine; the completion hook runs `spotlessApply`. Tests follow `AGENTS.md`: named after observable behaviour, Given / When / Then, AssertJ, no mocking library, fakes that implement the real interface. Update the README and HOWTO for what the step changes, and the Java blocks in them that copy changed code. No git.

Criteria that describe what an attendee explains or decides are written into the exercise's README and `SOLUTION.md`; their tests check the observable part the attendee relies on.

---

## Step 1. Business metrics recorded at append

```text
Use the `implement-step` skill.

What to build
The orders module records its business metrics (revenue, and the lead times paid, sent, completed) when the order's events are appended, instead of on its own store subscription. A store subscription that delivers an event again after a failed transaction no longer counts revenue twice.

Context
- `core/commands/CommandHandler.java`: `handleOnce` reads the stream's events (`eventsOf(id)`), decides, appends, and returns the next version. `handle` wraps it in a retry on `ConcurrentModificationException`.
- `ecommerce/orders/OrderMetrics.java`: a `Reactor` subscribed as `eventStore.subscribe("order-metrics", orderMetrics)` in `ecommerce/orders/OrdersConfig.java`. It records `revenue` on `OrderPaymentCaptured`, and the `paid`, `sent`, `completed` lead times on `OrderConfirmed`, `OrderPackageSent`, `OrderCompleted`, reading `OrderPlaced.placedAt` with `eventStore.read`. It also registers the gauges `ecommerce.orders.in.progress` and `ecommerce.orders.awaiting.payment`.
- The PostgreSQL store appends through its own Hikari pool (`core/eventstore/postgresql/PostgreSQLEventStore.java`), so an append never joins a subscription's transaction.
- `core/subscriptions/SubscriptionCheckpoints.handle` runs the handler and the checkpoint save in one transaction.

What to change
- `core/commands` gets `CommandHandlingMetrics`, which `CommandHandler` takes and calls once after each successful append, with the stream id, the stream's events it read before deciding, and the appended events. The existing constructor stays for modules that pass none; they record nothing.
- `OrderMetrics` implements it, reads `placedAt` from the passed events (no extra read), stops being a `Reactor`, and keeps its two gauges. `OrdersConfig` passes it to the orders `CommandHandler` and no longer subscribes `order-metrics`.
- `CommandHandler.handle` keeps returning the version.
- For the test of 8.2, add a test-only `EventStore` decorator in `src/test/java/io/eventdriven/testing/eventstore`, wrapped around the application's `EventStore` bean by the tests' configuration (a `BeanPostProcessor` in `OutsideWorld`), with a test step that makes every store subscription's handler throw once after it handled one stream's event of one type. Throwing after the handler rolls the subscription's transaction back, as a failed checkpoint save does. Step 9 replaces it.
- README "Business metrics": the metrics are recorded at append.

Similar code
- `src/test/java/io/eventdriven/core/commands/CommandHandlerTests.java`.
- `src/test/java/io/eventdriven/ecommerce/PurchaseTests.java`, `theCustomerIsChargedOnlyAfterThePackageWasSentAndThatCompletesTheOrder`, with `expectMetric`.
- `src/test/java/io/eventdriven/ecommerce/OutsideWorld.java` for test beans; `FailingFirstSendKafkaTemplate` for a fake named after what it does.

Blocked by
None.

Acceptance criteria
8. The orders module records its business metrics when the order's events are appended, so a redelivery can't count them twice.
   8.1. GIVEN a placed order WHEN it is confirmed, its package sent and its payment captured THEN `ecommerce.order.lead.time` records the stages `paid`, `sent` and `completed` once each, and `ecommerce.order.revenue` records the amount once.
   8.2. GIVEN a paid order WHEN the transaction of every store subscription that handles its `OrderPaymentCaptured` fails once after the handler ran THEN each of them gets the event again, and `ecommerce.order.revenue` still records the amount once.
   8.3. GIVEN a command that decides no events WHEN it is handled THEN no business metric is recorded.
   8.4. GIVEN a version conflict that `CommandHandler` retries WHEN the retry appends THEN the metrics are recorded once.
   8.5. GIVEN commands of the cart, payments and shipments modules WHEN they are handled THEN no `ecommerce.order.*` meter changes, and `CommandHandler.handle` still returns the stream's version.
   8.6. GIVEN the app starts WHEN its subscriptions are listed in `processor_checkpoints` THEN there is no `order-metrics`, and `ecommerce.orders.in.progress` and `ecommerce.orders.awaiting.payment` still report from their views.

Tests
- 8.1: PurchaseTests.theCustomerIsChargedOnlyAfterThePackageWasSentAndThatCompletesTheOrder and theProvidersConfirmationConfirmsTheOrderAndRequestsFulfillmentInThePayNowTrace (existing) - assert `paid`, `sent`, `completed` and the revenue each recorded once.
- 8.2: PurchaseTests.aSubscriptionFailingOnceAfterTheCaptureStillCountsTheRevenueOnce - asserts `expectMetric("ecommerce.order.revenue", Map.of(), 1)` after every subscription that handles the order's `OrderPaymentCaptured` failed once; fails before the change.
- 8.3: CommandHandlerTests.aCommandThatDecidesNoEventsRecordsNoMetrics - asserts the metrics aren't called.
- 8.4: CommandHandlerTests.aRetriedConflictRecordsTheMetricsOnce - asserts one call, with the events of the append that succeeded.
- 8.5: CommandHandlerTests.handlingWithoutMetricsReturnsTheVersion - asserts the returned version; PurchaseTests checks that no `ecommerce.order.*` meter changes on cart and payment commands.
- 8.6: ECommerceSettingsTests.thereIsNoOrderMetricsSubscription - asserts no `order-metrics` row after a purchase, and both gauges still report.
- extra: CommandHandlerTests.aFailedAppendRecordsNoMetrics - covers `AppendResult.UnexpectedFailure`.
- extra: CommandHandlerTests.metricsGetTheEventsReadBeforeDeciding - covers the passed past events.
Breaks: none expected; tests that wait for `order-metrics` to catch up drop that wait.
```

---

## Step 2. Lag visible for a stuck subscription

```text
Use the `implement-step` skill.

What to build
A store subscription records its lag on every delivery attempt, failed ones too, and **Views falling behind** fires when one subscription's highest lag stays over 5 seconds for 1 minute, naming it.

Context
- `core/eventstore/EventStoreObservations.handled` records `eventdriven.subscription.lag` (time since `appendedAt`); it is called only after success in `core/eventstore/postgresql/PostgreSQLSubscription.java` (`:127`) and `core/eventstore/kurrentdb/KurrentDBEventStore.java` (`:164`).
- `PostgreSQLSubscription.fail` resets the cursor and retries after a back-off.
- `observability/alerting/ecommerce.yaml`, rule `views-behind`: `histogram_quantile(0.95, sum by (le) (rate(eventdriven_subscription_lag_milliseconds_bucket[5m])))` over 5000 for 5m.
- The **Subscription lag** panel in `observability/dashboards`.

Similar code
- `src/test/java/io/eventdriven/core/eventstore/DurableEventStoreTests.java`, `aSubscriptionThatFailsRepeatedlyGetsTheEventAgainUntilItSucceeds`.
- Tests under `src/test/java/io/eventdriven/testing/grafana` for the alert rules and dashboards.

Blocked by
None.

Acceptance criteria
9. A stuck subscription shows on **Subscription lag** and fires **Views falling behind**, so attendees can see which subscription is stuck.
   9.1. GIVEN a store subscription whose handler fails every time for one event WHEN it retries for 2 minutes THEN `eventdriven.subscription.lag` for that subscription keeps growing with each attempt, and **Views falling behind** fires, naming the subscription.
   9.2. GIVEN all other subscriptions are healthy WHEN one is stuck THEN the alert still fires.
   9.3. GIVEN the handler succeeds again WHEN the subscription catches up THEN its lag drops, and the alert resolves.

Tests
- 9.1: DurableEventStoreTests.aStuckSubscriptionRecordsAGrowingLagOnEveryAttempt - asserts the recorded lag for that subscription grows across attempts, on PostgreSQL and KurrentDB.
- 9.1, 9.2: an alert-rule test that `views-behind` takes the highest lag per subscription, fires over 5000 ms for 1 minute and labels the subscription - asserts one subscription over the threshold is enough.
- 9.3: DurableEventStoreTests.aSubscriptionThatRecoversRecordsALagThatDrops - asserts the lag after catch-up is lower than during the stall.
- extra: EventStoreTests - the in-memory store still records lag on success.
Breaks: tests that count one lag record per event; update them to the new count.
```

---

## Step 3. Generated docs that match the code

```text
Use the `implement-step` skill.

What to build
The generated OpenAPI and AsyncAPI documents, and so Swagger and EventCatalog, show that cancel answers `202`, and that `orders-payments-responses` is bound to `payments-responses` with `ecommerce.order.*`.

Context
- `ecommerce/orders/OrdersController.java`, `cancel`: returns `ResponseEntity.accepted()`, annotated only with `@Operation(operationId = "CancelOrder")`, so springdoc documents `200`.
- `ecommerce/orders/OrdersConfig.java:52`, `:90`: the binding with `ecommerce.order.*`.
- Springwolf documentation in `core/documentation/` (`InMemoryBindings`, `ModuleOperations`, ...) and `ecommerce/ECommerceDocumentationConfig.java`.
- `build.gradle` generates `eventcatalog/specs/openapi-*.json` and `asyncapi-*.json`; `eventCatalogTest` checks the catalog.

Similar code
- `src/test/java/io/eventdriven/ecommerce/ECommerceDocumentationTests.java`, for example `ordersDocumentsItsInternalChannelAndItsOwnQueues`.

Blocked by
None.

Acceptance criteria
10. The generated docs answer the questions exercise 1 asks.
    10.1. GIVEN the OpenAPI document of the orders module WHEN the attendee looks at `POST /customers/{customerId}/orders/{orderId}/cancel` THEN it lists `202`.
    10.2. GIVEN the AsyncAPI document of the orders module WHEN the attendee looks at the channel `orders-payments-responses` THEN it shows the binding to `payments-responses` with `ecommerce.order.*`.
    10.3. GIVEN the docs are regenerated WHEN `./gradlew eventCatalogTest` runs THEN EventCatalog shows both.

Tests
- 10.1: ECommerceDocumentationTests.cancelingAnOrderIsDocumentedAsAccepted - asserts the cancel operation lists `202` and not `200`.
- 10.2: ECommerceDocumentationTests.ordersPaymentsResponsesShowsItsBindingToPaymentsResponses - asserts the binding names `payments-responses` and `ecommerce.order.*`.
- 10.3: the EventCatalog test run by `eventCatalogTest` - asserts the orders service page shows `202` and the binding.
- extra: retry-payment and checkout-session document what their code returns.
```

---

## Step 4. No hold left behind by a cancel during the authorization

```text
Use the `implement-step` skill.

What to build
When an authorization arrives for the current payment of an order that was canceled, the order asks to release that payment, and the saga sends `CancelPayment`. No money stays held.

Context
- `ecommerce/orders/OrderDecider.java`: `cancel` cancels an `Opened` order; `paymentStatusOf` gives `NotAuthorized` unless the payment is `Authorized`; `recordPaymentAuthorization` decides no events for a canceled order.
- `ecommerce/orders/OrderSaga.java`, `onOrderCanceled`: sends `CancelPayment` only for `PaymentStatus.Authorized`.
- `ecommerce/payments/PaymentDecider.java`, `cancel`: cancels only an `Authorized` payment; it stays as it is.
- `src/test/java/io/eventdriven/ecommerce/orders/OrderTests.java`, `aHoldRecordedAfterTheOrderWasCanceledEmitsNothing`, guards the behaviour this step reverses (approved in qa Q49).

What to change
`recordPaymentAuthorization` for the current payment of a canceled order decides a new order event that asks to release that payment; the saga translates it into `CancelPayment`. Add the event to `OrderEvent`, to the EventCatalog messages, and to the README's compensation section.

Similar code
- `OrderTests` for the decider; `OrderSaga` and its tests; `PurchaseTests.aRejectedFulfillmentCancelsTheOrderCancelsTheHoldAndReleasesTheStock`.

Blocked by
None.

Acceptance criteria
11a. A customer who cancels before the payment is authorized is never left with money held.
    11a.1. GIVEN an order whose payment is still pending WHEN the customer cancels it, and the provider then confirms the authorization THEN the order stays canceled, the saga sends `CancelPayment` for that payment, the payment is canceled, and **Money lost** doesn't fire.
    11a.2. GIVEN the same WHEN the authorization comes twice THEN `CancelPayment` is sent for each, and the payment is canceled once.
    11a.3. GIVEN an order canceled after its payment failed WHEN an authorization for that failed payment arrives later THEN the hold is released the same way (this replaces what `OrderTests.aHoldRecordedAfterTheOrderWasCanceledEmitsNothing` guards today).

Tests
- 11a.1: OrderTests.anAuthorizationForACanceledOrdersPaymentAsksToReleaseIt - asserts the release event; PurchaseTests.cancelingBeforeTheAuthorizationAndThenPayingCancelsThePayment - asserts `CancelPayment` published and the payment canceled.
- 11a.2: PurchaseTests.anAuthorizationArrivingTwiceForACanceledOrderCancelsThePaymentOnce - asserts two `CancelPayment` and one `PaymentCanceled`.
- 11a.3: OrderTests.aHoldRecordedAfterTheOrderWasCanceledAsksToReleaseIt - replaces `aHoldRecordedAfterTheOrderWasCanceledEmitsNothing`.
- extra: OrderTests.anAuthorizationForAnotherPaymentOfACanceledOrderEmitsNothing - covers a payment id that isn't the order's current one.
Breaks: `aHoldRecordedAfterTheOrderWasCanceledEmitsNothing`, replaced as above; contract snapshot tests that list the order events (accept the new snapshot).
```

---

## Step 5. A customer id with no personal data, carried in every message

```text
Use the `implement-step` skill.

What to build
Each login gets a random customer id, kept in the login cookie, and every message's metadata carries the customer id, propagated like the correlation id.

Context
- `ecommerce/shop/ShopPages.java`: login stores the name in the `customer` cookie; `customerIdOf(name)` is `UUID.nameUUIDFromBytes` of the lower-cased name.
- `core/messaging/MessageMetadata.java` and `MessageContext.java`: correlation and causation ids, kept in tracing baggage (`application.properties:53-57`) and written to `message_metadata` by the stores; commands from outside take over the ids of the last event in the stream they change (`CommandHandler.handleContinuingTrace`).

What to change
- Login creates a random UUID and stores it in the cookie with the name for display. A shopper's named customer can log in with its fixed id (used from step 11).
- `MessageMetadata` gets the customer id. The first command of a flow takes it from the HTTP request's customer (path or login cookie); it is passed on like the correlation id, stored by every event store, and carried by both brokers.

Similar code
- `src/test/java/io/eventdriven/ecommerce/shop/ShopPagesTests.java`, `src/test/java/io/eventdriven/core/eventstore/EventStoreMetadataTests.java`, `PostgreSQLEventStoreMetadataTests`, `KurrentDBEventStoreMetadataTests`, `PurchaseTests` with `expectCausation`.

Blocked by
None.

Acceptance criteria
6. A customer id carries no personal data.
   6.1. GIVEN a person logs in as "Chloe" in two browsers WHEN each looks at their customer id THEN the two ids are different random UUIDs, and neither can be computed from the name.
   6.2. GIVEN a logged-in customer WHEN they come back in the same browser THEN the login cookie gives them the same customer id and their carts.
   6.3. GIVEN a customer's purchase WHEN its messages are stored and sent THEN each message's metadata carries that customer id, starting with the first command, which takes it from the HTTP request's customer, and including the messages that come from outside the application, which take it over from the last event of the stream they change.

Tests
- 6.1: ShopPagesTests.loggingInTwiceUnderOneNameGivesTwoCustomers - asserts different ids, neither equal to `UUID.nameUUIDFromBytes` of the name.
- 6.2: ShopPagesTests.aCustomerComingBackKeepsTheirIdAndCarts - asserts the same id and cart list from the cookie.
- 6.3: EventStoreMetadataTests.storedEventsKeepTheCustomerId (all three stores); PurchaseTests.everyMessageOfAPurchaseCarriesTheCustomerId - asserts every stored and published message of one purchase, from the first command to `ConfirmPaymentAuthorization`, has the customer id.
- extra: a message published with no customer in context has no customer id, and nothing fails.
Breaks: tests that compute the customer id from the name (`shop/Customer`, `ShopRequests`, `ShopInBrowserTests`); change them to read the id from the login response.
```

---

## Step 6. The sandboxes as the one adapter

```text
Use the `implement-step` skill.

What to build
`SandboxPaymentGateway` and `SandboxWarehouse` are the only adapters of `PaymentGateway` and `FulfillmentService`. They hold every fault of the test fakes, switched on per payment or shipment id by a test step or a person on the sandbox page, record the calls they get, and show them on their pages. The tests use them, and the fakes are deleted. Matching a scenario's named customer by the metadata's customer id comes in step 10.

Context
- `ecommerce/payments/sandbox/SandboxPaymentGateway.java`, `SandboxCheckoutPage.java`; `ecommerce/shipments/sandbox/SandboxWarehouse.java`, `SandboxWarehousePage.java`; wired in `ECommerceApplicationConfig.java:217`, `:222`; the stock check is a `Function<Shipment.ProductItem, Boolean>` bean (`:226-227`, used in `ShipmentFacade`).
- Test fakes: `src/test/java/io/eventdriven/ecommerce/payments/PaymentProvider.java` (`refusesTheFirstCaptureOf`, `isUnreachableFor`, `refusesEverythingAfterAuthorizing`, `callsFor`, checkout URL `https://checkout.example/c/pay/<tail>`) and `src/test/java/io/eventdriven/ecommerce/shipments/Warehouse.java` (`isUnreachableFor`, `isOutOf`, `isAvailable`, `requestsFor`, `wasAskedToSend`), both `@Primary` in `OutsideWorld`.
- The sandbox's checkout session id is random today.

What to change
- Move each fault into its sandbox, per payment or shipment id; add "stock check fails" per shipment, by giving the sandbox's stock check the shipment it checks for. Derive the checkout session id from the payment id. Record calls per payment (`capture:<amount>`, ...) and requests per shipment, and list them on the sandbox pages.
- Test steps in `PaymentRequests` and `ShipmentRequests` switch the faults on; tests read the recorded calls.
- `OutsideWorld` keeps `MovableClock`, `ChangeablePrices` and `Time`; delete `PaymentProvider` and `Warehouse`.

Similar code
- Tests in `src/test/java/io/eventdriven/ecommerce/payments/sandbox` and `shipments/sandbox`; `PaymentRequests`, `ShipmentRequests`.

Blocked by
None.

Acceptance criteria
7. Tests, scenarios and people switch on outside failures in the sandboxes, so the running app, the scenarios and the tests share one adapter.
   7.1. GIVEN the sandbox payment gateway WHEN, for one payment id, the fault "refuse the first capture", "unreachable" or "refuse everything after authorizing" is on THEN that payment's calls fail the same way they do with today's fake `PaymentProvider`, and other payments succeed.
   7.2. GIVEN the sandbox warehouse WHEN, for one shipment id, the fault "unreachable" or "stock check fails" is on, or a product is set out of stock THEN that shipment's requests fail, or the product answers out of stock, the same way they do with today's fake `Warehouse`.
   7.3. GIVEN a payment id WHEN a checkout session is opened THEN its session id is derived from the payment id.
   7.4. GIVEN calls to a sandbox WHEN a test or a person reads the sandbox page THEN it lists the calls per payment (for example `capture:<amount>`) and the requests per shipment.
   7.5. GIVEN the existing tests WHEN they run THEN they use the sandboxes, with test steps for the faults and the sandbox's recorded calls for their checks; the fakes `PaymentProvider` and `Warehouse` are gone; every test passes.

Tests
- 7.1: SandboxPaymentGatewayTests.refusingTheFirstCaptureRefusesOnlyThatPaymentsFirstCapture, anUnreachablePaymentFailsItsCalls, refusingEverythingAfterAuthorizingFailsTheCapture - assert per-id failures, and other payments succeed.
- 7.2: SandboxWarehouseTests.anUnreachableShipmentFailsItsRequests, aFailingStockCheckFailsThatShipmentsReservation, aProductOutOfStockAnswersOutOfStock.
- 7.3: SandboxPaymentGatewayTests.theCheckoutSessionIdIsDerivedFromThePaymentId.
- 7.4: sandbox page tests with `htmlContaining` listing `capture:<amount>` and the shipment requests.
- 7.5: the whole existing suite, with every use of `PaymentProvider` and `Warehouse` replaced.
- extra: switching a fault off restores the normal answer.
Breaks: every test using `PaymentProvider` or `Warehouse`; update them to the sandbox test steps and recorded calls.
```

---

## Step 7. Short deadlines as settings

```text
Use the `implement-step` skill.

What to build
The payment validity, authorization hold, payment terms and worker intervals are settings, and the workshop settings make them short.

Context
- `ecommerce/payments/PaymentsConfig.java:89-91` (`Payment.Validity.of(Duration.ofHours(24))`), `ecommerce/payments/sandbox/SandboxPaymentGateway.java:40` (`holdValidity = Duration.ofDays(7)`), `ecommerce/orders/OrdersConfig.java:99-101` (`PaymentTerms.within(Duration.ofDays(7))`), workers `ScheduledPaymentTimeoutWorker`, `ScheduledAuthorizationExpiryWorker`, `ScheduledUnpaidOrdersWorker` at `@Scheduled(fixedRate = 1, timeUnit = MINUTES)`.
- `src/main/resources/application.properties`; a `workshop` Spring profile for the workshop settings.

Similar code
- `src/test/java/io/eventdriven/ecommerce/ECommerceSettingsTests.java`.

Blocked by
Step 6.

Acceptance criteria
5. The deadlines are short, so deadline exercises fit in a session.
   5.1. GIVEN the workshop profile WHEN an order waits for payment THEN the payment validity is 5 minutes, the authorization hold 10 minutes, the payment terms 10 minutes, and the workers run every 15 seconds.

Tests
- 5.1: ECommerceSettingsTests.theWorkshopProfileSetsShortDeadlines - asserts the four values; a PurchaseTests-style test on the workshop profile that a payment times out after 5 minutes of the test clock.
- extra: without the workshop profile the defaults stay 24 hours, 7 days, 7 days and one minute.
```

---

## Step 8. Bus faults

```text
Use the `implement-step` skill.

What to build
A decorator around `MessageBus` that applies an edge fault to the messages of one message type and one customer id: remove `traceparent`, deliver twice, delay without holding the queue, or fail every publish for a time. It prepares the scenarios of step 10, which use it.

Context
- `core/messaging/MessageBus.java` (`publish`, `subscribe`, `use`, `whenCaughtUp`), `kafka/KafkaMessageBus.java`, `rabbitmq/RabbitMQMessageBus.java`, `inmemory`.
- The customer id in the metadata (step 5).
- `MessageFailureStrategy`, `RetryBackOff` for retries and dead letters.

Similar code
- `src/test/java/io/eventdriven/core/messaging/kafka/KafkaMessageBusTests.java`, `KafkaMessageBusFailureTests.java`, and the RabbitMQ equivalents.

Blocked by
Step 5.

Acceptance criteria
None of its own: the criteria are in the exercises that use it (15.1, 17.1, 19.1, 23.1). Preparation, allowed because step 10 needs it.

Tests
- extra: a fault matches only its message type and customer id - other customers' messages pass unchanged, on Kafka and RabbitMQ.
- extra: removing `traceparent` keeps `baggage`, `messageId`, the correlation and the causation headers.
- extra: delivering twice gives two deliveries with one message id.
- extra: a delay holds only the matched message; a later message of another customer is handled first.
- extra: failing every publish for a time fails publishes until the time ends; then they succeed.
```

---

## Step 9. Store subscription faults

```text
Use the `implement-step` skill.

What to build
A decorator around a store subscription's handling and database work that applies an edge fault to one message type and one customer id: fail the transaction once after the handler ran, fail the write every time, or slow the write. It prepares the scenarios of step 10, and replaces step 1's test-only decorator.

Context
- `core/eventstore/EventStore.subscribe`, `core/subscriptions/SubscriptionCheckpoints.handle`, `PostgreSQLSubscription`, `KurrentDBEventStore`.
- The test-only decorator from step 1 in `src/test/java/io/eventdriven/testing/eventstore`.

Similar code
- `DurableEventStoreTests.failedCheckpointRollsBackTheProjectionsDocument`, `aSubscriptionThatFailsRepeatedlyGetsTheEventAgainUntilItSucceeds`.

Blocked by
Steps 1, 5.

Acceptance criteria
None of its own: the criteria are in the exercises that use it (18.1, 21.1, 24.1, 29.2). Preparation, allowed because step 10 needs it.

Tests
- extra: failing once after the handler rolls the projection back and delivers the event again, for the matched customer only.
- extra: failing every time keeps the checkpoint before the event; switching it off lets the subscription catch up.
- extra: slowing the write delays only the matched events by the set time.
- extra: PurchaseTests.aSubscriptionFailingOnceAfterTheCaptureStillCountsTheRevenueOnce runs on this decorator; the test-only one is deleted.
```

---

## Step 10. Scenarios and the switch

```text
Use the `implement-step` skill.

What to build
`WORKSHOP_SCENARIO` picks a scenario at start: one per exercise and `incident-01` to `incident-06`. A scenario lists its faults (bus, store, sandbox) and its named customers with fixed ids and moments. Sandbox faults of a scenario match the customer id in the metadata of the message being handled. A Developer tools page and endpoint switch the faults that criteria turn on or off live, and the slow-view fault for the logged-in customer.

Context
- Faults from steps 6, 8, 9; the customer id from step 5.
- Scenario contents from the spec's exercise criteria: `correlation` (Ben, 15.1), `idempotency` (Chloe, 17.1), `delivery-guarantees` (Dan 18.1, broker unreachable 19.1, Eva 20.1, Finn 21.1 turned on by the trainer), `concurrency-and-consistency` (Gaby 23.1, Hugo 23a.1; the slow view of 24.1 on the attendee's request), `compensation-and-deadlines` (Jan and Jo 26.1, Kim 27.1), incidents 29.1 (Mia, Noah, Olga, Pia, Quinn) and 29.2 (Lea).
- The shop's Developer tools section in the templates.

Similar code
- `ECommerceSettingsTests` for property-driven wiring; the module page tests for `htmlContaining`.

Blocked by
Steps 6, 7, 8, 9.

Acceptance criteria
3. The trainer or an attendee picks a scenario, so the faults happen the same way on every machine.
   3.1. GIVEN either way in WHEN `WORKSHOP_SCENARIO=<exercise>` is set at start THEN the scenario's faults are on, each for its named customer's id, and every other customer shops normally.
   3.2. GIVEN the scenario `delivery-guarantees` WHEN the trainer turns "broker unreachable", Eva's stock-check fault or Finn's write fault on or off on the Developer tools page THEN the fault starts or stops without a restart.
   3.3. GIVEN `WORKSHOP_SCENARIO=incident-NN` WHEN the app starts THEN that incident's fault is on, and nothing the attendee sees names the exercise it comes from.

Tests
- 3.1: ScenarioTests.aScenarioTurnsOnItsFaultsOnlyForItsNamedCustomers - one per exercise scenario, acting as the named customer and as another customer.
- 3.2: DeveloperToolsTests.switchingAFaultOnAndOffTakesEffectWithoutARestart - for each of the three faults.
- 3.3: ScenarioTests.anIncidentTurnsOnItsFaultWithoutNamingItsExercise - asserts the pages and endpoints show no exercise name.
- extra: DeveloperToolsTests.theSlowViewFaultAppliesOnlyToTheLoggedInCustomer.
- extra: a sandbox fault of a scenario hits the named customer's payment or shipment and no other.
- extra: an unknown scenario name fails the start with a message listing the names; no `WORKSHOP_SCENARIO` turns no fault on.
```

---

## Step 11. The shopper

```text
Use the `implement-step` skill.

What to build
A second main class in the same build that shops through the HTTP API and the sandbox pages: background customers about one purchase every 10 to 20 seconds, with a fixed share of declined cards, out-of-stock products and rejected packages, plus the scenario's named customers with their fixed ids at their moments, each doing what its criterion says. It decides only its own customers' packages and retries a `503` with back-off.

Context
- The HTTP API of carts and orders; the sandbox pages (`SandboxCheckoutPage`, `SandboxWarehousePage`); login with a fixed id (step 5); scenarios (step 10); `ecommerce/shop/DemoProducts.java`; the **Payments failing** rule in `observability/alerting/ecommerce.yaml` for the declined share.

Similar code
- `src/test/java/io/eventdriven/ecommerce/shop/ShopRequests.java`, `Customer.java` for driving the shop over HTTP; `MovableClock` for an injectable clock.

Blocked by
Step 10.

Acceptance criteria
4. The shopper creates the example data, so there is traffic to observe and the alerts can fire.
   4.1. GIVEN the workshop runs WHEN 10 minutes pass THEN background customers have bought about one purchase every 10 to 20 seconds, with a fixed share of declined cards, out-of-stock products and rejected packages.
   4.2. GIVEN a scenario WHEN its named customer's moment comes THEN that customer shops with its fixed id, through the HTTP API and the sandbox pages, and does what its criterion says.
   4.3. GIVEN an attendee's own order waits for its package WHEN the shopper runs THEN the shopper doesn't send, reject or otherwise decide it: the shopper decides only its own customers' packages.
   4.4. GIVEN the app answers `503` WHEN the shopper calls it THEN the shopper retries with back-off and goes on with other customers.
   4.5. GIVEN no scenario WHEN the shopper runs for 10 minutes THEN no alert fires: the share of declined cards stays under what fires **Payments failing**.

Tests
- 4.1: ShopperTests.backgroundCustomersBuyAtTheSetRate - the shopper on the test's MovableClock; asserts the number of orders in 10 minutes of test time and the shares.
- 4.2: ShopperTests.aNamedCustomerShopsAtItsMoment - asserts the named customer's order appears with its fixed id after its moment, and its actions (for example Jan pays again, Jo doesn't).
- 4.3: ShopperTests.theShopperLeavesOtherCustomersPackagesAlone - asserts an attendee's waiting package is still waiting.
- 4.4: ShopperTests.theShopperRetriesA503 - asserts the purchase completes after the app answered `503`.
- 4.5: ShopperTests.backgroundTrafficFiresNoAlert - asserts the declined share stays under the **Payments failing** threshold.
- extra: one failed purchase doesn't stop the shopper.
```

---

## Step 12. Docker image, CI and the workshop Compose profile

```text
Use the `implement-step` skill.

What to build
A multi-stage Dockerfile, a CI job that publishes the image, and the `workshop` and `workshop-services` Compose profiles with the app, the shopper, PostgreSQL, both brokers and both broker UIs, Grafana, EventCatalog served from a container, and pgweb with saved queries.

Context
- `docker-compose.yml`: profiles `kurrentdb`, `postgres`, `postgres-ui` (pgAdmin), `kafka`, `rabbitmq`, `otel`, ...
- `.github/workflows/samples_e-commerce.yml` at the repository root.
- `build.gradle`: `eventCatalog` builds the catalog.
- `browser-ui/findings.md`: pgweb (`sosedoff/pgweb`, `--readonly`, `--url`, `--queries-dir` with files starting `-- pgweb: host="postgres" title="..." mode="readonly"`, port 8081), Kafbat UI (`ghcr.io/kafbat/kafka-ui`, `KAFKA_CLUSTERS_0_*`, a host port other than 8080).
- Saved queries from the spec: a stream's events with their metadata, the events of one correlation id, the checkpoints, the views of one order.

Similar code
- The existing Compose services and profiles.

Blocked by
Step 11.

Acceptance criteria
1. An attendee with Docker only starts the workshop, so they can learn without a JDK.
   1.1. GIVEN Docker and no JDK WHEN the attendee runs `docker compose --profile workshop up` in `samples/e-commerce` THEN the app, the shopper, PostgreSQL, Kafka, Grafana, EventCatalog, Kafbat UI and the PostgreSQL UI start, and the shop, Grafana, EventCatalog, Kafbat UI and the PostgreSQL UI answer in the browser.
   1.2. GIVEN Docker only WHEN the attendee runs the same command with `MESSAGING_BUS=rabbitmq` THEN the app uses RabbitMQ instead of Kafka, and the RabbitMQ management UI shows its queues. Both brokers and both broker UIs start in the `workshop` profile.
   1.3. GIVEN Docker only WHEN the attendee builds the image from the sample's Dockerfile THEN the workshop starts from that local image.
   1.4. GIVEN a push WHEN CI runs THEN it publishes the app image for amd64 and arm64 to GitHub Container Registry, tagged `latest` and with the commit SHA.
   1.5. GIVEN a workshop run WHEN the trainer sets its fixed tag in the sample's `.env` THEN `docker compose --profile workshop up` pulls that tag and not `latest`.

Tests
- 1.1, 1.2, 1.3: WorkshopComposeTests (Testcontainers' Compose module, apart from `build` like `e2eTest`) - builds the image, starts the profile, checks each URL answers; once on Kafka, once with `MESSAGING_BUS=rabbitmq`.
- 1.4: the CI job's run on push - asserts the amd64 and arm64 manifests and both tags.
- 1.5: WorkshopComposeTests with a tag set in `.env` - asserts the image reference.
- extra: pgweb's saved queries run read-only and return rows for a purchase.
```

---

## Step 13. The Gradle workshop task

```text
Use the `implement-step` skill.

What to build
`./gradlew workshop -Pscenario=<name> [-Pbus=rabbitmq]` starts the `workshop-services` profile through Spring Boot's Docker Compose support, runs the app with the workshop settings, and runs the shopper beside it.

Context
- `build.gradle` (`bootRun`, `e2eTest`), Spring Boot Docker Compose support, the profiles of step 12, `WORKSHOP_SCENARIO`.

Similar code
- `bootRun` and the `eventCatalog*` tasks in `build.gradle`.

Blocked by
Step 12.

Acceptance criteria
2. An attendee with a JDK runs the workshop from the local code, so they can change code and see it run.
   2.1. GIVEN a JDK and Docker WHEN the attendee runs `./gradlew workshop -Pscenario=<name>` THEN the services of the `workshop-services` profile start, and the app and the shopper run from the local code with the PostgreSQL event store, the short deadlines and the scenario.
   2.2. GIVEN the same WHEN the attendee adds `-Pbus=rabbitmq` THEN the app and the services use RabbitMQ.

Tests
- 2.1, 2.2: WorkshopGradleTests (apart from `build`) - runs the task, checks the shop answers with the scenario's fault on, then stops it; once per bus.
- extra: an unknown `-Pbus` value fails with the allowed values.
```

---

## Step 14. Agents, the kit's front door, and exercise 1 `tools`

```text
Use the `implement-step` skill.

What to build
The MCP servers in the workshop profile, the MCP config for Claude Code, Codex and OpenCode and the agent instructions in `samples/e-commerce`, the workshop README listing the exercises and prerequisites, exercise 1 `e01_tools` with README (context, goal, tasks, "Ask the agent") and `SOLUTION.md`, and the links from the root README and its workshops list.

Context
- `mcp-per-criterion/findings.md`: Grafana MCP read-only (`--disable-write`); Postgres MCP Pro (`crystaldba/postgres-mcp`, `--access-mode=restricted`) with a read-only PostgreSQL role; Kafbat UI's built-in MCP (`mcp.enabled=true`, SSE at `/mcp/sse`, `KAFKA_CLUSTERS_0_READONLY=true`) with an SSE-to-stdio bridge for Codex and OpenCode; the amazon-mq RabbitMQ server without `--allow-mutative-tools`, in an image the workshop builds.
- `tools/proposal.md` for the config file locations (`.mcp.json`, `.codex/config.toml`, `opencode.json`).
- Other workshops' README shape under `workshops/*/exercises`.

Similar code
- The repository root's agent setup (`AGENTS.md`, `.agents`), in shape.

Blocked by
Steps 3, 12.

Acceptance criteria
11. An attendee finds one purchase in every tool, so they learn what each shows.
    11.1. GIVEN no scenario and the shopper running WHEN the attendee logs in, adds two products, checks out, pays with 4242 4242 4242 4242 and clicks **Send** on the sandbox warehouse THEN the order page shows **Completed** with "Sandbox Express", AND the attendee finds the purchase in Tempo by `{ span.eventdriven.stream.name = "Order-<order id>" }`, as the rows of `ShoppingCart-…`, `Order-…`, `Payment-…` and `Shipment-…` in `messages` in the PostgreSQL UI, on the broker channels `orders-internal`, `payments-requests`, `payments-responses`, `shipments-requests` and `shipments-responses`, as rows in the views and in `processor_checkpoints`, and as one more completed order on the **Purchases** dashboard.
    11.2. GIVEN the agent with the shipped config WHEN the attendee asks it to find the same purchase THEN it finds the spans with Grafana MCP (`search_tempo_traces` with the same TraceQL), the four streams' events with Postgres MCP Pro (`messages` filtered by the four stream ids, in `global_position` order, the payment and shipment ids taken from the order's events), the views and `processor_checkpoints`, and the messages on each channel with Kafbat MCP (`getTopicMessagesV2`) or, on RabbitMQ, the queue depths with the RabbitMQ server; AND the attendee says what the agent couldn't see: consumed RabbitMQ messages.
12. An attendee answers from the documentation only, so they learn what EventCatalog, Springwolf and Swagger give.
    12.1. GIVEN EventCatalog, Springwolf and Swagger, and not the code WHEN the attendee answers who reads `PaymentFailed`, which queue binds `payments-responses` and with which pattern, which team owns shipments, what *capture* means in payments, and which endpoint cancels an order and what it answers THEN the answers are the orders module; `orders-payments-responses` with `ecommerce.order.*`; the team `shipments`; the entry in the payments ubiquitous language; and `POST /customers/{customerId}/orders/{orderId}/cancel` with `202`, each with the page it came from.
13. An attendee checks what an agent says, so they learn to verify an agent against evidence.
    13.1. GIVEN each of Claude Code, Codex and OpenCode opened in `samples/e-commerce` WHEN the attendee lists its MCP servers THEN Grafana MCP, Postgres MCP Pro, Kafbat MCP and the RabbitMQ server are connected, using only that client's shipped config file (`.mcp.json`, `.codex/config.toml`, `opencode.json`), and a write through any of them is refused.
    13.2. GIVEN the attendee's order WHEN the attendee asks the agent to explain its purchase flow THEN the agent's tools return the order's spans and, where a shipped server gives them, its events, AND the attendee marks each claim as confirmed or wrong against them, including that the capture comes only after the package was sent.
33. The kit is easy to find.
    33.1. GIVEN the repository's root `README.md` and its workshops list WHEN a reader opens them THEN both link to `samples/e-commerce/workshop/`.

Tests
- 11.1: ToolsScenarioTests.aPurchaseShowsInEveryStore - asserts the four streams, the views, the checkpoints and the Purchases metric for a by-hand purchase.
- 11.2, 13.2: McpTests.theAgentFindsAPurchaseThroughTheShippedServers - an MCP client calls the tools the README names for a test purchase and checks they return its spans, events and messages.
- 12.1: ECommerceDocumentationTests.eachToolsQuestionIsAnsweredByTheDocs - asserts each answer is in the generated docs and catalog pages.
- 13.1: McpTests.eachClientsConfigConnectsEveryServer - reads `.mcp.json`, `.codex/config.toml` and `opencode.json`, connects through each, lists the tools; McpTests.aWriteThroughAnyShippedServerIsRefused.
- 33.1: a docs check that both links exist.
- extra: the Codex and OpenCode configs reach Kafbat MCP through the bridge.
```

---

## Step 15. Exercise 2 `correlation`

```text
Use the `implement-step` skill.

What to build
The exercise folder `e02_correlation` with README (context, goal, tasks, ticket, named customers and their ids, "Ask the agent") and `SOLUTION.md`, and the scenario tests on Kafka for its criteria.

Context
- The `correlation` scenario (step 10), the shopper (step 11), the MCP servers (step 14).
- `MessageContext`, `message_metadata`, `KafkaMessageBus` headers.

Similar code
- `e01_tools` (step 14); `PurchaseTests` with `expectCorrelatedTrace` and `expectCausation`.

Blocked by
Steps 10, 11, 14.

Acceptance criteria
14. An attendee follows the ids of one purchase, so they learn how correlation and causation propagate.
    14.1. GIVEN the attendee's completed purchase WHEN they read `correlationId` and `causationId` in the events' `message_metadata` THEN they find two correlation ids: one from **Check out** (shared by `ShoppingCartCheckedOut`, `PlaceOrder`, `OrderPlaced`, `AuthorizePayment`, `ReserveStock`), and one from **Pay now**, which the provider's `ConfirmPaymentAuthorization` continues, AND each message's causation id is the id of the message before it.
    14.2. GIVEN the same WHEN they read `messaging.message.correlation_id` on the spans THEN they also find a third id on the outer `handle ConfirmPaymentAuthorization` span, which the sandbox page's request starts, while the nested span that changes the stream carries Pay now's id, AND they explain why: commands from outside the application take over the ids of the last event in the stream they change.
    14.3. GIVEN the agent WHEN the attendee asks it for the purchase's correlation and causation chain THEN it reads the stored events' ids with Postgres MCP Pro (`message_metadata->>'correlationId'`, `->>'causationId'`) and the commands' ids from the spans with Grafana MCP, because commands are sent on the bus and not stored, AND the attendee checks that the agent found both correlation ids.
15. An attendee finds where a trace breaks while the ids hold, so they learn that tracing and correlation are separate.
    15.1. GIVEN `WORKSHOP_SCENARIO=correlation`, where the bus removes only the `traceparent` header from messages on `payments-responses` for customer `Ben` **[new]** WHEN the shopper buys as `Ben` and the warehouse sends his package THEN Ben's purchase shows two more traces than a normal purchase's two (Check out, Pay now): one starting at the bus-side `handle PaymentAuthorized` on `orders-payments-responses`, one at the bus-side `handle PaymentCaptured`.
    15.2. GIVEN the same WHEN the attendee diagnoses it THEN they find that `correlationId` and `causationId` still link the messages, in `message_metadata` and in the message headers, and that `traceparent` is missing on `payments-responses` in Kafbat UI; on RabbitMQ, where consumed messages aren't kept, they compare the consumer spans' parents instead.
    15.3. Absorbed: the sample carries its own ids apart from the trace context, so one can break while the other holds.
    15.4. GIVEN the agent on Kafka WHEN the attendee asks why Ben's purchase has more traces THEN it finds the new traces with Grafana MCP by `messaging.message.correlation_id`, and with Kafbat MCP (`getTopicMessagesV2` on `payments-responses`) it compares the headers of Ben's message and another customer's: `traceparent` missing, `baggage` and `messageId` present. On RabbitMQ the agent can't read consumed messages, and the attendee explains why.

Tests
- 14.1: CorrelationScenarioTests.aPurchaseHasTwoCorrelationIdsAndAChainOfCausation - reads `message_metadata`.
- 14.2: CorrelationScenarioTests.theOuterConfirmationSpanCarriesAThirdId - Tempo spans.
- 14.3, 15.4: McpTests for these criteria's calls.
- 15.1: CorrelationScenarioTests.bensPurchaseHasTwoMoreTraces - asserts four traces and where the new ones start.
- 15.2: CorrelationScenarioTests.bensPaymentsResponsesMessageHasNoTraceparentButKeepsItsIds.
- extra: another customer's purchase in the same scenario keeps two traces.
```

---

## Step 16. Exercise 3 `idempotency`

```text
Use the `implement-step` skill.

What to build
The exercise folder `e03_idempotency` with README and `SOLUTION.md`, and the scenario tests on Kafka for its criteria.

Context
- The `idempotency` scenario (step 10), the shopper (step 11), the MCP servers (step 14); Springwolf's **Publish** for the attendee's own messages.

Similar code
- `e01_tools`; `PurchaseTests`, `OrderTests` for no-event decisions.

Blocked by
Steps 10, 11, 14.

Acceptance criteria
16. The attendee sends duplicates and late messages, so they learn why the sample absorbs them. Every case is absorbed.
    16.1. GIVEN an authorized order WHEN the attendee publishes in Springwolf the same `RecordOrderPaymentAuthorization` the order already got THEN the `command.handle` span shows `eventdriven.stream.version.before` equal to `eventdriven.stream.version.after`, and nothing is appended, AND the attendee explains that the decider decides no events for a state that already has the authorization.
    16.2. GIVEN an order waiting for payment WHEN the attendee clicks **Pay now**, goes back and clicks it again THEN both open the same checkout session.
    16.3. GIVEN a confirmed order WHEN the attendee calls cancel in Swagger THEN it answers `202`, the order stream gets nothing new, AND the attendee explains why `202` and not an error: the order is in the middle of the process, and the customer sees the result on the order page.
    16.4. GIVEN an order whose first payment failed and that was paid again with **Retry payment** WHEN the attendee publishes `PaymentFailed` for the first `paymentId` THEN the order appends nothing, because it ignores answers about any payment but its current one.
    16.5. GIVEN a checked-out cart WHEN the attendee publishes its `ShoppingCartCheckedOut` again THEN there is still one order, because the saga derives the order id from the cart id, AND the attendee explains what a random order id would do: two orders, shipped and billed twice.
    16.6. GIVEN the agent WHEN the attendee asks it to prove that 16.1, 16.4 and 16.5 changed nothing THEN it reads the order stream's last `stream_position` with Postgres MCP Pro before and after, and the `command.handle` spans with equal versions with Grafana MCP.
17. Duplicates nobody noticed are proven absorbed, so attendees answer "was anyone charged twice?" from evidence.
    17.1. GIVEN `WORKSHOP_SCENARIO=idempotency`, where the bus delivers every `PaymentAuthorized` of customer `Chloe` twice **[new]** WHEN the shopper buys as `Chloe`, pays, and the warehouse sends her package THEN the attendee, with the ticket "Finance asks if anyone was charged twice", finds two `handle PaymentAuthorized` spans with the same `messaging.message.id`, two `RecordOrderPaymentAuthorization` commands with the second appending nothing, and one `PaymentCaptured` for her payment in `messages`.
    17.2. GIVEN the agent WHEN the attendee asks it the ticket's question THEN it answers from evidence: with Postgres MCP Pro, no payment stream has more than one `PaymentCaptured`; with Kafbat MCP, two records with one `messageId` on `payments-responses`; with Grafana MCP, the two spans.
    17.3. Contrast: the cart answers a person's stale command with `412` when the version in `If-Match` is old, because a person has to see it.

Tests
- 16.1: IdempotencyScenarioTests.aRepeatedAuthorizationRecordAppendsNothing - asserts the `command.handle` span versions before and after are equal.
- 16.2: IdempotencyScenarioTests.payNowTwiceOpensOneCheckoutSession.
- 16.3: IdempotencyScenarioTests.cancelingAConfirmedOrderAnswers202AndAppendsNothing.
- 16.4: IdempotencyScenarioTests.aLateFailureForAnOldPaymentAppendsNothing.
- 16.5: IdempotencyScenarioTests.aRepeatedCheckoutPlacesOneOrder.
- 16.6, 17.2: McpTests for these criteria's calls.
- 17.1: IdempotencyScenarioTests.chloesDuplicatedAuthorizationIsAbsorbed - two deliveries with one message id, the second appends nothing, one `PaymentCaptured`.
- 17.3: IdempotencyScenarioTests.aStaleCartCommandAnswers412.
- extra: another customer's `PaymentAuthorized` comes once.
```

---

## Step 17. Exercise 4 `delivery-guarantees`

```text
Use the `implement-step` skill.

What to build
The exercise folder `e04_delivery-guarantees` with README (including the order: Dan and Eva at their moments, then the trainer's outage, then Finn's fault) and `SOLUTION.md`, and the scenario tests on Kafka for its criteria.

Context
- The `delivery-guarantees` scenario and the Developer tools switches (step 10), the fixed lag and alert (step 2), the shopper (step 11), the MCP servers (step 14).
- The log line "Subscription 'payments-external' failed; it continues from its checkpoint" (`PostgreSQLSubscription.java:150`); the Kafka producer timeouts (`KafkaMessageBus.java:193-204`); `RetryBackOff`; `<queue>-dlt` and `<queue>-dlq`.

Similar code
- `e01_tools`; `KafkaMessageBusFailureTests`, `DurableEventStoreTests`.

Blocked by
Steps 2, 10, 11, 14.

Acceptance criteria
18. A failed checkpoint makes a forwarder publish twice, so attendees learn at-least-once delivery.
    18.1. GIVEN `WORKSHOP_SCENARIO=delivery-guarantees`, where the transaction of the store subscription `payments-external` fails once for customer `Dan`, after its forwarder published `PaymentAuthorized` and before the checkpoint is saved **[new]** WHEN the shopper buys and pays as `Dan` THEN `PaymentAuthorized` is published twice with the same message id, and the second handling in the orders module appends nothing.
    18.2. GIVEN the same WHEN the attendee diagnoses it THEN they find "Subscription 'payments-external' failed; it continues from its checkpoint" in Loki, two successful `forward PaymentExternalEventForwarder` spans for the same event, and the two publications: in Kafbat UI on Kafka, or as two consumer spans with one `messaging.message.id` on RabbitMQ. The failure shows in the log, not in a span.
    18.3. Absorbed: the forwarder publishes before the checkpoint is stored, the second publication has the same message id, and the orders module's handlers are idempotent.
    18.4. GIVEN the agent WHEN the attendee asks why Dan's `PaymentAuthorized` came twice THEN it finds the error with Grafana MCP (`query_loki_logs`), the `payments-external` checkpoint with Postgres MCP Pro, and the two records with one `messageId` with Kafbat MCP, or the two consumer spans on RabbitMQ.
19. The broker is unreachable while customers keep shopping, so attendees learn the event store as the outbox.
    19.1. GIVEN the same scenario WHEN the trainer turns on "broker unreachable" on the Developer tools page **[new]**, so every publish fails for three minutes THEN customers can still check out, their orders don't appear, paying on the sandbox page fails, and the saga's subscription stops too.
    19.2. GIVEN the same WHEN the attendee diagnoses it THEN they see the forwarders' lag growing on **Subscription lag**, **Views falling behind** firing, the publish errors in Loki, the events in `messages`, and the forwarders' checkpoints in `processor_checkpoints` not moving.
    19.3. GIVEN the switch is turned off WHEN the forwarders retry THEN every waiting order is placed, and the lag drops.
    19.4. GIVEN the trainer runs `docker compose stop kafka` (or `rabbitmq`) for one minute WHEN the broker is back THEN the logs show the client's connection errors, with Kafka sends failing after about 4 seconds, and the orders are placed afterwards.
    19.5. Absorbed: a forwarder's checkpoint doesn't move until its publish succeeds, so the events wait in the store.
    19.6. GIVEN the agent during the outage WHEN the attendee asks why orders don't appear THEN it reads, with Postgres MCP Pro, the forwarders' checkpoints against the highest `global_position` in `messages`, twice a minute apart, showing the checkpoints still and the head moving; with Grafana MCP, the lag and the publish errors; and after the outage, the consumer lag draining with Kafbat MCP (`getConsumerGroupsLag`) or the queue depths with the RabbitMQ server.
20. A message the handler can't process ends in a dead letter, so attendees learn retries and dead letters.
    20.1. GIVEN the sandbox warehouse's stock check fails for customer `Eva`'s shipment **[new]** WHEN the shopper buys and pays as `Eva` THEN the handler of `ReserveStock` fails three times (two retries with back-off, the first after 1 second), the message goes to `shipments-requests-dlt` (Kafka) or `shipments-requests-dlq` (RabbitMQ), Eva's order stays in Processing, and **Dead letters** fires.
    20.2. GIVEN the trainer turns Eva's fault off WHEN the attendee publishes the dead-lettered `ReserveStock` again in Springwolf THEN Eva's order continues.
    20.3. To fix: the outside failure stops, and someone sends the message again. Contrast: a message that can't be read is dead-lettered at once, without retries; a dead letter suits independent messages only.
    20.4. GIVEN the agent WHEN the attendee asks what happened to Eva's order THEN it reads the dead letter with Kafbat MCP on `shipments-requests-dlt`, with the reason in Spring's `kafka_dlt-exception-message` header, or with the RabbitMQ server on `shipments-requests-dlq`, where only `x-death` gives the reason, without the exception text; the attendee sends it again by hand, because the shipped servers don't write.
21. A store subscription stuck on one event stops a view for everyone, so attendees learn that store subscriptions keep the order and have no dead-letter queue.
    21.1. GIVEN the trainer turned on the fault that fails the database write of the store subscription `order-statuses` every time for customer `Finn`'s `OrderConfirmed` **[new]** WHEN the shopper buys and pays as `Finn`, and background customers keep buying THEN the order status of every customer after Finn stops updating, not only Finn's.
    21.2. GIVEN the same WHEN the attendee diagnoses it THEN **Subscription lag** shows `order-statuses` growing, **Views falling behind** fires for it, Loki shows its error after each back-off, and its checkpoint in `processor_checkpoints` stays at the event before Finn's.
    21.3. GIVEN the trainer turns the fault off WHEN the subscription retries THEN it catches up from its checkpoint, and every order status is right.
    21.4. To fix: the failure stops. The attendee explains why a subscription keeps the order instead of skipping the event, and what skipping would cost: a view that silently misses an order.
    21.5. GIVEN the agent WHEN the attendee asks why order statuses stopped THEN it finds with Grafana MCP the `order-statuses` lag and its error, and with Postgres MCP Pro the first event after that subscription's checkpoint, in `(transaction_id, global_position)` order: Finn's `OrderConfirmed`.

Tests
- 18.1, 18.2: DeliveryGuaranteesScenarioTests.dansAuthorizationIsPublishedTwiceAndAbsorbed - two publications with one message id, nothing appended the second time, the log line.
- 19.1, 19.2, 19.3: DeliveryGuaranteesScenarioTests.ordersWaitInTheStoreWhileTheBrokerIsUnreachable - checkout works, orders wait, forwarder checkpoints still, lag grows, Views falling behind fires, all placed after the switch is off.
- 19.4: covered by the smoke test in step 22.
- 20.1, 20.2: DeliveryGuaranteesScenarioTests.evasReservationEndsInTheDeadLetterAndContinuesAfterReplay - three attempts, the dead letter, Dead letters fires, the replay continues the order.
- 21.1, 21.2, 21.3: DeliveryGuaranteesScenarioTests.finnsEventStopsOrderStatusesForEveryoneUntilTheFaultIsOff.
- 18.4, 19.6, 20.4, 21.5: McpTests for these criteria's calls.
- extra: with RabbitMQ the dead letter is in `shipments-requests-dlq` (run in step 22).
```

---

## Step 18. Exercise 5 `concurrency-and-consistency`

```text
Use the `implement-step` skill.

What to build
The exercise folder `e05_concurrency-and-consistency` with README and `SOLUTION.md`, and the scenario tests on Kafka for its criteria.

Context
- The `concurrency-and-consistency` scenario and the slow-view switch (step 10), Fix 4 (step 4), the shopper (step 11), the MCP servers (step 14).
- `ShoppingCartPages` conflict message; `ApiExceptionHandler` `412`; `OrdersController` long polling with `ConditionalRead`.

Similar code
- `e01_tools`; `ShoppingCartsApiTests`, `OrdersApiTests` for `ETag`, `If-Match`, `If-None-Match`.

Blocked by
Steps 4, 10, 11, 14.

Acceptance criteria
22. Two tabs on one cart, so attendees learn optimistic concurrency.
    22.1. GIVEN a cart with two products, open in two tabs WHEN the attendee removes a product in tab 1, then clicks **Check out** in tab 2 THEN the shop shows "Your cart has changed. Check it and try again.", and the conflict shows on **Append conflicts**.
    22.2. GIVEN the cart in Swagger WHEN the attendee sends a command with an old version in `If-Match` THEN it answers `412 Precondition Failed`, and the `ETag` shows the current version.
    22.3. Absorbed: the expected version stops the stale command, and a person's command isn't retried, so the person decides.
23. Answers arrive in the reverse order, so attendees learn that the order waits for both answers.
    23.1. GIVEN `WORKSHOP_SCENARIO=concurrency-and-consistency`, where the bus delays `StockReserved` for customer `Gaby` by 20 seconds without holding other customers' messages **[new]** WHEN the shopper buys and pays as `Gaby` THEN the payment authorization arrives first, and Gaby's order is confirmed once the stock reservation is in.
    23.2. GIVEN the same WHEN the attendee diagnoses it THEN they find in the order's trace `OrderPaymentAuthorized` before `OrderStockReserved`, and `OrderConfirmed` after both.
    23.3. Absorbed: the order decides only on the state it has, and confirms once both answers are in, in either order.
    23.4. GIVEN the agent WHEN the attendee asks in which order Gaby's answers came THEN it reads Gaby's order stream with Postgres MCP Pro, by `stream_position`.
23a. A cancel races the payment authorization, so attendees learn how the sample handles a race between a person and the outside world.
    23a.1. GIVEN the same scenario, where the shopper clicks **Cancel order** for customer `Hugo` and then pays on his still-open checkout page **[new]** WHEN both happen THEN Hugo's order is canceled, the late authorization leads to `CancelPayment`, his payment ends canceled, and **Money lost** doesn't fire.
    23a.2. GIVEN the same WHEN the attendee diagnoses it THEN they find in the order stream `OrderCanceled` with `paymentStatus` `NotAuthorized`, then the `handle RecordOrderPaymentAuthorization` span followed by `CancelPayment`, and in the payment stream the authorization followed by the cancel.
    23a.3. GIVEN the agent WHEN the attendee asks whether Hugo still has money held THEN it reads the payment stream's last event with Postgres MCP Pro.
    23a.4. Absorbed: the order decides what to release, also for an answer that arrives after it was canceled.
24. A slow view, so attendees learn long polling and conditional reads.
    24.1. GIVEN the attendee turned on, on the Developer tools page, the fault that slows the database write of the store subscription `order-statuses` by 10 seconds for their own customer id **[new]** WHEN the attendee checks out, and calls `GET /customers/{customerId}/orders/{orderId}` for that order in Swagger once it is placed THEN it answers `503` with `Retry-After` while the view is more than a second behind, then the order with an `ETag`, then `304 Not Modified` with that `ETag` in `If-None-Match`, AND the shop page says "Your order is being placed" and updates itself.
    24.2. GIVEN the same WHEN the attendee looks at **Subscription lag** THEN the other subscriptions are slowed too, because the PostgreSQL store polls all subscriptions on one thread.
    24.3. Absorbed: long polling on the server, with a deadline. The attendee explains why not blind retries on the client.

Tests
- 22.1: ConcurrencyScenarioTests.twoTabsShowTheChangedCartMessageAndAnAppendConflict.
- 22.2: ConcurrencyScenarioTests.anOldIfMatchAnswers412WithTheCurrentETag.
- 23.1, 23.2: ConcurrencyScenarioTests.gabysAuthorizationFirstStillConfirmsTheOrder.
- 23a.1, 23a.2: ConcurrencyScenarioTests.hugosCancelThenPayEndsWithTheHoldReleased - asserts `CancelPayment`, the payment canceled, Money lost not firing.
- 24.1, 24.2: ConcurrencyScenarioTests.aSlowViewAnswers503ThenTheOrderThen304.
- 23.4, 23a.3: McpTests for these criteria's calls.
- extra: another customer's order view isn't slowed by the attendee's slow-view fault, apart from the shared polling thread.
```

---

## Step 19. Exercise 6 `compensation-and-deadlines`

```text
Use the `implement-step` skill.

What to build
The exercise folder `e06_compensation-and-deadlines` with README and `SOLUTION.md`, and the scenario tests on Kafka for its criteria.

Context
- The `compensation-and-deadlines` scenario (step 10), the short deadlines (step 7), the sandboxes (step 6), the shopper (step 11), the MCP servers (step 14).
- `OrderDecider.progress`, `OrderSaga.onOrderCanceled`, `PaymentDecider.expireAuthorization`, `UnpaidOrdersWorker`; alerts **Capture failed** and **Money lost**.

Similar code
- `e01_tools`; `PurchaseTests.productsOutOfStockWaitForThePaymentThenCancelTheOrderAndTheHoldWithoutCharging`, `aFailedCaptureAfterThePackageWasSentWaitsForTheCustomerToPayAgain`, `anOrderStillUnpaidAfterShippingWhenThePaymentIsDueIsClosedUnpaid`.

Blocked by
Steps 6, 7, 10, 11, 14.

Acceptance criteria
25. Out of stock and a rejected fulfillment, so attendees learn that the order decides what to release.
    25.1. GIVEN no scenario WHEN the attendee buys **Limited edition trail shoes**, out of stock from the start THEN the order records the shipment failure and the page offers only **Cancel order**, AND if the attendee pays through the checkout-session endpoint in Swagger, the order is canceled at once with `CancelPayment`, AND if nobody pays, it is canceled when the payment times out, with nothing to cancel.
    25.2. GIVEN another paid order WHEN the attendee clicks **Reject** on the sandbox warehouse THEN the order is canceled with `CancelPayment` and `ReleaseStock`, and `OrderCanceled` carries `paymentStatus` and `shipmentStatus`.
    25.3. Absorbed: the order decides what to release from its state, and the saga only translates.
    25.4. GIVEN the agent WHEN the attendee asks why each order was canceled and what was released THEN it reads `OrderShipmentFailed` and `OrderCanceled` with `paymentStatus` and `shipmentStatus` from the order streams with Postgres MCP Pro, and the `CancelPayment` and `ReleaseStock` spans with Grafana MCP.
26. The provider refuses the capture, so attendees learn compensation after the package left.
    26.1. GIVEN `WORKSHOP_SCENARIO=compensation-and-deadlines`, where the sandbox refuses the first capture for customers `Jan` and `Jo` **[new]** WHEN the shopper buys and pays as both, and their packages are sent THEN `PaymentCaptureFailed`, `PaymentFailed` and `OrderPaymentFailed` with its `dueAt` follow, the order page offers **Retry payment**, and **Capture failed** fires.
    26.2. GIVEN the same WHEN the shopper pays again as `Jan` THEN the capture succeeds, and Jan's order completes.
    26.3. GIVEN `Jo` never pays again WHEN `dueAt` passes THEN Jo's order is closed with `OrderClosedUnpaid`, and **Money lost** fires for the closed unpaid order, apart from Kim's expired hold in 27.1.
    26.4. GIVEN the agent WHEN the attendee asks why Jan's and Jo's orders aren't completed THEN it reads the reason in `PaymentCaptureFailed` and the `dueAt` in `OrderPaymentFailed` with Postgres MCP Pro, and the **Capture failed** rule with Grafana MCP (`alerting_rules_read`).
    26.5. To fix: nothing in the code. The attendee explains why the order stays open for a retry after the package left, instead of being canceled.
27. A warehouse that never answers, so attendees learn deadlines and workers.
    27.1. GIVEN the short authorization hold, and nobody deciding on customer `Kim`'s package WHEN the shopper buys and pays as `Kim` THEN after `captureBefore` the order is canceled and the products are released, AND the attendee finds `handle ExpirePaymentAuthorization`, which continues the payment's trace, and the reason in `OrderCanceled`.
    27.2. GIVEN the agent WHEN the attendee asks why Kim's order was canceled THEN it reads `captureBefore` from the payment stream and the reason from `OrderCanceled` with Postgres MCP Pro, and the `handle ExpirePaymentAuthorization` span with Grafana MCP.
    27.3. Absorbed: deadlines and workers make sure nothing waits forever.
28. A wake-up that comes twice, so attendees learn that workers can be idempotent too.
    28.1. GIVEN Kim's order already canceled WHEN the attendee publishes `ExpirePaymentAuthorization` for Kim's payment again in Springwolf THEN nothing is appended.
    28.1b. GIVEN an authorized payment whose `captureBefore` hasn't passed WHEN the attendee publishes `ExpirePaymentAuthorization` for it THEN nothing is appended.
    28.2. Absorbed: a wake-up that comes too early, or twice, decides no events.

Tests
- 25.1, 25.2: CompensationScenarioTests.outOfStockAndRejectedOrdersAreCanceledWithTheRightCompensations.
- 26.1, 26.2: CompensationScenarioTests.jansRefusedFirstCaptureSucceedsWhenHePaysAgain - Capture failed fires.
- 26.3: CompensationScenarioTests.josUnpaidOrderIsClosedAndMoneyLostFiresForIt.
- 27.1: CompensationScenarioTests.kimsUndecidedPackageEndsInTheExpiry.
- 28.1, 28.1b: CompensationScenarioTests.aRepeatedOrEarlyExpiryAppendsNothing.
- 25.4, 26.4, 27.2: McpTests for these criteria's calls.
- extra: other customers' captures succeed in the same scenario.
```

---

## Step 20. Exercise 8 `incidents`

```text
Use the `implement-step` skill.

What to build
One folder per incident (`incident-01` to `incident-06`) with a README holding only the ticket and a `SOLUTION.md`, and the scenario tests on Kafka for each.

Context
- The incident scenarios (step 10), the faults of exercises 2 to 6, Fix 1 (step 1) for incident-06.

Similar code
- The exercise folders of steps 14 to 19.

Blocked by
Steps 15 to 19.

Acceptance criteria
29. An attendee gets a ticket with a symptom only, so they practise diagnosis without knowing the fault.
    29.1. GIVEN `WORKSHOP_SCENARIO=incident-NN` WHEN the app starts THEN its one fault is on for its own named customer, and the incident's README holds only the ticket, which names the customer's id and the symptom:
        - `incident-01`: the trace break of 15.1, customer `Mia`; ticket "Support can't see the payment part of this customer's purchase in one trace."
        - `incident-02`: the double delivery of 17.1, customer `Noah`; ticket "Finance asks if this customer was charged twice."
        - `incident-03`: the stuck view of 21.1, customer `Olga`; ticket "Order pages stopped updating for everyone."
        - `incident-04`: the slow view of 24.1, customer `Pia`; ticket "This customer's order page says 'being placed' for a long time."
        - `incident-05`: the refused capture of 26.1, customer `Quinn`; ticket "This customer's package left, but we have no money."
    29.2. GIVEN `WORKSHOP_SCENARIO=incident-06`, where the transaction of every store subscription that handles customer `Lea`'s `OrderPaymentCaptured` fails once after the handler ran WHEN the shopper buys as `Lea`, and the ticket asks "Finance thinks the database errors this morning made us count some revenue twice" THEN **Revenue** shows Lea's amount once, every view is right, and Loki shows each subscription's error and restart.
    29.3. Absorbed (29.2): projections write in the same transaction as their checkpoint, so they roll back and apply the event once; business metrics are recorded at append, which no subscription repeats.
30. An attendee checks an agent's answer against the evidence.
    30.1. GIVEN any incident and the agent with the shipped config WHEN the attendee asks it the ticket's question THEN the agent's tools return the evidence that `SOLUTION.md` names, AND the attendee notes which claims were wrong or not backed by data.
    30.2. GIVEN the same incident WHEN the attendee asks the question once with Grafana MCP only, and once with all shipped servers THEN they compare the two answers, and name which claims only the stored events, checkpoints or broker messages could confirm.

Tests
- 29.1: IncidentScenarioTests.eachIncidentShowsItsTicketsSymptom - one per incident, asserting the symptom of its source criterion for its customer.
- 29.2, 29.3: IncidentScenarioTests.leasRevenueIsCountedOnceAfterTheDatabaseErrors - revenue once, views right, each subscription's error in the log.
- 30.1, 30.2: McpTests.eachIncidentsEvidenceIsReachable - the calls each SOLUTION names return the evidence, with Grafana MCP only and with all servers.
- extra: no incident README names its exercise or fault.
```

---

## Step 21. Exercise 9 `tests`

```text
Use the `implement-step` skill.

What to build
The exercise folder `e09_tests` with README and `SOLUTION.md`, and a test step that removes `traceparent`, so attendees see `expectCorrelatedTrace` fail while `expectCausation` passes.

Context
- `src/test/java/io/eventdriven/testing/api/ApiE2ESpecification.java` (`expectCorrelatedTrace`, `expectCausation`), `PurchaseTests`, `ShopTelemetryInBrowserTests`, `./gradlew e2eTest`; the bus fault of step 8.

Similar code
- `ApiE2ESpecificationTests`.

Blocked by
Steps 8, 14.

Acceptance criteria
31. Tests check the trace, so attendees learn to test observability.
    31.1. GIVEN a JDK, Docker and the Compose Grafana running WHEN the attendee runs `PurchaseTests.theProvidersConfirmationConfirmsTheOrderAndRequestsFulfillmentInThePayNowTrace` on Kafka THEN it passes, and its trace shows in Grafana next to `expectTrace` and `expectCorrelatedTrace`.
    31.2. GIVEN a test step that removes `traceparent` as in 15.1 **[new]** WHEN the attendee runs the scenario with `expectCorrelatedTrace` and `expectCausation` THEN `expectCorrelatedTrace` fails and `expectCausation` passes, and the attendee explains why both checks exist.
    31.3. GIVEN a JDK, Docker and Chromium WHEN the attendee runs `ShopTelemetryInBrowserTests` with `./gradlew e2eTest` THEN the test shops in Chromium and finds the purchase in Grafana as one trace, metrics and logs.
    31.4. Attendees without a JDK watch the trainer run 31.1 to 31.3.

Tests
- 31.1: the named PurchaseTests test passes and exports its trace to the Compose Grafana when it runs.
- 31.2: TestsExerciseTests.withoutTraceparentTheTraceCheckFailsAndTheCausationCheckPasses - `assertThatThrownBy` on `expectCorrelatedTrace`, `expectCausation` passing.
- 31.3: `ShopTelemetryInBrowserTests`, unchanged.
- 31.4: the README's trainer note.
- extra: the test step affects only the test's own purchase.
```

---

## Step 22. Every scenario and way of finding it automated

```text
Use the `implement-step` skill.

What to build
The tests that keep every exercise working: each scenario and incident on Kafka and RabbitMQ, including the alerts read from Grafana's alerting API; each exercise's browser walk with screenshots; each "Ask the agent" call through MCP; and the setup smoke test for both ways in. Then fine-tune the scenarios (moments, rates, delays) from what these tests show.

Context
- Scenario tests of steps 14 to 21 on Kafka; `PurchaseOnKafkaTests`, `PurchaseOnRabbitMQTests` for the two-broker pattern; `BrowserE2ESpecification`, `ShopInBrowserTests`; `e2eTest` in `build.gradle`; WorkshopComposeTests (step 12), WorkshopGradleTests (step 13), McpTests (step 14).

Similar code
- The same.

Blocked by
Steps 12 to 21.

Acceptance criteria
32. Every scenario and every way of finding it is reproduced by a test, so the exercises keep working.
    32.1. GIVEN each scenario and incident WHEN its test runs on Kafka and on RabbitMQ THEN the symptom its criterion names shows, including each alert its criterion says fires, read from Grafana's alerting API.
    32.2. GIVEN each exercise WHEN its browser test walks the by-hand steps THEN it passes and saves the screenshots for its README.
    32.3. GIVEN each scenario WHEN a test calls the MCP tools its "Ask the agent" part names THEN they return the evidence its criterion names.
    32.4. GIVEN both ways in WHEN the setup smoke test runs on Kafka and on RabbitMQ THEN every browser tool answers.

Tests
- 32.1: each scenario test class becomes an abstract base with a Kafka and a RabbitMQ class; the alert checks read Grafana's alerting API.
- 32.2: one browser test class per exercise, saving screenshots into the exercise folder.
- 32.3: McpTests covering every "Ask the agent" call.
- 32.4: the Compose and Gradle smoke tests on both buses, including 19.4's real broker stop.
- extra: on RabbitMQ, the criteria that say "on RabbitMQ" use consumer spans and `x-death`.
```
