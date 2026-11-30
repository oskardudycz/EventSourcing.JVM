# Articles

Read on 27 November 2026 by Claude in the main session. The full texts as read are in `sources/`.

## Not read: HTTP 403

These three pages answered HTTP 403 Forbidden to a direct download and to the fetch tool. Nothing from them is in these notes. To use them, save each page as HTML or PDF into this folder.

- https://medium.com/ssense-tech/exploring-advanced-error-handling-patterns-with-event-driven-architecture-part-i-e2f37741d904
- https://medium.com/ssense-tech/exploring-advanced-error-handling-patterns-with-event-driven-architecture-part-ii-235bb72cfa19
- https://levelup.gitconnected.com/error-handling-in-event-driven-systems-1f0a7ef2cfb7

## Oskar's articles linked in the README

| Article | Main point | What the sample shows of it |
|---|---|---|
| [What texting your Ex has to do with Event-Driven Design?](https://event-driven.io/en/what_texting_ex_has_to_do_with_event_driven_design) (guide "Handling errors in event streams", 1/5) | A wrong event can't be taken back. Options, in order: think up front and test; edit before it is published (outbox delay); delete from the broker (bad idea, maybe read already); compensate, like a correcting invoice. | Compensation: `OrderCanceled` carries `paymentStatus` and `shipmentStatus`, and the saga sends `CancelPayment` or `ReleaseStock`. The event store is the outbox. Contract tests catch a changed message shape. |
| [No, it can never happen!](https://event-driven.io/en/no_it_can_never_happen/) (same guide, 2/5) | The hotel checkout that got stuck because one module never answered, and blocked the night audit. Ask the business "Okay, so how often?". Treat errors as requirements, give users a corrective action, avoid dead ends. | Deadlines and workers (`PaymentTimeoutWorker`, `AuthorizationExpiryWorker`, `UnpaidOrdersWorker`), "Retry payment", "Cancel order", failure events instead of exceptions (`CaptureGatewayClient`). |
| [Saga and Process Manager](https://event-driven.io/en/saga_process_manager_distributed_transactions) | No distributed transactions. A saga is a stateless dispatcher that sends commands built from event data only. When the event lacks data, the aggregate answers with its own event (the "trick"). Avoid a frozen workflow: try/catch → failure event, a background worker on max processing time, a manual compensation as the last resort. | `OrderSaga` has no state. `PackageWasSent` → `RecordOrderPackageSent` → `OrderPaymentDue` carries the `paymentId` → `CapturePayment`. The three workers. |
| [Internal and external events](https://event-driven.io/en/internal_external_events/) | Exposing internal events leaks abstractions: the colleague who sums `ProductItemAdded` and forgets `ProductItemRemoved` overcharges customers. Publish enriched summary events on `-external` channels. Build the external event from the state at the internal event's stream position, to avoid race conditions. Document events as API (AsyncAPI, EventCatalog, Markdown). | Forwarders, summary projections, the `summary.getVersion() >= streamPosition` guard, channels `<module>-external`, `-requests`, `-responses`, `-internal`, Springwolf and EventCatalog. |
| [Events should be as small as possible, right?](https://event-driven.io/en/events_should_be_as_small_as_possible) | "As small as possible, but not smaller." Events are public API. Granular internal events published outside create a distributed monolith. Map several internal events to one external one. | `PaymentFailed` stands for three internal events. `ShipmentFailed` for two, with the reason. External events carry only what readers use. |
| [Predictable identifiers](https://event-driven.io/en/predictable-identifiers-enabling/) | URNs let a generic module (payments) answer any requester without knowing it: the routing key comes from the URN, and the requester binds its queue with a pattern. The URN also works as an idempotency key and for webhook correlation. | `referenceId` = `urn:ecommerce:order:42-1` → routing key `ecommerce.order.42-1`, queue `orders-payments-responses` bound with `ecommerce.order.*`. Derived ids in the saga. |
| [Long-polling](https://event-driven.io/en/long_polling_and_eventual_consistency/) | Move retries from clients to the server. Blind client retries DDoS-ed a backend during a demo. Retry with exponential backoff and jitter, but always with a deadline, to avoid hanging connections and pool exhaustion. Not a default; consider push and UX first. | `LongPolling` (up to one second), `ConditionalRead` with `If-None-Match`, `304`, `503` with `Retry-After: 1`, htmx polling every second, virtual threads. |

The guide "Handling errors in event streams" on event-driven.io has five steps. The README links only the first two. Step 3 is "Fixing bugs in Event Sourcing is hard, for real?".

## "Preventing and Fixing Bad Data in Event Streams", parts 1 and 2, by Adam Bellemare (Confluent blog)

Read from <https://www.confluent.io/blog/shift-left-bad-data-in-event-streams-part-1/> and <https://www.confluent.io/blog/shift-left-bad-data-in-event-streams-part-2/>. The Medium copies of the same articles answered HTTP 403.

Part 1 starts with batch processing: there, bad data is cut out and reprocessed, a "full_refresh" in dbt's terms, and the takeaway is that this doesn't transfer to immutable streams. He also warns about side effects: decisions made on bad data, such as a car repossessed by mistake, may not be reversible, and how to undo them "is primarily a business problem. What does your business do if it makes a bad decision with bad data? Apologize? Refund?".

Strategies, in his order: **prevention** (schemas, tests, validation, "fail fast and gracefully"), **event design** (events that let you issue corrections), and **rewind, rebuild and retry** ("when all else fails").

His eight types of bad data, and the prevention he gives for each:

| # | Type | His example | His prevention |
|---|---|---|---|
| 1 | Corrupted data | faulty serializer, bytes can't be read | tests of serializers |
| 2 | Event has no schema | JSON with implicit conventions | use Avro, Protobuf or JSON Schema |
| 3 | Invalid schema | Schema Id points to no schema, or to another registry | schema registry, tests |
| 4 | Incompatible schema evolution | deserializable but not mappable to what the consumer expects | evolution rules, CI checks |
| 5 | Logically invalid value | an array in `first_name`, a null in a non-null field | strict schema |
| 6 | Logically valid, semantically wrong | Bobby Tables as a first name, an order with a negative cost | producer tests, exceptions, data quality rules (CEL in data contracts) |
| 7 | Missing events | nothing produced, or only part of it | integration tests: produce inputs, check outputs |
| 8 | Events that shouldn't have been produced | duplicates that look like new facts: a delta "add 1", an ad click, an order with its own new `order_id` shipped and billed twice | idempotent production fences out retries only; test the producer logic |

On dead-letter queues: "Approach DLQ usage with caution." A DLQ works best when "each event is completely independent" and "ordering is not important". Otherwise consumers see "an error-free, yet incomplete, stream of data".

Event design: **state events** carry the whole entity, can be compacted, and are fixed by publishing the correct state again ("fix it once, fix it right"). **Delta events** "describe a change or an action", can't be compacted, and every delta matters. To fix bad deltas there are two ways: **build forward**, adding new deltas that undo the bad ones ("very hard to accomplish in practice", because you must know each consumer's logic, and "a package, once sent, can't be unsent"), or **rewind, rebuild and retry**. He notes that "deltas are popularly used as the basis of event sourcing" and recommends deltas between services only "if you own both the producer and the consumer". **Hybrid events** carry the delta and the new state (`debitAmount: 100, newTotal: 300`), with the guarantees of state events.

Rewind, rebuild and retry: rebuild from an external source of truth (a log file) or, when the topic is the only source, reprocess the bad topic into a new good topic, then move each consumer to it. That needs consumer snapshots aligned with input offsets, or a rebuild from the start, which works only if every input keeps its full history. "Doing it once will make you never want to do it again."

### How the sample relates to his points

- Type 1 and 3: an unreadable message, or a class outside the module's trusted packages (`java.lang.ProcessBuilder` in the README), is dead-lettered, never retried (`MessageFailureStrategy.retryUnlessUnreadable`).
- Type 2 and 4: the sample uses JSON with the type name in `__TypeId__`. No schema registry. The contract is kept by Strictland snapshots in the build, by the AsyncAPI documents and by `MessageMapping.register(oldName, ...)` transformations for old shapes.
- Type 6: `ShoppingCart` throws for a broken rule over HTTP; orders, payments and shipments ignore a command they can't use.
- Type 8: the saga derives the order id from the cart id, and the payment and shipment ids from the order id. So a repeated checkout event can't create a second order with a new id: the predictable id turns his worst duplicate into a no-op.
- DLQ caution and ordering: the Kafka bus dead-letters to `<queue>-dlt` per queue. A message replayed from there after the order moved on meets an idempotent decider, which ignores it.
- Deltas vs state: inside each module the events are deltas (Event Sourcing). Between modules, forwarders publish summary events built from a summary projection: closer to his state or hybrid events. The internal and external events articles argue the same split.
- Rewind and rebuild: the event store is the full history, so a view is rebuilt by resetting its checkpoint in `processor_checkpoints`. The README's limitation "A view can come back after a replay" is a real example of a rebuild going wrong.

## Context for each exercise, from event-driven.io

Read on 28 November 2026 by Claude in the main session, from the local copy of the blog (`~/repos/event-driven.io/content`), for step 6b. Oskar: "for each topic search for keywords and think about the explanations and deeper context (ofcourse without overwhelming)". Each exercise's "Why" takes two to four of these points, in plain words, and links the guide; the rest stays in the solution or out.

URLs: articles are `https://event-driven.io/en/<slug>/`, guides `https://event-driven.io/en/guides/<guide>/`.

### Exercise 1: `tools`

Guides: `documenting-eda`, `observability-auditability-and-tracing`. Articles: `documenting-event-driven-architecture`, `when-logs-and-metrics-arent-enough`.

- Events are public API, so they need documentation people can discover: who sends a message, who receives it, what it means. EventCatalog exists for that; the code is the source, the catalog is generated from it.
- One module's log tells a small part of a purchase. Metrics show *that* something is wrong (known unknowns: a growing queue, a lag), traces show *where and why* (a request's whole life across modules). Each tool answers a different question, so the exercise finds one purchase in each and says what each one shows.
- Sample README: "Seeing what happens: traces, metrics and logs", "Documenting the messages".

### Exercise 2: rename to `observability` (today `correlation`)

Oskar: "it's not correlation, but observability". Guide: `observability-auditability-and-tracing`. Articles: `when-logs-and-metrics-arent-enough`, `making-your-system-observability`, `why-to-measure-and-make-our-system`, `set_up_opentelemetry_wtih_event_sourcing_and_marten`.

- Logs are fragmented: you stitch them together by hand. Dashboards and alerts cover known unknowns, things we expect can go wrong. Traces let you ask new questions of the running system, for the unknown unknowns. Guessing in production is "Guess Driven Development".
- Correlation tells everything that happened in one process or request; causation tells the step before, the parent that triggered this one. In OpenTelemetry a trace is the process and spans are the nested steps.
- Event Sourcing adds business facts: the ids stored in the events' metadata link technical traces to what the business saw. So there are two mechanisms, the trace context (`traceparent`) and the ids in metadata and headers, and they break separately. Ben's ticket is that case: the trace falls apart, the ids hold.
- Auto-instrumentation lacks your context. The sample's own spans carry the business: stream name, versions before and after, command type, customer id. Span names and attribute keys are a naming decision, like stream names.
- Telemetry is the system's output, so it is tested like any other output (Martin Thwaites' talk, "Test-Driven Instrumentation"). This links forward to exercise 10.
- Measuring costs money; measure what answers a business question (the indexing feature that was 90% of the cloud bill and used by one customer). The sample's business metrics (`OrderMetrics`) are that idea.
- Sample README: "Seeing what happens" (what a trace shows, correlation and causation ids, the customer id, business metrics, alerts, testing it).
- What changes: folder `e02_observability`, the scenario name `observability` in `Scenarios.java`, the Compose and Gradle commands, the test class names, the kit README, the spec's and plan's names. The exercise keeps Ben's broken trace and adds the metrics and alerts side: which signal tells you something is wrong, which tells you why.

### Exercise 3: `idempotency`

Guide: `idempotency`. Articles: `idempotent_command_handling`, `deduplication-in-distributed-systems`, `outbox_inbox_patterns_and_delivery_guarantees_explained` (its idempotency part).

- Idempotent: running the same operation again leaves the same state. Duplicates come from retries: the broker keeps its at-least-once promise when an ack or a commit is lost, a producer resends after a timeout, a person clicks twice.
- Exactly-once delivery isn't on offer; exactly-once *processing* is what we build, from at-least-once delivery plus idempotent handling.
- Two ways: remember handled message ids (a dedup store: extra write, needs a transaction, grows) or decide from business state (the decider sees the payment is already authorized). Oskar recommends business logic, because it depends on the business rules; upserts are idempotent by design.
- Ignoring a duplicate is not an error: an exception or an error result gives the caller a bad experience for a request that already worked. The command decides nothing.
- Predictable ids make it work across modules: the sender generates the id (the order id from the cart id, the payment id from the order id), so a repeat lands on what already exists.
- Kafka leaves deduplication to the consumer; SQS FIFO and Azure Service Bus dedupe in a time window. That is why the consumer has to be idempotent anyway.
- Sample README: "The order decides, the saga only translates", "Where the steps come from", "Delivering messages reliably".

### Exercise 4: `delivery-guarantees`

Guides: `delivery-guarantees-outbox-and-inbox-patterns`, `handling-errors-in-event-streams`, `events-ordering`. Articles: `outbox_inbox_patterns_and_delivery_guarantees_explained`, `checkpointing_message_processing`, `requeuing_roulette_in_messaging`, `rebuilding_read_models_skipping_events`.

- Three guarantees: at-most-once (lose it, no duplicates), at-least-once (never lose it, may handle twice), exactly-once (very hard, needs idempotency anyway).
- Outbox: store the state and the message in one transaction, publish later, so a broker outage loses nothing. In Event Sourcing the event store is the outbox: the forwarders read it from their checkpoints. Inbox: store first, ack, then handle.
- Checkpointing: a processor stores its last handled position, like a game's level code. Crash after handling and before storing the checkpoint, and the message is handled again. Global ordering (position plus transaction id) makes "already handled" detectable.
- Order: a store subscription keeps the order, so one event it can't handle stops it (the stuck subscription). A broker queue moves a failing message aside to a dead-letter queue and goes on, which loses the order for that key. Requeuing "roulette" breaks the order of causally related messages; unrelated ones can go in parallel.
- Dead letters need a person: the rebuild article's lesson is that sometimes the answer is to let go, record it and look at it, rather than block everything.
- Sample README: "Delivering messages reliably", "Channels and queues", the alerts **Views falling behind** and **Dead letters**.

### Exercise 5: `concurrency-and-consistency`

Guides: `optimistic-concurrency`, `eventual-consistency`. Articles: `optimistic_concurrency_for_pessimistic_times`, `how_to_use_etag_header_for_optimistic_concurrency`, `long_polling_and_eventual_consistency`, `dealing-with-eventual-consistency`.

- Optimistic concurrency: write with the version you read; a conflict fails instead of overwriting. On the web API the version is the `ETag`, sent back in `If-Match`; a stale one gets `412`. Two tabs on one cart is that case ([ShoppingCartsController.java:69](../../../src/main/java/io/eventdriven/ecommerce/shoppingcarts/ShoppingCartsController.java#L69), [CommandHandler.java:96](../../../src/main/java/io/eventdriven/core/commands/CommandHandler.java#L96)).
- A person's stale command isn't retried, because a person has to look again; a machine's conflict is retried by `CommandHandler` ([CommandHandler.java:31](../../../src/main/java/io/eventdriven/core/commands/CommandHandler.java#L31)).
- A slow view: read your own write with long polling, moving the retries from the client to the server, always with a deadline; not a default, push and UX come first.
- The ordering part of this exercise moved to exercise 6 on 29 November 2026 (see below).
- Sample README: "The web API and the shop" (ETags, long polling), "When a step fails".

### Exercise 6: `ordering` (new)

Read on 29 November 2026 by Claude in the main session, from the local copy of the blog. Oskar asked "where are the exercises for race conditions and ordering?" and to read `dealing_with_race_conditions_in_eda_using_read_models`, `strict_ordering_in_event_handling`, `requeuing_roulette_in_messaging`, `predictable-identifiers-enabling` and `ordering-grouping-and-consistency`, so that "those exercises contain that stuff explained and users understanding it in a consistent way", with links to the code and to the articles, "especially in solutions". Each point below says which task it explains and where the sample does it, checked in the code on 29 November 2026.

Guide: `events-ordering` (<https://event-driven.io/en/guides/events-ordering/>). It opens with Igor's case: "A shipment can be reported as delivered before your system has heard that it was sent." Its four articles are the first four above, read in that order. Also linked: `the-order-of-things-why-you-cant`, `internal_external_events`, `dealing-with-eventual-consistency`, `lets_talk_about_positions_in_event_stores`, `ordering_in_postgres_outbox`, `kafka-consumers-under-the-hood-of`.

- **The department store** (task 23, Gaby; articles `strict_ordering_in_event_handling`, `dealing_with_race_conditions_in_eda_using_read_models`). Messaging works like a department store with many cash registers: first in, first out within one queue, nothing known between queues. "You won't get any ordering guarantee between different queues", so cross-module communication must not assume it. The order sends `AuthorizePayment` and `ReserveStock` at once ([OrderSaga.java:64](../../../src/main/java/io/eventdriven/ecommerce/orders/OrderSaga.java#L64)), and their answers come back on two channels, `payments-responses` and `shipments-responses`, in either order.
- **Rumours and facts** (task 23). "The events from external systems are rumours at best. We need to interpret them to make them (our) facts." The order turns each answer into its own event, `OrderPaymentAuthorized` and `OrderStockReserved` ([OrderDecider.java:47-79](../../../src/main/java/io/eventdriven/ecommerce/orders/OrderDecider.java#L47-L79)), and "we're making a chaotic outside world linear based on the order of our observations": the order stream's `stream_position` is that order.
- **Wait for what you need, and decide in business logic, not in a projection** (task 23). The article's payment verification gathers partial data and decides once it has both pieces, and warns that a projection that decides has become a process manager. The order keeps `PaymentProgress` and `ShipmentProgress` ([Order.java:19-20](../../../src/main/java/io/eventdriven/ecommerce/orders/Order.java#L19-L20)) and confirms when both are in ([OrderDecider.java `progress`](../../../src/main/java/io/eventdriven/ecommerce/orders/OrderDecider.java#L164)); no view decides anything.
- **Clear rules for conflicts, and the cost of rolling back** (tasks 23a Hugo, 23b Ivy). The approach works when "you have clear business rules for conflicts" and struggles when "rollback costs are high". A late answer about something the order no longer wants needs a rule: the money is released with `OrderPaymentReleaseRequested` and `CancelPayment` ([OrderDecider.java:53-57](../../../src/main/java/io/eventdriven/ecommerce/orders/OrderDecider.java#L53-L57), [OrderSaga.java:239](../../../src/main/java/io/eventdriven/ecommerce/orders/OrderSaga.java#L239)), and after Fix 5 the stock the same way with `OrderStockReleaseRequested` and `ReleaseStock`. Before Fix 5 a late `StockReserved` for a canceled order returned no events, and the stock stayed held (found on 29 November 2026).
- **Summary events answer "is this remove before its add?"** (task 23c; article `strict_ordering_in_event_handling`, Ben's question, and `internal_external_events`). "Doctor, it hurts when I bend my arm this way. Then don't bend it this way": publish what other modules need, one summary event, not each internal step. The cart publishes one external `ShoppingCartCheckedOut` with the products and the total ([ShoppingCartExternalEvent.java:13](../../../src/main/java/io/eventdriven/ecommerce/shoppingcarts/external/ShoppingCartExternalEvent.java#L13)), never its adds and removes, so orders can't see them out of order.
- **Timestamps lie; a revision doesn't** (task 23d; articles `strict_ordering_in_event_handling`, `lets_talk_about_positions_in_event_stores`, `ordering_in_postgres_outbox`). Clocks drift between nodes, and a timestamp can't tell you what is missing. A logical clock can: a revision that grows by one with each change of one record is gapless, so revision 5 after revision 3 says one is missing. Optimistic concurrency gives that revision for free: the stream version, which the web API shows as the `ETag`. "Global positions … are monotonic but may have gaps", so they order events but can't show that one is missing. In the sample, `stream_position` is the revision; `global_position` comes from a PostgreSQL sequence ([PostgreSQLEventStore.java:69](../../../src/main/java/io/eventdriven/core/eventstore/postgresql/PostgreSQLEventStore.java#L69)), which is taken before the commit and not given back on a rollback, so it has gaps and can commit out of order. That is why a subscription reads in `(transaction_id, global_position)` order, only below `pg_snapshot_xmin(pg_current_snapshot())` ([PostgreSQLSubscription.java:32-34](../../../src/main/java/io/eventdriven/core/eventstore/postgresql/PostgreSQLSubscription.java#L32-L34)), the trick from `ordering_in_postgres_outbox`. The cart's forwarder uses the revision as a guard: it fails with "Summary of shopping cart … has not reached position N yet" instead of publishing a summary that missed the event ([ShoppingCartExternalEventForwarder.java:56-62](../../../src/main/java/io/eventdriven/ecommerce/shoppingcarts/external/ShoppingCartExternalEventForwarder.java#L56-L62)).
- **Queue order and processing order** (tasks 23e, 23f; article `requeuing_roulette_in_messaging`). "We actually have two orders in messaging systems": the order messages were put in the queue, and the order they are processed. One consumer per queue keeps both the same; more consumers give throughput and lose the order. That is fine for messages that aren't *causally related* (deposits to different accounts) and wrong for those that are (a withdrawal after its deposit). In the shop, the warehouse's `ConfirmPackageSent` and `DeliverPackage` for one shipment are causally related, and nothing makes the second wait for the shop's answer to the first ([SandboxWarehouse.java:139-156](../../../src/main/java/io/eventdriven/ecommerce/shipments/sandbox/SandboxWarehouse.java#L139-L156)). Both go on `shipments-internal` with the shipment's key ([ShipmentsConfig.java:52-54](../../../src/main/java/io/eventdriven/ecommerce/shipments/ShipmentsConfig.java#L52-L54)). If `DeliverPackage` is handled first, the decider decides nothing, because the shipment isn't `Sent` yet ([ShipmentDecider.java:58-62](../../../src/main/java/io/eventdriven/ecommerce/shipments/ShipmentDecider.java#L58-L62)), and the delivery is lost without an error. Today one consumer per queue prevents it.
- **Requeuing roulette** (task 23e; article `requeuing_roulette_in_messaging`). Putting a failed message back in the queue hopes it lands before the next one. RabbitMQ puts it back "to its original position in its queue, if possible", otherwise closer to the head, and an immediate requeue can spin the same messages hundreds of times a second while the rest waits. The sample never requeues: on RabbitMQ a failed message is retried inside the listener, then rejected without requeue to its `-dlq` ([RabbitMQMessageBus.java:390](../../../src/main/java/io/eventdriven/core/messaging/rabbitmq/RabbitMQMessageBus.java#L390), [:422-430](../../../src/main/java/io/eventdriven/core/messaging/rabbitmq/RabbitMQMessageBus.java#L422-L430)); on Kafka `DefaultErrorHandler` seeks back to the same record, then publishes it to `<queue>-dlt` and goes on ([KafkaMessageBus.java:444-460](../../../src/main/java/io/eventdriven/core/messaging/kafka/KafkaMessageBus.java#L444-L460)). After a dead letter the order for that key is gone, which exercise 4 shows.
- **Grouping** (tasks 23e, 23f; article `ordering-grouping-and-consistency`). Grouping processes related messages one by one and different groups in parallel: SQS FIFO by message group id, Azure Service Bus by sessions, Kafka by partition. Kafka sends one key to one partition, and one partition to one consumer of a group, so parallelism is only across partitions; it doesn't requeue, it rewinds the offset (`kafka-consumers-under-the-hood-of`). RabbitMQ has no native grouping: a queue per group, or a consistent-hash exchange by key. Grouping costs throughput, and "a slow task in one group delays all subsequent tasks in that group". The sample's Kafka key is the routing key ([KafkaMessageBus.java:233](../../../src/main/java/io/eventdriven/core/messaging/kafka/KafkaMessageBus.java#L233)), kept when the routing consumer copies a record into the queue's topic (:414), with 3 partitions (:96); its listener containers set no concurrency (:518-528), and RabbitMQ's `SimpleMessageListenerContainer` keeps its default of one consumer ([RabbitMQMessageBus.java:410](../../../src/main/java/io/eventdriven/core/messaging/rabbitmq/RabbitMQMessageBus.java#L410)).
- **You can't have both speed and ordering** (tasks 23e, 23f; `the-order-of-things-why-you-cant`). Igor's case shows both sides: with one consumer his delivery waits behind the slow send, and so does every other shipment on that queue; with two, nothing waits, and his delivery is lost.
- **Predictable ids correlate whatever arrives, whenever** (tasks 23, 23a, 23b; `predictable-identifiers-enabling`, `dealing-with-eventual-consistency`). The order knows its payment and shipment ids before any answer, because they are derived from the order id ([Order.java:76](../../../src/main/java/io/eventdriven/ecommerce/orders/Order.java#L76), [Shipment.java:64](../../../src/main/java/io/eventdriven/ecommerce/shipments/Shipment.java#L64)), and a retried payment gets the next attempt's id ([OrderDecider.java:132](../../../src/main/java/io/eventdriven/ecommerce/orders/OrderDecider.java#L132)). So an early or a late answer lands on the right order, and an answer about an older attempt is ignored ([OrderDecider.java:53](../../../src/main/java/io/eventdriven/ecommerce/orders/OrderDecider.java#L53)); exercise 3 (16.4) shows that last part, so exercise 6 links it instead of repeating it.
- **Fixes when order matters** (task 23f; all four articles). Three ways, each with a cost: keep one consumer or group by key (order, less throughput); accept the facts in any order and keep what they say, the phantom record (more states to handle); or put a gapless revision on the messages and wait for the missing one (the sender has to provide it, and the receiver keeps pending messages).
- Sample README: "Channels and queues", "Delivering messages reliably", "The order decides, the saga only translates", the store's subscriptions paragraph.

For the solutions: each task's answer links the article that explains it, as listed above, and the code with file and line.

### Exercise 7: `compensation-and-deadlines` (was 6)

Guides: `distributed-processes`, `handling-errors-in-event-streams`. Articles: `saga_process_manager_distributed_transactions`, `event_driven_distributed_processes_by_example`, `no_it_can_never_happen`, `what_texting_ex_has_to_do_with_event_driven_design`. Already summarised in the table at the top of this file.

- No distributed transactions; each step commits on its own and a failure later is undone by a compensating step, like a correcting invoice. A wrong event can't be taken back.
- Avoid a frozen process: a failure becomes an event, a deadline worker acts when an answer never comes, and a person gets a corrective action ("Retry payment", "Cancel order"). Ask the business "Okay, so how often?" instead of "it can never happen".
- Reserve first, charge last: the order of the steps decides what compensation costs.
- Sample README: "Cross-module processes with compensation", "Reserve first, charge last", "When a step fails".

### Exercise 9: `incidents` (was 8)

Guides: `observability-auditability-and-tracing`, `handling-errors-in-event-streams`. Articles: `when-logs-and-metrics-arent-enough` (the step-by-step investigation: from the symptom on a dashboard, to the spans, to the attribute that explains it), `no_it_can_never_happen`, `fixing-bugs-in-event-sourcing-is-hard`.

- An incident starts with a symptom, not a cause. The investigation in the first article is the model: symptom, then narrow down with traces and attributes, then check whether it's one case or systemic, then fix.
- Bugs, bad data and stuck processes aren't edge cases; in Event Sourcing you fix data by a correcting event, not by editing the past.
- The agent is a fast assistant that is wrong in a confident voice: every claim needs the query or span that shows it.

### Exercise 10: `tests` (was 9)

Guides: `testing`, `observability-auditability-and-tracing`. Articles: `testing_event_sourcing`, `testing_event_driven_projections`, `testing_asynchronous_processes_with_a_little_help_from_dotnet_channels`, `behaviour_driven_design_is_not_about_tests`, `making-your-system-observability` (Test-Driven Instrumentation).

- Given past events, when a command, then new events: business logic tests read as the behaviour. Behaviour-driven design keeps the focus on behaviour, not on a test DSL.
- Asynchronous processes: don't poll and sleep; wait until the handlers processed what was published (the sample's catch-up).
- Telemetry is output: a test checks the spans and metrics, so a lost `traceparent` fails a test before it fails an investigation. That is the exercise's `expectCorrelatedTrace` failing while `expectCausation` passes.
- Sample README: "Testing the application", "Seeing what happens" › "Testing it".
