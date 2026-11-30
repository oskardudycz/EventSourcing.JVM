# E-commerce sample: instructions for agents

This folder is the e-commerce sample: an online shop built with Event Sourcing on the JVM, split into four modules (shopping carts, orders, payments, shipments) that talk through a message bus. People open it in the workshop "Light and dark side of event-driven architecture" and ask you to find, explain and diagnose what the running shop does. The exercises are in `workshop/`.

These instructions are for helping workshop attendees diagnose the running shop. When you are asked to change the sample's code, tests or documentation, follow the repository's root `AGENTS.md` instead, and ignore the rule about `Scenarios.java` and the solutions below.

## How to answer

- Answer from evidence. For each claim, say which tool call or file shows it: the TraceQL query and the span, the SQL query and the rows, the topic and the record's headers, the catalog page.
- If no tool shows it, say so, and say what would show it. Don't fill the gap with what the code usually does.
- An HTTP request starts a new trace and a new correlation id. A command from outside the shop, such as the sandbox provider's or warehouse's answer or a worker's timeout, takes over the trace and the correlation id of the last event in the stream it changes. So the events it causes join that stream's flow, and its own trace holds only the request.
- Commands aren't stored. Their ids are on the spans (`messaging.message.id`, `messaging.message.correlation_id`, `messaging.message.causation_id`), not in the database.
- Every server below is read-only. Don't try to change data. When a message has to be sent again, tell the person to do it in Springwolf UI (<http://localhost:8080/springwolf/asyncapi-ui.html>), with the message's `correlationId`, `causationId` and `customerId` in its headers, so it joins the flow it belongs to.
- While you diagnose, don't read `src/main/java/io/eventdriven/ecommerce/workshop/Scenarios.java` or the exercises' `SOLUTION.md` files in `workshop/`. They name the faults and the answers, so reading them spoils the exercises. When you search the repository, leave them out. Diagnose from what the running shop shows. Claude Code (`.claude/settings.json`), Codex (`.codex/config.toml`) and OpenCode (`opencode.json`) deny reading them in a session started in this folder; to change them, start the session at the repository root.

## Where the documentation is

- `README.md`: what the sample does and why, the purchase flow, the order's states, the channels and queues, the alerts.
- `eventcatalog/domains/`: the modules, their messages, who sends and who receives each one, the teams and the ubiquitous language of each module.
- `eventcatalog/specs/`: the OpenAPI documents of the web API and the AsyncAPI documents of the channels. The running app serves the same at `/v3/api-docs/<module>` and `/springwolf/docs/<module>`.

## The MCP servers

The workshop's Docker Compose profiles start them; nothing else needs installing.

### `grafana`: traces, metrics, logs and alerts

Grafana MCP (read-only). Use `search_tempo_traces` and `get_tempo_trace` for traces, `query_prometheus` for metrics, `query_loki_logs` for logs and `alerting_rules_read` for the alerts. The data sources' UIDs are `tempo`, `prometheus` and `loki`.

