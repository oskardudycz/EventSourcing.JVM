# Business observability task: proposal

Oskar (2026-11-29): "it'd be good to show event sourcing power with business observability and synergy with otel, and showing how traces give a lot of technical noise and events gives focus on business, but test what you have now first".

## What exists and no exercise uses

- The **Business** row of the **Purchases** dashboard, counted from the events at append: checkout to order, paid orders, payment failures, out of stock, revenue, average order value, orders in progress, awaiting payment again, and the order lead time to paid, sent and completed (p50 and p95, `OrderMetrics`).
- The spans carry the business ids (`customerId`, stream names, command types), so a business row leads to its traces.

## Measured in a running workshop (delivery-guarantees, Dan's one purchase)

- Events: 18 in 4 streams, each a business fact (`OrderPlaced`, `PaymentAuthorized`, `PackageWasSent`, `PaymentCaptured`, …).
- Spans: 181 in 5 traces: 57 `handle`, 27 `project`, 17 `eventStore.readStream`, 16 `command.handle`, 15 `eventStore.appendToStream`, and the broker's `send` and `process` spans.

## Proposed: a task 4 in exercise 2, "A business question"

1. Finance asks: "How much of our customers' money is on hold right now, waiting for a package to be sent, and for which orders?" No panel answers it. Answer it in pgweb from the payment streams: authorized, and not captured, canceled or expired, with the amounts and since when.
2. On the **Business** row, which stage of the order lead time takes longest? Find the slowest orders of that stage in pgweb, from the times of their events, then open one in Tempo to see where the time went.
3. Count your own purchase's events and its spans. Which one tells Finance what happened? Which one tells a developer where the time went?

SOLUTION points: events are the business facts with amounts and times, so a question nobody planned for is a query over them, not a new metric; the metrics are counted at append, so a redelivered event doesn't count twice; the spans carry the business ids, so you can go from a business answer to the technical detail and back.

Cost: README task, SOLUTION section, a saved pgweb query ("Money on hold"), and a test that the query gives the held amount in the `observability` scenario.

## Decided (2026-11-29)

Switch the projection on at runtime: see qa.md, "The business-observability task's projection". Built after the step 7a checks.
