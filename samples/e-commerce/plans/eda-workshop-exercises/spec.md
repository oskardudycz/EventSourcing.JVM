# EDA workshop exercises on the e-commerce sample

Revision: 4

## Problem Statement

Oskar runs the workshop "Light and dark side of event-driven architecture". The e-commerce sample already shows what the workshop teaches: correlation and causation, idempotent deciders, at-least-once delivery with the event store as the outbox, dead letters, long polling, compensation, deadlines, OpenTelemetry, EventCatalog, and end-to-end tests that check traces. But attendees can't learn from it on their own:

- They need a JDK to run it, and many don't have one.
- Nothing goes wrong while it runs. The sandboxes always succeed, the deadlines are 24 hours and 7 days, and nobody shops. So the alerts never fire, and there is nothing to diagnose.
- There are no exercises: no tasks, no tickets, no answer keys.
- Nothing shows how to use the observability tools, the documentation, or an AI agent to understand and diagnose the system.
- Four weaknesses of the sample would teach the wrong lesson:
  - `OrderMetrics` counts revenue twice when its subscription delivers an event again.
  - The lag metric can't see a stuck subscription.
  - The generated docs say cancel answers `200`, and they leave out a binding.
  - A cancel while the payment is still pending can leave money held on the customer's card.

The goal is a self-paced workshop kit inside the sample. Attendees start it with Docker only, or with Gradle if they have a JDK, and pick a scenario. Its faults look random to them, but happen the same way on every machine. Attendees diagnose them with browser tools and with an agent, and explain either what broke or why nothing broke.

## Solution

### How attendees run it

Attendees open only the `samples/e-commerce` folder. Everything they need lives there: the exercises, the MCP config for their agent, and agent instructions.

- **With Docker only:** `docker compose --profile workshop up`. The app runs from an image that CI publishes on every push. Attendees can also build it locally from the sample's Dockerfile.
- **With a JDK:** `./gradlew workshop -Pscenario=<name>` (add `-Pbus=rabbitmq` for RabbitMQ). This starts the same infrastructure and tool services from Compose, then runs the app and the shopper from the local code.
- **Picking a scenario:** both ways read `WORKSHOP_SCENARIO=<name>` at start. Faults that an exercise turns on or off while the app runs also have a switch on a Developer tools page.
- **Brokers and store:** Kafka by default, RabbitMQ with `MESSAGING_BUS=rabbitmq`; every scenario works on both. The event store is the PostgreSQL one; KurrentDB stays an option.

### What happens when it runs

```
 shopper ──HTTP──► app (shop, sandboxes) ──► PostgreSQL event store ──► store subscriptions
   │                    │                                              (views, forwarders,
   │                    └──► Kafka / RabbitMQ ◄───────────────────────  saga, gateway clients)
   │
   ├─ background customers: one purchase every 10 to 20 seconds, so the rate-based alerts can fire
   └─ named customers (Ben, Chloe, Dan, ...): fixed ids, at fixed moments; each scenario's faults hit only them
```

- **The shopper** is a program outside the app. It buys through the shop's HTTP API and the sandbox pages, the same way a person does. Each named customer does exactly what its criterion below says.
- **Customer ids:** each login gets a random customer id, kept in the login cookie, so an id can't be traced back to a name. The shopper's named customers use fixed ids from the scenario, so they are the same on every machine.
- **Every message's metadata carries the customer id,** next to the correlation and causation ids, and is passed on the same way. The first command of a flow takes it from the HTTP request's customer. A fault matches on it.
- **Faults are switched on at the edges only:** the bus, the event store's database, the sandboxes, and time. Each fault is keyed on a message type and one named customer's id. A fault never holds or changes another customer's messages. Scenario faults are switched on the Developer tools page.
- **The sandboxes** become the one adapter of the payment gateway and the fulfillment ports. Every fault of today's test fakes moves into them. A scenario's sandbox fault matches the customer id in the metadata of the message being handled; a test step or a person on the sandbox page switches a fault on for one payment or shipment id. They also record the calls they get and show them on their pages.
- **Finding a named customer:** each exercise README lists its named customers and their ids. An incident's ticket names the customer's id, as a real ticket names the customer.
- **Deadlines are short** in the workshop: payment validity 5 minutes, authorization hold 10 minutes, payment terms 10 minutes, workers every 15 seconds.

