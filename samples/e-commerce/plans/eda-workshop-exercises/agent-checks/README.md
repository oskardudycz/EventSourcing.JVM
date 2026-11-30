# Checking the agents' answers in an exercise

These scripts check what Claude Code and Codex answer when an attendee asks an exercise's "Ask the agent" questions, and how an attendee played by an agent gets through the exercise.

## Before you start

- Start the workshop with the exercise's scenario, on fresh volumes, so old purchases don't mix in. Use a separate Compose project, so your own `eventsourcing_*` volumes stay untouched:

  ```shell
  cd samples/e-commerce
  export COMPOSE_PROJECT_NAME=workshop-check ECOMMERCE_IMAGE_TAG=<published tag>
  docker compose --profile all --profile workshop down -v
  WORKSHOP_SCENARIO=<scenario> docker compose --profile workshop up -d --wait
  ```

  Add `MESSAGING_BUS=rabbitmq` for RabbitMQ.
- Don't restart the workshop while the agents run, or in the middle of an exercise. Kafka and otel-lgtm have no volumes: a restart empties the topics and the traces, while Postgres keeps the events. The agents then can't prove what happened before it.
- Codex needs `default_tools_approval_mode = "approve"` for each MCP server in `.codex/config.toml`, which the repo has, and `codex exec --trust` saves a trust entry for the folder in `~/.codex/config.toml`.

## 1. Ask the questions as an attendee would

```shell
./ask.sh e04.q "Why did Dan's PaymentAuthorized come twice?" "Why don't orders appear?"
```

It runs `claude -p` and `codex exec` in `samples/e-commerce`, each with only the repo's agent config (`.mcp.json` with `--strict-mcp-config` and `--setting-sources project` for Claude; `.codex/config.toml` and a read-only sandbox for Codex) and `AGENTS.md`. Ask the README's questions word for word. Each follow-up question resumes the same conversation. Codex's final answer goes to `<name>.q<n>.codex.answer.md`, and every step of both agents to `<name>.q<n>.<agent>.jsonl`. `AGENTS=claude` or `AGENTS=codex` runs one of them.

## 2. Read the steps, not just the answer

```shell
python3 steps.py runs/e04.q.q1.claude.jsonl runs/e04.q.q1.codex.jsonl
```

It lists each MCP call (server, tool, arguments, error) and shell command, then the final answer. A claim with no call behind it was made up or taken from the code; ask "which call showed you that?".

## 3. Check the claims against the running workshop yourself

Check each claim with psql (`docker exec workshop-check-postgres-1 psql -U postgres`), the Tempo API (`localhost:3000/api/datasources/proxy/uid/tempo/api/search`), the Kafbat API (`localhost:8090/api/clusters/e-commerce/topics/<topic>/messages/v2`) and Loki, and against the facts the exercise's SOLUTION says to check the answer against. Counts that grow, such as captures, move while the shopper keeps buying: recount at the time of the agent's query.

## 4. Play an attendee

```shell
./attendee.sh e04_delivery-guarantees kafka
```

Claude Code reads only the kit's and the exercise's README, does the tasks with curl and the MCP servers, and then compares its answers with the SOLUTION. It ends with what the README gave away, where it left it guessing, the concepts it missed, broken links, and a list of changes. It can take up to 40 minutes. Check every suggested change against the code and the running shop before taking it: an attendee without a browser misses what the UI shows, such as Springwolf's example payloads.

## What goes into the docs

- A wrong answer from either agent becomes a "Check its answer against this fact" line in the exercise's SOLUTION.
- A question the agents can't answer becomes a fix in the exercise's README or in the sample's `AGENTS.md`.
- A change the attendee suggests goes into the README once it is checked.
