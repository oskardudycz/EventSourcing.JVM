# Review: does the kit teach its concepts step by step?

Done on 30 November 2026, at Oskar's request: "proper gradual learning and explaining needed concepts as we go through exercise=>solution=>exercise following teaching research and style", "consider diagrams, screens", "ALL EXERCISES IN e-commerce". The yardstick is `articles/teaching.md`.

## The yardstick, as questions

From `teaching.md` (Bowman's 4Cs, Kirschner, Sweller and Clark, Kapur):

1. **Can the attendee attempt the task?** Novices need the concepts a task relies on before they start it (guided, not minimal). The README's "Why" may give the words and the background, never the answer or the mechanism. A concept explained in an earlier solution counts as known, but only if the kit names it where it is needed: a word in "Words we use", linked from the README or the hint. A sentence such as "Exercise 3 showed that…" names an exercise, not a concept, and the attendee can't follow it.
2. **Does the attendee meet the mechanism in practice before it is explained?** Productive failure works when the instruction comes after an attempt and builds on it. A solution that explains something no task made the attendee look at is a lecture, not a debrief.
3. **Does the solution explain how the shop does it?** What the attendee saw, then the mechanism, then the code and the library's docs, then the article. Short and direct.
4. **Does a picture show something the text can't?** A diagram is worth it where the attendee has to hold several moving parts at once: a race, a retry, a chain. Not where it repeats a list.

## Concepts the kit relies on, and where each one is met, explained and reused

| Concept | Practised first | Explained | Reused | Gap |
| --- | --- | --- | --- | --- |
| Trace, span, attribute | e01 task 1 (Tempo) | e01 README defines trace and span; nothing says how they are made | every exercise | how the shop records spans, metrics and logs was nowhere in the exercises, only in the sample README (Oskar's point) |
| Observation → span and timer; ids only on spans | e02 task 1 (dashboard can't show Ben) | e02 solution, task 1 | e10 | needs the e01 explanation first; no word to link |
| Metric vs trace (known unknowns) | e02 task 1 | e02 solution | e09 | fine |
| `command.handle`: read, rebuild, decide, append if still at the version read; version before = after means nothing stored | **never asked about**: e01 shows the spans, but no task looks at one | nowhere in the exercises; the sample README's Cross-module section | e03 task 1 hint, e04 task 1.4, e05 task 1, e06 task 7.2, e07 task 4 | the most reused mechanism in the kit is never practised or explained before it is used; hints point at the attributes without saying what they mean |
| Correlation and causation ids | e02 task 2 | e02 solution, task 2 | e04 task 2.5, e07 task 3, e10 | the chain (stored event → record → command → stored event) is a paragraph; a picture shows it at once |
| Baggage | e02 task 3 ("what is still there") | e02 solution, task 2, now with Spring Boot's baggage settings | e10 | fine once task 2 explains it; task 3 pointed back with "as task 2 explained" |
| Predictable ids | e03 cases 2, 4, 5 | e03 solution, case by case | e06 task 2 | three cases rest on one chain of ids; a picture shows the chain once |
| At-least-once: send, then checkpoint | e04 task 1 | e04 solution, task 1 | e09 incidents 02, 06 | the order of the steps (send, commit fails, read again, send again, receiver stores nothing) is a race; a sequence diagram shows it |
| Broker retries and dead letters | e04 task 2 | e04 solution lists code lines only | e06 task 6 | how: no word on the back-off or on Spring Kafka's and Spring AMQP's parts, no docs links |
| Optimistic concurrency, expected version | e03 task 3 (`412`), e05 tasks 1 and 2 | e05 solution | e06 task 5 (`ETag` is the revision) | no word in the list, though e05's Why names the articles |
| Retry after a version conflict (`RetryTemplate`) | **never**: no task produces one | e05 solution, task 1 (added in `c12a0719`) | e03 solution section 3 mentions it | told, not seen. The shop shows it: three adds at once give one trace with `command.handle` `failure`, `failure`, `success` (checked on the running shop, 30 November 2026, and pinned by `CommandHandlerTests.eachAttemptOfARetriedConflictHasItsOwnSpan`) |
| Long polling | e05 task 3 | e05 solution, with a diagram | e09 incident 04 | fine |
| Two consumers, queue order vs processing order | e06 tasks 6 and 7 | e06 solution | e09 | the race in task 7 is the hardest thing in the kit to picture from text |
| Deadlines and workers | e07 tasks 3 and 4 | e07 solution names the worker | e09 incident 05 | how the worker runs (scheduled, reads a to-do list, sends a command) is in the sample README's "Deadlines and workers", not linked |

## What was wrong with my previous changes (uncommitted on top of `c12a0719`)

- Sentences that point at an exercise instead of carrying a concept: e02 README "In exercise 1, you saw…", e04 README "Exercise 3 showed…", e05 README "Exercise 3 touched it…", e02 solution "Exercise 1's solution showed…", "as task 2 explained", e05 solution "As exercise 1's solution showed…", "You met that path in task 2 too". Oskar: "strawman references".
- The `command.handle` explanation went into e01's solution without a task that makes the attendee look at a `command.handle` span: explanation without an attempt.
- The retry stayed told, not seen.

## Fixes

1. **Words list.** Add "Command handler and stream version" and "Optimistic concurrency", in the general terms of the articles. READMEs and hints link the word where a task relies on it, instead of naming an exercise.
2. **e01.** Task 1's Tempo bullet asks what one `command.handle` span says. The solution explains it after that attempt, with the diagram, and how the shop records spans, metrics and logs, with the code and Spring Boot's docs.
3. **e02.** README: drop the back-reference. Solution: task 1 stands on its own; task 2 keeps the id chain diagram and the baggage settings; task 3 says itself that the baggage travels in its own header.
4. **e03.** Hints link the command handler word. Solution case 1 explains the decision with the word, not a back-reference. Keep the id chain diagram.
5. **e04.** README: drop the back-reference. Solution: keep the sequence diagram and the broker retries with docs.
6. **e05.** README: drop the back-reference, keep the word. Task 2 gets a step that produces a retry: three adds at once, then the trace. The solution explains the retry from what the attendee saw, with the two-tabs diagram, the code and Spring Framework's docs.
7. **e06.** Task 7.2's hint links the command handler word. Solution: keep the two-consumers diagram.
8. **e07.** Solution, task 3: how the worker runs, with the code, Spring's scheduling docs and the sample README's "Deadlines and workers".
9. **e10, incidents:** no gap found. e10 relies on e02's concepts, which it names (trace context, correlation id); the incidents are tickets with no teaching part.

## Screenshots

The existing screenshots in `assets/howto` show dashboards and alert rules, which attendees open themselves in the same tasks. The pictures that would help aren't there: a Tempo trace tree (e01, e02 task 3: Ben's trace starting at `process`), a Kafbat record's headers (e02 task 3), and the three `command.handle` spans of a retry (e05). They need the running workshop and a browser; not taken in this pass.
