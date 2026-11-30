# Plan: EDA workshop exercises on the e-commerce sample

Revision: 9. Built from spec r7 (29 November 2026: Fix 5, exercise 6 `ordering`, the shared words; then Fix 5 merged into step 6b, steps 7, 7b and 7c merged into step 7, and the agent runs and the Articles reviewer added; then the README rule "problem, goal and background, never the solution" and the 4Cs shape from `articles/teaching.md`; then steps 6b and 7 merged into step 7, the agent runs moved to step 7a after the merge, and the image trims added).

Spec: `spec.md`. Q&A: `qa.md`.

Order of work from Q49: the first fixes, the Docker and Gradle setup, and the other fixes first (steps 1, 2 and 3), then the rest of the preparation as designed (steps 4 to 7), then the automation of every scenario and way of finding it (step 8). Steps were merged in r3 at Oskar's request; each merged step keeps its parts' criteria, context and tests, labelled by part. Paths are relative to `samples/e-commerce`; code is under `src/main/java/io/eventdriven/`, tests under `src/test/java/io/eventdriven/`.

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

TDD: a failing test first, then the code, then refactor. After each step `./gradlew build` and `./gradlew eventCatalogTest` pass and the output is pristine; the completion hook runs `spotlessApply`. Tests follow `AGENTS.md`: named after observable behaviour, Given / When / Then, AssertJ, no mocking library, fakes that implement the real interface. Update the README and HOWTO for what the step changes, and the Java blocks in them that copy changed code. Commit once at the end of each step, after the checks pass, with a message written for workshop attendees and repository users: what they can now do or what changed for them, and why. Plain sentences, no conventional-commit prefixes, no hype, no straw men, no co-author lines.

Criteria that describe what an attendee explains or decides are written into the exercise's README and `SOLUTION.md`; their tests check the observable part the attendee relies on.

Steps 6 and 7 write the scenario tests on Kafka test-first (step 7 also on RabbitMQ for 23e and 23f, which differ by broker), with alerts checked through the Compose Grafana (`GrafanaApi.expectAlertFiring`, as in `OtlpExportTests`), each test stating its timings on the test clock. Step 8 adds what they don't: the RabbitMQ variants, the browser walks with screenshots, the MCP calls on RabbitMQ, the Compose and Gradle smoke tests, and fine-tuning the scenarios.

---

## Step 1. Fixes: business metrics at append, and lag visible for a stuck subscription

```text
Use the `implement-step` skill.

What to build
Part: Business metrics recorded at append
The orders module records its business metrics (revenue, and the lead times paid, sent, completed) when the order's events are appended, instead of on its own store subscription. A store subscription that delivers an event again after a failed transaction no longer counts revenue twice.

Part: Lag visible for a stuck subscription
A store subscription records its lag on every delivery attempt, failed ones too, and **Views falling behind** fires when one subscription's highest lag stays over 5 seconds for 1 minute, naming it.

Context
Part: Business metrics recorded at append
- `core/commands/CommandHandler.java`: `handleOnce` reads the stream's events (`eventsOf(id)`), decides, appends, and returns the next version. `handle` wraps it in a retry on `ConcurrentModificationException`.
- `ecommerce/orders/OrderMetrics.java`: a `Reactor` subscribed as `eventStore.subscribe("order-metrics", orderMetrics)` in `ecommerce/orders/OrdersConfig.java`. It records `revenue` on `OrderPaymentCaptured`, and the `paid`, `sent`, `completed` lead times on `OrderConfirmed`, `OrderPackageSent`, `OrderCompleted`, reading `OrderPlaced.placedAt` with `eventStore.read`. It also registers the gauges `ecommerce.orders.in.progress` and `ecommerce.orders.awaiting.payment`.
- The PostgreSQL store appends through its own Hikari pool (`core/eventstore/postgresql/PostgreSQLEventStore.java`), so an append never joins a subscription's transaction.
- `core/subscriptions/SubscriptionCheckpoints.handle` runs the handler and the checkpoint save in one transaction.

Part: Lag visible for a stuck subscription
- `core/eventstore/EventStoreObservations.handled` records `eventdriven.subscription.lag` (time since `appendedAt`); it is called only after success in `core/eventstore/postgresql/PostgreSQLSubscription.java` (`:127`) and `core/eventstore/kurrentdb/KurrentDBEventStore.java` (`:164`).
- `PostgreSQLSubscription.fail` resets the cursor and retries after a back-off.
- `observability/alerting/ecommerce.yaml`, rule `views-behind`: `histogram_quantile(0.95, sum by (le) (rate(eventdriven_subscription_lag_milliseconds_bucket[5m])))` over 5000 for 5m.
- The **Subscription lag** panel in `observability/dashboards`.

What to change
Part: Business metrics recorded at append
- `core/commands` gets `CommandHandlingMetrics`, which `CommandHandler` takes and calls once after each successful append, with the stream id, the stream's events it read before deciding, and the appended events. The existing constructor stays for modules that pass none; they record nothing.
- `OrderMetrics` implements it, reads `placedAt` from the passed events (no extra read), stops being a `Reactor`, and keeps its two gauges. `OrdersConfig` passes it to the orders `CommandHandler` and no longer subscribes `order-metrics`.
- `CommandHandler.handle` keeps returning the version.
- A metrics call that throws after a committed append is logged as a warning and doesn't fail the command, because the events are already stored (as Marten's after-commit counters and Emmett's after-commit hook don't undo the append).
- For the test of 8.2, add a test-only `EventStore` decorator in `src/test/java/io/eventdriven/testing/eventstore`, wrapped around the application's `EventStore` bean by a `BeanPostProcessor` ordered to run before `RecordedEventsConfiguration`'s, so the decorator sits inside `RecordingEventStore` and `ApiE2ESpecification.appended()` keeps working. Test steps make every store subscription's handler throw once after it handled one stream's event of one type, or every time until switched off (step 1's alert test needs that). Throwing after the handler rolls the subscription's transaction back, as a failed checkpoint save does. Step 5 replaces it.
- README "Business metrics": the metrics are recorded at append.

Similar code
Part: Business metrics recorded at append
- `src/test/java/io/eventdriven/core/commands/CommandHandlerTests.java`.
- `src/test/java/io/eventdriven/ecommerce/PurchaseTests.java`, `theCustomerIsChargedOnlyAfterThePackageWasSentAndThatCompletesTheOrder`, with `expectMetric`.
- `src/test/java/io/eventdriven/testing/eventstore/RecordedEventsConfiguration.java` for wrapping the `EventStore` bean with a `BeanPostProcessor`; `OutsideWorld.java` for test beans; `FailingFirstSendKafkaTemplate` for a fake named after what it does.

Part: Lag visible for a stuck subscription
- `src/test/java/io/eventdriven/core/eventstore/DurableEventStoreTests.java`, `aSubscriptionThatFailsRepeatedlyGetsTheEventAgainUntilItSucceeds`.
- Tests under `src/test/java/io/eventdriven/testing/grafana` for the alert rules and dashboards.

Blocked by
None.

Acceptance criteria
Part: Business metrics recorded at append
8. The orders module records its business metrics when the order's events are appended, so a redelivery can't count them twice.
   8.1. GIVEN a placed order WHEN it is confirmed, its package sent and its payment captured THEN `ecommerce.order.lead.time` records the stages `paid`, `sent` and `completed` once each, and `ecommerce.order.revenue` records the amount once.
   8.2. GIVEN a paid order WHEN the transaction of every store subscription that handles its `OrderPaymentCaptured` fails once after the handler ran THEN each of them gets the event again, and `ecommerce.order.revenue` still records the amount once.
   8.3. GIVEN a command that decides no events WHEN it is handled THEN no business metric is recorded.
   8.4. GIVEN a version conflict that `CommandHandler` retries WHEN the retry appends THEN the metrics are recorded once.
   8.5. GIVEN commands of the cart, payments and shipments modules WHEN they are handled THEN no `ecommerce.order.*` meter changes, and `CommandHandler.handle` still returns the stream's version.
   8.6. GIVEN the app starts WHEN its subscriptions are listed in `processor_checkpoints` THEN there is no `order-metrics`, and `ecommerce.orders.in.progress` and `ecommerce.orders.awaiting.payment` still report from their views.

Part: Lag visible for a stuck subscription
9. A stuck subscription shows on **Subscription lag** and fires **Views falling behind**, so attendees can see which subscription is stuck.
   9.1. GIVEN a store subscription whose handler fails every time for one event WHEN it retries for 2 minutes THEN `eventdriven.subscription.lag` for that subscription keeps growing with each attempt, and **Views falling behind** fires, naming the subscription.
   9.2. GIVEN all other subscriptions are healthy WHEN one is stuck THEN the alert still fires.
   9.3. GIVEN the handler succeeds again WHEN the subscription catches up THEN its lag drops, and the alert resolves.

Tests
Part: Business metrics recorded at append
- 8.1: PurchaseTests.theCustomerIsChargedOnlyAfterThePackageWasSentAndThatCompletesTheOrder and theProvidersConfirmationConfirmsTheOrderAndRequestsFulfillmentInThePayNowTrace (existing) - assert `paid`, `sent`, `completed` and the revenue each recorded once.
- 8.2: aSubscriptionFailingOnceAfterTheCaptureStillCountsTheRevenueOnce, in `PurchaseOnKafkaTests` (KurrentDB) and `PurchaseOnRabbitMQTests` (PostgreSQL) only, not in `PurchaseInMemoryTests`, because the in-memory store has no transaction and redelivers only on the next append - asserts each subscription that handles the order's `OrderPaymentCaptured` got it twice, and `expectMetric("ecommerce.order.revenue", Map.of(), 1)`; fails before the change.
- 8.3: CommandHandlerTests.aCommandThatDecidesNoEventsRecordsNoMetrics - asserts the metrics aren't called.
- 8.4: CommandHandlerTests.aRetriedConflictRecordsTheMetricsOnce - asserts one call, with the events of the append that succeeded.
- 8.5 (protects existing behaviour): CommandHandlerTests.handlingWithoutMetricsReturnsTheVersion - asserts the returned version; PurchaseTests.cartPaymentAndShipmentCommandsRecordNoOrderMetrics - asserts no `ecommerce.order.*` meter changes on cart, payment and shipment commands.
- 8.6: PurchaseOnRabbitMQTests (PostgreSQL).thereIsNoOrderMetricsSubscription - after a purchase, asserts no `order-metrics` row in `processor_checkpoints`, and both gauges still report.
- extra: CommandHandlerTests.aFailingMetricsCallDoesNotFailACommandWhoseEventsAreStored - asserts the version is returned, the events stored, the command counted as success, and a warning logged.
- extra: CommandHandlerTests.aFailedAppendRecordsNoMetrics - covers `AppendResult.UnexpectedFailure`.
- extra: CommandHandlerTests.metricsGetTheEventsReadBeforeDeciding - covers the passed past events.
Breaks: none expected.

Part: Lag visible for a stuck subscription
- 9.1: EventStoreMetadataTests.aStuckSubscriptionRecordsAGrowingLagOnEveryAttempt - asserts the recorded lag for that subscription grows across attempts, on PostgreSQL and KurrentDB.
- 9.1, 9.2: OtlpExportTests.aStuckSubscriptionFiresViewsFallingBehindNamingIt - with the Compose Grafana, as `aCaptureThatTheProviderRefusesFiresTheCaptureFailedAlert` does with `GrafanaApi.expectAlertFiring`; one subscription made to fail every time with step 1's test step, the others healthy; asserts the alert fires within 1 minute plus Grafana's evaluation interval, labelled with that subscription.
- 9.3: OtlpExportTests (same test, continued) - switches the failure off and asserts the alert resolves.
- 9.3: EventStoreMetadataTests.aSubscriptionThatRecoversRecordsALowLagForNewEvents - after the recovery, appends a new event and asserts its lag lands in a low histogram bucket (the timer's max stays up for its expiry window, so the test reads buckets, not max). Prior art: `EventStoreMetadataTests.aSubscriptionRecordsHowLongAfterTheAppendItHandledEachEvent`.
- Also: update the `views-behind` summary annotation and `README.md` ("the 95th percentile … after 5 minutes").
- extra: EventStoreTests - the in-memory store still records lag on success.
Breaks: none expected.
```

---

## Step 2. Docker image, CI, the workshop Compose profile and the Gradle task