- A purchase's spans: `{ span.eventdriven.stream.name = "Order-<order id>" }`. The stream names are `ShoppingCart-<id>`, `Order-<id>`, `Payment-<id>` and `Shipment-<id>`, where `<id>` is the part after the last `:` of the URN, for example `Order-1f0c…-1` for `urn:ecommerce:order:1f0c…-1`.
- One flow: `{ span.messaging.message.correlation_id = "<id>" }`. One message: `{ span.messaging.message.id = "<id>" }`. These match the `handle` spans and the command spans under them. The broker's `send`, `process` and `receive` spans carry only `correlationId`, so open the trace to see the hops.
- Other span attributes: `eventdriven.processor.name` (the class, such as `OrderStatuses`; the logs, the metrics and `processor_checkpoints` use the subscription's name, such as `order-statuses`), `eventdriven.command.type`, `eventdriven.stream.version.before` and `.after` (equal when a command appended nothing), `messaging.destination.name`, `messaging.dead_lettered`, `customerId`.
- Metrics: `eventdriven_subscription_lag_max_milliseconds` and `eventdriven_subscription_failed` (1 while a subscription is failed on an event it keeps retrying; both by `eventdriven_subscription_name`), `eventdriven_event_appending_count_total` (by `eventdriven_event_type`), `messaging_dead_lettered_total` (by `messaging_destination_name`: a queue, or a store subscription that set an event aside), `messaging_routing_failed` (1 while a Kafka routing consumer is failed on a message, by `messaging_consumer_group_name`), `ecommerce_order_revenue`.
- Logs: `{service_name="e-commerce"}`. A store subscription that fails logs "Subscription '<name>' failed; it continues from its checkpoint in <n> ms", and after three failures on the same event in a row either "Subscription '<name>' dead-lettered the event at <checkpoint> after 3 attempts; it goes on with the next one", when the failure happens the same way every time, or "Subscription '<name>' is failed on the event at <checkpoint> after 3 attempts; it keeps retrying it".

### `postgres`: stored events, views and checkpoints

Postgres MCP Pro in restricted mode, logged in as a read-only user. Use `execute_sql`.

- `messages`: one row per event, with `stream_id`, `stream_position`, `global_position`, `transaction_id`, `message_type` (the Java class, for example `io.eventdriven.ecommerce.orders.OrderEvent$OrderPlaced`), `message_id`, `message_data` and `message_metadata` (`correlationId`, `causationId`, `customerId`, `traceId`, `spanId`).
- `subscription_dead_letters`: the events a store subscription set aside, with `subscription_name`, `transaction_id`, `global_position`, `stream_id`, `message_id`, `message_type`, `reason` and `dead_lettered_at`.
- `processor_checkpoints`: each store subscription's `last_processed_transaction_id` and `last_processed_position`. A subscription reads events in `(transaction_id, global_position)` order, so the event it waits on is the first one after its checkpoint in that order.
- The views: `order_status`, `customer_order`, `pending_order`, `order_awaiting_payment`, and the views of the other modules. They are tables, so `list_objects` with `object_type` `table` lists them.

### `kafbat`: Kafka topics, messages and consumer groups

Kafbat UI's MCP (read-only cluster). The cluster is `e-commerce`.

- `getTopicMessagesV2` reads a topic's records with their headers, for example with `mode` `EARLIEST` and a `stringFilter` with an order or payment id: `messageId`, `__TypeId__`, `correlationId`, `causationId`, `customerId`, `traceparent`, and `baggage` with the same three ids.
- A channel is a topic, for example `payments-responses`. A queue is a consumer group, for example `orders-payments-responses`. A message that failed three times is in `<queue>-dlt`, for example `shipments-requests-dlt`, with the reason in the `kafka_dlt-exception-message` header.
- `getConsumerGroupsPage`, with a `search` for the queue name, shows how far each queue is behind (`consumerLag`).

### `rabbitmq`: RabbitMQ queues

The RabbitMQ MCP server, without the tools that change anything. Connect first with `rabbitmq_broker_initialize_connection`: `broker_hostname` `rabbitmq`, `port` `5672`, `use_tls` `false`, `username` `guest`, `password` `guest`.

- `rabbitmq_broker_list_queues` and `rabbitmq_broker_get_queue_info` show the queues and their depths. A queue is named after its module and channel, for example `orders-payments-responses`.
- `rabbitmq_broker_get_messages` reads messages of a queue. Always use `ackmode` `ack_requeue_true`, so the messages stay in the queue. A message's headers are `__TypeId__`, `correlationId`, `causationId`, `customerId`, `traceparent`, and `baggage` with the same three ids; its `message_id` property is the message id. A dead letter is in `<queue>-dlq`; only its `x-death` header says why, without the exception text.
- RabbitMQ keeps no consumed messages. What a queue already delivered is only on the spans.
