# Incident 03: the solution

Words from the kit's list used here: [store subscription and checkpoint](../../README.md#store-subscription-and-checkpoint), [revision and global position](../../README.md#revision-and-global-position).

The customer is Olga. Her case is the same as Finn's in [exercise 4](../../e04_delivery-guarantees/SOLUTION.md#4-finns-event-stops-the-order-statuses).

## What happened

The order pages read from a view, the order statuses, and the store subscription `order-statuses` keeps that view up to date. It reads every event in order. When it reached Olga's `OrderConfirmed`, writing to the view failed, and it fails again on every retry. The subscription doesn't skip an event it can't handle. So it keeps retrying Olga's event, and the events of every customer after her wait behind it. That is why every order page stopped updating at once.

The order page is also where a customer pays: **Pay now** shows only when the order status offers it. So from then on, no new customer could pay. Their orders waited 5 minutes and failed with `PaymentTimedOut`. Orders already in the view show an old state, and can offer what no longer applies: Olga's completed order still offers to cancel it. The order decides from its own events, though, so a cancel of a completed order stores nothing.

## How you can see it

- **Grafana:** on the **Purchases** dashboard, **Subscription lag** grows for `order-statuses`, and the alert **Views falling behind** fires for it. A few minutes later **HTTP errors** fires too: `OrderStatus` in the web API answers `503` with `Retry-After` while the view is behind, as in [exercise 5](../../e05_concurrency-and-consistency/SOLUTION.md#3-a-slow-view). Then **Payments failing** fires, because nobody can reach **Pay now**. Both follow from the stuck subscription; neither is a second fault.
- **Tempo:** in the trace of Olga's checkout, `handle OrderConfirmed` repeats every few seconds, each time with an error: "The database connection was lost before the commit". Its `project OrderStatuses` span ends without an error, so the handling worked and the commit after it failed.
- **Loki:** the same error from `order-statuses` after each retry. After three in a row: "Subscription 'order-statuses' is failed on the event at Checkpoint[transactionId=…, position=…] after 3 attempts; it keeps retrying it".
- **pgweb:** the `order-statuses` checkpoint in `processor_checkpoints` stays at the same place. The first event after it is Olga's `OrderConfirmed`. The subscription reads events in the order of `(transaction_id, global_position)`, so that is the event it waits on. In `order_status`, Olga's order stays at version 2 and `Processing`, while `customer_order`, which another subscription keeps up to date, shows it `Completed` at version 7. The orders placed after her order was confirmed aren't in `order_status` at all.

## Does anything need to change?

**Yes.** The shop did what it was built to do: it stopped, and the lag, the alert and the log say where. But the order pages stay stuck until the failure stops, and so do sales, because customers pay from the order page. Someone has to find out why writing Olga's order fails and fix that. Then the subscription catches up by itself, from its checkpoint.

Why the subscription waits instead of skipping: each order status is built from the events before it, in order. If the subscription skipped Olga's event silently, her order would never show as confirmed, and nothing would tell anyone. Setting the event aside works only with a record of the skip and someone who replays it later. When it stops instead, the lag, the alert and the log show at once where it stopped.

## Asking the agent

With only the `grafana` server, the agent can read traces, metrics, logs and alerts. That shows which subscription stopped: the lag, the alert and the error all name `order-statuses`. It shows on which event too: the failed `handle OrderConfirmed` spans are in Olga's trace, and the log names the checkpoint. It doesn't show what the order pages show: the views are in the database, and the `grafana` server can't read it.

With all four servers, the agent can also read the `order-statuses` checkpoint, the events after it and the views with the `postgres` server.

Check its answers against these facts:

- The subscription waits on Olga's `OrderConfirmed`, the first event after its checkpoint.
- It isn't a database outage, though the error says the connection was lost: the other subscriptions keep writing to the same database, and only this subscription fails, on every attempt at this event.
- The failed payments come from the same cause: since the stall, nobody could reach **Pay now**.
- Skipping the event silently isn't a fix: her order would never show as confirmed in the view, and nothing would say so.