```text
Use the `implement-step` skill.

What to build
Part: Docker image, CI and the workshop Compose profile
A multi-stage Dockerfile, a CI job that publishes the image, and the `workshop` and `workshop-services` Compose profiles with the app, the shopper, PostgreSQL, both brokers and both broker UIs, Grafana, EventCatalog served from a container, and pgweb with saved queries.

Part: The Gradle workshop task
`./gradlew workshop -Pscenario=<name> [-Pbus=rabbitmq]` starts the `workshop-services` profile through Spring Boot's Docker Compose support, runs the app with the workshop settings, and runs the shopper beside it.

Context
Part: Docker image, CI and the workshop Compose profile
- `docker-compose.yml`: profiles `kurrentdb`, `postgres`, `postgres-ui` (pgAdmin), `kafka`, `rabbitmq`, `otel`, ...
- `.github/workflows/samples_e-commerce.yml` at the repository root.
- `build.gradle`: `eventCatalog` builds the catalog.
- `browser-ui/findings.md`: pgweb (`sosedoff/pgweb`, `--readonly`, `--url`, `--queries-dir` with files starting `-- pgweb: host="postgres" title="..." mode="readonly"`, port 8081), Kafbat UI (`ghcr.io/kafbat/kafka-ui`, `KAFKA_CLUSTERS_0_*`, a host port other than 8080).
- Saved queries from the spec: a stream's events with their metadata, the events of one correlation id, the checkpoints, the views of one order.

Part: The Gradle workshop task
- `build.gradle` (`bootRun`, `e2eTest`), Spring Boot Docker Compose support, the profiles of this step, `WORKSHOP_SCENARIO`.

Similar code
Part: Docker image, CI and the workshop Compose profile
- The existing Compose services and profiles.

Part: The Gradle workshop task
- `bootRun` and the `eventCatalog*` tasks in `build.gradle`.

Blocked by
None. The shopper's container is added in step 5, which also checks the shopper part of 1.1.

Acceptance criteria
Part: Docker image, CI and the workshop Compose profile
1. An attendee with Docker only starts the workshop, so they can learn without a JDK.
   1.1. GIVEN Docker and no JDK WHEN the attendee runs `docker compose --profile workshop up` in `samples/e-commerce` THEN the app, the shopper, PostgreSQL, Kafka, Grafana, EventCatalog, Kafbat UI and the PostgreSQL UI start, and the shop, Grafana, EventCatalog, Kafbat UI and the PostgreSQL UI answer in the browser.
   1.2. GIVEN Docker only WHEN the attendee runs the same command with `MESSAGING_BUS=rabbitmq` THEN the app uses RabbitMQ instead of Kafka, and the RabbitMQ management UI shows its queues. Both brokers and both broker UIs start in the `workshop` profile.
   1.3. GIVEN Docker only WHEN the attendee builds the image from the sample's Dockerfile THEN the workshop starts from that local image.
   1.4. GIVEN a push WHEN CI runs THEN it publishes the app image for amd64 and arm64 to GitHub Container Registry, tagged `latest` and with the commit SHA.
   1.5. GIVEN a workshop run WHEN the trainer sets its fixed tag in the sample's `.env` THEN `docker compose --profile workshop up` pulls that tag and not `latest`.

Part: The Gradle workshop task
2. An attendee with a JDK runs the workshop from the local code, so they can change code and see it run.
   2.1. GIVEN a JDK and Docker WHEN the attendee runs `./gradlew workshop -Pscenario=<name>` THEN the services of the `workshop-services` profile start, and the app and the shopper run from the local code with the PostgreSQL event store, the short deadlines and the scenario.
   2.2. GIVEN the same WHEN the attendee adds `-Pbus=rabbitmq` THEN the app and the services use RabbitMQ.

Tests
Part: Docker image, CI and the workshop Compose profile
- 1.1, 1.2, 1.3: WorkshopComposeTests (Testcontainers' Compose module, apart from `build` like `e2eTest`) - builds the image, starts the profile, checks each URL answers; once on Kafka, once with `MESSAGING_BUS=rabbitmq`.
- 1.4: the CI job's run on push - asserts the amd64 and arm64 manifests and both tags.
- 1.5: WorkshopComposeTests with a tag set in `.env` - asserts the image reference.
- extra: pgweb's saved queries run read-only and return rows for a purchase.

Part: The Gradle workshop task
- 2.1, 2.2: WorkshopGradleTests (apart from `build`) - runs the task, checks the shop answers with the scenario's fault on, then stops it; once per bus.
- extra: an unknown `-Pbus` value fails with the allowed values.
```

---

## Step 3. Fixes: generated docs that match the code, and no hold left behind by a cancel

```text
Use the `implement-step` skill.

What to build
Part: Generated docs that match the code
The generated OpenAPI and AsyncAPI documents, and so Swagger and EventCatalog, show that cancel answers `202`, and that `orders-payments-responses` is bound to `payments-responses` with `ecommerce.order.*`.

Part: No hold left behind by a cancel during the authorization
When an authorization arrives for the current payment of an order that was canceled, the order asks to release that payment, and the saga sends `CancelPayment`. No money stays held.

Context
Part: Generated docs that match the code
- `ecommerce/orders/OrdersController.java`, `cancel`: returns `ResponseEntity.accepted()`, annotated only with `@Operation(operationId = "CancelOrder")`, so springdoc documents `200`.
- `ecommerce/orders/OrdersConfig.java:52`, `:90`: the binding with `ecommerce.order.*`.
- Springwolf documentation in `core/documentation/` (`InMemoryBindings`, `ModuleOperations`, ...) and `ecommerce/ECommerceDocumentationConfig.java`.
- `build.gradle` generates `eventcatalog/specs/openapi-*.json` and `asyncapi-*.json`; `eventCatalogTest` checks the catalog.

Part: No hold left behind by a cancel during the authorization
- `ecommerce/orders/OrderDecider.java`: `cancel` cancels an `Opened` order; `paymentStatusOf` gives `NotAuthorized` unless the payment is `Authorized`; `recordPaymentAuthorization` decides no events for a canceled order.
- `ecommerce/orders/OrderSaga.java`, `onOrderCanceled`: sends `CancelPayment` only for `PaymentStatus.Authorized`.
- `ecommerce/payments/PaymentDecider.java`, `cancel`: cancels only an `Authorized` payment; it stays as it is.
- `src/test/java/io/eventdriven/ecommerce/orders/OrderTests.java`, `aHoldRecordedAfterTheOrderWasCanceledEmitsNothing`, guards the behaviour this step reverses (approved in qa Q49).

What to change
Part: No hold left behind by a cancel during the authorization
`recordPaymentAuthorization` for the current payment of a canceled order decides a new order event that asks to release that payment; the saga translates it into `CancelPayment`. Add the event to `OrderEvent`, to the EventCatalog messages, and to the README's compensation section.

Similar code
Part: Generated docs that match the code
- `src/test/java/io/eventdriven/ecommerce/ECommerceDocumentationTests.java`, for example `ordersDocumentsItsInternalChannelAndItsOwnQueues`.

Part: No hold left behind by a cancel during the authorization
- `OrderTests` for the decider; `OrderSaga` and its tests; `PurchaseTests.aRejectedFulfillmentCancelsTheOrderCancelsTheHoldAndReleasesTheStock`.

Blocked by
None.

Acceptance criteria
Part: Generated docs that match the code
10. The generated docs answer the questions exercise 1 asks.
    10.1. GIVEN the OpenAPI document of the orders module WHEN the attendee looks at `POST /customers/{customerId}/orders/{orderId}/cancel` THEN it lists `202`.
    10.2. GIVEN the AsyncAPI document of the orders module WHEN the attendee looks at the channel `orders-payments-responses` THEN it shows the binding to `payments-responses` with `ecommerce.order.*`.
    10.3. GIVEN the docs are regenerated WHEN `./gradlew eventCatalogTest` runs THEN EventCatalog shows both.

Part: No hold left behind by a cancel during the authorization
11a. A customer who cancels before the payment is authorized is never left with money held.
    11a.1. GIVEN an order whose payment is still pending WHEN the customer cancels it, and the provider then confirms the authorization THEN the order stays canceled, the saga sends `CancelPayment` for that payment, the payment is canceled, and **Money lost** doesn't fire.
    11a.2. GIVEN the same WHEN the payments module's `PaymentAuthorized` is delivered twice THEN the order asks to release the payment once, the second delivery appends nothing, and the payment is canceled once.
    11a.3. GIVEN an order canceled after its payment failed WHEN an authorization for that failed payment arrives later THEN the hold is released the same way (this replaces what `OrderTests.aHoldRecordedAfterTheOrderWasCanceledEmitsNothing` guards today).
    11a.4. GIVEN an order closed unpaid after its package left and its capture failed WHEN the customer pays the retried payment THEN the payment is captured, the order completes, and **Money lost** doesn't fire again (this replaces what `OrderTests.anAuthorizationAfterTheOrderWasClosedUnpaidEmitsNothing` guards today).
    11a.5. GIVEN an order canceled with its payment already authorized WHEN another authorization for that payment arrives THEN nothing is appended, because the cancel already sent `CancelPayment`.

Tests
Part: Generated docs that match the code
- 10.1: ECommerceDocumentationTests.cancelingAnOrderIsDocumentedAsAccepted - asserts the cancel operation lists `202` and not `200`.
- 10.2: ECommerceDocumentationTests.ordersPaymentsResponsesShowsItsBindingToPaymentsResponses - asserts the channel's description names `payments-responses` and `ecommerce.order.*`. The binding goes into the channel description, because AsyncAPI's AMQP binding has no binding-key field, Kafka has none, and `InMemoryBindings` replaces operation bindings.
- 10.3: `eventcatalog` test (`catalog.spec.js`, run by `eventCatalogTest`) - asserts the `CancelOrder` page shows `202` and the `orders-payments-responses` channel page shows the binding. The generators keep existing pages, so update the committed `CancelOrder/index.mdx` and `channels/orders-payments-responses/index.mdx`.

Part: No hold left behind by a cancel during the authorization
- 11a.1: OrderTests.anAuthorizationForACanceledOrdersPaymentAsksToReleaseIt - asserts the release event, only for an order canceled with `paymentStatus` `NotAuthorized` (an order canceled with an authorized payment already sent `CancelPayment`); PurchaseTests.cancelingBeforeTheAuthorizationAndThenPayingCancelsThePayment - asserts `CancelPayment` published, the payment canceled, and, after the test clock passes `authorizationValidity`, `PaymentAuthorizationExpired` appended 0 times (so **Money lost** doesn't fire). Prior art: `productsOutOfStockWaitForThePaymentThenCancelTheOrderAndTheHoldWithoutCharging`.
- 11a.2: PurchaseTests.anAuthorizationDeliveredTwiceForACanceledOrderReleasesThePaymentOnce - test step: the payments module's `PaymentAuthorized` published again on the bus (the provider confirming twice publishes it once); asserts one release event, the second delivery appends nothing, and one `PaymentCanceled`.
- 11a.3: OrderTests.aHoldRecordedAfterTheOrderWasCanceledAsksToReleaseIt - replaces `aHoldRecordedAfterTheOrderWasCanceledEmitsNothing`.
- 11a.4: OrderTests.anAuthorizationAfterTheOrderWasClosedUnpaidAsksForTheCapture - replaces `anAuthorizationAfterTheOrderWasClosedUnpaidEmitsNothing`, asserts `OrderPaymentAuthorized` and `OrderPaymentDue`; PurchaseTests.payingAfterTheOrderWasClosedUnpaidCapturesAndCompletesIt - from `anOrderStillUnpaidAfterShippingWhenThePaymentIsDueIsClosedUnpaid`, then the retried payment confirmed; asserts `CapturePayment`, `OrderCompleted`, and no second `OrderClosedUnpaid` or `PaymentAuthorizationExpired`.
- 11a.5: OrderTests.anotherAuthorizationForAnOrderCanceledWhileAuthorizedEmitsNothing.
- extra: OrderTests.anAuthorizationForAnotherPaymentOfACanceledOrderEmitsNothing - covers a payment id that isn't the order's current one.
Also: add the new event to the `order-saga` type list in `OrdersConfig.subscribeOrderSaga`, a described `@AsyncPublisher` for the saga's `CancelPayment` path if one is added (`eachOperationAndMessageIsDescribed`), an example and snapshot in `OrderContractTests.StoredEvent.examples`, and `eventcatalog/domains/orders/flows/purchase/index.mdx`.
Also: update the README's order state diagram and "Deadlines and workers" text for `ClosedUnpaid --> Completed`.
Breaks: `aHoldRecordedAfterTheOrderWasCanceledEmitsNothing` and `anAuthorizationAfterTheOrderWasClosedUnpaidEmitsNothing`, replaced as above; `OrderContractTests` snapshots (accept the new one).
```

---

## Step 4. Foundation: customer id in every message, sandboxes as the one adapter, short deadlines

```text
Use the `implement-step` skill.

What to build
Part: A customer id with no personal data, carried in every message
Each login gets a random customer id, kept in the login cookie, and every message's metadata carries the customer id, propagated like the correlation id.

Part: The sandboxes as the one adapter
`SandboxPaymentGateway` and `SandboxWarehouse` are the only adapters of `PaymentGateway` and `FulfillmentService`. They hold every fault of the test fakes, switched on per payment or shipment id by a test step or a person on the sandbox page, record the calls they get, and show them on their pages. The tests use them, and the fakes are deleted. Matching a scenario's named customer by the metadata's customer id comes in step 5.

Part: Short deadlines as settings
The payment validity, authorization hold, payment terms and worker intervals are settings, and the workshop settings make them short.

Context
Part: A customer id with no personal data, carried in every message
- `ecommerce/shop/ShopPages.java`: login stores the name in the `customer` cookie; `customerIdOf(name)` is `UUID.nameUUIDFromBytes` of the lower-cased name.
- `core/messaging/MessageMetadata.java` and `MessageContext.java`: correlation and causation ids, kept in tracing baggage (`application.properties:53-57`) and written to `message_metadata` by the stores; commands from outside take over the ids of the last event in the stream they change (`CommandHandler.handleContinuingTrace`).

Part: The sandboxes as the one adapter
- `ecommerce/payments/sandbox/SandboxPaymentGateway.java`, `SandboxCheckoutPage.java`; `ecommerce/shipments/sandbox/SandboxWarehouse.java`, `SandboxWarehousePage.java`; wired in `ECommerceApplicationConfig.java:217`, `:222`; the stock check is a `Function<Shipment.ProductItem, Boolean>` bean (`:226-227`, used in `ShipmentFacade`).
- Test fakes: `src/test/java/io/eventdriven/ecommerce/payments/PaymentProvider.java` (`refusesTheFirstCaptureOf`, `isUnreachableFor`, `refusesEverythingAfterAuthorizing`, `callsFor`, checkout URL `https://checkout.example/c/pay/<tail>`) and `src/test/java/io/eventdriven/ecommerce/shipments/Warehouse.java` (`isUnreachableFor`, `isOutOf`, `isAvailable`, `requestsFor`, `wasAskedToSend`), both `@Primary` in `OutsideWorld`.
- The sandbox's checkout session id is random today.

