# Double-check of acceptance-criteria.md and outline.md against the sample

Checked on 28 November 2026 by a fresh-context subagent, read-only, against the code, configuration, README, HOWTO, dashboards, alerts, EventCatalog and the Compose file. The subagent couldn't write files, so Claude in the main session copied its report here. Paths are relative to `samples/e-commerce`; `core/…` and `ecommerce/…` are under `src/main/java/io/eventdriven/`.

Tally: about 120 claims confirmed, 13 wrong, 3 not found, 14 speculative, 24 planned (`[new]`, consistent with the code).

## Wrong

1. **AC 1.2, "the cancel endpoint answers 202" from the docs only.** The code answers 202 (`ecommerce/orders/OrdersController.java:65-71`), but `eventcatalog/specs/openapi-orders.json` lists only `200` for cancel, retry-payment and checkout-session. No catalog page mentions 202; only `README.md:633`.
2. **AC 2.2, "Ben's purchase shows as two traces".** A purchase already forms two traces with no fault: Check out and Pay now (`README.md:898`). Dropping the trace context on `payments-responses` breaks it at `PaymentAuthorized` and again at `PaymentCaptured` (`PaymentExternalEventForwarder.java:59`, `:72`): at least four traces.
3. **AC 4.1, "the error … in the span".** No span records a store subscription failure. `MessageContext.handling` and `stepScope` never call `error()` (`core/messaging/MessageContext.java:94-101`, `:131-140`). The failure comes at the checkpoint write or commit (`core/subscriptions/SubscriptionCheckpoints.java:33-50`), after the `forward …` span ended successfully. No JDBC instrumentation in `build.gradle`. The error shows only in the log (`PostgreSQLSubscription.java:150`).
4. **AC 4.1, "PaymentSummaries rolled back with the checkpoint".** `PaymentSummaries` handles only `PaymentAuthorizationRequested` (`ecommerce/payments/external/PaymentSummaries.java:19`), never `PaymentAuthorized`.
5. **AC 4.2, "Subscription lag growing" during the outage.** The lag timer records only after an event is handled (`core/eventstore/EventStoreObservations.java:114-117`, called at `PostgreSQLSubscription.java:127`). A stuck forwarder records nothing and `_max` decays: no data, then one spike at catch-up.
6. **AC 4.4, "Views falling behind fires" while `order-statuses` is stuck.** The rule takes p95 over all subscriptions for 5 minutes (`observability/alerting/ecommerce.yaml:126-149`). The stuck one records nothing and the healthy ones keep p95 low. It may fire during catch-up after the fix (speculative).
7. **AC 5.1 and outline row 5, "412" with two browser tabs.** The shop page catches the conflict and redirects with "Your cart has changed. Check it and try again." (`ecommerce/shoppingcarts/ShoppingCartPages.java:105-116`). Only the web API answers 412 (`ApiExceptionHandler.java:18-20`).
8. **AC 5.2, Hugo's order "never in between".** If the cancel lands before the authorization, the order is canceled with `paymentStatus = NotAuthorized`, so the saga sends no `CancelPayment` (`OrderDecider.java:141-145`, `:198-202`; `README.md:312-316`). The later authorization is ignored (`OrderDecider.java:47-63`; `OrderTests.aHoldRecordedAfterTheOrderWasCanceledEmitsNothing`). The hold stays until it expires, then **Money lost** fires (`ecommerce.yaml:68-76`).
9. **AC 5.3, citation "README, 'If something goes wrong'".** No such section. The 503 is in "Reading what you just wrote" (`README.md:655`) and "When something looks wrong" (`README.md:900`).
10. **AC 6.1, "after the attendee pays".** Once the shipment failed, the order page offers no Pay now: `canStillBePaid` is false (`ecommerce/orders/getorderstatus/OrderStatus.java:135-138`); `HOWTO.md:163` says it "offers only Cancel order". Paying needs the checkout-session endpoint in Swagger. The decider logic is confirmed.
11. **AC 8.1, "the views … rolled back too".** `order-metrics` is its own subscription with only `OrderMetrics` (`OrdersConfig.java:152-163`); the views are separate subscriptions (`OrdersConfig.java:133-181`). They stayed right because the fault never touched them.
12. **AC 2.2, "stops before `handle PaymentAuthorized`" is ambiguous.** Two spans have that name. The store-side one (`PostgreSQLSubscription.java:119-120`) stays in the Pay now trace; only the bus one on `orders-payments-responses` (`KafkaMessageBus.java:348`) starts the new trace.
13. **AC 4.2, "the 10-second publish timeout" in the Kafka logs.** `max.block.ms` and `delivery.timeout.ms` are 2/5 of the timeout, so 4 s (`KafkaMessageBus.java:193-204`). The send fails after about 4 s, before the 10 s wait at `:569-581`.

## Not found