### Fixes in the sample first

Scenarios must not depend on the sample's own code being broken (Q36). So four weaknesses are fixed first, each test-first:

1. **Business metrics recorded at append.**
   - **Today:** `OrderMetrics` records the revenue and the lead times (paid, sent, completed) on its own store subscription. When that subscription's transaction fails after the handler ran, the event comes again, and the in-memory meter counts it a second time.
   - **The fix:** `CommandHandler` takes a `CommandHandlingMetrics` and calls it once after each successful append. `OrderMetrics` implements it for the orders module, and its subscription goes away.
   - **Why it works:** an append commits on its own and never joins a subscription's transaction, and a command sent again appends nothing.
   - **Where this comes from:** Marten's custom counters and Emmett's command handler middleware also record on the write side, after the append.
2. **Lag visible for a stuck subscription.** A subscription records its lag on every delivery attempt, failed ones too. **Views falling behind** fires when any single subscription's highest lag stays over 5 seconds for 1 minute, instead of the 95th percentile of all of them for 5 minutes.
3. **Generated docs that match the code.** The cancel endpoint declares its `202`, and Springwolf's `orders-payments-responses` channel declares its binding to `payments-responses` with `ecommerce.order.*`.
4. **No hold left behind by a cancel during the authorization.** Today a customer can cancel an order while its payment is still pending. The order is canceled with the payment "not authorized", so nothing cancels the payment. If the customer then pays on the still-open checkout page, the authorization is ignored, the money stays held on the card until the hold expires, and **Money lost** fires. After the fix, an authorization that arrives for a canceled order releases the hold with `CancelPayment`.

### The exercises

Nine exercises, in this order, each named after what it teaches, without saying what to solve. Each lives in its own folder under `samples/e-commerce/workshop/`, with a `README.md` (context, goal, tasks, ticket, an "Ask the agent" part) and a `SOLUTION.md`. Everything is public, as in the repo's other workshops.

| # | Exercise | What attendees do |
|---|---|---|
| 1 | `tools` | Find one purchase in every tool, answer questions from the docs only, check what an agent says |
| 2 | `correlation` | Follow correlation and causation ids; find where a trace breaks while the ids hold |
| 3 | `idempotency` | Send duplicates and late messages themselves; prove that duplicates nobody noticed were absorbed |
| 4 | `delivery-guarantees` | At-least-once after a failed checkpoint; the event store as the outbox while the broker is down; a dead letter; a subscription stuck on one event |
| 5 | `concurrency-and-consistency` | Two tabs on one cart; answers in the reverse order; a slow view with long polling |
| 6 | `compensation-and-deadlines` | Out of stock, a rejected fulfillment, a refused capture, a warehouse that never answers, a wake-up that comes twice |
| 7 | `versioning` | Version 1.1 |
| 8 | `incidents` | Symptom tickets only, started by alias `incident-NN`; the agent against the evidence |
| 9 | `tests` | Tests that check traces, and a browser test that troubleshoots |

Each criterion says **absorbed** (the sample handles the fault, and attendees explain which mechanism held) or **to fix** (attendees find what has to change).

### Tools

- **Browser:** the shop and sandbox pages, Swagger, Springwolf, EventCatalog (served from a container), Grafana (Tempo, Prometheus, Loki, dashboards, alerts), Kafbat UI or the RabbitMQ management UI, and a PostgreSQL UI to query the stored events, views and checkpoints. Each exercise README explains what to look at.
- **Agent:** Claude Code, Codex or OpenCode, with the MCP config and agent instructions the sample ships. Grafana MCP, read-only, and the EventCatalog files are there from the first exercise. Any other existing MCP server is added where it helps solve a criterion. Each "Ask the agent" part shows how the agent combines the servers and sources for that scenario.

## Acceptance criteria

Names in `code` are the sample's classes, messages, metrics, panels and alerts. **[new]** marks what the sample doesn't have yet.

### Workshop setup

