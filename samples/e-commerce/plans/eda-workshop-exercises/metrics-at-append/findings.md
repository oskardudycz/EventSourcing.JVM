# How Emmett lets code act on appended events

Researched on 28 November 2026 by a fresh-context subagent, after Q42 in `../qa.md`, from Emmett's source (`main` at `71a541b7`, tag `0.42.5`, pre-release `0.43.0-rc.3`) and its published docs. The subagent couldn't write files, so Claude in the main session copied its report here.

## Summary

- **`almanac`** (`@event-driven-io/almanac`, `0.1.0-rc.3`): "Opinionated observability for event-driven systems": tracer, meter, logger, scopes, with OpenTelemetry, Pino and console providers. It never invokes application code on append. Only on `main` and the 0.43 pre-releases.
- Emmett's write-side mechanisms:
  1. **Command handler middleware `afterAll`** (`main` and 0.43 only). Configured per handler instance in `CommandHandlerOptions.middleware`. Runs once, after the retry loop and after the append committed, with `newState`, `events`, `appendedEvents` and the store's append result, plus `{ streamName, handleOptions }`. **The docs name it as the place for metrics.**
  2. **Event store `hooks.onAfterCommit`**: in-memory and MongoDB only. Fire-and-forget, swallows errors.
  3. **Event store `hooks.onBeforeCommit`**: PostgreSQL (`main` only) and SQLite. Inside the append transaction; a throw rolls the append back.
  4. **Inline projections**: same transaction, meant for read models.
- The docs page `api-reference/eventstore.md` shows a PostgreSQL `onAfterCommit` example that doesn't match the source: PostgreSQL has no such option.

## `afterAll` in detail

- Type: `afterAll(result: CommandHandlerResult<State, StreamEvent, Store>, context: { streamName, handleOptions })` (`src/packages/emmett/src/commandHandling/handleCommand.ts` L61-78, L80-100). Result fields L42-52: `newState`, `events`, `appendedEvents`, `newEvents` (deprecated), `nextExpectedStreamVersion`, `createdNewStream`, on PostgreSQL `lastEventGlobalPosition`.
- `appendedEvents` are the decided events, without per-event positions.
- Runs after the retry loop and the committed append (`handleCommand.ts` L141-147, L328-329), also when the decision returned `[]` (then `appendedEvents` is empty).
- commandhandler.md L109: "`afterAll` runs only after a successful invocation; throwing from it does not roll back events or messages that were already appended."
- commandhandler.md L139: "Use `afterAll` for logging, metrics or other measurements that need the returned result. Use event-store hooks for commit instrumentation that must reflect storage-level behavior."
- guides/command-handling.md L136-138: "Use `middleware.afterAll` when a measurement or notification should describe the completed operation ... Do not use `afterAll` for validation or for anything that must prevent the append."
- Example: `handleCommandWithDecider.middleware.unit.spec.ts` L124-144 records `result.appendedEvents.length`.
- Also on `DeciderCommandHandler` (`handleCommandWithDecider.ts` L68-107) and `WorkflowHandler`. Middleware model in `middleware.ts` L26-48.
- Introduced in `33a9dc0e` (2026-07-20, "Added message handling middlewares to Command, Decider and Workflow handlers").
- Docs: https://event-driven-io.github.io/emmett/api-reference/commandhandler.html, https://event-driven-io.github.io/emmett/guides/command-handling.html#after-all

## `onAfterCommit`

- `eventStore.ts` L264-289 on `main`; batch handler of read events with `streamName`, `streamPosition`, `globalPosition` (`afterCommit/afterEventStoreCommitHandler.ts` L16-28).
- Source comment: called "EXACTLY ONCE if append succeded"; "If the hook fails, its append will still silently succeed"; no retry after a crash; ordering not guaranteed.
- Errors caught and logged (`tryPublishMessagesAfterCommit`, L52-107). Helper `forwardToMessageBus` for notifications.
- In-memory (`inMemoryEventStore.ts` L355-358) and MongoDB (`mongoDBEventStore.ts` L510-516) only; ESDB has no hooks.

## `onBeforeCommit`

- PostgreSQL: `postgreSQLEventStore.ts` L236-260, wired L517-553 (inline projections first, then the hook), run in `schema/appendToStream.ts` L226-345 inside the transaction after positions are set; a non-concurrency error rolls back. Added in `d3a783a8` (2026-09-08). SQLite has it also in 0.42.5.
- postgresql.md L225-227: "Do not call systems outside the database from it ... Write a row through the transaction instead, or handle the committed events in a reactor."
- Open issue #432; PR #448 (merged 2026-11-26, after rc.3) makes processor appends run inline projections and hooks.

## Inline projections

- `projections: projections.inline([...])`; "run within the same transaction as event appends" (postgresql.md L105-151). For read models; side effects go to consumers (L173-175).

## Not confirmed

- Whether PR #448 is in a published rc. Whether `WorkflowHandler`'s `afterAll` matches the command handler's in code. MongoDB's `onAfterCommit` gets no context (TODO at `mongoDBEventStore.ts` L512-515).
- No Emmett sample uses any of these for business metrics.