Part: Short deadlines as settings
- `ecommerce/payments/PaymentsConfig.java:89-91` (`Payment.Validity.of(Duration.ofHours(24))`), `ecommerce/payments/sandbox/SandboxPaymentGateway.java:40` (`holdValidity = Duration.ofDays(7)`), `ecommerce/orders/OrdersConfig.java:99-101` (`PaymentTerms.within(Duration.ofDays(7))`), workers `ScheduledPaymentTimeoutWorker`, `ScheduledAuthorizationExpiryWorker`, `ScheduledUnpaidOrdersWorker` at `@Scheduled(fixedRate = 1, timeUnit = MINUTES)`.
- `src/main/resources/application.properties`; a `workshop` Spring profile for the workshop settings.

What to change
Part: A customer id with no personal data, carried in every message
- Login creates a random UUID and stores it in the cookie with the name for display.
- `MessageMetadata` gets the customer id. The first command of a flow takes it from the HTTP request's customer (path or login cookie); it is passed on like the correlation id, stored by every event store, and carried by both brokers.

Part: The sandboxes as the one adapter
- Move each fault into its sandbox, per payment or shipment id; add "stock check fails" per shipment, by giving the sandbox's stock check the shipment it checks for. Derive the checkout session id from the payment id. Record calls per payment (`capture:<amount>`, ...) and requests per shipment, and list them on the sandbox pages.
- Test steps in `PaymentRequests` and `ShipmentRequests` switch the faults on; tests read the recorded calls.
- `OutsideWorld` keeps `MovableClock`, `ChangeablePrices` and `Time`; delete `PaymentProvider` and `Warehouse`.

Similar code
Part: A customer id with no personal data, carried in every message
- `src/test/java/io/eventdriven/ecommerce/shop/ShopPagesTests.java`, `src/test/java/io/eventdriven/core/eventstore/EventStoreMetadataTests.java`, `PostgreSQLEventStoreMetadataTests`, `KurrentDBEventStoreMetadataTests`, `PurchaseTests` with `expectCausation`.

Part: The sandboxes as the one adapter
- Tests in `src/test/java/io/eventdriven/ecommerce/payments/sandbox` and `shipments/sandbox`; `PaymentRequests`, `ShipmentRequests`.

Part: Short deadlines as settings
- `src/test/java/io/eventdriven/ecommerce/ECommerceSettingsTests.java`.

Blocked by
None.

Acceptance criteria
Part: A customer id with no personal data, carried in every message
6. A customer id carries no personal data.
   6.1. GIVEN a person logs in as "Chloe" in two browsers WHEN each looks at their customer id THEN the two ids are different random UUIDs, and neither can be computed from the name.
   6.2. GIVEN a logged-in customer WHEN they come back in the same browser THEN the login cookie gives them the same customer id and their carts.
   6.3. GIVEN a customer's purchase WHEN its messages are stored and sent THEN each message's metadata carries that customer id, starting with the first command, which takes it from the HTTP request's customer, and including the messages that come from outside the application, which take it over from the last event of the stream they change.

Part: The sandboxes as the one adapter
7. Tests, scenarios and people switch on outside failures in the sandboxes, so the running app, the scenarios and the tests share one adapter.
   7.1. GIVEN the sandbox payment gateway WHEN, for one payment id, the fault "refuse the first capture", "unreachable" or "refuse everything after authorizing" is on THEN that payment's calls fail the same way they do with today's fake `PaymentProvider`, and other payments succeed.
   7.2. GIVEN the sandbox warehouse WHEN, for one shipment id, the fault "unreachable" or "stock check fails" is on, or a product is set out of stock THEN that shipment's requests fail, or the product answers out of stock, the same way they do with today's fake `Warehouse`.
   7.3. GIVEN a payment id WHEN a checkout session is opened THEN its session id is derived from the payment id.
   7.4. GIVEN calls to a sandbox WHEN a test or a person reads the sandbox page THEN it lists the calls per payment (for example `capture:<amount>`) and the requests per shipment.
   7.5. GIVEN the existing tests WHEN they run THEN they use the sandboxes, with test steps for the faults and the sandbox's recorded calls for their checks; the fakes `PaymentProvider` and `Warehouse` are gone; every test passes.

Part: Short deadlines as settings
5. The deadlines are short, so deadline exercises fit in a session.
   5.1. GIVEN the workshop profile WHEN an order waits for payment THEN the payment validity is 5 minutes, the authorization hold 10 minutes, the payment terms 10 minutes, and the workers run every 15 seconds.

Tests
Part: A customer id with no personal data, carried in every message
- 6.1: ShopPagesTests.loggingInTwiceUnderOneNameGivesTwoCustomers - asserts different ids, neither equal to `UUID.nameUUIDFromBytes` of the name.
- 6.2: ShopPagesTests.aCustomerComingBackKeepsTheirIdAndCarts - asserts the same id and cart list from the cookie.
- 6.3: EventStoreMetadataTests.storedEventsKeepTheCustomerId (all three stores); PurchaseTests.everyMessageOfAPurchaseCarriesTheCustomerId - asserts every stored and published message of one purchase, from the first command to `ConfirmPaymentAuthorization`, has the customer id.
- extra: a message published with no customer in context has no customer id, and nothing fails.
Breaks: tests that compute the customer id from the name (`shop/Customer`, `ShopRequests`, `ShopInBrowserTests`); change them to read the id from the login response.

Part: The sandboxes as the one adapter
- 7.1: SandboxPaymentGatewayTests.refusingTheFirstCaptureRefusesOnlyThatPaymentsFirstCapture, anUnreachablePaymentFailsItsCalls, refusingEverythingAfterAuthorizingFailsTheCapture - assert per-id failures, and other payments succeed.
- 7.2: SandboxWarehouseTests.anUnreachableShipmentFailsItsRequests, aFailingStockCheckFailsThatShipmentsReservation, aProductOutOfStockAnswersOutOfStock.
- 7.3: SandboxPaymentGatewayTests.theCheckoutSessionIdIsDerivedFromThePaymentId.
- 7.4: sandbox page tests with `htmlContaining` listing `capture:<amount>` and the shipment requests.
- 7.5: the whole existing suite, with every use of `PaymentProvider` and `Warehouse` replaced.
- extra: switching a fault off restores the normal answer.
Breaks: every test using `PaymentProvider` or `Warehouse`; update them to the sandbox test steps and recorded calls.

Part: Short deadlines as settings
- 5.1: ECommerceSettingsTests.theWorkshopProfileSetsShortDeadlines - asserts the four values; a PurchaseTests-style test on the workshop profile that a payment times out after 5 minutes of the test clock.
- extra: without the workshop profile the defaults stay 24 hours, 7 days, 7 days and one minute.
```

---

## Step 5. Faults, scenarios and the shopper

```text
Use the `implement-step` skill.

What to build
Part: Bus faults
A decorator around `MessageBus` that applies an edge fault to the messages of one message type and one customer id: remove `traceparent`, deliver twice, delay without holding the queue, or fail every publish for a time. It prepares the scenarios of step 5, which use it.

Part: Store subscription faults
A decorator around a store subscription's handling and database work that applies an edge fault to one message type and one customer id: fail the transaction once after the handler ran, fail the write every time, or slow the write. It prepares the scenarios of step 5, and replaces step 1's test-only decorator.

Part: Scenarios and the switch
`WORKSHOP_SCENARIO` picks a scenario at start: one per exercise and `incident-01` to `incident-06`. A scenario lists its faults (bus, store, sandbox) and its named customers with fixed ids and moments. Sandbox faults of a scenario match the customer id in the metadata of the message being handled. A Developer tools page and endpoint switch the faults that criteria turn on or off live, and the slow-view fault for the logged-in customer.

Part: The shopper
A second main class in the same build that shops through the HTTP API and the sandbox pages: background customers about one purchase every 10 to 20 seconds, with a fixed share of declined cards, out-of-stock products and rejected packages, plus the scenario's named customers with their fixed ids at their moments, each doing what its criterion says. It decides only its own customers' packages and retries a `503` with back-off.

Context
Part: Bus faults
- `core/messaging/MessageBus.java` (`publish`, `subscribe`, `use`, `whenCaughtUp`), `kafka/KafkaMessageBus.java`, `rabbitmq/RabbitMQMessageBus.java`, `inmemory`.
- The customer id in the metadata (step 4).
- `MessageFailureStrategy`, `RetryBackOff` for retries and dead letters.

Part: Store subscription faults
- `core/eventstore/EventStore.subscribe`, `core/subscriptions/SubscriptionCheckpoints.handle`, `PostgreSQLSubscription`, `KurrentDBEventStore`.
- The test-only decorator from step 1 in `src/test/java/io/eventdriven/testing/eventstore`.

Part: Scenarios and the switch
- The sandbox faults (step 4) and the bus and store faults of this step; the customer id from step 4.
- Scenario contents from the spec's exercise criteria: `correlation` (Ben, 15.1), `idempotency` (Chloe, 17.1), `delivery-guarantees` (Dan 18.1, broker unreachable 19.1, Eva 20.1, Finn 21.1 turned on by the trainer), `concurrency-and-consistency` (Gaby 23.1, Hugo 23a.1; the slow view of 24.1 on the attendee's request), `compensation-and-deadlines` (Jan and Jo 26.1, Kim 27.1), incidents 29.1 (Mia, Noah, Olga, Pia, Quinn) and 29.2 (Lea).
- The shop's Developer tools section in the templates.

Part: The shopper
- The HTTP API of carts and orders; the sandbox pages (`SandboxCheckoutPage`, `SandboxWarehousePage`); login with a fixed id (step 4); scenarios (step 5); `ecommerce/shop/DemoProducts.java`; the **Payments failing** rule in `observability/alerting/ecommerce.yaml` for the declined share.

Similar code
Part: Bus faults
- `src/test/java/io/eventdriven/core/messaging/kafka/KafkaMessageBusTests.java`, `KafkaMessageBusFailureTests.java`, and the RabbitMQ equivalents.

Part: Store subscription faults
- `DurableEventStoreTests.failedCheckpointRollsBackTheProjectionsDocument`, `aSubscriptionThatFailsRepeatedlyGetsTheEventAgainUntilItSucceeds`.

Part: Scenarios and the switch
- `ECommerceSettingsTests` for property-driven wiring; the module page tests for `htmlContaining`.

Part: The shopper
- `src/test/java/io/eventdriven/ecommerce/shop/ShopRequests.java`, `Customer.java` for driving the shop over HTTP; `MovableClock` for an injectable clock.

Blocked by
Steps 1, 2, 4.

Acceptance criteria
Part: Bus faults
None of its own: the criteria are in the exercises that use it (15.1, 17.1, 19.1, 23.1). Preparation, allowed because step 5 needs it.

Part: Store subscription faults
None of its own: the criteria are in the exercises that use it (18.1, 21.1, 24.1, 29.2). Preparation, allowed because step 5 needs it.

Part: Scenarios and the switch
3. The trainer or an attendee picks a scenario, so the faults happen the same way on every machine.
   3.1. GIVEN either way in WHEN `WORKSHOP_SCENARIO=<exercise>` is set at start THEN the scenario's faults are on, each for its named customer's id, and every other customer shops normally.
   3.2. GIVEN the scenario `delivery-guarantees` WHEN the trainer turns "broker unreachable", Eva's stock-check fault or Finn's write fault on or off on the Developer tools page THEN the fault starts or stops without a restart.
   3.3. GIVEN `WORKSHOP_SCENARIO=incident-NN` WHEN the app starts THEN that incident's fault is on, and nothing the attendee sees names the exercise it comes from.

Part: The shopper
4. The shopper creates the example data, so there is traffic to observe and the alerts can fire.
   4.1. GIVEN the workshop runs WHEN 10 minutes pass THEN background customers have bought about one purchase every 10 to 20 seconds, with a fixed share of declined cards, out-of-stock products and rejected packages.
   4.2. GIVEN a scenario WHEN its named customer's moment comes THEN that customer shops with its fixed id, through the HTTP API and the sandbox pages, and does what its criterion says.
   4.3. GIVEN an attendee's own order waits for its package WHEN the shopper runs THEN the shopper doesn't send, reject or otherwise decide it: the shopper decides only its own customers' packages.
   4.4. GIVEN the app answers `503` WHEN the shopper calls it THEN the shopper retries with back-off and goes on with other customers.
   4.5. GIVEN no scenario WHEN the shopper runs for 10 minutes THEN no alert fires: the share of declined cards stays under what fires **Payments failing**.

Tests
Part: Bus faults
- extra: a fault matches only its message type and customer id - other customers' messages pass unchanged, on Kafka and RabbitMQ.
- extra: removing `traceparent` keeps `baggage`, `messageId`, the correlation and the causation headers.
- extra: delivering twice gives two deliveries with one message id.
- extra: a delay holds only the matched message; a later message of another customer is handled first.
- extra: failing every publish for a time fails publishes until the time ends; then they succeed.

Part: Store subscription faults
- extra: failing once after the handler rolls the projection back and delivers the event again, for the matched customer only.
- extra: failing every time keeps the checkpoint before the event; switching it off lets the subscription catch up.
- extra: slowing the write delays only the matched events by the set time.
- extra: PurchaseTests.aSubscriptionFailingOnceAfterTheCaptureStillCountsTheRevenueOnce runs on this decorator; the test-only one is deleted.

