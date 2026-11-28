# Exercise 2: Correlation

One purchase crosses four modules and two brokers' worth of messages. To follow it, the sample gives each message three ids: its own message id, a *correlation id* shared by everything one action caused, and a *causation id*, the id of the message that caused it. OpenTelemetry also links the spans of a trace with the `traceparent` header. These are two separate mechanisms. This exercise shows how each one propagates, and what happens when one of them breaks.

Start the workshop with the scenario `correlation`:

```shell
WORKSHOP_SCENARIO=correlation docker compose --profile workshop up
```

## Named customers

| Customer | Id | Shops |
| --- | --- | --- |
| Ben | `de5ea32a-c6a2-45b7-8ad2-c8dec11c76d1` | 30 seconds after the shopper starts: buys, pays, and the shopper sends his package |

## Goal

Know where the correlation and causation ids live, how they pass from message to message, and how to follow a purchase when its trace is broken.

## Tasks

### 1. Follow the ids of your purchase

Buy something yourself, as in [exercise 1](../e01_tools/): log in, add two products, check out, pay with `4242 4242 4242 4242`, and send the package on the sandbox warehouse page.

1. In pgweb, read `correlationId` and `causationId` in the `message_metadata` of your purchase's events. The saved query "Events of one correlation id" helps. How many correlation ids do you find, leaving out the products you added? Which events share each one, and which click started it?
2. For each event, find the message its causation id points to. Some of them aren't in the database. Where are they?
3. In Tempo, open the trace of your payment on the sandbox page. Read `messaging.message.correlation_id` on the spans named `handle ConfirmPaymentAuthorization`. You find an id that is in none of your events. Which span carries it, and which span carries the id of **Pay now**? Why does the confirmation take over the payment's ids?

### 2. The ticket

> **Support:** "We can't follow Ben's payment in one trace. His order looks fine, it's completed, but in Tempo his purchase falls apart into more pieces than anyone else's."

Ben's customer id is `de5ea32a-c6a2-45b7-8ad2-c8dec11c76d1`, so his order is `Order-de5ea32a-c6a2-45b7-8ad2-c8dec11c76d1-1`.

1. Count the traces of Ben's purchase in Tempo, and compare them with yours. Where do the extra traces start?
2. Check whether Ben's messages are still linked by their correlation and causation ids, in `message_metadata` and in the messages' headers.
3. In Kafbat UI, compare the headers of Ben's messages on `payments-responses` with another customer's. What is missing, and what is still there?
4. Decide: is something broken that the sample has to fix, or does the sample absorb it? Explain which mechanism held.

On RabbitMQ, consumed messages aren't kept, so you can't read their headers afterwards. Compare the parents of the consumer spans in Tempo instead.

## Ask the agent

Ask it:

> Give me the correlation and causation chain of my purchase, order `<customer id>-1`. Which correlation ids are there, and which message caused which?

It should read the stored events' ids with Postgres MCP Pro (`message_metadata->>'correlationId'`, `message_metadata->>'causationId'`), and the commands' ids from the spans with Grafana MCP, because commands travel on the bus and aren't stored. Check that it found both correlation ids, and that it didn't invent a stored event for a command.

Then ask it the ticket:

> Why does Ben's purchase, customer `de5ea32a-c6a2-45b7-8ad2-c8dec11c76d1`, have more traces than other purchases?

It should find the extra traces with Grafana MCP, by `messaging.message.correlation_id`, and compare, with Kafbat MCP (`getTopicMessagesV2` on `payments-responses`), the headers of Ben's message and another customer's. Check its claims against the headers. On RabbitMQ, ask it the same and see what it can't read.
