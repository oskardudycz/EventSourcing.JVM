# Progress: where frameworks record metrics

- [x] Axon Framework (axon-micrometer, message monitors)
- [x] Wolverine + Marten (OpenTelemetry metrics, business metrics)
- [x] Emmett (metrics / OpenTelemetry)
- [x] findings.md summary (copied by the main session from the hand-off)

## Log

- Created folder and progress file.
- Axon done: read metrics-micrometer sources (axon-4.13.x), SimpleCommandBus, AbstractEventBus, AbstractEventProcessor; docs 4.11 and 5.3 metrics pages, streaming processor error handling. Next: Wolverine.
- Wolverine + Marten done: Wolverine main source (MetricsConstants.cs, WolverineRuntime.cs, WolverineRuntime.Tracking.cs, Executor.cs, MetricsSamples.cs), docs logging + idempotency pages; Marten OpenTelemetryOptions.cs, docs/otel.md, async-daemon page; JasperFx Workshops slide 07. Next: Emmett.
- Emmett done: main source (collectors, attributes.ts, handleCommand.ts), docs guides, sample README; checked tag 0.42.5 and npm dist-tags. Writing findings.md was refused by the harness (subagents may not write report files); findings were returned to the caller in the hand-off instead.