Part: Scenarios and the switch
- 3.1: ScenarioTests.aScenarioTurnsOnItsFaultsOnlyForItsNamedCustomers - one per exercise scenario, acting as the named customer and as another customer.
- 3.2: DeveloperToolsTests.switchingAFaultOnAndOffTakesEffectWithoutARestart - for each of the three faults.
- 3.3: ScenarioTests.anIncidentTurnsOnItsFaultWithoutNamingItsExercise - asserts the pages and endpoints show no exercise name.
- extra: DeveloperToolsTests.theSlowViewFaultAppliesOnlyToTheLoggedInCustomer.
- extra: a sandbox fault of a scenario hits the named customer's payment or shipment and no other.
- extra: an unknown scenario name fails the start with a message listing the names; no `WORKSHOP_SCENARIO` turns no fault on.
- 3.1 (either way in): WorkshopComposeTests and WorkshopGradleTests (step 2) get a case each that starts with a scenario set (`WORKSHOP_SCENARIO=<name>` in Compose, `-Pscenario=<name>` in Gradle) and checks on the Developer tools page that the app runs that scenario with its faults on; run with `./gradlew workshopTest`.

Part: The shopper
- 4.1: ShopperTests.backgroundCustomersBuyAtTheSetRate - the shopper on the test's MovableClock; asserts the number of orders in 10 minutes of test time and the shares.
- 4.2: ShopperTests.aNamedCustomerShopsAtItsMoment - asserts the named customer's order appears with its fixed id after its moment, and its actions (for example Jan pays again, Jo doesn't).
- 4.3: ShopperTests.theShopperLeavesOtherCustomersPackagesAlone - asserts an attendee's waiting package is still waiting.
- 4.4: ShopperTests.theShopperRetriesA503 - asserts the purchase completes after the app answered `503`.
- extra: ShopperTests.aNamedCustomerLogsInWithItsFixedIdOnlyWhileAScenarioIsSet - the shopper's login with a fixed id is a separate route, active only when `WORKSHOP_SCENARIO` is set; the public login always gives a random id.
- 4.5: ShopperTests.backgroundTrafficFiresNoAlert - asserts the declined share stays under the **Payments failing** threshold.
- extra: one failed purchase doesn't stop the shopper.
```

---

## Step 6. Agents and exercises 1 to 4: MCP servers and config, the kit's front door, `tools`, `correlation`, `idempotency`, `delivery-guarantees`

```text
Use the `implement-step` skill.

What to build
Part: Agents, the kit's front door, and exercise 1 `tools`
The MCP servers in the workshop profile, the MCP config for Claude Code, Codex and OpenCode and the agent instructions in `samples/e-commerce`, the workshop README listing the exercises and prerequisites, exercise 1 `e01_tools` with README (context, goal, tasks, "Ask the agent") and `SOLUTION.md`, and the links from the root README and its workshops list.

Part: Exercise 2 `correlation`
The exercise folder `e02_correlation` with README (context, goal, tasks, ticket, named customers and their ids, "Ask the agent") and `SOLUTION.md`, and the scenario tests on Kafka for its criteria.

Part: Exercise 3 `idempotency`
The exercise folder `e03_idempotency` with README and `SOLUTION.md`, and the scenario tests on Kafka for its criteria.

Part: Exercise 4 `delivery-guarantees`
The exercise folder `e04_delivery-guarantees` with README (including the order: Dan and Eva at their moments, then the trainer's outage, then Finn's fault) and `SOLUTION.md`, and the scenario tests on Kafka for its criteria.

Context
Part: Agents, the kit's front door, and exercise 1 `tools`
- `mcp-per-criterion/findings.md`: Grafana MCP read-only (`--disable-write`); Postgres MCP Pro (`crystaldba/postgres-mcp`, `--access-mode=restricted`) with a read-only PostgreSQL role; Kafbat UI's built-in MCP (`mcp.enabled=true`, SSE at `/mcp/sse`, `KAFKA_CLUSTERS_0_READONLY=true`) with an SSE-to-stdio bridge for Codex and OpenCode; the amazon-mq RabbitMQ server without `--allow-mutative-tools`, in an image the workshop builds.
- `tools/proposal.md` for the config file locations (`.mcp.json`, `.codex/config.toml`, `opencode.json`).
- Other workshops' README shape under `workshops/*/exercises`.

Part: Exercise 2 `correlation`
- The `correlation` scenario (step 5), the shopper (step 5), the MCP servers (step 6).
- `MessageContext`, `message_metadata`, `KafkaMessageBus` headers.

Part: Exercise 3 `idempotency`
- The `idempotency` scenario (step 5), the shopper (step 5), the MCP servers (step 6); Springwolf's **Publish** for the attendee's own messages.

Part: Exercise 4 `delivery-guarantees`
- The `delivery-guarantees` scenario and the Developer tools switches (step 5), the fixed lag and alert (step 1), the shopper (step 5), the MCP servers (step 6).
- The log line "Subscription 'payments-external' failed; it continues from its checkpoint" (`PostgreSQLSubscription.java:150`); the Kafka producer timeouts (`KafkaMessageBus.java:193-204`); `RetryBackOff`; `<queue>-dlt` and `<queue>-dlq`.

Similar code
Part: Agents, the kit's front door, and exercise 1 `tools`
- The repository root's agent setup (`AGENTS.md`, `.agents`), in shape.

Part: Exercise 2 `correlation`
- `e01_tools` (step 6); `PurchaseTests` with `expectCorrelatedTrace` and `expectCausation`.

Part: Exercise 3 `idempotency`
- `e01_tools`; `PurchaseTests`, `OrderTests` for no-event decisions.

Part: Exercise 4 `delivery-guarantees`
- `e01_tools`; `KafkaMessageBusFailureTests`, `DurableEventStoreTests`.

Blocked by
Steps 3, 5.

Acceptance criteria
Part: Agents, the kit's front door, and exercise 1 `tools`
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

Part: Exercise 2 `correlation`
14. An attendee follows the ids of one purchase, so they learn how correlation and causation propagate.
    14.1. GIVEN the attendee's completed purchase WHEN they read `correlationId` and `causationId` in the events' `message_metadata` THEN they find two correlation ids: one from **Check out** (shared by `ShoppingCartCheckedOut`, `PlaceOrder`, `OrderPlaced`, `AuthorizePayment`, `ReserveStock`), and one from **Pay now**, which the provider's `ConfirmPaymentAuthorization` continues, AND each message's causation id is the id of the message before it.
    14.2. GIVEN the same WHEN they read `messaging.message.correlation_id` on the spans THEN they also find a third id on the outer `handle ConfirmPaymentAuthorization` span, which the sandbox page's request starts, while the nested span that changes the stream carries Pay now's id, AND they explain why: commands from outside the application take over the ids of the last event in the stream they change.
    14.3. GIVEN the agent WHEN the attendee asks it for the purchase's correlation and causation chain THEN it reads the stored events' ids with Postgres MCP Pro (`message_metadata->>'correlationId'`, `->>'causationId'`) and the commands' ids from the spans with Grafana MCP, because commands are sent on the bus and not stored, AND the attendee checks that the agent found both correlation ids.
15. An attendee finds where a trace breaks while the ids hold, so they learn that tracing and correlation are separate.
    15.1. GIVEN `WORKSHOP_SCENARIO=correlation`, where the bus removes only the `traceparent` header from messages on `payments-responses` for customer `Ben` **[new]** WHEN the shopper buys as `Ben` and the warehouse sends his package THEN Ben's purchase shows two more traces than a normal purchase's two (Check out, Pay now): one starting at the bus-side `handle PaymentAuthorized` on `orders-payments-responses`, one at the bus-side `handle PaymentCaptured`.
    15.2. GIVEN the same WHEN the attendee diagnoses it THEN they find that `correlationId` and `causationId` still link the messages, in `message_metadata` and in the message headers, and that `traceparent` is missing on `payments-responses` in Kafbat UI; on RabbitMQ, where consumed messages aren't kept, they compare the consumer spans' parents instead.
    15.3. Absorbed: the sample carries its own ids apart from the trace context, so one can break while the other holds.
    15.4. GIVEN the agent on Kafka WHEN the attendee asks why Ben's purchase has more traces THEN it finds the new traces with Grafana MCP by `messaging.message.correlation_id`, and with Kafbat MCP (`getTopicMessagesV2` on `payments-responses`) it compares the headers of Ben's message and another customer's: `traceparent` missing, `baggage` and `messageId` present. On RabbitMQ the agent can't read consumed messages, and the attendee explains why.

Part: Exercise 3 `idempotency`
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

Part: Exercise 4 `delivery-guarantees`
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
Part: Agents, the kit's front door, and exercise 1 `tools`
- 11.1: ToolsScenarioTests.aPurchaseShowsInEveryStore - asserts the four streams, the views, the checkpoints and the Purchases metric for a by-hand purchase.
- 11.2, 13.2: McpTests.theAgentFindsAPurchaseThroughTheShippedServers - an MCP client calls the tools the README names for a test purchase and checks they return its spans, events and messages.
- 12.1: ECommerceDocumentationTests.eachToolsQuestionIsAnsweredByTheDocs - asserts each answer is in the generated docs and catalog pages.
- 13.1: McpTests.eachClientsConfigConnectsEveryServer - reads `.mcp.json`, `.codex/config.toml` and `opencode.json`, connects through each, lists the tools; McpTests.aWriteThroughAnyShippedServerIsRefused.
- 33.1: a docs check that both links exist.
- extra: the Codex and OpenCode configs reach Kafbat MCP through the bridge.

Part: Exercise 2 `correlation`
- 14.1: CorrelationScenarioTests.aPurchaseHasTwoCorrelationIdsAndAChainOfCausation - reads `message_metadata`.
- 14.2: CorrelationScenarioTests.theOuterConfirmationSpanCarriesAThirdId - Tempo spans.
- 14.3, 15.4: McpTests for these criteria's calls.
- 15.1: CorrelationScenarioTests.bensPurchaseHasTwoMoreTraces - asserts four traces and where the new ones start.
- 15.2: CorrelationScenarioTests.bensPaymentsResponsesMessageHasNoTraceparentButKeepsItsIds.
- extra: another customer's purchase in the same scenario keeps two traces.

Part: Exercise 3 `idempotency`
- 16.1: IdempotencyScenarioTests.aRepeatedAuthorizationRecordAppendsNothing - asserts the `command.handle` span versions before and after are equal.
- 16.2: IdempotencyScenarioTests.payNowTwiceOpensOneCheckoutSession.
- 16.3: IdempotencyScenarioTests.cancelingAConfirmedOrderAnswers202AndAppendsNothing.
- 16.4: IdempotencyScenarioTests.aLateFailureForAnOldPaymentAppendsNothing.
- 16.5: IdempotencyScenarioTests.aRepeatedCheckoutPlacesOneOrder.
- 16.6, 17.2: McpTests for these criteria's calls.
- 17.1: IdempotencyScenarioTests.chloesDuplicatedAuthorizationIsAbsorbed - two deliveries with one message id, the second appends nothing, one `PaymentCaptured`.
- 17.3: IdempotencyScenarioTests.aStaleCartCommandAnswers412.
- extra: another customer's `PaymentAuthorized` comes once.

Part: Exercise 4 `delivery-guarantees`
- 18.1, 18.2: DeliveryGuaranteesScenarioTests.dansAuthorizationIsPublishedTwiceAndAbsorbed - two publications with one message id, nothing appended the second time, the log line.
- 19.1, 19.2, 19.3: DeliveryGuaranteesScenarioTests.ordersWaitInTheStoreWhileTheBrokerIsUnreachable - checkout works, orders wait, forwarder checkpoints still, lag grows, Views falling behind fires, all placed after the switch is off.
- 19.4: covered by the smoke test in step 8.
- 20.1, 20.2: DeliveryGuaranteesScenarioTests.evasReservationEndsInTheDeadLetterAndContinuesAfterReplay - three attempts, the dead letter, Dead letters fires, the replay continues the order.
- 21.1, 21.2, 21.3: DeliveryGuaranteesScenarioTests.finnsEventStopsOrderStatusesForEveryoneUntilTheFaultIsOff.
- 18.4, 19.6, 20.4, 21.5: McpTests for these criteria's calls.
- extra: with RabbitMQ the dead letter is in `shipments-requests-dlq` (run in step 8).
```

---

## Step 6a. Follow-ups from the Q&A after step 5

```text
Use the `implement-step` skill.

What to build
Part: Every accepted endpoint documented as accepted
Retry payment and checkout declare `202` in the OpenAPI documents, like cancel, so Swagger and EventCatalog match what the code answers.

Part: A fault that hits one message of a batch keeps the others' ids
When a bus fault hits one message of a batch published while a message is handled, every message of that batch keeps its position, so its derived id is the same as in a run without the fault, and two messages of one type never share an id.

Part: A failed state for subscriptions, and one catch-up for everything the tests wait on
A store subscription that fails on the same event `eventstore.subscriptions.failed-after-attempts` times in a row (default 3) is failed on that event: it keeps the event, keeps retrying with its back-off, logs it, shows it in a metric next to the lag, and is no longer failed once it handles the event. It never skips the event, so views keep the order. Kafka's routing containers, which retry without limit, get the same state with `messaging.routing.failed-after-attempts` (default 3). A bus queue that dead-letters a message has moved on and isn't failed.
The event store and the message bus implement one interface in `core`, `CatchingUp`: `List<Failed> whenCaughtUp(Duration timeout, Predicate<String> which)`, with `Failed(name, position, cause)`. Each reports its subscriptions or queues by name, waits for those `which` selects until they caught up or failed, and returns the failed ones. `FaultyEventStore` and `FaultyMessageBus` pass it on; the faulty bus also waits for its delayed messages. `ApiE2ESpecification` waits on every registered `CatchingUp` bean in rounds until a round publishes nothing new, instead of calling the event store and the bus separately. A failed subscription or queue fails the test with its name, position and cause, unless the Then expects it with `expectFailed("order-statuses")`. A test can limit the wait to named subscriptions or queues, or turn it off explicitly. `withoutCatchingUp` and `WithoutCatchingUp` are removed; `StuckSubscriptionTests` reads `.when(checkOut(customerId, weakETag(0))).then(expectFailed("order-statuses"), grafanaApi.expectAlertFiring(...), ...)`.

