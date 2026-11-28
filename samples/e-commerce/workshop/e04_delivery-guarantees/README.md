# Exercise 4: Delivery guarantees

A broker promises to deliver a message *at least once*. The shop stores its events first and publishes them afterwards, from store subscriptions, so the event store is its outbox. That combination survives crashes and outages, and it has consequences: a message can come twice, a message that can't be handled has to go somewhere, and a subscription that can't get past one event stops everything behind it. This exercise shows all four.

Start the workshop with the scenario `delivery-guarantees`:

```shell
WORKSHOP_SCENARIO=delivery-guarantees docker compose --profile workshop up
```

## Named customers

| Customer | Id | Shops |
| --- | --- | --- |
| Dan | `91f764fc-d6d1-4d77-8778-cea8806936de` | 30 seconds after the shopper starts: buys, pays, and the shopper sends his package |
| Eva | `3226d3c1-81d0-41bf-b7af-72f0adbfef2b` | 90 seconds after the shopper starts: buys and pays |
| Finn | `d71184be-e623-4535-a812-00c73266270d` | 3 minutes after the shopper starts, and again every 2 minutes: buys, pays, and the shopper sends his package |

Go through the tasks in this order. Dan and Eva shop at their moments. Then the trainer, or you, turns on the broker outage on the Developer tools page (<http://localhost:8080/developer-tools>). Only after the outage, turn on Finn's fault, because it stops the order statuses of everyone after him.

## Goal

Explain at-least-once delivery, the event store as the outbox, dead letters, and why a store subscription keeps the order of events, each with the evidence that shows it.

## Tasks

### 1. Dan's authorization comes twice

Dan pays, and everything looks normal: his order completes.

1. Find Dan's `PaymentAuthorized` on `payments-responses` in Kafbat UI. How many records are there, and with which `messageId`?
2. Find the error in Loki (Grafana › **Explore** › Loki), for example with `{service_name="e-commerce"} |= "payments-external"`. What failed, and what did the subscription do next?
3. Find the `forward PaymentExternalEventForwarder` spans of Dan's payment in Tempo. Did they fail?
4. Did the orders module record the authorization twice? Check the order stream.
5. Explain why the message went out twice, and why it did no harm.

On RabbitMQ, look for two consumer spans with one `messaging.message.id` instead of the records.

### 2. The broker is unreachable

Turn on "The message broker is unreachable for 3 minutes" on the Developer tools page. Keep shopping while it's on: check out, and try to pay an order you checked out before.

1. Can you check out? Does your order appear? What happens when you pay on the sandbox page?
2. Watch **Subscription lag** on the **Purchases** dashboard and the alert **Views falling behind** (Grafana › **Alerting**). Which subscriptions fall behind?
3. Find the publish errors in Loki.
4. In pgweb, are your checkout's events in `messages`? Run the saved query "Subscription checkpoints" twice, a minute apart. Which checkpoints move, which don't?
5. Turn the switch off, or wait for the 3 minutes to end. What happens to the orders that waited?
6. Explain where the events waited, and why none was lost.

The trainer can also stop the real broker for a minute, with `docker compose stop kafka` (or `rabbitmq`) and then `docker compose start kafka`. Compare the errors in the logs with the switch's.

### 3. Eva's reservation ends in a dead letter

Eva checks out and pays. Her order stays in **Processing**.

1. Find the `ReserveStock` of Eva's order on `shipments-requests` in Tempo. How many times was it handled, and how long apart?
2. Where did the message go after the last attempt? Find it in Kafbat UI on `shipments-requests-dlt`, or in the RabbitMQ management UI in `shipments-requests-dlq`. What does it say about the reason?
3. Which alert fired?
4. Turn Eva's fault ("The warehouse's stock check fails for Eva") off on the Developer tools page. Then publish the dead-lettered `ReserveStock` again in Springwolf UI, with the payload from the dead letter. What happens to her order?
5. Explain what fixed it. When is a dead letter the right place for a message, and when isn't it?

### 4. Finn's event stops the order statuses

After the outage, turn on "Writing Finn's confirmed order to the order statuses fails" on the Developer tools page. Wait for Finn's next purchase, and keep buying yourself.

> **Support:** "Order pages stopped updating. For everyone."

1. Check your new order's page. What does it say? Call `GetOrderStatus` in Swagger UI too.
2. Which subscription falls behind on **Subscription lag**, and which alert fires? What does Loki show, and how often?
3. In pgweb, find the `order-statuses` checkpoint, and the first event after it. A subscription reads events in `(transaction_id, global_position)` order. Whose event is it?
4. Turn the fault off. What happens to the order statuses?
5. Explain why the subscription waits on Finn's event instead of skipping it, and what skipping would cost.

## Ask the agent

For each task, ask the agent the question and check each claim against the call that should back it:

- *"Why did Dan's `PaymentAuthorized` come twice?"* Grafana MCP: the error with `query_loki_logs`. Postgres MCP Pro: the `payments-external` checkpoint in `processor_checkpoints`. Kafbat MCP: the two records with one `messageId`, with `getTopicMessagesV2`. On RabbitMQ: the two consumer spans with Grafana MCP.
- *"Why don't orders appear?"*, while the broker is unreachable. Postgres MCP Pro: the forwarders' checkpoints against the highest `global_position` in `messages`, twice a minute apart, so the checkpoints stand still while the head moves. Grafana MCP: the lag and the publish errors. After the outage: the consumer lag draining with Kafbat MCP (`getConsumerGroupsPage`, its `consumerLag`), or the queue depths with the RabbitMQ server.
- *"What happened to Eva's order?"* Kafbat MCP: the dead letter on `shipments-requests-dlt` and its `kafka_dlt-exception-message` header. On RabbitMQ: `rabbitmq_broker_get_messages` on `shipments-requests-dlq`, where only `x-death` gives the reason. The agent can't send the message again, because the servers don't write: you do it in Springwolf UI.
- *"Why did the order statuses stop?"* Grafana MCP: the `order-statuses` lag and its error. Postgres MCP Pro: the first event after that subscription's checkpoint, in `(transaction_id, global_position)` order.