1. An attendee with Docker only starts the workshop, so they can learn without a JDK.
   1.1. GIVEN Docker and no JDK WHEN the attendee runs `docker compose --profile workshop up` in `samples/e-commerce` THEN the app, the shopper, PostgreSQL, Kafka, Grafana, EventCatalog, Kafbat UI and the PostgreSQL UI start, and the shop, Grafana, EventCatalog, Kafbat UI and the PostgreSQL UI answer in the browser.
   1.2. GIVEN Docker only WHEN the attendee runs the same command with `MESSAGING_BUS=rabbitmq` THEN the app uses RabbitMQ instead of Kafka, and the RabbitMQ management UI shows its queues. Both brokers and both broker UIs start in the `workshop` profile.
   1.3. GIVEN Docker only WHEN the attendee builds the image from the sample's Dockerfile THEN the workshop starts from that local image.
   1.4. GIVEN a push WHEN CI runs THEN it publishes the app image for amd64 and arm64 to GitHub Container Registry, tagged `latest` and with the commit SHA.
   1.5. GIVEN a workshop run WHEN the trainer sets its fixed tag in the sample's `.env` THEN `docker compose --profile workshop up` pulls that tag and not `latest`.
2. An attendee with a JDK runs the workshop from the local code, so they can change code and see it run.
   2.1. GIVEN a JDK and Docker WHEN the attendee runs `./gradlew workshop -Pscenario=<name>` THEN the services of the `workshop-services` profile start, and the app and the shopper run from the local code with the PostgreSQL event store, the short deadlines and the scenario.
   2.2. GIVEN the same WHEN the attendee adds `-Pbus=rabbitmq` THEN the app and the services use RabbitMQ.
3. The trainer or an attendee picks a scenario, so the faults happen the same way on every machine.
   3.1. GIVEN either way in WHEN `WORKSHOP_SCENARIO=<exercise>` is set at start THEN the scenario's faults are on, each for its named customer's id, and every other customer shops normally.
   3.2. GIVEN the scenario `delivery-guarantees` WHEN the trainer turns "broker unreachable", Eva's stock-check fault or Finn's write fault on or off on the Developer tools page THEN the fault starts or stops without a restart.
   3.3. GIVEN `WORKSHOP_SCENARIO=incident-NN` WHEN the app starts THEN that incident's fault is on, and nothing the attendee sees names the exercise it comes from.
4. The shopper creates the example data, so there is traffic to observe and the alerts can fire.
   4.1. GIVEN the workshop runs WHEN 10 minutes pass THEN background customers have bought about one purchase every 10 to 20 seconds, with a fixed share of declined cards, out-of-stock products and rejected packages.
   4.2. GIVEN a scenario WHEN its named customer's moment comes THEN that customer shops with its fixed id, through the HTTP API and the sandbox pages, and does what its criterion says.
   4.3. GIVEN an attendee's own order waits for its package WHEN the shopper runs THEN the shopper doesn't send, reject or otherwise decide it: the shopper decides only its own customers' packages.
   4.4. GIVEN the app answers `503` WHEN the shopper calls it THEN the shopper retries with back-off and goes on with other customers.
   4.5. GIVEN no scenario WHEN the shopper runs for 10 minutes THEN no alert fires: the share of declined cards stays under what fires **Payments failing**.
5. The deadlines are short, so deadline exercises fit in a session.
   5.1. GIVEN the workshop profile WHEN an order waits for payment THEN the payment validity is 5 minutes, the authorization hold 10 minutes, the payment terms 10 minutes, and the workers run every 15 seconds.
6. A customer id carries no personal data.
   6.1. GIVEN a person logs in as "Chloe" in two browsers WHEN each looks at their customer id THEN the two ids are different random UUIDs, and neither can be computed from the name.
   6.2. GIVEN a logged-in customer WHEN they come back in the same browser THEN the login cookie gives them the same customer id and their carts.
   6.3. GIVEN a customer's purchase WHEN its messages are stored and sent THEN each message's metadata carries that customer id, starting with the first command, which takes it from the HTTP request's customer, and including the messages that come from outside the application, which take it over from the last event of the stream they change.

### The sandboxes as the one adapter

