# Light and dark side of event-driven architecture: the self-paced kit

The e-commerce sample shows what event-driven architecture gives you: correlation and causation ids, idempotent handlers, at-least-once delivery with the event store as the outbox, dead letters, long polling, compensation, deadlines, traces, metrics and logs. This kit makes it go wrong on purpose, while it runs, so you can see what each of those does when it matters.

Each exercise starts the shop with a *scenario*. A scenario switches on faults at the edges of the system (the message bus, the event store's database, the payment provider and the warehouse) for a few *named customers*. A program called the shopper keeps buying in the shop, as people do, and plays the named customers at fixed moments. So the faults happen the same way on every machine, and the dashboards and alerts have real traffic to show.

You then find out what happened: by hand in the browser tools, and with an AI agent that reads the same data through MCP servers. For each case you explain either what broke or why nothing broke.

- [Light and dark side of event-driven architecture: the self-paced kit](#light-and-dark-side-of-event-driven-architecture-the-self-paced-kit)
  - [Exercises](#exercises)
  - [What you need](#what-you-need)
  - [Start the workshop](#start-the-workshop)
  - [The browser tools](#the-browser-tools)
  - [The agent and its MCP servers](#the-agent-and-its-mcp-servers)
  - [Named customers](#named-customers)

## Exercises

Do them in this order. Each folder has a `README.md` with the task and a `SOLUTION.md` with the answers. Read the solution only after you tried.

1. [Tools](./e01_tools/): find one purchase in every tool, answer questions from the documentation only, and check what an agent tells you.
2. [Correlation](./e02_correlation/): follow the correlation and causation ids of a purchase, and find where a trace breaks while the ids hold.
3. [Idempotency](./e03_idempotency/): send duplicates and late messages yourself, and prove that duplicates nobody noticed changed nothing.
4. [Delivery guarantees](./e04_delivery-guarantees/): at-least-once delivery after a failed checkpoint, the event store as the outbox while the broker is down, a dead letter, and a subscription stuck on one event.

## What you need

- Docker, with Docker Compose. Nothing else: the shop, the shopper, the brokers, the databases, the browser tools and the MCP servers all run in containers.
- A browser.
- For the "Ask the agent" parts: Claude Code, Codex or OpenCode.
- Optional: Java 22 or newer, if you want to run the shop from your own code (see below) or run the tests.

Open only this sample's folder, `samples/e-commerce`, in your terminal and in your agent. Everything the kit needs is there.

## Start the workshop

Each exercise names its scenario. Start it with Docker only:

```shell
WORKSHOP_SCENARIO=correlation docker compose --profile workshop up
```

Or, with a JDK, run the shop and the shopper from your local code, next to the same services:

```shell
./gradlew workshop -Pscenario=correlation
```

Both ways use Kafka. Add `MESSAGING_BUS=rabbitmq` (Docker) or `-Pbus=rabbitmq` (Gradle) to use RabbitMQ; every scenario works on both. The event store is PostgreSQL. The deadlines are short, so they pass within a session: a payment times out after 5 minutes, the provider holds the money for 10 minutes, a customer whose payment failed has 10 minutes to pay again, and the workers look for what is due every 15 seconds.

To switch to another scenario, stop the workshop and start it again with the new name. To start from empty databases and topics, remove the data in between:

```shell
docker compose --profile workshop down -v
```

The first start pulls the images and builds the RabbitMQ MCP server's image, which takes a few minutes. [HOWTO.md](../HOWTO.md#start-it-with-docker-only) has the details: the image tag, building the images locally, and the port variables.

## The browser tools

| Tool | Address | What you find there |
| --- | --- | --- |
| The shop | <http://localhost:8080/shop> | Log in, buy, pay, cancel. **Developer tools** in the menu links to everything below |
| Developer tools: scenario and faults | <http://localhost:8080/developer-tools> | The running scenario and the switches of its faults |
| Sandbox payment provider | <http://localhost:8080/sandbox/payments> | Each payment's calls, and faults you switch on for one payment |
| Sandbox warehouse | <http://localhost:8080/sandbox/warehouse> | Send or reject packages, change the stock |
| Swagger UI | <http://localhost:8080/swagger-ui/index.html> | The web API, with `ETag`, `If-Match` and `If-None-Match` |
| Springwolf UI | <http://localhost:8080/springwolf/asyncapi-ui.html> | The channels and messages, and **Publish** to send a message yourself |
| EventCatalog | <http://localhost:3001> | Who sends and receives what, the teams, the flows and each module's language |
| Grafana | <http://localhost:3000> | Traces in Tempo, metrics in Prometheus, logs in Loki, the dashboards and the alerts |
| Kafbat UI | <http://localhost:8090> | Kafka topics, messages with their headers, consumer groups and their lag |
| RabbitMQ management UI | <http://localhost:15672>, user `guest`, password `guest` | Queues, their depths, and their dead-letter queues |
| pgweb | <http://localhost:8081> | The stored events, the views and the subscriptions' checkpoints, read-only, with saved queries under **Query** › **Template** |

## The agent and its MCP servers

The workshop starts four MCP servers next to the shop. They are read-only: an agent can read, but not change anything.

| Server | What the agent reads with it | Address |
| --- | --- | --- |
| `grafana`: [Grafana MCP](https://github.com/grafana/mcp-grafana) | Traces, metrics, logs and alert rules | <http://localhost:8091/mcp> |
| `postgres`: [Postgres MCP Pro](https://github.com/crystaldba/postgres-mcp) | The stored events with their data and metadata, the views and the checkpoints, with SQL, as a read-only database user | <http://localhost:8092/sse>, and <http://localhost:8093/mcp> through a bridge |
| `kafbat`: [Kafbat UI](https://github.com/kafbat/kafka-ui)'s MCP | Kafka messages with their headers, dead-letter topics and consumer lag | <http://localhost:8090/mcp/sse>, and <http://localhost:8094/mcp> through a bridge |
| `rabbitmq`: [the RabbitMQ MCP server](https://github.com/amazon-mq/mcp-server-rabbitmq) | Queue depths and the messages still in a queue, such as dead letters | <http://localhost:8095/mcp> |

The sample ships a config file for each agent, so the agent connects to all four when you open it in `samples/e-commerce`:

- Claude Code reads [.mcp.json](../.mcp.json) and asks you to approve the project's servers. Check them with `/mcp`.
- Codex reads [.codex/config.toml](../.codex/config.toml), but only after you trust the folder. Check the servers with `/mcp`.
- OpenCode reads [opencode.json](../opencode.json). Check the servers with `opencode mcp list`.

Codex and OpenCode speak only Streamable HTTP, and Postgres MCP Pro and Kafbat UI only SSE, so their configs go through the two bridges. Claude Code connects to both directly.

The agent also reads the sample's instructions, `AGENTS.md` in `samples/e-commerce` (Claude Code through `CLAUDE.md`): what the sample is, where the documentation is, and how to use each server. You don't need to explain the sample to it.

An agent is good at combining sources fast, and it is wrong in a confident voice. Each exercise's "Ask the agent" part says what to ask, and which server and call should give the evidence. Check each claim against that evidence.

If you changed a port with its variable, for example `GRAFANA_MCP_PORT`, change it in your agent's config file too. Run your agent on your machine, next to the browser: the configs connect to `localhost`, which inside a dev container is the container itself.

## Named customers

A scenario's faults hit only its named customers. Each exercise lists its named customers with their ids, which are the same on every machine, and when the shopper plays them after it starts. Everybody else, you included, shops normally. A customer's first order is `urn:ecommerce:order:<customer id>-1`, its payment `urn:ecommerce:payment:<customer id>-1` and its shipment `urn:ecommerce:shipment:<customer id>-1`. Their streams in the event store are `Order-<customer id>-1`, `Payment-<customer id>-1` and `Shipment-<customer id>-1`. A customer who buys again gets `-2`, `-3` and so on.

Your own customer id is in the shop's address after you log in, for example `/shop/customers/<your customer id>/products`. Each login gets a new random id.
