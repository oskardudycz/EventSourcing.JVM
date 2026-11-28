# How attendees solve each exercise, and with which tools

After Q34 in `../qa.md`. Exercises and criteria from `../exercises-from-the-repo/outline.md` and `../exercises-from-the-repo/acceptance-criteria.md`. Checked against the code on 28 November 2026. Code paths are under `samples/e-commerce/src/main/java/io/eventdriven/`.

Each criterion gets two ways to solve it: **by hand** in the browser tools, and **with an agent** (Claude Code, Codex or OpenCode) and its MCP servers. The last column says what the agent can't reach with the existing tools. That column is what the e-commerce MCP server has to add.

## The tools

By hand: the shop and sandbox pages, Swagger, Springwolf, EventCatalog, Grafana (Tempo, Prometheus, Loki, dashboards, alerts), Kafbat UI or the RabbitMQ management UI. pgAdmin is out of the tasks (Q32).

With an agent:

| Source | Tools used below | Status |
|---|---|---|
| Grafana MCP ([grafana/mcp-grafana](https://github.com/grafana/mcp-grafana), `--disable-write`) | `search_tempo_traces` (TraceQL), `get_tempo_trace`, `query_prometheus`, `query_loki_logs`, `alerting_rules_read`, `get_dashboard_panel_queries` | exists |
| EventCatalog pages and specs, read as files | the agent's own file reading of `eventcatalog/domains/` and `eventcatalog/specs/` | exists |
| e-commerce MCP server | to be defined by the last column | new |

What the app's spans already carry, so Grafana MCP can query it with TraceQL (attribute names from `core/`): `messaging.message.id`, `messaging.message.correlation_id`, `messaging.message.causation_id`, `messaging.destination.name`, `messaging.dead_lettered`, `eventdriven.stream.name`, `eventdriven.stream.version.before`, `eventdriven.stream.version.after`, `eventdriven.command.type`, `eventdriven.command.event_types`, `eventdriven.processor.name`, `eventdriven.subscription.name`. Metrics: `eventdriven.subscription.lag` (a time), `ecommerce.order.revenue`, `ecommerce.orders.in.progress`, `ecommerce.orders.awaiting.payment`, `eventdriven.command.handling.count`.

What spans don't carry: the event data (amounts, statuses, reasons), the subscriptions' checkpoints, and anything on the broker (headers, retained messages, dead-letter topics and queues).

## 1. `tools`

| AC | By hand | With an agent | Agent can't reach |
|---|---|---|---|
| 1.1 Find one purchase everywhere | Tempo `{ span.eventdriven.stream.name = "Order-<id>" }`; Kafbat UI topics; **Purchases** dashboard | `search_tempo_traces` with that TraceQL, `get_tempo_trace`; `query_prometheus` on the order metrics | The stored events of the four streams. By hand they were in pgAdmin, now out |
| 1.2 Answer from the docs | EventCatalog, Springwolf, Swagger | Reads the catalog files | nothing |
| 1.3 Check the agent's claims | The attendee checks each claim against a span or a catalog page | The agent explains the flow from the catalog files and one trace | The event data, to check claims such as "charged when placed" against `OrderPaymentCaptured` |

## 2. `correlation`

| AC | By hand | With an agent | Agent can't reach |
|---|---|---|---|
| 2.1 Two correlation ids | Tempo span attributes `messaging.message.correlation_id` and `causation_id` | `search_tempo_traces` grouped by correlation id; it finds both ids and the causation chain | Where the ids are stored (the event metadata), which the criterion asks the attendee to see |
| 2.2 The broken trace | Two traces in Tempo; `traceparent` missing on `payments-responses` in Kafbat UI | `search_tempo_traces` by `messaging.message.correlation_id` finds both traces, so the agent shows the ids still link them | The broker headers, so it can't prove *where* the context was lost |

## 3. `idempotency`

| AC | By hand | With an agent | Agent can't reach |
|---|---|---|---|
| 3.1 A command twice | Springwolf **Publish** twice; Tempo `command.handle` spans | TraceQL `{ span.eventdriven.command.type = "RecordOrderPaymentAuthorization" && span.eventdriven.stream.version.before = span.eventdriven.stream.version.after }` (to check: TraceQL can't compare two attributes, so it lists both and compares) | nothing |
| 3.2 Double clicks, late cancel | The shop and Swagger | Not an agent task | nothing |
| 3.3 Late answer for an old payment | Springwolf, then the order's spans | As 3.1 | nothing |
| 3.4 The same checkout twice | Springwolf, then one order on the customer's order list | As 3.1, plus the `PlaceOrder` span on the same `Order-<id>` | nothing |
| 3.5 Duplicates nobody noticed | Two `handle PaymentAuthorized` spans with the same `messaging.message.id` | `search_tempo_traces` by `messaging.message.id` for Chloe's payments | The proof the ticket wants, "one capture per order", is event data: the `PaymentCaptured` events |

## 4. `delivery-guarantees`

| AC | By hand | With an agent | Agent can't reach |
|---|---|---|---|
| 4.1 At-least-once after a crash | Error in the `forward …` span; two publications in Kafbat UI | Error span; two consumer spans with one `messaging.message.id` | The checkpoint of `payments-external` and that it restarted from it |
| 4.2 Event store as outbox | **Subscription lag**, errors in spans and Loki | `query_prometheus` on `eventdriven.subscription.lag`, `query_loki_logs` for the publish errors | The checkpoints not moving while events pile up: positions, not time |
| 4.3 Poison message | Retries in the trace, the message in `shipments-requests-dlt` in Kafbat UI, **Dead letters** panel | Spans with `messaging.dead_lettered`, `alerting_rules_read` | The dead-lettered message itself, to replay it |
| 4.4 Poison event in a subscription | The `project …` span error, **Views falling behind** | Error spans by `eventdriven.processor.name`, the lag metric | The subscription's checkpoint and the event at the next position: *which* event blocks it |

## 5. `concurrency-and-consistency`

| AC | By hand | With an agent | Agent can't reach |
|---|---|---|---|
| 5.1 Two tabs | Two browser tabs, `412` in Swagger, **Append conflicts** | Not an agent task | nothing |
| 5.2 Reverse order, cancel during authorization | Spans repeating, **Append conflicts** | `command.handle` spans per `Order-<id>` with their versions | Hugo's end state as events: canceled with `CancelPayment`, or confirmed, never both |
| 5.3 A slow view | Swagger: `503`, `ETag`, `304` | Not an agent task | nothing |

## 6. `compensation-and-deadlines`

| AC | By hand | With an agent | Agent can't reach |
|---|---|---|---|
| 6.1 Out of stock, rejected fulfillment | The order page, Tempo | Spans of the saga's commands | `OrderCanceled` with `paymentStatus` and `shipmentStatus`: the criterion is about that data |
| 6.2 Refused capture | **Capture failed**, **Retry payment** on the order page | `alerting_rules_read`, spans of `FailPaymentCapture` | The failure reason in `PaymentCaptureFailed` |
| 6.3 Webhook never arrives | The worker's span after `captureBefore` | The worker's span | `captureBefore` and the cancel reason: event data |

## 8. `incidents`

| AC | By hand | With an agent | Agent can't reach |
|---|---|---|---|
| 8.1 Revenue too high | **Revenue** panel against the captures | `query_prometheus` on `ecommerce.order.revenue`, spans of the `OrderMetrics` subscription | The sum of captured amounts from the `PaymentCaptured` events, to compare with the metric |
| 8.2 The agent against the evidence | Compare two answers | Once with Grafana MCP only, once with the e-commerce MCP server too | This is the comparison itself |

Exercise 7 (`versioning`) is in version 1.1 (Q15). Exercise 9 (`tests`) runs tests, not an agent.

## What the e-commerce MCP server needs, from the last column

1. **The events of a stream with their data and metadata.** Needed in 1.1, 1.3, 2.1, 3.5, 5.2, 6.1, 6.2, 6.3, 8.1. It's the one source that telemetry doesn't replace: spans say what ran, events say what was decided. `EventStore.read(streamId)` returns them on every store.
2. **The subscriptions with their checkpoints, and the event after each checkpoint.** Needed in 4.1, 4.2, 4.4. `SubscriptionCheckpointRepository` gives the checkpoints. Reading "the event after a position" has no `EventStore` call today.
3. **Broker messages** (headers, dead letters) in 2.2 and 4.3 stay out of reach through `MessageBus`. By hand, Kafbat UI and the RabbitMQ UI show them.

A timeline that joins the four streams of one order is not needed to solve any criterion: the agent can read the four streams (1) and query their traces in Grafana MCP. It's a candidate for the exercise where attendees build a tool.

## Open points this walkthrough found

- **pgAdmin is out, but people still need to see events by hand** (1.1, 2.1, 6.1). Without pgAdmin, no browser tool shows stored events on the PostgreSQL store. A page under Developer tools, built on the same code as tool 1, would fill it.
- **AC 8.1's fix resets a checkpoint** in `processor_checkpoints`, which was done in pgAdmin. It needs another way: a Developer tools action, or a Gradle or Docker command.
- **3.1's TraceQL** compares two attributes of one span. Not checked whether TraceQL can; if not, the agent lists the spans and compares them itself.