7. Tests, scenarios and people switch on outside failures in the sandboxes, so the running app, the scenarios and the tests share one adapter.
   7.1. GIVEN the sandbox payment gateway WHEN, for one payment id, the fault "refuse the first capture", "unreachable" or "refuse everything after authorizing" is on THEN that payment's calls fail the same way they do with today's fake `PaymentProvider`, and other payments succeed.
   7.2. GIVEN the sandbox warehouse WHEN, for one shipment id, the fault "unreachable" or "stock check fails" is on, or a product is set out of stock THEN that shipment's requests fail, or the product answers out of stock, the same way they do with today's fake `Warehouse`.
   7.3. GIVEN a payment id WHEN a checkout session is opened THEN its session id is derived from the payment id.
   7.4. GIVEN calls to a sandbox WHEN a test or a person reads the sandbox page THEN it lists the calls per payment (for example `capture:<amount>`) and the requests per shipment.
   7.5. GIVEN the existing tests WHEN they run THEN they use the sandboxes, with test steps for the faults and the sandbox's recorded calls for their checks; the fakes `PaymentProvider` and `Warehouse` are gone; every test passes.

### Fix 1: business metrics counted once

8. The orders module records its business metrics when the order's events are appended, so a redelivery can't count them twice.
   8.1. GIVEN a placed order WHEN it is confirmed, its package sent and its payment captured THEN `ecommerce.order.lead.time` records the stages `paid`, `sent` and `completed` once each, and `ecommerce.order.revenue` records the amount once.
   8.2. GIVEN a paid order WHEN the transaction of every store subscription that handles its `OrderPaymentCaptured` fails once after the handler ran THEN each of them gets the event again, and `ecommerce.order.revenue` still records the amount once.
   8.3. GIVEN a command that decides no events WHEN it is handled THEN no business metric is recorded.
   8.4. GIVEN a version conflict that `CommandHandler` retries WHEN the retry appends THEN the metrics are recorded once.
   8.5. GIVEN commands of the cart, payments and shipments modules WHEN they are handled THEN no `ecommerce.order.*` meter changes, and `CommandHandler.handle` still returns the stream's version.
   8.6. GIVEN the app starts WHEN its subscriptions are listed in `processor_checkpoints` THEN there is no `order-metrics`, and `ecommerce.orders.in.progress` and `ecommerce.orders.awaiting.payment` still report from their views.

### Fix 2: lag visible for a stuck subscription

9. A stuck subscription shows on **Subscription lag** and fires **Views falling behind**, so attendees can see which subscription is stuck.
   9.1. GIVEN a store subscription whose handler fails every time for one event WHEN it retries for 2 minutes THEN `eventdriven.subscription.lag` for that subscription keeps growing with each attempt, and **Views falling behind** fires, naming the subscription.
   9.2. GIVEN all other subscriptions are healthy WHEN one is stuck THEN the alert still fires.
   9.3. GIVEN the handler succeeds again WHEN the subscription catches up THEN its lag drops, and the alert resolves.

### Fix 3: generated docs that match the code

10. The generated docs answer the questions exercise 1 asks.
    10.1. GIVEN the OpenAPI document of the orders module WHEN the attendee looks at `POST /customers/{customerId}/orders/{orderId}/cancel` THEN it lists `202`.
    10.2. GIVEN the AsyncAPI document of the orders module WHEN the attendee looks at the channel `orders-payments-responses` THEN it shows the binding to `payments-responses` with `ecommerce.order.*`.
    10.3. GIVEN the docs are regenerated WHEN `./gradlew eventCatalogTest` runs THEN EventCatalog shows both.

### Fix 4: no hold left behind by a cancel during the authorization

11a. A customer who cancels before the payment is authorized is never left with money held.
    11a.1. GIVEN an order whose payment is still pending WHEN the customer cancels it, and the provider then confirms the authorization THEN the order stays canceled, the saga sends `CancelPayment` for that payment, the payment is canceled, and **Money lost** doesn't fire.
    11a.2. GIVEN the same WHEN the authorization comes twice THEN `CancelPayment` is sent for each, and the payment is canceled once.
    11a.3. GIVEN an order canceled after its payment failed WHEN an authorization for that failed payment arrives later THEN the hold is released the same way (this replaces what `OrderTests.aHoldRecordedAfterTheOrderWasCanceledEmitsNothing` guards today).

### Exercise 1: `tools`

