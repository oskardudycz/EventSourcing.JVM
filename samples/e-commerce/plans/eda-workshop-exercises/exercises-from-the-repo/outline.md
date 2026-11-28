# Exercise outline

Agreed in Q14 in `../qa.md`: nine exercises, concepts grouped, each with several tasks. Faults corrected after Q36: every scenario breaks things at the edges, not the sample's code (`acceptance-criteria.md`). The README-to-exercise table at the end uses these names.

The LLM with MCP servers is a tool in every exercise, not an exercise of its own. Each exercise has one scenario (`WORKSHOP_SCENARIO=<topic name>`), which can turn on several faults, each for a different fixed customer.

| # | Exercise | Tasks | Scenario faults |
|---|---|---|---|
| 1 | `tools` | One purchase by hand, then find it in every tool (shop, Swagger, Springwolf, EventCatalog, Grafana, Kafka UI, pgAdmin); answer questions from EventCatalog, Springwolf and Swagger only (who reads `PaymentFailed`, which queue binds `payments-responses`, what *capture* means); ask the LLM to explain the flow and check each claim | none; the shopper runs |
| 2 | `correlation` | Follow the correlation and causation ids of one purchase: two correlation ids, the provider's answer continues Pay now, where the ids live (`message_metadata` in the PostgreSQL event store, broker headers, baggage); then find why one trace breaks | trace context dropped on one channel |
| 3 | `idempotency` | Send a command twice in Springwolf; click Pay now twice and Cancel after confirmation; send a late `PaymentFailed` for an old payment; publish `ShoppingCartCheckedOut` twice; find the duplicated `PaymentAuthorized`; compare with the cart, which throws | `PaymentAuthorized` delivered twice for one customer |
| 4 | `delivery-guarantees` | A message published twice after a forwarder crash (at-least-once); Kafka "down" while orders keep coming (event store as outbox), plus `docker compose stop kafka` for the real errors; a poison message on the bus (retry, `<queue>-dlt`, replay); a poison event in a store subscription (no dead-letter queue, views stop) | subscription transaction fails once after the forwarder published; every publish fails, run-time switch; sandbox stock check fails for one product; a subscription's database write fails every time |
| 5 | `concurrency-and-consistency` | Two tabs on one cart (`412`); answers in reverse order and the customer cancelling while the authorization arrives (version conflicts, retries); a slow view (long polling, `304`, `503`) | one message delayed on the bus; a subscription's database write slowed |
| 6 | `compensation-and-deadlines` | Out of stock, rejected fulfillment, refused capture after the package left; a lost webhook and the worker that unblocks the order | sandbox refuses a capture; nobody answers on the sandbox warehouse; short deadlines |
| 7 | `versioning` | An old shape of a message on the bus and of a stored event; contract tests | old shapes published (needs a real v2 in the sample) |
| 8 | `incidents` | Tickets with symptoms only, started by alias (`incident-01` ...); an agent with the MCP servers (open, `../mcp-options/findings.md`) | mixes of the faults above, plus a subscription transaction that fails once after `OrderMetrics` counted the revenue |
| 9 | `tests` | `PurchaseTests` with `expectTrace`, telemetry from tests in Grafana, a browser test (needs a JDK; demo for others) | none |

## Idempotency in the README, and the exercise that shows it

| README says | Where | Exercise |
|---|---|---|
| "Every decision is idempotent: a command that arrives twice, or too late, decides no events" | The order decides, the saga only translates | `idempotency` |
| Modules ignore a message they can't use, so the process keeps moving; the cart throws because a person must see the error | same section | `idempotency`, `concurrency-and-consistency` |
| A version conflict is retried up to three attempts, safe because the deciders are idempotent | same section | `concurrency-and-consistency` |
| The saga derives ids, so the same event twice sends two identical commands | same section | `idempotency` |
| A second click on Pay now before the expiry gets the same page | Where the steps come from | `idempotency` |
| The order ignores answers about any payment but its current one | When a step fails | `idempotency` |
| A wake-up that comes too early, or twice, appends nothing | Deadlines and workers | `compensation-and-deadlines` |
| A projection skips an event its version has passed; the summary and the forwarder share one checkpoint | The projections behind the external events | `delivery-guarantees`, `incidents` (views stay right while the revenue meter counts twice) |
| A forwarder publishes, then stores the checkpoint; a crash between publishes again, and the handlers absorb it | Delivering messages reliably | `delivery-guarantees` |
| A handler that runs again after a redelivery writes its messages with the same message ids | Seeing what happens | `delivery-guarantees`, `correlation` |
| A deleted document keeps no version, so a replay can bring a view back | What this sample doesn't cover | none: replaying a view is a follow-up that breaks the code |

The sample has no table of processed message ids: idempotency comes from the state the decider sees and from derived ids, not from deduplication by message id.
