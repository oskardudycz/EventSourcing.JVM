# Existing MCP servers and browser tools, per data source

Checked on 28 November 2026, after Q35 in `../qa.md`. Web searches by Claude in the main session; the primary pages were read by a fetch subagent, which quoted them. Nothing here is decided: each source is discussed with Oskar.

What the attendees and their agent have to reach comes from `../agentic-diagnosis/solving-paths.md`: traces, metrics and logs; the documentation; the stored events with their data and metadata; the subscriptions' checkpoints; the messages on the broker; the app's code and configuration.

## Traces, metrics, logs, alerts

- Browser: Grafana (in the sample).
- MCP: [grafana/mcp-grafana](https://github.com/grafana/mcp-grafana), official, v2.4.0. Details in `../mcp-and-visualisation/findings.md`.

## Stored events, views and checkpoints (PostgreSQL, the workshop's event store, Q23)

Browser: pgAdmin (in Compose, profile `postgres-ui`). Other web UIs for PostgreSQL not checked yet.

MCP options:

| Server | What it gives | Read-only | Runs as | Source |
|---|---|---|---|---|
| [crystaldba/postgres-mcp](https://github.com/crystaldba/postgres-mcp) (Postgres MCP Pro) | `list_schemas`, `list_objects`, `get_object_details`, `execute_sql`, `explain_query`, `get_top_queries`, `analyze_*` | `--access-mode=restricted`: "Limits operations to read-only transactions", rejects SQL with `commit` or `rollback` | Docker image `crystaldba/postgres-mcp`; stdio, SSE (`/sse`) or Streamable HTTP (`/mcp`), "These transports have no authentication" | [README](https://raw.githubusercontent.com/crystaldba/postgres-mcp/main/README.md) |
| [googleapis/mcp-toolbox](https://github.com/googleapis/mcp-toolbox) (MCP Toolbox for Databases) | Named, parameterized SQL tools defined in `tools.yaml`, each with a `description` (`type: postgres-sql`, `statement: SELECT ...`); also prebuilt tools (`postgres-execute-sql`, `postgres-list-tables`, ...) | A tool with a fixed `SELECT` can't write. The documented read-only switch covers Cloud SQL and AlloyDB only, not a self-hosted PostgreSQL | Docker image `us-central1-docker.pkg.dev/database-toolbox/toolbox/toolbox:<version>` (README shows 1.18.0); MCP over HTTP at `/mcp`, stdio | [README](https://raw.githubusercontent.com/googleapis/mcp-toolbox/main/README.md), [prebuilt configs](https://mcp-toolbox.dev/documentation/configuration/prebuilt-configs/), [read-only](https://mcp-toolbox.dev/documentation/configuration/security/read-only/) |
| Reference `mcp/postgres` | Read-only SQL | Archived; its read-only mode could be bypassed with statements ending in `COMMIT` | Docker | [Docker Hub](https://hub.docker.com/mcp/server/postgres), [write-up](https://dev.to/grove_chatforest/the-postgresql-mcp-server-read-only-protection-that-wasnt-2m88) |

Not checked yet: whether Toolbox shows the tool `description` to the agent over MCP (the README shows it only through its SDKs), the Toolbox environment variables for a self-hosted PostgreSQL.

## Messages on the broker

Kafka:

- Browser: Kafbat UI ([kafbat/kafka-ui](https://github.com/kafbat/kafka-ui), v1.5.1).
- Kafbat UI has a **built-in MCP server**: "set the `mcp.enabled` flag to `true`", SSE at `http://hostname/mcp/sse` ([docs](https://ui.docs.kafbat.io/faq/mcp)). The docs list no tools, no read-only mode for MCP and no authentication. A cluster-level `KAFKA_CLUSTERS_0_READONLY` exists, not stated to apply to MCP ([properties](https://ui.docs.kafbat.io/configuration/misc-configuration-properties.md)). Needs a spike to see its tools.
- [confluentinc/mcp-confluent](https://github.com/confluentinc/mcp-confluent), v1.6.1: works with standalone Apache Kafka through a `direct` connection with `bootstrap_servers`; read and write tools ([docs](https://docs.confluent.io/cloud/current/ai/ai-tools/open-source-mcp-server.html)). Runs with `npx`, so Node.
- Community servers: [williajm/mcp-kafka](https://glama.ai/mcp/servers/williajm/mcp_kafka) (read-only by default), [CefBoud/kafka-mcp-server](https://cdn.jsdelivr.net/gh/CefBoud/kafka-mcp-server@main/README.md) (Docker image).

RabbitMQ:

- Browser: the management UI (in the Compose image, port 15672).
- [amazon-mq/mcp-server-rabbitmq](https://github.com/amazon-mq/mcp-server-rabbitmq): uses the AMQP and management endpoints of any broker by URL; mutative tools "disabled by default"; `rabbitmq_broker_get_messages` peeks at a queue "without consuming". Runs with `uvx` or `pip`, so Python; no Docker image for the server.

## The app's code and configuration (Spring)

- **Spring Tools MCP server**: runs "inside of the Spring Tools language server process", reached over HTTP; gives "the Spring specific facts that it knows about your projects" (classpath, Boot version, beans). Experimental, turned on in the Spring Tools preferences, and the project has to be open in a Spring Tools IDE (VS Code, Eclipse) ([Spring blog](https://spring.io/blog/2025/12/04/towards-spring-tools-5-part3/), [Microsoft blog](https://devblogs.microsoft.com/java/smarter-spring-development-in-eclipse-with-github-copilot/)). Project facts from the code, not the running app's data.
- **Spring AI MCP server starters**: a library to build an MCP server into an app ([docs](https://docs.spring.io/spring-ai/reference/api/mcp/mcp-server-boot-starter-docs.html)). Not a server on its own.
- [Dmitriusan/mcp-spring-boot-actuator](https://mcpservers.org/id/servers/dmitriusan/mcp-spring-boot-actuator): reads Actuator endpoints from outside; 1 star, Node (`../tools/proposal.md`).

## The documentation

- Browser: EventCatalog, Springwolf, Swagger.
- MCP: EventCatalog's built-in MCP needs SSR and a Scale licence; without it the agent reads the files (`../mcp-and-visualisation/findings.md`). Springwolf and Swagger serve AsyncAPI and OpenAPI JSON, which an agent can fetch by URL.

## Running MCP servers without Node or Python

- [Docker MCP Toolkit and Gateway](https://docs.docker.com/ai/mcp-catalog-and-toolkit/): runs MCP servers as containers and connects Claude Code (`docker mcp client connect claude-code`) and Codex. Needs Docker Desktop with the MCP Toolkit, or a manual install on Docker Engine. Not checked: whether the servers above are in its catalog.
- Otherwise each server runs as a container in the workshop's Compose file, and the agents connect by URL.