11. An attendee finds one purchase in every tool, so they learn what each shows.
    11.1. GIVEN no scenario and the shopper running WHEN the attendee logs in, adds two products, checks out, pays with 4242 4242 4242 4242 and clicks **Send** on the sandbox warehouse THEN the order page shows **Completed** with "Sandbox Express", AND the attendee finds the purchase in Tempo by `{ span.eventdriven.stream.name = "Order-<order id>" }`, as the rows of `ShoppingCart-…`, `Order-…`, `Payment-…` and `Shipment-…` in `messages` in the PostgreSQL UI, on the broker channels `orders-internal`, `payments-requests`, `payments-responses`, `shipments-requests` and `shipments-responses`, as rows in the views and in `processor_checkpoints`, and as one more completed order on the **Purchases** dashboard.
    11.2. GIVEN the agent with the shipped config WHEN the attendee asks it to find the same purchase THEN it finds the spans with Grafana MCP (`search_tempo_traces` with the same TraceQL), the four streams' events with Postgres MCP Pro (`messages` filtered by the four stream ids, in `global_position` order, the payment and shipment ids taken from the order's events), the views and `processor_checkpoints`, and the messages on each channel with Kafbat MCP (`getTopicMessagesV2`) or, on RabbitMQ, the queue depths with the RabbitMQ server; AND the attendee says what the agent couldn't see: consumed RabbitMQ messages.
12. An attendee answers from the documentation only, so they learn what EventCatalog, Springwolf and Swagger give.
    12.1. GIVEN EventCatalog, Springwolf and Swagger, and not the code WHEN the attendee answers who reads `PaymentFailed`, which queue binds `payments-responses` and with which pattern, which team owns shipments, what *capture* means in payments, and which endpoint cancels an order and what it answers THEN the answers are the orders module; `orders-payments-responses` with `ecommerce.order.*`; the team `shipments`; the entry in the payments ubiquitous language; and `POST /customers/{customerId}/orders/{orderId}/cancel` with `202`, each with the page it came from.
13. An attendee checks what an agent says, so they learn to verify an agent against evidence.
    13.1. GIVEN each of Claude Code, Codex and OpenCode opened in `samples/e-commerce` WHEN the attendee lists its MCP servers THEN Grafana MCP, Postgres MCP Pro, Kafbat MCP and the RabbitMQ server are connected, using only that client's shipped config file (`.mcp.json`, `.codex/config.toml`, `opencode.json`), and a write through any of them is refused.
    13.2. GIVEN the attendee's order WHEN the attendee asks the agent to explain its purchase flow THEN the agent's tools return the order's spans and, where a shipped server gives them, its events, AND the attendee marks each claim as confirmed or wrong against them, including that the capture comes only after the package was sent.

### Exercise 2: `correlation`

14. An attendee follows the ids of one purchase, so they learn how correlation and causation propagate.
    14.1. GIVEN the attendee's completed purchase WHEN they read `correlationId` and `causationId` in the events' `message_metadata` THEN they find two correlation ids: one from **Check out** (shared by `ShoppingCartCheckedOut`, `PlaceOrder`, `OrderPlaced`, `AuthorizePayment`, `ReserveStock`), and one from **Pay now**, which the provider's `ConfirmPaymentAuthorization` continues, AND each message's causation id is the id of the message before it.
    14.2. GIVEN the same WHEN they read `messaging.message.correlation_id` on the spans THEN they also find a third id on the outer `handle ConfirmPaymentAuthorization` span, which the sandbox page's request starts, while the nested span that changes the stream carries Pay now's id, AND they explain why: commands from outside the application take over the ids of the last event in the stream they change.
    14.3. GIVEN the agent WHEN the attendee asks it for the purchase's correlation and causation chain THEN it reads the stored events' ids with Postgres MCP Pro (`message_metadata->>'correlationId'`, `->>'causationId'`) and the commands' ids from the spans with Grafana MCP, because commands are sent on the bus and not stored, AND the attendee checks that the agent found both correlation ids.
15. An attendee finds where a trace breaks while the ids hold, so they learn that tracing and correlation are separate.
    15.1. GIVEN `WORKSHOP_SCENARIO=correlation`, where the bus removes only the `traceparent` header from messages on `payments-responses` for customer `Ben` **[new]** WHEN the shopper buys as `Ben` and the warehouse sends his package THEN Ben's purchase shows two more traces than a normal purchase's two (Check out, Pay now): one starting at the bus-side `handle PaymentAuthorized` on `orders-payments-responses`, one at the bus-side `handle PaymentCaptured`.
    15.2. GIVEN the same WHEN the attendee diagnoses it THEN they find that `correlationId` and `causationId` still link the messages, in `message_metadata` and in the message headers, and that `traceparent` is missing on `payments-responses` in Kafbat UI; on RabbitMQ, where consumed messages aren't kept, they compare the consumer spans' parents instead.
    15.3. Absorbed: the sample carries its own ids apart from the trace context, so one can break while the other holds.
    15.4. GIVEN the agent on Kafka WHEN the attendee asks why Ben's purchase has more traces THEN it finds the new traces with Grafana MCP by `messaging.message.correlation_id`, and with Kafbat MCP (`getTopicMessagesV2` on `payments-responses`) it compares the headers of Ben's message and another customer's: `traceparent` missing, `baggage` and `messageId` present. On RabbitMQ the agent can't read consumed messages, and the attendee explains why.

