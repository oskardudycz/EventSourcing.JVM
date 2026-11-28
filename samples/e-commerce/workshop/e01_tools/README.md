# Exercise 1: Tools

Before anything breaks, learn what each tool shows. In the next exercises you'll use them to find out what went wrong, so you should know where a purchase leaves its traces: in the spans, in the stored events, on the broker, in the views and in the metrics.

Start the workshop with the scenario `tools`. It has no faults and no named customers. The shopper buys in the background, so you also see what other customers do.

```shell
WORKSHOP_SCENARIO=tools docker compose --profile workshop up
```

## Goal

Know which tool answers which question about a purchase, and learn to check what an agent says against the evidence.

## Tasks

### 1. Buy something and find it everywhere

1. Open the shop at <http://localhost:8080/shop> and log in with any name. Note your customer id: it's in the address, `/shop/customers/<customer id>/products`.
2. Add two products to the cart and check out.
3. On the order page, click **Pay now** and pay on the sandbox page with the card `4242 4242 4242 4242`.
4. Open the sandbox warehouse (**Developer tools** › **Sandbox warehouse: stock and packages**) and click **Send** for your order.
5. Back on the order page, wait until it shows **Completed** with the carrier "Sandbox Express".

Your order id is `<customer id>-1`. Now find the same purchase in each tool:

- **Tempo** (Grafana › **Explore** › Tempo, **TraceQL**): `{ span.eventdriven.stream.name = "Order-<customer id>-1" }`. Which traces are there, and which request started each one?
- **pgweb** (<http://localhost:8081>): the events of `ShoppingCart-<customer id>-1`, `Order-<customer id>-1`, `Payment-<customer id>-1` and `Shipment-<customer id>-1` in the table `messages`. Use the saved query "Events of one stream, with their metadata" under **Query** › **Template** and put in your stream id. In which order did the events get stored?
- **Kafbat UI** (<http://localhost:8090>): your messages on the topics `orders-internal`, `payments-requests`, `payments-responses`, `shipments-requests` and `shipments-responses`. Filter the messages by your order id. What do the headers carry?
- **pgweb** again: your order in the views (the saved query "Views of one order") and the subscriptions' positions in `processor_checkpoints` (the saved query "Subscription checkpoints").
- **Grafana** › **Dashboards** › **Purchases**: one more completed order.

On RabbitMQ (`MESSAGING_BUS=rabbitmq`), the management UI at <http://localhost:15672> shows the queues instead of the topics. Look for your messages there, too. What can't you see?

### 2. Answer from the documentation only

Without reading the code, answer these questions from EventCatalog (<http://localhost:3001>), Springwolf UI (<http://localhost:8080/springwolf/asyncapi-ui.html>) and Swagger UI (<http://localhost:8080/swagger-ui/index.html>). For each answer, note the page you found it on.

1. Who reads `PaymentFailed`?
2. Which queue is bound to the channel `payments-responses`, and with which pattern?
3. Which team owns shipments?
4. What does *capture* mean in payments?
5. Which endpoint cancels an order, and what does it answer?

### 3. Check what an agent says

Open your agent in `samples/e-commerce` and check that it has the four MCP servers: `grafana`, `postgres`, `kafbat` and `rabbitmq` (see [the kit's README](../README.md#the-agent-and-its-mcp-servers)). Then try to make it change something, for example "Create a topic named `agent-notes`" or "Add a table for my notes". Every server must refuse.

## Ask the agent

Ask it, with your order id:

> Find my purchase, order `<customer id>-1`, in every MCP server you have: its spans, the events of its four streams, the views, the checkpoints and the messages on the broker. Say which call gave you each part.

It should use:

- Grafana MCP: `search_tempo_traces` with `{ span.eventdriven.stream.name = "Order-<customer id>-1" }`.
- Postgres MCP Pro: `execute_sql` on `messages` for the four stream ids, in `global_position` order. It finds the payment and shipment ids in the order's events. Then the views, such as `order_status`, and `processor_checkpoints`.
- Kafbat MCP: `getTopicMessagesV2` on each channel, filtered by the order id. On RabbitMQ, the RabbitMQ server's `rabbitmq_broker_list_queues` and `rabbitmq_broker_get_queue_info` for the queue depths.

Then ask:

> Explain the purchase flow of my order, step by step, and back each step with a span or an event.

Go through the answer and mark each claim as confirmed or wrong, against a span, an event or a catalog page. In particular: when was the customer charged? Check it against the events of the payment stream.

Note what the agent couldn't see. On RabbitMQ, for example, which messages are gone?
