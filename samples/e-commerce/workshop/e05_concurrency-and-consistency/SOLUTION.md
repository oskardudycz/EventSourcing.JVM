# Exercise 5: Concurrency and consistency, the solution

Words from the kit's list used here: [revision and global position](../README.md#revision-and-global-position), [store subscription and checkpoint](../README.md#store-subscription-and-checkpoint).

## 1. Two tabs on one cart

**What you find**

- Tab 2 shows "Your cart has changed. Check it and try again." and stays on the cart page. No cart was checked out: the cart's stream has the two products added, the one removed, and no `ShoppingCartCheckedOut`.
- **Append conflicts** shows one conflict at that moment.

**Why**

Each cart page remembers the version of the cart it showed, and the checkout form sends that version along. After tab 1 removed a product, the cart's stream was at a newer version. So when tab 2 tried to store the checkout with its old version, the event store refused it instead of overwriting what tab 1 did. That is optimistic concurrency: write only if nobody changed the thing since you read it.

The shop doesn't try again for the customer, because a person decided from what tab 2 showed. Trying again against the new cart would check out a cart the customer never saw. So the shop stops and lets the customer look again. When two machines conflict, the shop does try again, as exercise 3 showed: a machine's decision can be made again from the new state.

Nothing needs to change: the stale checkout is stopped, and the person decides.