### Exercise 3: `idempotency`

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

### Exercise 4: `delivery-guarantees`

In this scenario Dan and Eva come at their moments. The trainer runs the broker outage (19), and only afterwards turns on Finn's fault (21) on the Developer tools page, because his fault stops the order statuses of everyone after him.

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

### Exercise 5: `concurrency-and-consistency`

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

### Exercise 6: `compensation-and-deadlines`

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

### Exercise 8: `incidents`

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

### Exercise 9: `tests`

31. Tests check the trace, so attendees learn to test observability.
    31.1. GIVEN a JDK, Docker and the Compose Grafana running WHEN the attendee runs `PurchaseTests.theProvidersConfirmationConfirmsTheOrderAndRequestsFulfillmentInThePayNowTrace` on Kafka THEN it passes, and its trace shows in Grafana next to `expectTrace` and `expectCorrelatedTrace`.
    31.2. GIVEN a test step that removes `traceparent` as in 15.1 **[new]** WHEN the attendee runs the scenario with `expectCorrelatedTrace` and `expectCausation` THEN `expectCorrelatedTrace` fails and `expectCausation` passes, and the attendee explains why both checks exist.
    31.3. GIVEN a JDK, Docker and Chromium WHEN the attendee runs `ShopTelemetryInBrowserTests` with `./gradlew e2eTest` THEN the test shops in Chromium and finds the purchase in Grafana as one trace, metrics and logs.
    31.4. Attendees without a JDK watch the trainer run 31.1 to 31.3.

### Everything is tested

32. Every scenario and every way of finding it is reproduced by a test, so the exercises keep working.
    32.1. GIVEN each scenario and incident WHEN its test runs on Kafka and on RabbitMQ THEN the symptom its criterion names shows, including each alert its criterion says fires, read from Grafana's alerting API.
    32.2. GIVEN each exercise WHEN its browser test walks the by-hand steps THEN it passes and saves the screenshots for its README.
    32.3. GIVEN each scenario WHEN a test calls the MCP tools its "Ask the agent" part names THEN they return the evidence its criterion names.
    32.4. GIVEN both ways in WHEN the setup smoke test runs on Kafka and on RabbitMQ THEN every browser tool answers.
33. The kit is easy to find.
    33.1. GIVEN the repository's root `README.md` and its workshops list WHEN a reader opens them THEN both link to `samples/e-commerce/workshop/`.

## Implementation Decisions

