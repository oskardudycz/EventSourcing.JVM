# Incident 04: the solution

Words from the kit's list used here: [store subscription and checkpoint](../../README.md#store-subscription-and-checkpoint).

The customer is Pia. Her case is the slow view of [exercise 5](../../e05_concurrency-and-consistency/SOLUTION.md#3-a-slow-view).

## What happened

Pia's order was placed and stored right away. The order page doesn't read the stored events, though. It reads a view, the order statuses, which a store subscription builds from the events a moment later. For Pia, writing to that view takes 10 seconds each time. So for a while, the order existed, but the view didn't show it yet, and the page said "Your order is being placed".

## How you can see it

- **pgweb:** Pia's order events are in `messages` from the start. Her row in `order_status` comes later.
- **Swagger UI:** while the view is behind, `OrderStatus` answers `503` with a `Retry-After` header, and then answers with the order once the view has caught up.
- **The shop:** the order page says "Your order is being placed" and updates by itself when the view catches up.
- **Grafana:** **Subscription lag** shows `order-statuses` falling behind, and the other subscriptions of the event store with it.

## Does anything need to change?

**No, but it has a cost.** The order was never lost: the page tells Pia to wait and updates by itself, and the web API tells clients when to ask again. The cost is that one slow write slows the other subscriptions too, because the PostgreSQL event store feeds all its subscriptions on one thread.

## Asking the agent

With only the `grafana` server, the agent can read traces, metrics, logs and alerts. That shows the `order-statuses` subscription falling behind. It doesn't show whether Pia's order was stored: the events are in the database, and the `grafana` server can't read it.

With all four servers, the agent can also compare Pia's events in `messages` with her row in `order_status`, with the `postgres` server.

Check its answers against these facts:

- The order wasn't lost: its events were in `messages` before the view showed it.
- `OrderStatus` answered `503` with `Retry-After` while the view was behind.
