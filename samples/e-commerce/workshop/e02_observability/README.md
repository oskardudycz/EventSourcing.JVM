# Exercise 2: Observability

## From your own work

Think of the last time you followed one request across services. How did you tie the pieces together: a trace, an id in the logs, timestamps? What did you do when a piece was missing?

## Why

Support writes: "We can't follow Ben's payment in one trace. His order looks fine, it's completed, but in Tempo his purchase falls apart into more pieces than anyone else's." Ben got his package, and nobody can say what happened to his payment without stitching the pieces together by hand. When a real problem hides in a case like his, guessing in production is what [Making your system observability predictable](https://event-driven.io/en/making-your-system-observability/) calls "Guess Driven Development".

Dashboards and alerts track the *known unknowns*, "scenarios we don't want but know can happen". A purchase crosses four modules and a broker, so to follow one you need what ties its messages together: OpenTelemetry's [trace context](../README.md#trace-context), and the sample's [correlation and causation ids](../README.md#correlation-id-and-causation-id). This exercise asks what each of them shows, for your purchase and for Ben's.

Background reading: [Making your system observability predictable](https://event-driven.io/en/making-your-system-observability/), [When Logs and metrics are not enough](https://event-driven.io/en/when-logs-and-metrics-arent-enough/) and the [Observability guide](https://event-driven.io/en/guides/observability-auditability-and-tracing/).

## What you'll learn

- Which signal tells you that something is wrong (metrics, dashboards, alerts) and which tells you why (traces and their business attributes).
- How the correlation and causation ids pass from message to message, and where each one is stored or sent.
- How to follow a purchase whose trace is broken, and whether anything needs to change.

## Start

Start the workshop with the scenario `observability`:

```shell
WORKSHOP_SCENARIO=observability docker compose --profile workshop up
```

| Customer | Id | Shops |
| --- | --- | --- |
| Ben | `de5ea32a-c6a2-45b7-8ad2-c8dec11c76d1` | 30 seconds after the shopper starts: buys, pays, and the shopper sends his package |

## Tasks

### 1. What the dashboards and alerts say about Ben

This task shows what metrics and alerts can tell you, and what they can't.

Wait until Ben has shopped and his package was sent. Open Grafana › **Dashboards** › **Purchases** and Grafana › **Alerting** › **Alert rules**.

1. Does anything on the dashboard or in the alerts show that Ben's purchase is different from anyone else's?
2. Which question would an alert have to watch to catch his case? Could you have written it before you knew about it?

<details>
<summary>Hint</summary>

Look at what each panel counts and what each rule watches, and whether Ben's purchase changes any of them.

</details>

### 2. Follow the ids of your purchase

This task shows how the correlation and causation ids pass from message to message.

Buy something yourself, as in [exercise 1](../e01_tools/): log in, add two products, check out, pay with `4242 4242 4242 4242`, and send the package on the sandbox warehouse page.

1. In pgweb, read `correlationId` and `causationId` in the `message_metadata` of your purchase's events. The saved query "Events of one correlation id" helps. How many correlation ids do you find, leaving out the products you added? Which events share each one, and which click started it?
2. For each event, find the message its causation id points to. Some of them aren't in the database. Where are they?
3. In Tempo, open the trace of your payment on the sandbox page. Read `messaging.message.correlation_id` on the spans named `handle ConfirmPaymentAuthorization`. You find an id that is in none of your events. Which span carries it, and which span carries the id of **Pay now**? Which correlation id do the events stored after the confirmation carry, and why?

<details>
<summary>Hint</summary>

Look for a causation id as `messaging.message.id` in Tempo. Each click in the shop is a new HTTP request.

</details>

### 3. Ben's broken trace

This task shows how to follow a purchase whose trace is broken.

Ben's customer id is `de5ea32a-c6a2-45b7-8ad2-c8dec11c76d1`, so his order is `Order-de5ea32a-c6a2-45b7-8ad2-c8dec11c76d1-1`.

1. Count the traces of Ben's purchase in Tempo, and compare them with yours. Where do the extra traces start?
2. Check whether Ben's messages are still linked by their correlation and causation ids, in `message_metadata` and in the messages' headers.
3. In Kafbat UI, compare the headers of Ben's messages on `payments-responses` with another customer's. What is missing, and what is still there?
4. Ask Tempo a question no dashboard answers: find every span of Ben's, across all his traces, with one query.

On RabbitMQ, consumed messages aren't kept, so you can't read their headers afterwards. Compare the parents of the consumer spans in Tempo instead.

<details>
<summary>Hint</summary>

Look at the parent of the first span of each extra trace, and at the attributes the spans carry.

</details>

## The ticket

> **Support:** "We can't follow Ben's payment in one trace. His order looks fine, it's completed, but in Tempo his purchase falls apart into more pieces than anyone else's."

Answer it from task 3: what happened to Ben's trace, and does anything need to change? If nothing does, say what still links Ben's messages.

## Ask the agent

Ask it:

> Give me the correlation and causation chain of my purchase, order `<customer id>-1`. Which correlation ids are there, and which message caused which?

Then ask it the ticket:

> Why does Ben's purchase, customer `de5ea32a-c6a2-45b7-8ad2-c8dec11c76d1`, have more traces than other purchases?

Compare its answers with what you found: for each claim, did it name the span, row, message or log line behind it? On RabbitMQ, ask it the same and see what it can't read.

## Wrap up

Agree in your group:

- which signal could tell you that something was wrong with Ben's purchase, and which told you why;
- your answer to the ticket, and what shows it;
- in a system you work on: if a trace fell apart, what else would still link the pieces?

## Solution

[SOLUTION.md](./SOLUTION.md)
