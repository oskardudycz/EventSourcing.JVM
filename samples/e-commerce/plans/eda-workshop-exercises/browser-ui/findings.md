# Browser UIs for PostgreSQL, Kafka and RabbitMQ

Researched on 28 November 2026 by a fresh-context subagent after Q44 in `../qa.md`; copied here by the main session. Nothing was run against the sample.

## Summary

- No mature open-source web UI covers PostgreSQL, Kafka and RabbitMQ together. Database consoles (WhoDB, DbGate, CloudBeaver, Adminer) cover PostgreSQL and other databases, not brokers. The only tool claiming both brokers, `navid-kianfar/queuepilot`, has 0 stars.
- Kafbat UI is Kafka only. Its built-in MCP server (`mcp.enabled: true`, SSE at `/mcp/sse`) exposes controllers implementing `McpTool`, including `MessagesController`; on a read-only cluster it allows GET operations plus `analyzeTopic`, `cancelTopicAnalysis`, `registerFilter` (`McpSpecificationGenerator.java`).
- Best PostgreSQL fit: **pgweb** (`sosedoff/pgweb`, MIT, 9,565 stars, v0.17.0 2025-11-22, commits July 2026): connection from `--url`/`DATABASE_URL`, no login unless `--auth-user`, `--readonly`, saved queries from mounted `.sql` files with `--queries-dir` (`-- pgweb: host="postgres" title="..." mode="readonly"`, `pkg/queries/metadata.go`), listens on 8081. Not tested: how nested JSONB renders in a cell.
- Runner-up: **WhoDB** (`clidey/whodb`, Apache-2.0, 0.139.0 2026-11-17): connection preloaded through `WHODB_POSTGRES` JSON; MCP only through its CLI; web read-only and saved queries not confirmed.
- Recommendation: pgweb + Kafbat UI + RabbitMQ management UI. Dead-letter topics and queues show as ordinary topics and queues.

## Table

| Tool | Covers | Image | Preconfigured connection | Read-only | Licence | Maturity |
|---|---|---|---|---|---|---|
| pgweb | PostgreSQL | `sosedoff/pgweb` | `--url`, bookmarks | `--readonly` | MIT | 9,565 stars |
| WhoDB | many databases, no brokers | `clidey/whodb` | `WHODB_POSTGRES` | CLI/MCP only confirmed | Apache-2.0 | 5,071 stars |
| CloudBeaver | SQL databases | `dbeaver/cloudbeaver` | `data-sources.json`, anonymous access env | flag, enforcement not confirmed | Apache-2.0 | 5,251 stars, heavier |
| DbGate | many databases | `dbgate/dbgate` | `CONNECTIONS=...` env | not confirmed | GPL-3.0 | 7,407 stars |
| Adminer | SQL databases | `adminer` | default server only | none | Apache-2.0/GPL-2.0 | 7,972 stars |
| pgAdmin | PostgreSQL | `dpage/pgadmin4:9.19` | `servers.json` | not checked | PostgreSQL | mature |
| Kafbat UI | Kafka | `ghcr.io/kafbat/kafka-ui` | `KAFKA_CLUSTERS_0_*` | per cluster (`ReadOnlyModeFilter`) | Apache-2.0 | 2,864 stars, v1.5.1 |
| Redpanda Console | Kafka | `docker.redpanda.com/redpandadata/console` | `KAFKA_BROKERS` | not checked | BSL | 4,355 stars |
| AKHQ | Kafka | `tchiotludo/akhq` | YAML | not checked | Apache-2.0 | 3,880 stars |
| RabbitMQ management | RabbitMQ | `rabbitmq:4.4.0-management` | login `guest`/`guest`, definitions file | `monitoring` tag, "Get messages" not confirmed | MPL-2.0 | in Compose |

Not confirmed: exact tags; WhoDB web read-only; CloudBeaver read-only enforcement; saved queries in WhoDB, CloudBeaver, Adminer; commercial Kafka tools (Kadeck, Conduktor, Lenses, Kpow).

Sources: https://github.com/sosedoff/pgweb, https://github.com/clidey/whodb, https://github.com/dbeaver/cloudbeaver/wiki/Anonymous-Access-Configuration, https://hub.docker.com/r/dbgate/dbgate, https://github.com/kafbat/kafka-ui, https://ui.docs.kafbat.io/faq/mcp, https://github.com/redpanda-data/console, https://github.com/tchiotludo/akhq, https://rabbitmq.com/docs/management, https://pypi.org/project/amq-mcp-server-rabbitmq/