Part: No comments outside public API
Remove the comments added in steps 1 to 6 that aren't Javadoc on a public API: the CI workflow's `concurrency` line, the `build.gradle` build service line, the RabbitMQ healthcheck line in `docker-compose.yml`, the `QueueBindingDescriptions` comment, the RabbitMQ converter line in `RabbitMQMessageBus`, the `EventStoreObservations` method Javadoc, the `WithoutCatchingUp` Javadoc, and any that step 6 added. Keep the `CommandHandlingMetrics` Javadoc and the corrected `SandboxPaymentGateway` and `SandboxWarehouse` class comments. Keep the comments in `.env`, because attendees edit that file.

Part: The HOWTO's login screenshot
Regenerate `1-login.png` with `./gradlew howToScreenshots`, so it shows the login page as it is.

Context
Part: Every accepted endpoint documented as accepted
- `ecommerce/orders/OrdersController.java`, `cancel`: the `@Operation(... responses = @ApiResponse(responseCode = "202", ...))` to copy.
- `RetryOrderPayment` (`@Operation(operationId = "RetryOrderPayment")`) and `ecommerce/shoppingcarts/ShoppingCartsController.java:76`, `CheckOutShoppingCart`: both return `ResponseEntity.accepted()` and are documented as `"200": {"description": "OK"}`.
- `reviews/20261128T161917_step3_review.md`, Standards-3.
- `build.gradle` regenerates `eventcatalog/specs/openapi-*.json`; CI fails when the committed specs differ.

Part: A fault that hits one message of a batch keeps the others' ids
- `core/messaging/faults/FaultyMessageBus.java`, `publish(List)`: a hit batch is published with `bus.publish(List.of(message))` per message, so every message gets position 0.
- `core/messaging/MessageContext.java`, `inheritForPublished(typeName, position)` and `derivedId`: the id is derived from the handled message id, the type name and the position.
- `reviews/20261128T200000_step5_review.md`, Step-4.

Part: A failed state for subscriptions, and one catch-up for everything the tests wait on
- `src/test/java/io/eventdriven/testing/api/ApiE2ESpecification.java`, `run` and `whenCaughtUp` (:451-474): calls `eventStore.whenCaughtUp` and `messageBus.whenCaughtUp` separately, up to `catchUpTimeout`.
- `core/eventstore/SubscriptionsCatchUp.java`: loops over the subscriptions and calls `whenProcessed` on each; `core/eventstore/SubscriptionProgress.java` knows only the last handled checkpoint and wakes waiters only when an event is handled. All three stores use both.
- `core/eventstore/postgresql/PostgreSQLSubscription.java`, `fail` (:145): logs, sets `retryAt` and continues from its checkpoint; KurrentDB's and in-memory's error paths do the same without a count.
- `core/messaging/kafka/KafkaMessageBus.java`: queue containers dead-letter after their retries (:407-411); routing containers retry without limit (:396-397); `whenCaughtUp` (:283-290, :505). `core/messaging/rabbitmq/RabbitMQMessageBus.java`, `whenCaughtUp` (:223-242) and the dead-letter queues (:307-311).
- `README.md:591` and the spec's `delivery-guarantees` exercise: store subscriptions keep the order and have no dead-letter queue; this step keeps that.
- `DurablePurchaseTests`: subscriptions that fail once and then succeed; their wait must stay as it is.

Similar code
- `ECommerceDocumentationTests.cancelingAnOrderIsDocumentedAsAccepted`.
- `src/test/java/io/eventdriven/core/messaging/faults/MessageFaultsTests.java` and the per-bus `*MessageFaultsTests`.

Blocked by
Step 6 (it edits `docker-compose.yml`, and builds must not run at the same time). Nothing else.

Acceptance criteria
- The OpenAPI documents list `202` and not `200` for `RetryOrderPayment` and `CheckOutShoppingCart`, and `eventCatalogTest` shows it on their pages.
- Inside a handler, a batch with two messages of one type, one of them hit by `DeliverTwice` or `RemoveTraceContext`, publishes them with the same ids as without the fault, and the ids differ from each other.
- GIVEN a store subscription whose handler fails on one event every time WHEN it has failed `failed-after-attempts` times THEN it is failed on that event, logs it and shows it in the metric, and its checkpoint stays before the event; WHEN the handler then succeeds THEN it handles the event and is no longer failed.
- GIVEN a subscription that fails once and then succeeds WHEN a test waits THEN the wait ends after the retry, without a failure (`DurablePurchaseTests` pass unchanged).
- GIVEN a test that doesn't expect a failure WHEN a subscription fails THEN the test fails right after the step, naming the subscription, the position and the cause, instead of timing out.
- GIVEN `StuckSubscriptionTests` WHEN it runs THEN it expects `order-statuses` failed and the alert firing, without `withoutCatchingUp`; GIVEN its fault hits nothing THEN `expectFailed` fails naming `order-statuses`.
- GIVEN a Kafka queue that dead-letters a message WHEN a test waits THEN the queue counts as caught up.
- `failed-after-attempts` is read from the settings for subscriptions and for Kafka's routing containers.
- No comment listed above is left.
- `1-login.png` shows the current login page.

Tests
- ECommerceDocumentationTests.retryingAPaymentIsDocumentedAsAccepted, ECommerceDocumentationTests.checkingOutACartIsDocumentedAsAccepted.
- MessageFaultsTests (or the per-bus tests): aFaultOnOneMessageOfABatchKeepsEveryMessagesId - fails today.
- `catalog.spec.js`: the RetryOrderPayment and CheckOutShoppingCart pages show `202`.
- Each store's subscription tests (PostgreSQL, KurrentDB, in-memory): aSubscriptionFailingOnOneEventIsFailedAfterTheConfiguredAttempts, aFailedSubscriptionKeepsTheEventAndRecoversWhenItSucceeds, aSubscriptionFailingOnceIsNeverFailed.
- ApiE2ESpecificationTests: anUnexpectedFailedSubscriptionFailsTheTestWithItsCause, anExpectedFailedSubscriptionPasses, expectingAFailedSubscriptionFailsWhenItCaughtUp, theWaitCanBeLimitedToNamedSubscriptions, theWaitCanBeTurnedOff.
- KafkaMessageBus tests: aDeadLetteredMessageLeavesTheQueueCaughtUp, aRoutingContainerFailingOnEveryAttemptIsFailed.
- ECommerceSettingsTests: theFailedAfterAttemptsSettingsAreRead.
```

---

## Step 7. Fix 5, every exercise, smaller images, and the check of steps 1 to 7

Merged on 29 November 2026 at Oskar's request: "merge steps when you can", after "Could you do all exercises first, and all preparation to merge, then doing the final reviews with agents, so doing all stuff that don't require testing agents, building images etc?". Part A was step 6b (with Fix 5, once step 6a1); Part B was step 7 (with 7b and 7c). The agent runs moved to step 7a, after Oskar merges and CI publishes the images. One build, one review with three reviewers (Step, Standards, Articles), one fix round and one commit for the whole step.

### Part A: Fix 5, exercises 1 to 4, smaller images


Fix 5 was a step of its own (6a1) until Oskar asked on 29 November 2026 to "do 1 and 2 at once". Fix 5 was found while designing exercise 6 (qa: "Ordering and race conditions, 29 Nov 2026"). Oskar: "if we have the bug, we need to fix it."

Oskar, after reading `e03_idempotency/README.md`: "where's the explanation on why and where are solutions?! What is this even checking? Where's why where's what? How is it a good teaching?" and "Did you ask subagent and check if it does?"

Context: step 6 wrote e01 to e04 with the sections the spec lists (context, goal, tasks, ticket, "Ask the agent", `SOLUTION.md`), but they don't teach. In e03, the concepts the tasks rest on (why a broker delivers twice, idempotency from state versus remembered message ids, derived ids, the current-payment check, `412` for a person versus absorbing what machines send again) appear only in `SOLUTION.md`, as answers. The goal names no learning outcome, nothing links the README sections or the code where the mechanisms live, each task is click instructions ending in "Why not?", the README doesn't link its solution, and "Ask the agent" lists the tool calls the agent should make, which gives the answer away. The repo's own `workshops/event-driven-architecture/exercises/.../e05_optimistic_concurrency/README.md` explains the problem first, then links the files and tests. No real agent was ever asked the "Ask the agent" questions; `McpTests` only show that the MCP tools return the evidence.

```text
Use the `implement-step` skill for Part: Fix 5.

What to build
Part: Fix 5
When a stock reservation arrives for an order that was canceled while the reservation was still pending, the order asks, once, to release that stock, and the saga sends `ReleaseStock`. No products stay held. It mirrors Fix 4 (step 3) for the money.

Part: Smaller images, all published by CI
Oskar, 29 November 2026: "Maybe we could do all we can as prepartion, then I can merge and publish dockers so we don't need to build them? Just ensure they're trimmed and smallest possible?"
- The app's runtime stage uses `eclipse-temurin:25.0.5.1_2-jre-alpine` (78 MB compressed for amd64, also arm64) instead of `-jre-noble` (110 MB).
- The app's jar is extracted into layers (`java -Djarmode=tools -jar e-commerce.jar extract --layers --launcher`), the dependencies (about 138 MB) in their own layers below the application (under 1 MB), so a workshop that pins a newer commit pulls only the changed layer.
- CI publishes the RabbitMQ MCP image (`mcp/rabbitmq/Dockerfile`) for amd64 and arm64 next to the other two, as `ghcr.io/oskardudycz/eventsourcing.jvm/e-commerce-rabbitmq-mcp`, tagged `latest` and with the commit SHA, and Compose pulls it instead of building it. Why: the Dockerfile pins only `amq-mcp-server-rabbitmq==4.0.0`, whose dependencies are open ranges, so attendees building on different days get different images; and the build downloads from PyPI on the workshop's network. The package is Apache-2.0.
- The kit README and HOWTO drop "builds the RabbitMQ MCP server's image"; HOWTO's local build covers the three images.
- Not now: a `jlink` runtime, because Spring, Hibernate and gRPC load modules by reflection and a missing one fails only at runtime.
- Checked by CI's build of the three images on the pull request, and by `WorkshopComposeTests`; no local image build in this step.

Part: The exercise READMEs
Rewrite `workshop/e01_tools`, `e02_correlation`, `e03_idempotency` and `e04_delivery-guarantees`, and `workshop/README.md` where it describes them. The explanations come from Oskar's blog: `articles/findings.md` › "Context for each exercise, from event-driven.io" lists, per exercise, the guides, the articles and the points to explain. Each README takes two to four of them, in plain words, and links the guide and the articles; the rest goes to the solution or stays out, so the README doesn't overwhelm.

Part: Exercise 2 becomes `observability`
Oskar: "it's not correlation, but observability". Rename the folder to `e02_observability`, the scenario to `observability` (`Scenarios.java`, the Compose and Gradle commands, the shopper), the test classes (`ObservabilityScenarioTests`, `McpTests.InObservability`) and every mention in the kit, README, HOWTO, spec and plan. The exercise keeps Ben's broken trace and the correlation and causation ids, and adds the other side of observability from the findings: which signal says that something is wrong (metrics, dashboards, alerts: known unknowns) and which says why (traces and their business attributes: unknown unknowns).

