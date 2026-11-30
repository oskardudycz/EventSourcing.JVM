# Todo: EDA workshop exercises on the e-commerce sample

Plan: `plan.md`. Spec: `spec.md`.

## Steps

- [x] 1. Fixes: business metrics at append, and lag visible for a stuck subscription (8, 9)
- [x] 2. Docker image, CI, the workshop Compose profile and the Gradle task (1, 2)
- [x] 3. Fixes: generated docs that match the code, and no hold left behind by a cancel (10, 11a)
- [x] 4. Foundation: customer id in every message, sandboxes as the one adapter, short deadlines (6, 7, 5)
- [x] 5. Faults, scenarios and the shopper (3, 4)
- [x] 6. Agents and exercises 1 to 4: MCP servers and config, the kit's front door, `tools`, `correlation`, `idempotency`, `delivery-guarantees` (11, 12, 13, 33, 14, 15, 16, 17, 18, 19, 20, 21)
- [x] 6a. Follow-ups from the Q&A after step 5: 202 docs, batch ids under a fault, the stuck-subscription test, comments, login screenshot
- [x] 7. Fix 5 (11b); exercises 1 to 4 that teach, e02 renamed to `observability`, "Words we use" (34), links to the articles and the code; smaller images, all three published by CI; exercises 5, 6, 7, 9 and 10 (22, 23, 23a to 23f, 24 to 31); the check of steps 1 to 7 against the spec and the Q&A. Each README: from your own work, problem, goal and background, never the solution, wrap up. One review with three reviewers (Step, Standards, Articles)
- [ ] 7a. After Oskar merges step 7 and CI publishes the images: every exercise checked by real agents on the published images (each "Ask the agent" question with Claude Code and Codex; each exercise done by an agent as an attendee)
- [ ] 8. Every scenario and way of finding it automated (32)

## Follow-up to discuss (after PR #90)

- Exercise 2: explain how the shop's observability is built (traces, spans, attributes, metrics, logs), with links to the code and the Spring Boot docs and a short, direct explanation.
- Exercise 5: explain the command retry after a version conflict (`CommandHandler`'s `RetryTemplate`), the same way.
- New exercise 02 on integration: internal and external events, enrichment from the summary projections; renumber the others.
- The 503 for a checked-out cart whose order isn't placed yet (Oskar: "we also need to showcase 503 later, if possible").

- [ ] The "context map" isn't a context map (Oskar, 30 November 2026: "why context maps diagram is not context map diagram?"). README.md:1061 and HOWTO.md:244 call EventCatalog's System Context Diagram the context map: it is a C4 system context (an actor, systems, outside systems) with the DDD patterns as unreadable edge labels. A context map shows the bounded contexts and their relationships (upstream/downstream, customer–supplier, OHS/PL, ACL). Check EventCatalog's docs for a view that draws them; otherwise draw it in Mermaid in the README.
