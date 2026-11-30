# Incident 03: the solution

Words from the kit's list used here: [store subscription and checkpoint](../../README.md#store-subscription-and-checkpoint), [revision and global position](../../README.md#revision-and-global-position).

The customer is Olga. Her case is the same as Finn's in [exercise 4](../../e04_delivery-guarantees/SOLUTION.md#4-finns-event-stops-the-order-statuses).

## What happened

The order pages read from a view, the order statuses, and the store subscription `order-statuses` keeps that view up to date. It reads every event in order. When it reached Olga's `OrderConfirmed`, writing to the view failed, and it fails again on every retry. The subscription doesn't skip an event it can't handle. So it keeps retrying Olga's event, and the events of every customer after her wait behind it. That is why every order page stopped updating at once.

## How you can see it

- **Grafana:** on the **Purchases** dashboard, **Subscription lag** grows for `order-statuses`, and the alert **Views falling behind** fires for it.
- **Loki:** the same error from `order-statuses` after each retry.
- **pgweb:** the `order-statuses` checkpoint in `processor_checkpoints` stays at the same place. The first event after it is Olga's `OrderConfirmed`. The subscription reads events in the order of `(transaction_id, global_position)`, so that is the event it waits on.

## Does anything need to change?

**Yes.** The shop did what it was built to do: it stopped, and the lag, the alert and the log say where. But the order pages stay stuck until the failure stops. Someone has to find out why writing Olga's order fails and fix that. Then the subscription catches up by itself, from its checkpoint.

Why the subscription waits instead of skipping: each order status is built from the events before it, in order. If the subscription skipped Olga's event silently, her order would never show as confirmed, and nothing would tell anyone. Setting the event aside works only with a record of the skip and someone who replays it later. When it stops instead, the lag, the alert and the log show at once where it stopped.

## Asking the agent

With only the `grafana` server, the agent can read traces, metrics, logs and alerts. That shows which subscription stopped: the lag, the alert and the error all name `order-statuses`. It doesn't show on which event: the checkpoint and the events are in the database, and the `grafana` server can't read it.

With all four servers, the agent can also read the `order-statuses` checkpoint and the events after it with the `postgres` server.

Check its answers against these facts:

- The subscription waits on Olga's `OrderConfirmed`, the first event after its checkpoint.
- Skipping the event silently isn't a fix: her order would never show as confirmed in the view, and nothing would say so.