1. **AC 1.2 and outline row 1, the binding pattern `ecommerce.order.*` in the docs.** The AsyncAPI channel `orders-payments-responses` has empty `bindings` (`eventcatalog/specs/asyncapi-orders.json`); no catalog page mentions it. Only the code (`OrdersConfig.java:52`, `:90`) and `README.md:562`.
2. **AC 9.2 (and AC 2.2's "the tests that catch it"), a test setup that drops the trace context.** Nothing like it in `src/test`; the only broker fake is `FailingFirstSendKafkaTemplate`. AC 9.2 should be `[new]`.
3. **AC 6.3, "the worker's span".** `ScheduledAuthorizationExpiryWorker` is a plain `@Scheduled` method without its own observation, every minute. What can be found is `handle ExpirePaymentAuthorization`, which continues the payment's trace (`PaymentFacade.java:167`).

## Speculative

1. **AC 2.1, two correlation ids.** True in `message_metadata`. On spans a third appears: the sandbox page publishes `ConfirmPaymentAuthorization` with a new id (`MessageContext.java:59-70`), carried by the outer `handle ConfirmPaymentAuthorization` span (`KafkaMessageBus.java:346-348`). Only the nested continuing span takes Pay now's id (`CommandHandler.java:149-154`).
2. **AC 2.2, the ids still link the messages.** `correlationId` and `causationId` travel as baggage remote fields (`application.properties:53-57`), written by the tracing propagator. They survive only if the fault strips `traceparent` alone.
3. **AC 2.2 and 4.1, headers or duplicates in the RabbitMQ management UI.** Consumed messages are gone; only dead-letter queues keep them. Kafbat on Kafka is fine.
4. **AC 3.1, a hand-made `RecordOrderPaymentAuthorization` forges an authorization.** The Payment stays Pending and the later `CapturePayment` is ignored (`PaymentDecider.java:56-57`); the order gets stuck.
5. **AC 4.2, other things fail while every publish fails.** The saga subscription stops, paying on the sandbox page fails (it publishes inside the request, `SandboxPaymentGateway.java:86-95`), workers' publishes fail. Checkout works.
6. **AC 4.3, Springwolf doesn't replay the dead letter.** The attendee re-types it. Whether the order continues needs a run.
7. **AC 4.4, the error in the `project OrderStatuses` span.** The JPA write usually flushes at commit, after the span ended. Depends where the `[new]` fault fails.
8. **AC 5.2, conflicts on Append conflicts.** Each queue has one consumer, and all bus commands for an order go through `orders-internal`, so they don't race. Only an HTTP cancel can. Gaby's 20 s delay removes overlap.
9. **AC 5.2, the delay may block other customers.** A delay that holds the consumer holds everyone's shipment answers on `orders-shipments-responses` for 20 s.
10. **AC 5.3, the slow write slows every subscription.** The PostgreSQL store polls all subscriptions on one thread (`PostgreSQLEventStore.java:247-248`, `:422`).
11. **AC 5.3, the first call may answer 404 instead of 503.** 503 only if the order is placed when the 1 s long poll ends (`OrdersController.java:115-120`).
12. **AC 6.2, a fault keyed on the customer also refuses the retried capture.** The retried payment id is derived from the order id (`Payment.java:110-114`). The fault must refuse only the first capture, as `PaymentProvider.refusesTheFirstCaptureOf` does.
13. **AC 8.1, revenue counted twice.** The code supports it (`OrderMetrics.java:66`, no dedup); a run must show it.
14. **AC 4.4, Views falling behind after the fix.** See wrong 6.

## Rule concerns

- **AC 7.1 and 7.2, "the mapping removed"** changes the sample's configuration, not an edge. Publishing under an unknown old type name would stay at the edge.
- **AC 4.3's stock check fault is at the edge**: the sandbox's `isInStock`, a `Function` bean (`ECommerceApplicationConfig.java:226-227`), not part of the `FulfillmentService` port.

## Answers to the "to verify" items

- **AC 4.3, retries before the dead letter:** two retries, three attempts (`RetryBackOff.java:8`; `RetryBackOffTests`). RabbitMQ uses the same back-off.
- **AC 5.1, does the conflict show on Append conflicts:** yes (`PostgreSQLEventStore.java:315-316`, `EventStoreObservations.java:144-146`; the panel filters `status != "success"`).

## Confirmed highlights

- Every file:line citation in the document is correct.
- All test names cited in AC 6.1 and 9.x exist; the two "not found" tests are absent.
- Alert and panel names, the log message, span names and attributes, properties and table columns exist.
- All README quotes in `outline.md` are real. "Deadlines and workers" is a bold paragraph, not a heading.
- Today's deadlines: `PaymentsConfig.java:89-91` (24 h), `SandboxPaymentGateway.java:40` (7 days), `OrdersConfig.java:99-101` (7 days).