- **Where it lives:** `samples/e-commerce/workshop/` has a `README.md` with the exercises and the prerequisites, and one folder per exercise (`e01_tools/`, `e02_correlation/`, …) and per incident, each with `README.md` and `SOLUTION.md`. The agent instructions and the MCP config for Claude Code (`.mcp.json`), Codex (`.codex/config.toml`) and OpenCode (`opencode.json`) are in `samples/e-commerce`.
- **Images:** one multi-stage Dockerfile for CI (docker buildx, amd64 and arm64) and local builds. CI publishes to GitHub Container Registry on push, tagged `latest` and with the commit SHA. The Compose file reads the tag from `.env`, which defaults to `latest`, so a workshop run pins a fixed tag.
- **Compose profiles:** the infrastructure and tool services list `workshop` and `workshop-services`; the app and shopper containers list only `workshop`. Kafbat UI uses a host port other than 8080.
- **Gradle task `workshop`:** starts `workshop-services` through Spring Boot's Docker Compose support, runs the app with the workshop settings, and runs the shopper beside it. `-Pscenario` sets `WORKSHOP_SCENARIO`; `-Pbus` picks the broker.
- **Scenarios:** one per exercise (`WORKSHOP_SCENARIO=<exercise name>`) and `incident-01` to `incident-06`. A scenario lists its faults and its named customers with their fixed ids and moments. The Developer tools page and its endpoint switch the faults that criteria turn on or off live.
- **Customer id:** a random UUID per login, kept in the login cookie with the name for display. `MessageMetadata` gets the customer id, propagated like the correlation id: a command the application sends takes it from the message that caused it, and a command from outside takes it from the last event of the stream it changes.
- **Faults:** a decorator around `MessageBus`, and one around a store subscription's handling and database work, chosen by the scenario, matching a message type and a customer id from the metadata. On the bus: remove `traceparent`, deliver twice, delay without holding the queue, fail every publish for a time. On the event store's database: fail a subscription's transaction once after its handler ran, fail a subscription's write every time, slow a subscription's write. External tools only where a decorator can't do it.
- **Sandboxes:** `SandboxPaymentGateway` and `SandboxWarehouse` are the only adapters of `PaymentGateway` and `FulfillmentService`. They hold every fault of `PaymentProvider` and `Warehouse`, switched on per id, record the calls and requests they get, and show them on their pages. The checkout session id is derived from the payment id. `OutsideWorld` keeps `MovableClock`, `ChangeablePrices` and `Time`.
- **Deadlines:** the payment validity, authorization hold, payment terms and worker intervals become settings, with the workshop values above.
- **Shopper:** a second main class in the same image. It shops through the HTTP API and the sandbox pages: background customers at one purchase every 10 to 20 seconds, with a fixed share of declined cards, out-of-stock products and rejects, plus the scenario's named customers. It runs on an injectable clock, so a test can drive it.
- **Agents:** the shipped MCP servers, each in a container of the workshop profile, so nobody installs Node or Python (`mcp-per-criterion/findings.md`):
  - Grafana MCP, read-only (`--disable-write`), through anonymous access or else the local admin user: traces, metrics, logs, alerts.
  - Postgres MCP Pro in restricted mode, connected with a read-only PostgreSQL role: the stored events with their data and metadata, the views, the checkpoints, and the event after a checkpoint.
  - Kafbat UI's built-in MCP, on a read-only cluster: Kafka messages with headers, duplicates, dead-letter topics, consumer lag. Codex and OpenCode reach it through an SSE-to-stdio bridge; the MCP tests check that it works.
  - The amazon-mq RabbitMQ server, without mutative tools, in an image the workshop builds: queue depths and the messages of the `-dlq` queues with `x-death`.
  - Spring Tools MCP and MCP Toolbox are left out: they answer nothing the others don't.
  The agent instructions explain the sample and point the agent at the catalog files and these servers. Each exercise's "Ask the agent" part names the servers and calls for its criteria, as in `mcp-per-criterion/findings.md`.