In the code: the command is stored with the version the client read in [CommandHandler.java:95-104](../../src/main/java/io/eventdriven/core/commands/CommandHandler.java#L95-L104) and [CommandHandler.java:133-140](../../src/main/java/io/eventdriven/core/commands/CommandHandler.java#L133-L140), the page shows the message in [ShoppingCartPages.java:118-120](../../src/main/java/io/eventdriven/ecommerce/shoppingcarts/ShoppingCartPages.java#L118-L120), and conflicts between machines are retried in [CommandHandler.java:31](../../src/main/java/io/eventdriven/core/commands/CommandHandler.java#L31).

Read more: [Optimistic concurrency for pessimistic times](https://event-driven.io/en/optimistic_concurrency_for_pessimistic_times/).

## 2. The same, through the web API

**What you find**

- Reading the cart (`Cart`) answers with an `ETag` header, such as `W/"2"`. That's the cart stream's version.
- The add answers the new version in its `ETag`, such as `W/"3"`, the same as the stream's last `stream_position`. A read in Swagger UI a second later answers `W/"3"` too. A read sent right after the add, as the terminal command does, still answers `W/"2"`: the cart is read from a view, and the view gets the new event a few milliseconds later.
- With `W/"2"` in `If-None-Match`, the read answers only a version newer than `W/"2"`: `W/"3"` at once when the view has it, or after waiting for the view when it doesn't yet. With the add's `W/"3"`, it waits about a second for a newer one and answers `304 Not Modified`.
- `RemoveProductItemFromShoppingCart` or `CheckOutShoppingCart` with the old value in `If-Match` answers `412 Precondition Failed`. Its detail says which version the cart is at, such as "expected version 2, but it is at version 3", but no header carries it. Reading the cart again gives you the current `ETag`.

**Why**

It's the same rule as in task 1, for any client of the web API. The client says which version it read, in `If-Match`. If the cart has changed since, the shop refuses the change with `412`, and the client has to read the cart again. Every change answers with the new version in `ETag`, so a client keeps that one instead of reading the cart again: a read can come from a view that is a few milliseconds behind. Nothing needs to change.

In the code: the controller reads `If-Match` in [ShoppingCartsController.java:173-185](../../src/main/java/io/eventdriven/ecommerce/shoppingcarts/ShoppingCartsController.java#L173-L185) and answers with the new version in [ShoppingCartsController.java:126](../../src/main/java/io/eventdriven/ecommerce/shoppingcarts/ShoppingCartsController.java#L126), and a conflict becomes `412` in [ApiExceptionHandler.java:26-29](../../src/main/java/io/eventdriven/ecommerce/ApiExceptionHandler.java#L26-L29). The sample's README explains it in [The web API and the shop](../../README.md#the-web-api-and-the-shop).

Read more: [How to use ETag header for optimistic concurrency](https://event-driven.io/en/how_to_use_etag_header_for_optimistic_concurrency/).

## 3. A slow view

**What you find**

- While the view is more than a second behind, `OrderStatus` takes about a second and answers `503 Service Unavailable` with `Retry-After: 1`. Once the view has caught up, it answers `200` with the order and an `ETag`.
- With that `ETag` in `If-None-Match`, it waits up to a second for a newer version of the order, and answers `304 Not Modified` if there is none.
- An order that doesn't exist also takes about a second, and then answers `404 Not Found`. After the second, the server reads the order's stream: an `OrderPlaced` there means "not yet" (`503`), no events mean "no such order" (`404`). Right after a checkout, no events can also mean the order isn't placed yet, when the subscriptions are behind: [incident 04](../e09_incidents/incident-04/SOLUTION.md) shows it. The trace shows that read as the last span of each request.
- The order page says "Your order is being placed", and updates by itself when the view catches up. It asks the server every second, and the server holds each request for up to a second.
- **Subscription lag** shows `order-statuses` about 10 seconds behind, and the other subscriptions of the PostgreSQL event store behind with it, `order-saga` among them. The store feeds all its subscriptions from one thread, so one slow subscription holds back the others. In your checkout's trace, the `handle OrderPlaced` span of `order-statuses` takes 10 seconds, though its `project OrderStatuses` takes a millisecond, and the saga's `handle OrderPlaced`, which asks for the payment and the stock, starts only after it. So `PaymentAuthorizationRequested` is stored 10 seconds after `OrderPlaced`.

**Why**

The page does ask again, but once a second, and the server holds each request: it does the waiting, not the client. It reads the order again and again for up to one second. The trace shows only the hold and the stream read at the end; the code shows the reads, about twenty: the pause between reads doubles from 10 milliseconds up to 50, plus a random part of up to 10. If the order still isn't there, it answers `503` with `Retry-After`, which tells the client when to ask again. Clients that ask again and again on their own add load exactly when the system is already slow: "Blind client-side retries are no-go for the production systems", so "We're shifting retries from the clients to the backend side" ([Long-polling, how to make our async API synchronous](https://event-driven.io/en/long_polling_and_eventual_consistency/)). The one-second limit keeps a request from hanging, and the server from running out of connections. So the difference from blind retries is the pace: one request a second, each held by the server and answered with when to ask again, instead of as many requests as the client can send.

Nothing needs to change, but there is a cost: one slow subscription slows every subscription of the store, and with them the purchase itself. The payment and the stock were asked for 10 seconds late.

In the code: the server's retries are in [LongPolling.java](../../src/main/java/io/eventdriven/core/projections/LongPolling.java#L15), the `503` with `Retry-After` in [ApiExceptionHandler.java:46-51](../../src/main/java/io/eventdriven/ecommerce/ApiExceptionHandler.java#L46-L51), the wait for a newer version in [ConditionalRead.java:21-43](../../src/main/java/io/eventdriven/core/http/ConditionalRead.java#L21-L43) and [OrdersController.java:87-96](../../src/main/java/io/eventdriven/ecommerce/orders/OrdersController.java#L87-L96), and the one thread that feeds the subscriptions in [PostgreSQLEventStore.java:444-445](../../src/main/java/io/eventdriven/core/eventstore/postgresql/PostgreSQLEventStore.java#L444-L445) and [PostgreSQLEventStore.java:266-267](../../src/main/java/io/eventdriven/core/eventstore/postgresql/PostgreSQLEventStore.java#L266-L267).

## The ticket

Neither is a bug, and nothing needs to change. The first customer's second tab showed an old cart: the shop refused to check out what was no longer in the cart, and the customer checked out again. The second customer's order view was behind: the page said so and updated by itself, and the web API answered `503` with `Retry-After` until the view caught up. The order itself was stored at once, but its payment and stock were asked for late, because the other subscriptions waited behind the slow one.

## Asking the agent

**What happened to your cart.** The `postgres` server shows your cart's stream, `ShoppingCart-<customer id>-1`, by `stream_position`. The `grafana` server shows the **Append conflicts** metric and the checkout's `command.handle` span with its error.

Check its answer against these facts:

- The checkout was refused on purpose, because it carried an old version. It isn't a bug.
- The cart's stream has no `ShoppingCartCheckedOut` from tab 2.

**What `OrderStatus` answered while the view was slow.** The `grafana` server shows the lag of `order-statuses` and the other subscriptions, and the `OrderStatus` requests with their status codes.

Check its answer against these facts:

- The order wasn't lost. Its events were stored; only the view was behind.
- The client doesn't need to retry until it gets the order: the server already does that, for up to a second, and then says when to ask again.
