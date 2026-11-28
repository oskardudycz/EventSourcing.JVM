# What each MCP server gives, per acceptance criterion

Researched on 28 November 2026 by a fresh-context subagent after Q44 in `../qa.md`, from the servers' source and docs; copied and shortened here by the main session. No server was run against the sample. Criterion numbers in the table are spec r1's.

## Summary

- **PostgreSQL (events, views, checkpoints):**
  - Postgres MCP Pro (`crystaldba/postgres-mcp`, 3.5k stars, image v0.3.0 from May 2025): free SQL through `execute_sql`; `--access-mode=restricted` validates each query with allowlists and runs it in `BEGIN TRANSACTION READ ONLY` (`safe_sql.py:986-1013`). Fixes #257 (`ts_stat`/`ts_rewrite` bypass) and #260 are on main only, not in the image. v0.3.0 has stdio and SSE only.
  - MCP Toolbox (`googleapis/mcp-toolbox` v1.18.0): named SQL tools with descriptions that reach the agent (`manifests.go:31-48`); default annotation is destructive, so set `readOnlyHint: true`; a self-hosted `postgres` source has no read-only switch (`IsReadOnly()` returns `false`).
  - Either one with a read-only PostgreSQL role.
- **Kafka:** Kafbat UI's built-in MCP turns every REST operation of 10 controllers into a tool named after its `operationId`, including `getTopicMessagesV2` with headers, `getConsumerGroupsLag`. `KAFKA_CLUSTERS_0_READONLY=true` blocks write tools over MCP (`McpSpecificationGenerator.java:47-49, 81-95, 103-137`). SSE only: Claude Code connects; Codex (`rmcp-client`) and OpenCode (`StreamableHTTPClientTransport`) need an SSE bridge, untested. Alternative: mcp-confluent (`consume-messages` returns headers, random group id, `--allow-tools`), Node only, no published image.
- **RabbitMQ:** amazon-mq/mcp-server-rabbitmq v4.0.0: `rabbitmq_broker_get_messages` peeks with `ack_requeue_true` and returns properties and headers (`x-death`); mutative tools off by default; Python (`uvx`/`pip`), `--http` for Streamable HTTP, no Docker image. Consumed messages are gone. Not confirmed: whether repeated peeks raise a quorum queue's delivery count.
- **Spring Tools MCP:** code facts from the IDE's language server (beans, request mappings, structure). Answers none of the criteria's gaps.

## Per criterion (r1 numbers)

| AC | Gap after Grafana MCP | Server and call |
|---|---|---|
| 8.1 purchase everywhere | events, views, checkpoints, broker | PG: `SELECT stream_id, stream_position, message_type, message_data, message_metadata FROM messages WHERE stream_id IN (...) ORDER BY global_position`; views; `processor_checkpoints`. Kafbat `getTopicMessagesV2` per channel |
| 9.1 docs only | none | agent reads catalog files, Springwolf and Swagger JSON |
| 10.1 agent's claims | event order | PG: the order stream by `stream_position` |
| 11.1 ids in metadata | where ids live | PG: `message_metadata->>'correlationId'`, `->>'causationId'`; commands are not stored, so their ids come from spans |
| 12.2 missing `traceparent` | broker headers | Kafbat `getTopicMessagesV2(topicName='payments-responses', stringFilter=<paymentId>)`; RabbitMQ: not possible |
| 13.x duplicates by hand | nothing appended | PG: `max(stream_position)` before and after |
| 14.1 charged twice? | one capture per payment | PG: `GROUP BY stream_id HAVING count(*) > 1` on captures; Kafbat: two records with one `messageId` |
| 15.2 published twice | checkpoint, two publications | PG `processor_checkpoints`; Kafbat or mcp-confluent on `payments-responses` |
| 16.2 outbox | checkpoints vs head | PG: checkpoints of `%-external` against `max(global_position)`, twice |
| 16.3-16.4 catch-up | broker lag | Kafbat `getConsumerGroupsLag`; RabbitMQ `get_queue_info` |
| 17.1 dead letter | message and reason | Kafbat on `shipments-requests-dlt` (`kafka_dlt-exception-message`); RabbitMQ `get_messages('shipments-requests-dlq')` (`x-death`, no exception text) |
| 18.2 stuck subscription | which event blocks it | PG: first event after the `order-statuses` checkpoint, ordered by `(transaction_id, global_position)` |
| 20.1 reverse order | order of answers | PG on Gaby's order stream |
| 22.x, 23.x, 24.1 compensation, refused capture, expiry | event data (`paymentStatus`, `shipmentStatus`, `dueAt`, `captureBefore`, reasons) | PG on the order and payment streams |
| 25.1, 26.1 incidents | any of the above | PG free SQL plus Kafbat or RabbitMQ |

## Not confirmed

Not run live. View table names derived from Spring's naming strategy (`order_status`, `customer_order`, ...). Stored `message_type` format. Whether restricted mode accepts `::text::bigint` casts and row comparisons. Toolbox `queryParams: {default_transaction_read_only: "on"}`. Whether Kafbat's `stringFilter` searches headers; `TAILING` over MCP. SSE bridge for Codex and OpenCode. Docker MCP Toolkit catalog.