- **PostgreSQL UI:** pgweb, read-only, with the connection preloaded and no login, and with saved queries for the exercises (a stream's events with their metadata, the events of one correlation id, the checkpoints, the views of one order), mounted as `.sql` files. It replaces pgAdmin in the workshop profile. No single UI covers PostgreSQL and the brokers (`browser-ui/findings.md`), so Kafbat UI and the RabbitMQ management UI stay.
- **Fix 1, business metrics:** `core/commands` gets `CommandHandlingMetrics`, which `CommandHandler` takes and calls once after each successful append, with the stream id, the stream's events it read before deciding, and the appended events. A module that passes none records nothing. The orders module passes `OrderMetrics`, which reads `placedAt` from the stream's events, so there's no extra read. `OrderMetrics` stops being a reactor and keeps its two gauges. `CommandHandler.handle` keeps returning the version.
- **Fix 2, lag:** each store (PostgreSQL, KurrentDB) records `eventdriven.subscription.lag` on every delivery attempt, failed ones too, with the time since the event was appended. **Views falling behind** takes the highest lag per subscription, fires over 5000 ms for 1 minute, and names the subscription.
- **Compose and brokers:** both brokers and both broker UIs carry the `workshop` profile; `MESSAGING_BUS` picks the one the app uses.
- **Shopper behaviour:** decides only its own customers' packages; retries a `503` with back-off; keeps the share of declined cards under what fires **Payments failing**.
- **Developer tools page:** switches the scenario faults that criteria turn on or off live (broker unreachable, Eva's stock check, Finn's write), and the slow-view fault for the logged-in customer (24.1).
- **Fix 4, cancel during the authorization:** the order decides it: `RecordOrderPaymentAuthorization` for the current payment of a canceled order decides an event that asks to release that payment, and the saga translates it into `CancelPayment`. The payment module's `CancelPayment` on an authorized payment stays as it is.
- **Order of work:** (1) the four fixes in the sample, each test-first; (2) the setup as designed: Docker image and Compose profiles, the Gradle task, the scenarios and faults, the sandboxes, the shopper, the browser and MCP tools, the exercises with their `SOLUTION.md`; (3) the automation: the tests that reproduce each scenario and each way of finding it (32.x), then fine-tuning the scenarios from what those tests show.
- **Fix 3, docs:** the cancel endpoint declares its `202` response; the Springwolf channel `orders-payments-responses` declares its binding with the pattern. The generated specs in `eventcatalog/specs` are regenerated.

## Testing Decisions

- Tests describe what a caller does and observes, through the sample's entry points, in Given / When / Then. No mocking library.
- **Unit and integration tests** for the bus and store decorators (a fault matches only its message type and customer id), the sandbox faults per id, the deadline settings, the customer id in the metadata, and the shopper.
- **Scenario tests** extend the `PurchaseTests` pattern with `ApiE2ESpecification`, with `workshop.scenario=<name>` set as a property, in one class on Kafka and one on RabbitMQ, on the PostgreSQL event store. Prior art: `PurchaseOnKafkaTests`, `PurchaseOnRabbitMQTests`.
- **Browser tests** walk each exercise's by-hand steps in Chromium with `BrowserE2ESpecification` and save the screenshots, apart from `build`, like `e2eTest`. Prior art: `ShopInBrowserTests`.
- **The shopper** is tested with `ApiE2ESpecification` on the test's `MovableClock`.
- **MCP:** a test connects an MCP client to each shipped server, through the protocol, and calls the tools each "Ask the agent" part names.
- **Setup smoke test:** CI builds the image and runs both ways in, on Kafka and on RabbitMQ, and checks that each browser tool answers.
- **Sandboxes:** the existing tests switch to the sandboxes with test steps and their recorded calls, and keep passing.
- **Fix 1, test-first:** a `PurchaseTests` scenario where the transaction of every store subscription that handles the order's `OrderPaymentCaptured` fails once, checking `expectMetric("ecommerce.order.revenue", …, 1)`. It fails before the change, because `order-metrics` counts again, and passes after. `CommandHandlerTests` covers no metric for no events, and one record for a retried conflict. Prior art: `theCustomerIsChargedOnlyAfterThePackageWasSentAndThatCompletesTheOrder`.
- **Fix 2, test-first:** an event store test where a subscription's handler fails every time for one event, and the lag recorded for that subscription grows with each attempt. Prior art: `DurableEventStoreTests.aSubscriptionThatFailsRepeatedlyGetsTheEventAgainUntilItSucceeds`.
- **Fix 3, test-first:** the OpenAPI and AsyncAPI documents are checked in the orders module's API tests, and `eventCatalogTest` checks the catalog.
- **Fix 4, test-first:** `OrderTests` for the late authorization on a canceled order (replacing `aHoldRecordedAfterTheOrderWasCanceledEmitsNothing`), and a `PurchaseTests` scenario where the customer cancels, then the provider confirms the authorization, and `CancelPayment` is published.

## Out of Scope

- Codespaces and other cloud environments; attendees run everything locally.
- Deterministic simulation testing of databases.
- The KurrentDB MCP server.
- Version 1.1:
  - exercise 7, `versioning`, and the v2 shapes it needs;
  - the e-commerce MCP server, with tools that come from the scenarios and the fixes, and helpers that orchestrate research across the MCP servers. Version 1.0 shows, per criterion, which shipped server and call answer it.
- Scenarios that break the sample's own code, for example removing a safeguard: a follow-up.
- A case for the projection's version check: no edge fault reaches it, because a projection's write rolls back with its checkpoint. A follow-up, with the code-breaking scenarios.

## Further Notes

- Third-party article texts in `articles/sources/` are a local reference cache, credited to their authors. Oskar deletes them before committing.
- Research behind the decisions: `metrics-in-frameworks/`, `metrics-at-append/`, `ac-doublecheck/`, `mcp-options/`, `agentic-diagnosis/solving-paths.md`, `reviews/`.

