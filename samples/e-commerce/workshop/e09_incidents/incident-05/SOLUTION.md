# Incident 05: the solution

The customer is Quinn. The case is the refused charge of [exercise 7](../../e07_compensation-and-deadlines/SOLUTION.md#2-the-provider-refuses-the-charge).

## What happened

The shop charges the customer only after the package has left. For Quinn, the payment provider refused that charge. So the package is on its way, and the shop has no money for it. The order doesn't cancel, because the goods are gone. Instead, it asks Quinn to pay again, and gives a deadline.

## How you can see it

- **pgweb:** Quinn's payment stream ends with `PaymentCaptureFailed`, with the provider's reason, and then `PaymentFailed`. The order stream then has `OrderPaymentFailed`, and its `dueAt` is the deadline to pay again.
- **The shop:** Quinn's order page offers **Retry payment**.
- **Grafana:** the alert **Capture failed** fired when the charge was refused.

## Does anything need to change?

**Not while Quinn can still pay.** The shop asks again and waits until the deadline. If Quinn pays, the order completes. If the deadline passes, the shop closes the order as unpaid, and the alert **Money lost** fires. Then a person has to follow it up, outside the shop: getting money for a package that already left is not something the code can do.

## Asking the agent

With only the `grafana` server, the agent can read traces, metrics, logs and alerts. That shows the **Capture failed** alert. It doesn't show the provider's reason or the deadline: both are in the stored events, and the `grafana` server can't read them.

With all four servers, the agent can also read Quinn's payment and order streams with the `postgres` server.

Check its answers against these facts:

- The provider's reason is in `PaymentCaptureFailed`, and the deadline is `dueAt` in `OrderPaymentFailed`.
- The order isn't canceled: the package has left, so there is nothing to give back.
