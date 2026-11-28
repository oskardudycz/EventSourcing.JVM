# Agentic diagnosis: which tool answers which scenario

Checked on 28 November 2026 by Claude in the main session, after Q33 in `../qa.md`. Source of the scenarios: `../exercises-from-the-repo/acceptance-criteria.md`. Paths are relative to `samples/e-commerce`; code paths are under `src/main/java/io/eventdriven/`.

**Superseded by `solving-paths.md`.** The spans carry `messaging.message.id`, the correlation and causation ids and the stream versions, so Grafana MCP covers several gaps listed below. `solving-paths.md` has the walkthrough per criterion and the corrected list.

## What "the e-commerce MCP server" is

An MCP server that runs inside the e-commerce app, in the same process, built with Spring AI's MCP server starter (Q18, Q19). An agent (Claude Code, Codex, OpenCode) connects to it over HTTP on the app's port, as it connects to Grafana MCP. Its tools are Java methods of the sample that call the app's own interfaces, such as `EventStore`. The sample has no such server yet.

## What the app can read today, through its own interfaces

| Fact | Interface in the code | Works on |
|---|---|---|
| The events of a stream, each with `messageId`, `correlationId`, `causationId`, `traceId`, `spanId` | `EventStore.read(streamId)` returns `MessageEnvelope` with `MessageMetadata` (`core/eventstore/EventStore.java`, `core/messaging/MessageMetadata.java`) | in-memory, PostgreSQL, KurrentDB |
| The checkpoint of each store subscription | `SubscriptionCheckpointRepository` (JPA, table `processor_checkpoints`) | all stores (the checkpoints are in PostgreSQL) |
| The views | the `ProjectionRepository` of each view, such as `OrderStatusRepository` | PostgreSQL |
| Messages on the broker: headers, dead-letter topics and queues | nothing. `MessageBus` publishes and subscribes only (`core/messaging/MessageBus.java`) | - |

## Scenario by scenario

"Grafana MCP" means the existing tools: TraceQL on Tempo, PromQL, LogQL, alert rules (`../mcp-and-visualisation/findings.md`). "Catalog files" means the EventCatalog pages and specs read as files.

| AC | What the attendee has to find | Answered today by | Gap for an agent |
|---|---|---|---|
| 1.1 | One purchase in every tool | Grafana MCP (spans), catalog files | The events of the four streams with their metadata |
| 1.2 | Who reads what, what *capture* means | Catalog files | none |
| 1.3 | Check the agent's claims about the flow | Grafana MCP, catalog files | The events, to check the order of what happened |
| 2.1 | Two correlation ids, causation chain | Grafana MCP (span attribute `messaging.message.correlation_id`) | The ids on the stored events, read in pgAdmin today |
| 2.2 | Where the trace breaks, and that the correlation still holds | Grafana MCP (two traces) | The correlation ids on the events. The missing `traceparent` header is on the broker only: Kafka UI |
| 3.1, 3.3, 3.4 | A command that appended nothing | Grafana MCP (`command.handle` spans) | The stream, to show its version didn't move |
| 3.2 | Same checkout URL, `202` on a late cancel | The shop and Swagger | none |
| 3.5 | Duplicates absorbed: one `PaymentCaptured` per order | Grafana MCP (two `handle PaymentAuthorized` spans) | The events of the payment stream |
| 4.1 | Published twice, subscription restarted from its checkpoint | Grafana MCP (error span) | The checkpoint of `payments-external`. The two publications are on the broker only: Kafka UI |
| 4.2 | Events stored, checkpoints don't move, lag grows | Grafana MCP (lag metric, errors, logs) | The checkpoints, compared with the last stored event |
| 4.3 | Message in `shipments-requests-dlt` | Grafana MCP (**Dead letters** metric gives queue and type) | The message itself is on the broker only: Kafka UI |
| 4.4 | A view stops after one event, no dead-letter queue | Grafana MCP (`project …` span, lag) | The checkpoint, and the event at the next position |
| 5.1 | `412` from an old version | Swagger, Grafana MCP (**Append conflicts**) | none |
| 5.2 | Version conflicts, retries, either end state | Grafana MCP (repeated spans) | The order stream, to show the end state was reached once |
| 5.3 | Slow view, `503`, `304` | Swagger, Grafana MCP (lag) | none |
| 6.1, 6.2, 6.3 | Compensation, refused capture, expiry | Grafana MCP (spans, **Capture failed**, **Money lost**) | The events, to read `OrderCanceled` with `paymentStatus` and `shipmentStatus`, and `FailPaymentCapture` |
| 8.1 | Revenue higher than captured money | Grafana MCP (`ecommerce.order.revenue`, recorded by `OrderMetrics` on `OrderPaymentCaptured`, `orders/OrderMetrics.java:66`) | The `PaymentCaptured` events to compare with, and the checkpoint of the subscription that feeds `OrderMetrics` |
| 8.2 | One answer with Grafana MCP only, one with the order's timeline | Grafana MCP | The events of all streams of one order, joined with their spans |
| 9.x | Tests | The code | none |

## What follows

- One gap repeats in almost every scenario: **the events of a stream, with their metadata**. Today only pgAdmin shows them, and only on the PostgreSQL store. `EventStore.read` already returns them on every store.
- The second gap is **the checkpoints next to the store's last position** (4.1, 4.2, 4.4, 8.1). `SubscriptionCheckpointRepository` gives the checkpoints (`Checkpoint(transactionId, position)`). `EventStore` has no call that gives the store's last position, and the lag metric `eventdriven.subscription.lag` is a time, not a position (`core/eventstore/EventStoreObservations.java:129`). Showing how far behind a subscription is in events needs a new read.
- The third is **one order across its streams** (1.3, 8.2). The order's events carry the ids of the other streams: `OrderPaymentAuthorized` and `OrderPaymentRetried` carry `paymentId`, `OrderStockReserved` carries `shipmentId`, and the order id is derived from the cart id (`orders/OrderEvent.java`, `OrderSaga.java:43`). So the timeline can find all four streams from the order stream alone.
- Messages on the broker (headers, duplicates, dead letters) are a gap the app can't close through `MessageBus`. Kafka UI and the RabbitMQ management UI cover them for people. Reading them for an agent needs broker-specific code or a third-party MCP for Kafka only.
- The views add nothing an agent needs: the HTTP API returns them.
- Claude's earlier `viewDocument`, `deadLetters` and `ordersStuckFor` don't follow from the scenarios. Withdrawn.
