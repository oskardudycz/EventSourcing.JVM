# Where Axon, Wolverine (with Marten) and Emmett record metrics

Researched on 28 November 2026 by a fresh-context subagent, after Q40 in `../qa.md`, from the frameworks' GitHub source (fetched with `gh api`) and their official docs. The subagent couldn't write files, so Claude in the main session copied its report here.

## Summary

- All three instrument their subscription-side component (event processors, the async daemon, processors), but only with technical metrics: counts, durations, lag, capacity.
- None of their docs or samples records business metrics (revenue, lead times) in a projection or subscription. None says it's wrong either.
- The one business-style example is Marten's custom counters, recorded "after every successful `SaveChangesAsync()`": on the write side, after the commit.
- Emmett and Marten count appended events after the append succeeds, as this sample's `EventStoreObservations` does (`core/eventstore/EventStoreObservations.java`).
- None promises that a metric counts once when a message comes again. Processing is at-least-once in all three, and meters don't roll back with a transaction.

## Axon Framework

Branch `axon-4.13.x`, module `metrics-micrometer`; docs 4.11 and 5.3.

- `MessageMonitor`s hook into the command bus and query bus (on handling), the event bus or store (on publish, success reported in `unitOfWork.afterCommit`, `AbstractEventBus.java` L124-140) and every event processor (on handling, `AbstractEventProcessor.java` L165-205).
- Monitors: MessageCountingMonitor, MessageTimerMonitor, CapacityMonitor, EventProcessorLatencyMonitor, and PayloadTypeMessageMonitorWrapper for one monitor per message type. All technical. Neither metrics page mentions business metrics.
- Double counting: the counter increments right away (`MessageCountingMonitor.java` L100), and a rollback doesn't undo it. A TrackingEventProcessor retries with back-off, so the monitor counts once per attempt. This is a reading of the source; the docs say nothing about monitors on retry. The token guarantee covers the handler's database work: "an event may be handled twice (or more)", so "make the task idempotent".
- Links: [metrics 4.11](https://docs.axoniq.io/axon-framework-reference/4.11/monitoring/metrics/), [metrics 5.3](https://docs.axoniq.io/axon-framework-reference/5.3/monitoring/metrics/), [streaming processors](https://docs.axoniq.io/axon-framework-reference/4.11/events/event-processors/streaming/), [GlobalMetricRegistry](https://github.com/AxonFramework/AxonFramework/blob/axon-4.13.x/metrics-micrometer/src/main/java/org/axonframework/micrometer/GlobalMetricRegistry.java#L120-L158), [AbstractEventBus](https://github.com/AxonFramework/AxonFramework/blob/axon-4.13.x/messaging/src/main/java/org/axonframework/eventhandling/AbstractEventBus.java#L124-L140), [AbstractEventProcessor](https://github.com/AxonFramework/AxonFramework/blob/axon-4.13.x/messaging/src/main/java/org/axonframework/eventhandling/AbstractEventProcessor.java#L165-L205).

## Wolverine and Marten

Wolverine `main`, Marten `master`, docs, JasperFx Workshops slide `slides/07-observability.md`.

- Wolverine records in the message pipeline (`WolverineRuntime.Tracking.cs`): sent on send, execution time and failures once per attempt (`Executor.cs` L236-290, `envelope.Attempts++`), succeeded and effective time once on completion, dead letters on move. The docs call them "performance related metrics". Customization is tagging with `Envelope.SetMetricsTag()`. Since 7.0 the names are dotted (`wolverine.messages.sent`); the published docs still show dashed names.
- Marten: `marten.event.append` counts appended events by type in `MartenCommitMetrics.AfterCommitAsync`, "the commit is already durable here" (`OpenTelemetryOptions.cs` L145-171).
- Marten custom counters (`docs/otel.md` L125-158): "You can add counters of your own that are recorded after every successful SaveChangesAsync()", example `ExportCounterOnChangeSets<long>("billing.invoices.inserted", ...)`; "The callback runs after the transaction has committed". The workshop slide: "Marten — mostly tracing; counters are yours to define".
- Marten async daemon exports `processed`, `gap` and `skipped`, technical only. The slide says projection lag "is *not* an exported metric"; the daemon docs list `gap`. The sources disagree.
- Double counting: Wolverine's durable inbox discards duplicates on receipt ("no more than once"), kept for 5 minutes by default, durable endpoints only; a retry of a failing handler isn't covered. Known gap on PostgreSQL with inbox partitioning. The Marten daemon is "at-least-once", and "Anything a projection or subscription does outside the store session does not roll back".
- Not confirmed: whether `ExportCounterOnChangeSets` callbacks also fire on the daemon's own commits.
- Links: [Wolverine logging](https://wolverinefx.net/guide/logging.html), [idempotency](https://wolverinefx.net/guide/durability/idempotency.html), [Marten otel](https://martendb.io/otel), [async daemon](https://martendb.io/events/projections/async-daemon), [Tracking.cs](https://github.com/JasperFx/wolverine/blob/main/src/Wolverine/Runtime/WolverineRuntime.Tracking.cs), [Executor.cs](https://github.com/JasperFx/wolverine/blob/main/src/Wolverine/Runtime/Handlers/Executor.cs#L236-L290), [OpenTelemetryOptions.cs](https://github.com/JasperFx/marten/blob/master/src/Marten/Services/OpenTelemetryOptions.cs#L145-L171), [otel.md](https://github.com/JasperFx/marten/blob/master/docs/otel.md#L125-L158), [slide](https://github.com/JasperFx/Workshops/blob/main/slides/07-observability.md).

## Emmett

`main`, `src/packages/emmett/src`, docs guides, sample `samples/webApi/expressjs-with-postgresql/README.md`.

- The OpenTelemetry instrumentation is on `main` and in `0.43.0` pre-releases, not in stable `0.42.5`. No observability docs page.
- Command handling: `emmett.command.handling.duration`, one per command call, retries included (`handleCommand.ts` L167-173).
- Append: `emmett.event.appending.count` per event type, after the append returns (`eventStoreCollector.ts` L195-205).
- Processors: `emmett.processor.processing.duration` per batch, `emmett.processor.lag_events` gauge (`processorCollector.ts` L95-159).
- No business metrics in source, docs or samples.
- Double counting: "processing is at-least-once ... make the handler idempotent". A failed attempt is rolled back on PostgreSQL and SQLite, which covers database writes, not counters.
- Links: [eventStoreCollector.ts](https://github.com/event-driven-io/emmett/blob/main/src/packages/emmett/src/eventStore/observability/eventStoreCollector.ts#L195-L205), [processorCollector.ts](https://github.com/event-driven-io/emmett/blob/main/src/packages/emmett/src/processors/observability/processorCollector.ts#L95-L159), [error-handling guide](https://github.com/event-driven-io/emmett/blob/main/src/docs/guides/error-handling.md).