Part: The README shape
The shape follows the 4Cs of *Training From the Back of the Room*, with guided practice and the explanation after the attempt (`articles/teaching.md`; Oskar, 29 November 2026: "Yes, and enusre you stored the research and that next exercises are structured this way"). Each README has, in this order:
- From your own work: one question about the attendee's own systems that connects the exercise to what they know (for e03: "Has a message ever arrived twice in a system you work on? What happened, and how did you find out?").
- Why: the problem as a story in the shop (for e03: Chloe's authorization arrives twice; was she charged twice?), what it costs when it goes wrong, and the background the attendee needs to start: the general problem as the articles describe it (for e03: brokers deliver at least once, people click twice), the words from "Words we use", and the articles to read. Never the solution: not the mechanism the shop uses, not where it lives, no code lines. Attendees discover that from the outside in, and explain it (qa Q36: "Where the sample absorbs a fault, the exercise asks attendees to explain why nothing broke and which mechanism held"). Oskar, 29 November 2026: "You should give problem, goal and background, but not give solution, if you give solution, then what would be the value for users? They need to discover it outside in".
- What you'll learn: two or three bullets.
- Start: the scenario command and the named customers.
- Tasks: each one says what it is about (for example "what the shop does with a copy of something it has already handled"), never its answer, where to look, and the question. A hint, under a collapsible `<details>`, that says where to look, not what to find.
- The ticket.
- Ask the agent: the question only, then "compare its answer with what you found: which claims did it back with evidence, and which not?". The expected calls go to the solution.
- Wrap up: written for that exercise, for a group of 2 to 4 that also works alone. The group agrees, per case, on whether anything needs to change and what shows it, and answers one question about a system they work on. No sentence is copied across exercises; the kit README says once how groups compare answers and how someone alone checks theirs. No README says the trainer turns on a fault or runs a task: attendees do it themselves. Attendee docs don't use the words "absorbed" or "to fix"; they ask "does anything need to change?".
- A link to `SOLUTION.md`.

Part: Words we use
Add "Words we use" to `workshop/README.md`, and use those words in e01 to e04 (Oskar, 29 November 2026: "It'd be good if those exercises contain that stuff explained and users understanding it in a consistent way"). The terms and their articles are in `articles/findings.md` › "Exercise 6: `ordering`" and "Exercise 4".

34. The exercises use the same words, so attendees understand each idea one way. **[new]**
    34.1. GIVEN `workshop/README.md` WHEN an attendee reads "Words we use" THEN it defines, in a sentence or two each, with a shop example and a link to the article: causally related messages; queue order and processing order; grouping key; our facts and their rumours (internal and external events); summary event; revision and global position; absorbed and to fix.
    34.2. GIVEN any exercise README or `SOLUTION.md` WHEN it uses one of these ideas THEN it uses the same word and links its definition, instead of defining it again or naming it differently.

Part: Links to the articles and the code
Each "Why" links the articles for its background, from `articles/findings.md` › "Context for each exercise"; it links no code. Each `SOLUTION.md` links, per task, the article that explains the answer and the code that does it, with file and line (Oskar: "give also links to code", "And articles (especially in solutions)").

Part: The solutions
Each `SOLUTION.md` answers per task: what happens, why it works (with the file and the method), what breaks without it (for e03: with a random order id, a duplicate checkout ships and bills twice), and the trade-off. Then the ticket's answer with the evidence, then the agent part: what each server can show, and the facts to check the answer against. No made-up wrong answers: step 7a adds the wrong answers agents actually gave.

Part: The review
One review that Claude starts, with three reviewers in fresh context: Step and Standards as in every step, and Articles. Articles reviews how the exercises teach, judged against Oskar's articles and `articles/teaching.md`. Oskar, 29 November 2026: "I meant by review to inspire narrative where it fits and link the articles so it has enough context, but no monkey patching ensuring it fits scenario, no strawman, no bs copying, proper teaching rules you wrote in research". It reads `articles/teaching.md`, `articles/findings.md`, the articles it lists (in `~/repos/event-driven.io/content`), `workshop/README.md`, and every README and `SOLUTION.md` of e01 to e07, e10 and the incidents, and reports: a place where an article's idea, example or story would carry the exercise's narrative and fits its scenario, but is missing; an article idea or quote bolted on that doesn't fit the scenario or doesn't serve the point (copying for its own sake), or a strawman; a README that lacks the background an attendee needs, or doesn't link the article that gives it; a break of `teaching.md`'s rules: the parts out of order, an answer given before the solution (in a Why, a task, a hint or a Words entry), a hint that says what to find instead of where to look, an explanation before the attempt; a concept explained differently from the article, a claim from an article without its link, or a quote not word for word. Each reviewer reports only findings with a real consequence, at most 10, worst first, no wording or style. One fix round; Claude checks the fixes itself, with no second review.

Context
Part: Fix 5
- `ecommerce/orders/OrderSaga.java`, `onOrderPlaced`: sends `AuthorizePayment` and `ReserveStock` at once, so `StockReserved` can arrive after the customer canceled.
- `ecommerce/orders/OrderSaga.java`, `onOrderCanceled`: sends `ReleaseStock` only when `OrderCanceled` says `ShipmentStatus.Reserved`.
- `ecommerce/orders/OrderDecider.java`, `recordStockReservation`: decides no events unless the order is `Opened` with its shipment pending, so a late reservation for a canceled order is ignored and the stock stays held; shipments have no expiry.
- `ecommerce/shipments/ShipmentDecider.java`, `releaseStock`: releases only held stock; it stays as it is.
- A draft from 29 November 2026 is in the working tree, written before the plan was agreed: `OrderEvent.OrderStockReleaseRequested`, its case in `Order.evolve`, the rule in `recordStockReservation`, `OrderSaga.onOrderStockReleaseRequested` with its `@AsyncPublisher`, the `order-saga` type list in `OrdersConfig`, three `OrderTests`, one `OrderSagaTests`, the `OrderContractTests` example and its approved snapshot, and a `PurchaseTests` test `aReservationSentAgainAfterTheOrderWasCanceledReleasesTheStock`. The unit tests pass. The purchase test is broken: on the in-memory bus the failing `ReserveStock` is retried for longer than the 30 s publishing limit, which also failed every later test in that context and ran the test JVM out of heap; on Kafka the expected messages don't match. Its steps are also not a named scenario. Take the draft as a start, not as done: run the new tests red against the old decider first, and replace the purchase test as below.

Similar code
Part: Fix 5
- Step 3's Fix 4: `OrderPaymentReleaseRequested`, `OrderTests.anAuthorizationForACanceledOrdersPaymentAsksToReleaseIt`, `OrderSagaTests.aPaymentTheCanceledOrderAsksToReleaseIsCanceled`, `PurchaseTests.cancelingBeforeTheAuthorizationAndThenPayingCancelsThePayment`.

Acceptance criteria
- No test waits longer than 100 ms: the bus faults `Delay` and `SlowHandling` wait on the app's clock, which tests move with `time.passes(...)`; timeouts that only bound a wait (`atMost`, `whenCaughtUp(timeout)`) are fine.
- Scenario tests run in one app per bus, switching the scenario at runtime, grouped as `@Nested` classes per exercise; no `@DirtiesContext` on them.
- Alert tests evaluate the shipped rule with Grafana's `POST /api/v1/eval`; one test waits for Grafana itself to fire a rule.
- Test setup reads as named purchase states (`Purchase.of(...).waitingForThePayment()`) or one `scenario(previous, nextStep)` per line; no nested `scenario(scenario(...))` or inline `new TestStep[] {...}`.
- While the `ordering` scenario runs, a rolled-back append each minute leaves gaps in `global_position`.
Part: Fix 5
11b. A customer who cancels before the stock is reserved never leaves products held.
    11b.1. GIVEN an order canceled while its stock reservation was still pending WHEN `StockReserved` arrives THEN the order records `OrderStockReleaseRequested` once, the saga sends `ReleaseStock`, and the shipment ends with `StockReleased`.
    11b.2. GIVEN the same WHEN `StockReserved` arrives again THEN nothing is appended.
    11b.3. GIVEN an order canceled while its stock was reserved WHEN a `StockReserved` arrives again THEN nothing is appended, because `OrderCanceled` already led to `ReleaseStock`.

Tests
Part: Fix 5
- 11b.1: OrderTests.aStockReservationForACanceledOrderAsksToReleaseIt; OrderSagaTests.stockTheCanceledOrderAsksToReleaseIsReleased; PurchaseTests with a named scenario `orderCanceledWhileTheStockIsPending` in `describeThePurchase`, on every setup (in memory, Kafka, RabbitMQ). It makes the reservation late the way the shop can: check first whether the in-memory bus dead-letters; if it does, the scenario switches the warehouse's stock check off for the shipment, checks out, cancels, switches it back on and sends the dead-lettered `ReserveStock` again (`publish`), as an attendee would from Springwolf; if it doesn't, the scenario uses a bus `Delay` on `StockReserved` instead. Asserts `ReleaseStock` published, `OrderStockReleaseRequested` and `StockReleased` appended once.
- 11b.2: OrderTests.aStockReservationRecordedAgainAfterTheReleaseEmitsNothing.
- 11b.3: OrderTests.aStockReservationForAnOrderCanceledWhileReservedEmitsNothing.
Also: the new event in `eventcatalog` (regenerated specs, the purchase flow page), the README's compensation section and its Java blocks if they copy the changed code, and `OrderContractTests.StoredEvent.examples`.

Acceptance
Part: The exercises
- An attendee who reads only the README knows the problem, the goal and the background, and what each task is about, before they open a tool.
- No README, hint or "Words we use" entry gives a task's answer: not the mechanism, not where it lives, no code lines. The solution has them.
- Every README starts with "From your own work" and ends with "Wrap up" before the solution link; `WorkshopDocsTests` checks the order of the sections.
- Every README links its `SOLUTION.md`; no README lists the tool calls the agent should make.
- The Articles reviewer found no missing or bolted-on narrative, no missing background or link, no break of `teaching.md`'s rules and no concept explained differently from the article, or each finding was fixed.
- `WorkshopDocsTests` still pass, updated to the new sections; the McpTests are unchanged unless a question changed.
- `workshop/README.md` has "Words we use" (34.1), and e01 to e04 use and link those words (34.2); `WorkshopDocsTests` checks both.
- Every README's "Why" links its background articles, and every `SOLUTION.md` task links its article and its code.

Rules
- Follow the root `AGENTS.md` and the repository's writing rules: plain words, one paragraph per line, no links to `AGENTS.md` from the kit.
- Keep every decision in `spec.md` and `qa.md`: the exercise names, the named customers, absorbed versus to fix, everything public.
- Part: Fix 5 goes to one implementer, in parallel with Claude writing the exercises in the main session (no subagents for the writing). The implementer owns `src/main/java/io/eventdriven/ecommerce/orders`, its tests, `PurchaseTests`, `eventcatalog/` and the sample README's compensation section; Claude owns `workshop/` and the sample's `AGENTS.md`. The rename of e02, which touches `Scenarios.java`, the shopper, Compose and the tests, waits until the implementer is done, so only one of them runs Gradle.
- Then one `./gradlew build eventCatalogTest`, the review, the fix round, a build again if code changed, and one commit for the whole step.


```

### Part B: exercises 5, 6, 7, 9 and 10, and the check of steps 1 to 7

```text
Use the `implement-step` skill.

What to build
Part: The shape of every exercise
Each README and `SOLUTION.md` follows the shape of Part A (from your own work, why with the problem, the goal and the background and never the solution, what you'll learn, start, tasks that say what they are about with hints that say where to look, the ticket, the agent's question only, wrap up, a link to the solution; `articles/teaching.md`), and the acceptance lines of Part A's exercises apply to each of them; uses the words of "Words we use" (34), and links the articles and the code as step 6b does. Each exercise is checked by the Articles reviewer as in Part A. Each criterion's "by hand" part goes into the README's tasks; its agent part into "Ask the agent" (the question) and `SOLUTION.md` (what each server can show, and the facts to check the answer against).

Part: Exercise 5 `concurrency-and-consistency`
The exercise folder `e05_concurrency-and-consistency` with README and `SOLUTION.md`, and the scenario tests on Kafka for its criteria. The scenario `concurrency-and-consistency` keeps only the slow view; Gaby and Hugo move to `ordering`.

Part: Exercise 6 `ordering`
The exercise folder `e06_ordering` with README and `SOLUTION.md`, the scenario `ordering`, and the scenario tests for its criteria: on Kafka, and on RabbitMQ for 23e and 23f, which differ by broker.
- The scenario: Gaby and Hugo from `concurrency-and-consistency`; Ivy with the new play `CancelsRightAfterCheckout` and her `StockReserved` delayed 20 seconds; Igor with the new play `BuysPaysAndGetsThePackageSentAndDeliveredAtOnce` (the warehouse keeper clicks **Send**, then **Deliver** at once), buying again every two minutes, and his `ConfirmPackageSent` handled slowly.
- A bus fault that slows the handling of a matching message on the consumer side, holding the queue behind it as a slow handler does: `MessageFaults.SlowHandling(match, by)`, applied where `FaultyMessageBus` subscribes handlers. The existing `Delay` delays the publish and holds nothing; this one is for 23f.
- The switch "Two consumers per queue" on the Developer tools page, off at start. RabbitMQ: two concurrent consumers and a prefetch of one on every queue's listener container; Kafka: concurrency two on the queue containers. Turning it off goes back to one consumer. It changes no customer's messages, so it is a switch on the bus, not a `MessageFaults` fault.
- Spikes, before writing 23d.2 and 23e.1 into the README: does an append conflict use up a `global_message_position` value in PostgreSQL (if not, show the gap of 18.1's failed transaction)? Do Tempo's consumer spans show two consumers overlapping clearly enough to see by hand (if not, name the attribute or panel that does)? Record both in `progress.md` and `qa.md`.

Part: Exercise 7 `compensation-and-deadlines`
The exercise folder `e07_compensation-and-deadlines` with README and `SOLUTION.md`, and the scenario tests on Kafka for its criteria.

Part: Exercise 9 `incidents`
One folder per incident (`incident-01` to `incident-06`) with a README holding only the ticket and a `SOLUTION.md`, and the scenario tests on Kafka for each.

Part: Exercise 10 `tests`
The exercise folder `e10_tests` with README and `SOLUTION.md`, and a test step that removes `traceparent`, so attendees see `expectCorrelatedTrace` fail while `expectCausation` passes.

Part: The check of steps 1 to 7 against the spec and the Q&A
Oskar asked for this after step 6: "After you finish 7, check again what you did for consistency and the spirit with what we had in spec and qa". Claude does it in the main session, after the exercises are written and before the step's review. Go through what steps 1 to 7 built: the exercises' READMEs and solutions, the agent instructions, the Compose profiles, the scenarios and the tests. Check each one against `spec.md` and the decisions in `qa.md`, by the letter and by the intent: an attendee diagnoses the running shop with the tools, the exercises teach the trade-off the spec names, and nothing teaches a workaround as the fix.
- List each mismatch: what the spec or the Q&A says (quoted), what the code or the docs do (file and line), and the fix.
- Fix the mechanical ones and the ones a spec or Q&A rule already settles.
- Bring the rest to Oskar, each one explained in full, before step 8 starts.
- Record the result in `qa.md` and `progress.md`.

Context
Part: Exercise 5 `concurrency-and-consistency`
- The `concurrency-and-consistency` scenario and the slow-view switch (step 5), the shopper (step 5), the MCP servers (step 6).
- `ShoppingCartPages` conflict message; `ApiExceptionHandler` `412`; `OrdersController` long polling with `ConditionalRead`.

Part: Exercise 6 `ordering`
- `articles/findings.md` › "Exercise 6: `ordering`": the articles, the points each task explains, and the code with file and line.
- The `concurrency-and-consistency` scenario's Gaby and Hugo, `Delay`, `FaultyMessageBus`, `Scenarios.java`, `Scenario.Plays`, the shopper's `WarehouseKeeper` (step 5); Fix 4 (step 3) and Fix 5 (Part A); the MCP servers (step 6).
- `core/messaging/kafka/KafkaMessageBus.java`, `container` and `addContainer`; `core/messaging/rabbitmq/RabbitMQMessageBus.java`, the `SimpleMessageListenerContainer` and `retryOf`.
- `ecommerce/shipments/sandbox/SandboxWarehouse.java`, `send` and `deliver`; `ecommerce/shipments/ShipmentDecider.java`, `deliver`.
- `core/eventstore/postgresql/PostgreSQLEventStore.java` (`global_message_position`), `PostgreSQLSubscription.java` (commit order).

Part: Exercise 7 `compensation-and-deadlines`
- The `compensation-and-deadlines` scenario (step 5), the short deadlines (step 4), the sandboxes (step 4), the shopper (step 5), the MCP servers (step 6).
- `OrderDecider.progress`, `OrderSaga.onOrderCanceled`, `PaymentDecider.expireAuthorization`, `UnpaidOrdersWorker`; alerts **Capture failed** and **Money lost**.

Part: Exercise 9 `incidents`
- The incident scenarios (step 5), the faults of exercises 2 to 7, Fix 1 (step 1) for incident-06.

Part: Exercise 10 `tests`
- `src/test/java/io/eventdriven/testing/api/ApiE2ESpecification.java` (`expectCorrelatedTrace`, `expectCausation`), `PurchaseTests`, `ShopTelemetryInBrowserTests`, `./gradlew e2eTest`; the bus fault of step 5.

Similar code
Part: Exercise 5 `concurrency-and-consistency`
- `e01_tools`; `ShoppingCartsApiTests`, `OrdersApiTests` for `ETag`, `If-Match`, `If-None-Match`.

Part: Exercise 6 `ordering`
- `e03_idempotency` and `e04_delivery-guarantees` after Part A; `DeliveryGuaranteesScenarioTests` for switching a fault live; the per-bus `*MessageFaultsTests`; `PurchaseOnKafkaTests` and `PurchaseOnRabbitMQTests` for a test on both brokers.

Part: Exercise 7 `compensation-and-deadlines`
- `e01_tools`; `PurchaseTests.productsOutOfStockWaitForThePaymentThenCancelTheOrderAndTheHoldWithoutCharging`, `aFailedCaptureAfterThePackageWasSentWaitsForTheCustomerToPayAgain`, `anOrderStillUnpaidAfterShippingWhenThePaymentIsDueIsClosedUnpaid`.

Part: Exercise 9 `incidents`
- The exercise folders of step 6, Part A and the exercises above.

Part: Exercise 10 `tests`
- `ApiE2ESpecificationTests`.

Acceptance criteria
Part: Exercise 5 `concurrency-and-consistency`
22. Two tabs on one cart, so attendees learn optimistic concurrency.
    22.1. GIVEN a cart with two products, open in two tabs WHEN the attendee removes a product in tab 1, then clicks **Check out** in tab 2 THEN the shop shows "Your cart has changed. Check it and try again.", and the conflict shows on **Append conflicts**.
    22.2. GIVEN the cart in Swagger WHEN the attendee sends a command with an old version in `If-Match` THEN it answers `412 Precondition Failed`, and the `ETag` shows the current version.
    22.3. Absorbed: the expected version stops the stale command, and a person's command isn't retried, so the person decides.
24. A slow view, so attendees learn long polling and conditional reads.
    24.1. GIVEN the attendee turned on, on the Developer tools page, the fault that slows the database write of the store subscription `order-statuses` by 10 seconds for their own customer id **[new]** WHEN the attendee checks out, and calls `GET /customers/{customerId}/orders/{orderId}` for that order in Swagger once it is placed THEN it answers `503` with `Retry-After` while the view is more than a second behind, then the order with an `ETag`, then `304 Not Modified` with that `ETag` in `If-None-Match`, AND the shop page says "Your order is being placed" and updates itself.
    24.2. GIVEN the same WHEN the attendee looks at **Subscription lag** THEN the other subscriptions are slowed too, because the PostgreSQL store polls all subscriptions on one thread.
    24.3. Absorbed: long polling on the server, with a deadline. The attendee explains why not blind retries on the client.

Part: Exercise 6 `ordering`
In this scenario Gaby, Hugo and Ivy come at their moments, and Igor buys again every two minutes, so his case shows with the switch "Two consumers per queue" off and then on. The trainer turns the switch on after Gaby's, Hugo's and Ivy's cases (23e, 23f). Each criterion names what a person finds by hand and where, and what the agent finds, with which server and call; the attendee checks each of the agent's claims against their own evidence.

Where it lives in the code, for the solution only (the README gives the problem, the goal and the background, never this):
- The order asks for payment and stock at once: [OrderSaga.java `onOrderPlaced`](../../src/main/java/io/eventdriven/ecommerce/orders/OrderSaga.java#L64). It records each answer as its own event and confirms once both are in: [OrderDecider.java `recordPaymentAuthorization`, `recordStockReservation`, `progress`](../../src/main/java/io/eventdriven/ecommerce/orders/OrderDecider.java#L47).
- Late answers after a cancel: [OrderDecider.java:53-57](../../src/main/java/io/eventdriven/ecommerce/orders/OrderDecider.java#L53-L57) and [OrderSaga.java `onOrderPaymentReleaseRequested`](../../src/main/java/io/eventdriven/ecommerce/orders/OrderSaga.java#L239); the stock the same way after Fix 5.
- The cart's summary event: [ShoppingCartExternalEvent.java](../../src/main/java/io/eventdriven/ecommerce/shoppingcarts/external/ShoppingCartExternalEvent.java#L13) and its forwarder's revision check, [ShoppingCartExternalEventForwarder.java:56-62](../../src/main/java/io/eventdriven/ecommerce/shoppingcarts/external/ShoppingCartExternalEventForwarder.java#L56-L62).
- Positions: `global_position` from a sequence, [PostgreSQLEventStore.java:69](../../src/main/java/io/eventdriven/core/eventstore/postgresql/PostgreSQLEventStore.java#L69); subscriptions in commit order, [PostgreSQLSubscription.java:32-34](../../src/main/java/io/eventdriven/core/eventstore/postgresql/PostgreSQLSubscription.java#L32-L34); the version as `ETag`, [CommandHandler.java:96](../../src/main/java/io/eventdriven/core/commands/CommandHandler.java#L96).
- Keys, partitions and consumers: [KafkaMessageBus.java:96, :233, :414, :444-460, :518-528](../../src/main/java/io/eventdriven/core/messaging/kafka/KafkaMessageBus.java#L96); [RabbitMQMessageBus.java:390, :410, :422-430](../../src/main/java/io/eventdriven/core/messaging/rabbitmq/RabbitMQMessageBus.java#L410).
- The warehouse's sent and delivered: [SandboxWarehouse.java:139-156](../../src/main/java/io/eventdriven/ecommerce/shipments/sandbox/SandboxWarehouse.java#L139-L156), [ShipmentsConfig.java:52-54, :104-106](../../src/main/java/io/eventdriven/ecommerce/shipments/ShipmentsConfig.java#L52-L54), [ShipmentDecider.java `deliver`](../../src/main/java/io/eventdriven/ecommerce/shipments/ShipmentDecider.java#L58).

23. Answers arrive in the reverse order, so attendees learn that order holds within one queue, never between queues.
    23.1. GIVEN `WORKSHOP_SCENARIO=ordering`, where the bus delays `StockReserved` for customer `Gaby` by 20 seconds without holding other customers' messages **[new]** WHEN the shopper buys and pays as `Gaby` THEN the payment authorization arrives first, and Gaby's order is confirmed once the stock reservation is in.
    23.2. GIVEN the same WHEN the attendee diagnoses it by hand THEN they find in Tempo the `handle PaymentAuthorized` span on `orders-payments-responses` about 20 seconds before `handle StockReserved` on `orders-shipments-responses`, AND in the PostgreSQL UI Gaby's order stream with `OrderPaymentAuthorized` before `OrderStockReserved` by `stream_position`, and `OrderConfirmed` after both.
    23.3. Absorbed: the order turns the other modules' answers into its own events in the order it observed them, and confirms once both are in, whichever came first. The attendee explains why sorting the answers by their timestamps wouldn't help: clocks of different services drift, and a timestamp can't say what is still missing. Context: [the department store and "rumours at best"](https://event-driven.io/en/dealing_with_race_conditions_in_eda_using_read_models/), [Handling Events Coming in an Unknown Order](https://event-driven.io/en/strict_ordering_in_event_handling/).
    23.4. GIVEN the agent WHEN the attendee asks in which order Gaby's answers came and why her order was still confirmed THEN it reads Gaby's order stream by `stream_position` with Postgres MCP Pro (`execute_sql` on `messages`), and the two consumer spans and their queues with Grafana MCP (`search_tempo_traces`).
23a. A cancel races the payment authorization, so attendees learn how the sample handles a race between a person and the outside world.
    23a.1. GIVEN the same scenario, where the shopper clicks **Cancel order** for customer `Hugo` and then pays on his still-open checkout page **[new]** WHEN both happen THEN Hugo's order is canceled, the late authorization leads to `CancelPayment`, his payment ends canceled, and **Money lost** doesn't fire.
    23a.2. GIVEN the same WHEN the attendee diagnoses it by hand THEN they find in the order stream `OrderCanceled` with `paymentStatus` `NotAuthorized`, then `OrderPaymentReleaseRequested`, in Tempo the `handle RecordOrderPaymentAuthorization` span followed by `CancelPayment`, AND in the payment stream the authorization followed by the cancel, AND on the sandbox payment page Hugo's calls `authorize` then `cancel`.
    23a.3. GIVEN the agent WHEN the attendee asks whether Hugo still has money held THEN it reads the payment stream's last event with Postgres MCP Pro, and the **Money lost** rule's state with Grafana MCP (`alerting_rules_read`).
    23a.4. Absorbed: the order decides what to release, also for an answer that arrives after it was canceled. Context: "you have clear business rules for conflicts" and "rollback costs are high" in [Dealing with Race Conditions](https://event-driven.io/en/dealing_with_race_conditions_in_eda_using_read_models/).
23b. Stock that arrives after the cancel, so attendees learn that every late answer needs a rule. **[new]**
    23b.1. GIVEN `WORKSHOP_SCENARIO=ordering`, where the bus delays `StockReserved` for customer `Ivy` by 20 seconds and the shopper cancels her order right after checkout WHEN the reservation arrives THEN Ivy's order stream has `OrderCanceled` with `shipmentStatus` `NotReserved`, then `OrderStockReleaseRequested`, AND her shipment stream has `StockReserved`, then `StockReleased`.
    23b.2. GIVEN the same WHEN the attendee diagnoses it by hand THEN they find in Tempo the `handle RecordOrderStockReservation` span followed by `ReleaseStock`, AND in the PostgreSQL UI the order and shipment streams of 23b.1, AND they compare it with Hugo's case: the same rule for the money and for the stock.
    23b.3. Absorbed (after Fix 5): a late answer about something the order no longer wants is released, not ignored. The attendee explains what ignoring it cost before Fix 5: products held for an order nobody will pay.
    23b.4. GIVEN the agent WHEN the attendee asks whether Ivy's products are still held THEN it reads her shipment stream's last event with Postgres MCP Pro, and the `ReleaseStock` span with Grafana MCP.
23c. The cart publishes a summary event, so attendees learn why the orders module never sees the cart out of order. **[new]**
    23c.1. GIVEN a cart where the attendee added two products and removed one WHEN they check out THEN the PostgreSQL UI shows in the cart's stream `ProductItemAddedToShoppingCart` twice, `ProductItemRemovedFromShoppingCart` and `ShoppingCartCheckedOut`, AND Kafbat UI shows on `shopping_carts-external` one `ShoppingCartCheckedOut` with the final products and the total; on RabbitMQ, the one `handle ShoppingCartCheckedOut` span on `orders-shopping_carts-external`.
    23c.2. Absorbed: other modules get one summary event per cart, so the order of the cart's internal events can't reach them. The attendee explains what would break if the cart published each add and remove: a remove could arrive before its add, and the orders module couldn't tell a missing add from a wrong remove. Context: Ben's question and "then don't bend it this way" in [Handling Events Coming in an Unknown Order](https://event-driven.io/en/strict_ordering_in_event_handling/), [Internal and external events](https://event-driven.io/en/internal_external_events/).
    23c.3. GIVEN the agent WHEN the attendee asks which cart events the orders module received THEN it compares the cart's stream in `messages` (Postgres MCP Pro) with the record on `shopping_carts-external` (Kafbat MCP, `getTopicMessagesV2`); on RabbitMQ it uses the consumer span, because consumed messages aren't kept.
23d. Revision against global position, so attendees learn which number shows that an event is missing. **[new]**
    23d.1. GIVEN the attendee's order from 23c WHEN they read its stream in the PostgreSQL UI THEN `stream_position` goes 1, 2, 3 without gaps, while `global_position` skips the events of other streams, AND `processor_checkpoints` stores both `last_processed_transaction_id` and `last_processed_position` for each subscription.
    23d.2. GIVEN the two tabs of 22.1 left an append conflict WHEN the attendee reads `global_position` around it THEN they find a number that belongs to no stream, because the sequence isn't given back on a rollback. (Step 7 confirms with a spike that a conflict uses up a sequence value; if it doesn't, this criterion shows the gap from a failed transaction of 18.1 instead.)
    23d.3. Absorbed: the stream version is a gapless revision of one stream, and the `ETag` of 22.2 is that revision; `global_position` orders events across streams, has gaps and can commit out of order, so subscriptions read in `(transaction_id, global_position)` order. The attendee explains why only the revision can tell that an event is missing. Context: the logical clock in [Handling Events Coming in an Unknown Order](https://event-driven.io/en/strict_ordering_in_event_handling/), [Let's talk about positions in event stores](https://event-driven.io/en/lets_talk_about_positions_in_event_stores/), [How Postgres sequences issues can impact your messaging guarantees](https://event-driven.io/en/ordering_in_postgres_outbox/).
    23d.4. GIVEN the agent WHEN the attendee asks whether any of their order's events is missing THEN it reads the stream's `stream_position` values with Postgres MCP Pro and answers from them, not from gaps in `global_position`; the solution names the wrong answer to watch for: "the global position has gaps, so events were lost".
23e. Two consumers on one queue, so attendees learn queue order against processing order, and why the purchases don't break. **[new]**
    23e.1. GIVEN `WORKSHOP_SCENARIO=ordering` on RabbitMQ WHEN the trainer turns on "Two consumers per queue" on the Developer tools page **[new]** THEN the RabbitMQ management UI shows two consumers on each queue, Tempo shows consumer spans of one queue overlapping in time, AND every purchase still completes.
    23e.2. GIVEN the same on Kafka WHEN the switch is on THEN Kafbat UI shows two members in each consumer group, each with its own partitions, AND the messages of one key stay on one partition, in order.
    23e.3. Absorbed: the shop's own commands wait for the answer before them, and the cart sends one summary event, so two consumers reorder only messages of different orders, which aren't causally related. The attendee explains why that is safe, and how the sample handles a failed message without putting it back in the queue: Kafka seeks back to the record and then dead-letters it; RabbitMQ retries it in the listener and then rejects it to the `-dlq`. They explain what requeuing would do instead. Context: [Requeuing Roulette](https://event-driven.io/en/requeuing_roulette_in_messaging/), [Ordering, Grouping and Consistency in Messaging systems](https://event-driven.io/en/ordering-grouping-and-consistency/).
    23e.4. GIVEN the agent WHEN the attendee asks whether the switch broke the order of any purchase THEN it reads the queues' consumers with the RabbitMQ server (`rabbitmq_broker_get_queue_info`) or the consumer group members with Kafbat MCP (`getConsumerGroupsPage`), and each order stream by `stream_position` with Postgres MCP Pro.
23f. The warehouse's sent and delivered, so attendees learn that related messages need their order, and what keeping it costs. **[new]**
    23f.1. GIVEN `WORKSHOP_SCENARIO=ordering`, where handling Igor's `ConfirmPackageSent` on the bus takes 30 seconds **[new]**, and the switch is off WHEN the shopper buys and pays as `Igor` and the warehouse sends and then delivers his package at once **[new]** THEN Igor's shipment ends `Delivered`, about 30 seconds late, AND the other messages on `shipments-internal` waited behind his: the queue's depth on RabbitMQ, or the consumer lag of `shipments-internal` in Kafbat UI, rises for that time.
    23f.2. GIVEN the switch on, on RabbitMQ WHEN Igor buys again THEN Tempo shows `handle DeliverPackage` before `handle ConfirmPackageSent`, with `eventdriven.stream.version.before` equal to `eventdriven.stream.version.after` on the delivery, AND the sandbox warehouse page says Igor's package is delivered while his shipment stream ends with `PackageWasSent`, AND nothing in Loki or the alerts says anything went wrong, AND the other shipments no longer wait.
    23f.3. GIVEN the switch on, on Kafka WHEN Igor buys again THEN his shipment ends `Delivered`, because his messages share a key and so one partition and one consumer, and only that partition waits.
    23f.4. To fix: the attendee picks a fix and names its cost: one consumer per queue, or grouping by shipment id (on RabbitMQ a consistent-hash exchange; on Kafka the key does it), which buys order with throughput; the shipment recording a delivery that arrives before the send, which treats the warehouse's messages as rumours and keeps what they say (the phantom record), at the cost of more states; or a gapless revision on the warehouse's messages, so the shop sees the gap and waits, which the sender has to provide. The shipped code stays as it is, because the switch is off by default; `SOLUTION.md` shows the options. Context: the [Events Ordering guide](https://event-driven.io/en/guides/events-ordering/) opens with this case ("a shipment can be reported as delivered before your system has heard that it was sent"); [Requeuing Roulette](https://event-driven.io/en/requeuing_roulette_in_messaging/) (queue order and processing order, causally related messages); [Ordering, Grouping and Consistency](https://event-driven.io/en/ordering-grouping-and-consistency/) ("a slow task in one group delays all subsequent tasks in that group"); [The Order of Things](https://event-driven.io/en/the-order-of-things-why-you-cant/).
    23f.5. GIVEN the agent WHEN the attendee asks why Igor's package never shows as delivered THEN it finds the two consumer spans, their order and the equal versions with Grafana MCP, and Igor's shipment stream's last event with Postgres MCP Pro, AND compares it with the warehouse's side; the solution names the wrong answer to watch for: "no errors, so the delivery went through".

Part: Exercise 7 `compensation-and-deadlines`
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

Part: Exercise 9 `incidents`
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

Part: Exercise 10 `tests`
31. Tests check the trace, so attendees learn to test observability.
    31.1. GIVEN a JDK, Docker and the Compose Grafana running WHEN the attendee runs `PurchaseTests.theProvidersConfirmationConfirmsTheOrderAndRequestsFulfillmentInThePayNowTrace` on Kafka THEN it passes, and its trace shows in Grafana next to `expectTrace` and `expectCorrelatedTrace`.
    31.2. GIVEN a test step that removes `traceparent` as in 15.1 **[new]** WHEN the attendee runs the scenario with `expectCorrelatedTrace` and `expectCausation` THEN `expectCorrelatedTrace` fails and `expectCausation` passes, and the attendee explains why both checks exist.
    31.3. GIVEN a JDK, Docker and Chromium WHEN the attendee runs `ShopTelemetryInBrowserTests` with `./gradlew e2eTest` THEN the test shops in Chromium and finds the purchase in Grafana as one trace, metrics and logs.
    31.4. Attendees without a JDK watch the trainer run 31.1 to 31.3.

Tests
Part: Exercise 5 `concurrency-and-consistency`
- 22.1: ConcurrencyScenarioTests.twoTabsShowTheChangedCartMessageAndAnAppendConflict.
- 22.2: ConcurrencyScenarioTests.anOldIfMatchAnswers412WithTheCurrentETag.
- 24.1, 24.2: ConcurrencyScenarioTests.aSlowViewAnswers503ThenTheOrderThen304.
- extra: another customer's order view isn't slowed by the attendee's slow-view fault, apart from the shared polling thread.

Part: Exercise 6 `ordering`
- 23.1, 23.2: OrderingScenarioTests.gabysOrderIsConfirmedAfterBothAnswersInReverseOrder.
- 23a.1, 23a.2: OrderingScenarioTests.hugosCancelThenPayEndsWithTheHoldReleased - asserts `CancelPayment`, the payment canceled, Money lost not firing.
- 23b.1, 23b.2: OrderingScenarioTests.ivysLateReservationIsReleased.
- 23c.1: OrderingScenarioTests.theCartSendsOneSummaryEventForItsChanges.
- 23d.1, 23d.2: OrderingScenarioTests.theStreamPositionHasNoGapsWhereTheGlobalPositionHas.
- 23e.1: OrderingOnRabbitMQScenarioTests.twoConsumersPerQueueStillCompleteEveryPurchase; 23e.2: OrderingScenarioTests.twoConsumersKeepAKeyOnOnePartition.
- 23f.1: OrderingScenarioTests.igorsDeliveryWaitsBehindTheSlowSendWithOneConsumer (and on RabbitMQ); 23f.2: OrderingOnRabbitMQScenarioTests.igorsDeliveryIsLostWithTwoConsumers - asserts the shipment stream ends with `PackageWasSent`, the delivery's versions equal, no error logged; 23f.3: OrderingScenarioTests.igorsDeliveryKeepsItsPartitionWithTwoConsumers.
- 23.4, 23a.3, 23b.4, 23c.3, 23d.4, 23e.4, 23f.5: McpTests.InOrdering for these criteria's calls.
- The fault and the switch: per-bus tests that `SlowHandling` holds only the queue it is on and only the matching message, and that the switch turns two consumers on and off.
- extra: other customers' purchases in the scenario keep their order and complete, with the switch off and on.

Part: Exercise 7 `compensation-and-deadlines`
- 25.1, 25.2: CompensationScenarioTests.outOfStockAndRejectedOrdersAreCanceledWithTheRightCompensations.
- 26.1, 26.2: CompensationScenarioTests.jansRefusedFirstCaptureSucceedsWhenHePaysAgain - Capture failed fires.
- 26.3: CompensationScenarioTests.josUnpaidOrderIsClosedAndMoneyLostFiresForIt.
- 27.1: CompensationScenarioTests.kimsUndecidedPackageEndsInTheExpiry.
- 28.1, 28.1b: CompensationScenarioTests.aRepeatedOrEarlyExpiryAppendsNothing.
- 25.4, 26.4, 27.2: McpTests for these criteria's calls.
- extra: other customers' captures succeed in the same scenario.

Part: Exercise 9 `incidents`
- 29.1: IncidentScenarioTests.eachIncidentShowsItsTicketsSymptom - one per incident, asserting the symptom of its source criterion for its customer.
- 29.2, 29.3: IncidentScenarioTests.leasRevenueIsCountedOnceAfterTheDatabaseErrors - revenue once, views right, each subscription's error in the log.
- 30.1, 30.2: McpTests.eachIncidentsEvidenceIsReachable - the calls each SOLUTION names return the evidence, with Grafana MCP only and with all servers.
- extra: no incident README names its exercise or fault.

Part: Exercise 10 `tests`
- 31.1: the named PurchaseTests test passes and exports its trace to the Compose Grafana when it runs.
- 31.2: TestsExerciseTests.withoutTraceparentTheTraceCheckFailsAndTheCausationCheckPasses - `assertThatThrownBy` on `expectCorrelatedTrace`, `expectCausation` passing.
- 31.3: `ShopTelemetryInBrowserTests`, unchanged.
- 31.4: the README's trainer note.
- extra: the test step affects only the test's own purchase.
```

---

## Step 7a. Agents on the published images

After Oskar merges step 7 and CI publishes the three images. Every exercise (e01 to e10, and the incidents) is checked by real agents, as attendees run them: `ECOMMERCE_IMAGE_TAG=<commit SHA> WORKSHOP_SCENARIO=<name> docker compose --profile workshop up`, nothing built locally.

```text
What to build
Part: Agents asked for real
With the workshop running per scenario (`WORKSHOP_SCENARIO=<name> docker compose --profile workshop up`, on the published images of step 7's commit), ask each "Ask the agent" question of every exercise with Claude Code and with Codex, in `samples/e-commerce`, with only the config the kit ships, as an attendee has it: `claude -p --setting-sources project` and `codex exec`. OpenCode isn't installed on this machine; say so in `progress.md` instead of skipping it silently. For each answer, record in `progress.md`: the tool calls it made, whether it found the evidence `SOLUTION.md` names, and what it got wrong or invented. Where an agent's answer contradicts a fact `SOLUTION.md` lists, add that answer to the solution's "Asking the agent" part as a real example, with the agent that gave it and why it is wrong. Add only answers an agent gave. Where it fails because the instructions miss something, fix `samples/e-commerce/AGENTS.md` without naming the faults or giving the answers. Where it fails because the question is unclear, fix the question. Run with no Gradle build going, and stop the workshop after.

Part: Attendees played by agents
Oskar, 29 November 2026: "Where's the review and tests of what we have with agents, and my articles ensured the description is clear and my work is referenced?" With the same scenario running, a Claude Code agent with the shipped config (`claude -p --setting-sources project` in `samples/e-commerce`) gets only `workshop/README.md` and the exercise's README, and does the exercise as an attendee: each task, with the tools it can reach (the MCP servers, the HTTP API with `curl`, the pages the README links). Per task it reports what it found and with which evidence, where the README gave the answer away instead of letting it discover it, where the README left it guessing, which concept it needed that the README doesn't explain, and which link is broken or points at the wrong line. Only then it reads `SOLUTION.md` and says where its answers differ and why. Record each run in `progress.md`, and fix the README where the run shows it unclear. The by-hand clicks in the browser stay for step 8's browser tests; this run checks that the text explains enough.

Acceptance
- Every "Ask the agent" question was asked of Claude Code and Codex with the shipped config, and every exercise was done by an agent playing the attendee; `progress.md` records each run and what was fixed after it.
- What the runs show is fixed in the READMEs, the questions or `AGENTS.md`, never by giving the answer in the README.
- Every wrong answer a solution lists was given by a named agent in these runs.

Rules
- No Gradle build while the workshop runs; stop the workshop and remove its volumes after.
- One review with three reviewers (Step, Standards, Articles); one fix round; `./gradlew build eventCatalogTest` if code changed; one commit.

Blocked by: step 7, merged, with its images published.
```

---

## Step 8. Every scenario and way of finding it automated

```text
Use the `implement-step` skill.

What to build
The tests that keep every exercise working: each scenario and incident on Kafka and RabbitMQ, including the alerts read from Grafana's alerting API; each exercise's browser walk with screenshots; each "Ask the agent" call through MCP; and the setup smoke test for both ways in. Then fine-tune the scenarios (moments, rates, delays) from what these tests show.

Context
- Scenario tests of steps 6 and 7 on Kafka; `PurchaseOnKafkaTests`, `PurchaseOnRabbitMQTests` for the two-broker pattern; `BrowserE2ESpecification`, `ShopInBrowserTests`; `e2eTest` in `build.gradle`; WorkshopComposeTests (step 3), WorkshopGradleTests (step 3), McpTests (step 6).

Similar code
- The same.

Blocked by
Step 7a.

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
