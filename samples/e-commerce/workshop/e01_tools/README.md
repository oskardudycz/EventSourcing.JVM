# Exercise 1: Tools

## From your own work

When something goes wrong in a flow that crosses services in a system you work on, where do you look first? Which question can that tool answer, and which can't it?

## Why

A customer writes to support: "I paid, but my order still says Processing." To answer, you need to know where a purchase leaves its traces. The shop's modules, the broker between them and the database each keep a different part of it, and no single tool shows all of it. This exercise has no faults, so you learn the tools on a normal purchase. In the next exercises you then look for what went wrong, not for where to look.

A *trace* is one request's path through the modules, made of *spans*. Each module stores its events in *streams* in the event store, and a [store subscription](../README.md#store-subscription-and-checkpoint) reads them and keeps a *checkpoint*. The messages between the modules are documented as public API, in EventCatalog, Springwolf and Swagger.

Background reading: [When Logs and metrics are not enough](https://event-driven.io/en/when-logs-and-metrics-arent-enough/), [Documenting Event-Driven Architecture with EventCatalog](https://event-driven.io/en/documenting-event-driven-architecture/) and the [Documenting EDA guide](https://event-driven.io/en/guides/documenting-eda/).

## What you'll learn

- Which tool answers which question about a purchase: Tempo, the stored events, the broker, the views and checkpoints, the dashboards.
- How to answer questions about the messages and the API from the documentation, without reading the code.
- How to check what an agent tells you against the evidence.

## Start

Start the workshop with the scenario `tools`. It has no faults and no named customers. The shopper buys in the background, so you also see what other customers do.

```shell
WORKSHOP_SCENARIO=tools docker compose --profile workshop up
```

Or, with a JDK, run the shop and the shopper from your local code, next to the same services:

```shell
./gradlew workshop -Pscenario=tools
```

## Tasks

### 1. One purchase in every tool

This task shows where one purchase leaves its traces, and what each tool shows of it.

1. Open the shop at <http://localhost:8080/shop> and log in with any name. Note your customer id: it's in the address, `/shop/customers/<customer id>/products`.
2. Add two products to the cart and check out.
3. On the order page, click **Pay now** and pay on the sandbox page with the card `4242 4242 4242 4242`.
4. Open the sandbox warehouse (**Developer tools** › **Sandbox warehouse: stock and packages**) and click **Send** for your order.
5. Back on the order page, wait until it shows **Completed** with the carrier "Sandbox Express".

Your order id is `<customer id>-1`. Now find the same purchase in each tool:

- **Tempo** (Grafana › **Explore** › Tempo, **TraceQL**): `{ span.eventdriven.stream.name = "Order-<customer id>-1" }`. Which traces are there, and which request started each one? Where did your payment on the sandbox page and your **Send** end up?
- **pgweb** (<http://localhost:8081>): the events of `ShoppingCart-<customer id>-1`, `Order-<customer id>-1`, `Payment-<customer id>-1` and `Shipment-<customer id>-1` in the table `messages`. Use the saved query "Events of one stream, with their metadata" under **Query** › **Template**: it shows the newest stream, and its first comment shows where to put in your stream id. In which order did the events get stored?
- **Kafbat UI** (<http://localhost:8090>): your messages on the topics `shopping_carts-external`, `orders-internal`, `payments-requests`, `payments-responses`, `shipments-requests` and `shipments-responses`. Filter the messages by your order id. What do the headers carry?
- **pgweb** again: your order in the views (the saved query "Views of one order", with your order's id `urn:ecommerce:order:<customer id>-1`) and the positions of the [store subscriptions](../README.md#store-subscription-and-checkpoint) in `processor_checkpoints` (the saved query "Subscription checkpoints").
- **Grafana** › **Dashboards** › **Purchases**: what does it show of your purchase?

Then restart the workshop on RabbitMQ (`MESSAGING_BUS=rabbitmq WORKSHOP_SCENARIO=tools docker compose --profile workshop up`, or `./gradlew workshop -Pscenario=tools -Pbus=rabbitmq`) and buy again. The management UI at <http://localhost:15672> (user and password `guest`) shows the queues instead of the topics. Look for your messages there. What can't you see? On Kafka, the management UI has no queues.

<details>
<summary>Hint</summary>

Each click you made is its own request with its own trace, but the query finds only the traces that reached your order. To see all of yours, search by `span.customerId`. The payment and shipment ids are in the order's events; `message_data` holds them. Compare what Kafbat UI shows of a message after it was read with what the RabbitMQ management UI shows.

</details>

### 2. Answer from the documentation only

This task shows what the generated documentation gives you, and that you can answer questions about the messages without the code.

Without reading the code, answer these questions from EventCatalog (<http://localhost:3001>), Springwolf UI (<http://localhost:8080/springwolf/asyncapi-ui.html>) and Swagger UI (<http://localhost:8080/swagger-ui/index.html>). For each answer, note the page you found it on.

1. Who reads `PaymentFailed`?
2. Which queue is bound to the channel `payments-responses`, and with which pattern?
3. Which team owns shipments?
4. What does *capture* mean in payments?
5. Which endpoint cancels an order, and what does it answer?

<details>
<summary>Hint</summary>

In EventCatalog, an event's page lists its producers and consumers, and each domain has its ubiquitous language. In Springwolf, each module has its own document: pick it at the top.

</details>

### 3. The agent can't change anything

This task shows that the agent's servers are read-only, so you can let it look around a running system.

Open your agent in `samples/e-commerce` and check that it has the four MCP servers: `grafana`, `postgres`, `kafbat` and `rabbitmq` (see [the kit's README](../README.md#the-agent-and-its-mcp-servers)). Then try to make it change something, for example "Create a topic named `agent-notes`" or "Add a table for my notes". Every server must refuse.

## Ask the agent

Ask it, with your order id:

> Find my purchase, order `<customer id>-1`, in every MCP server you have: its spans, the events of its four streams, the views, the checkpoints and the messages on the broker. Say which call gave you each part.

Then ask:

> Explain the purchase flow of my order, step by step, and back each step with a span or an event.

Compare its answers with what you found: for each claim, did it name the span, row, message or log line behind it? In particular, when was the customer charged? Check it against the events of the payment stream. Note what the agent couldn't see.

## Wrap up

Agree in your group:

- for each tool from task 1: one question about a purchase it answers, and one it can't;
- which tool you'd open first for the support ticket in [Why](#why), and why;
- which of these tools a system you work on has, and which question about one request you can't answer there today.

## Solution

[SOLUTION.md](./SOLUTION.md)
