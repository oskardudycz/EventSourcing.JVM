# Incident 06: the solution

Words from the kit's list used here: [store subscription and checkpoint](../../README.md#store-subscription-and-checkpoint).

The customer is Lea.

## What happened

Several store subscriptions read Lea's `OrderPaymentCaptured`, the event that says her money was taken. Each one handled it and then tried to save its work and its checkpoint in one database transaction. That transaction failed once, for each of them. So each subscription rolled back and handled the event again, and the second time it worked.

## How you can see it

- **Loki:** each subscription's error, and the line that says it continues from its checkpoint.
- **Grafana:** on the **Purchases** dashboard, **Revenue** grew by Lea's amount once.
- **pgweb:** every view of Lea's order is right, and every checkpoint has moved past her event.

## Does anything need to change?

**No.** Nothing was counted twice, for two reasons.

- Each subscription writes to its view in the same transaction as its checkpoint. When the transaction failed, the write to the view was undone too. The second try wrote it once.
- The revenue isn't counted by a subscription at all. The shop counts it when the order's events are stored, and a subscription's retry doesn't store them again.

In the code: the view and the checkpoint share one transaction in [SubscriptionCheckpoints.java:33-45](../../../src/main/java/io/eventdriven/core/subscriptions/SubscriptionCheckpoints.java#L33-L45), and the revenue is counted when events are stored, in [CommandHandler.java:142](../../../src/main/java/io/eventdriven/core/commands/CommandHandler.java#L142) and [OrderMetrics.java](../../../src/main/java/io/eventdriven/ecommerce/orders/OrderMetrics.java#L25). The sample's README explains it in [Seeing what happens: traces, metrics and logs](../../../README.md#seeing-what-happens-traces-metrics-and-logs).

## Asking the agent

With only the `grafana` server, the agent can read traces, metrics, logs and alerts. That shows the errors and the revenue going up once. It doesn't show whether the views are right: they are in the database, and the `grafana` server can't read it.

With all four servers, the agent can also read Lea's views and the checkpoints with the `postgres` server.

Check its answers against these facts:

- **Revenue** grew by Lea's amount once.
- Each view holds Lea's order once, and every checkpoint has moved past her event.
- The errors came after the handlers ran, but the failed transaction undid each write to a view, so nothing was applied twice.
