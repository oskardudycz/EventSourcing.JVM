#!/usr/bin/env bash
# usage: attendee.sh <exercise folder, e.g. e04_delivery-guarantees> [kafka|rabbitmq]
# Claude Code plays an attendee who does the exercise with curl and the MCP servers, then compares with SOLUTION.md.
# Output goes to $OUT (default: runs/ next to this script).
set -u
here=$(cd "$(dirname "$0")" && pwd)
out=${OUT:-$here/runs}
mkdir -p "$out"
cd "$(git -C "$here" rev-parse --show-toplevel)/samples/e-commerce"
ex=$1; bus=${2:-kafka}
run=${ex//\//-}
prompt="You are an attendee of the workshop \"Light and dark side of event-driven architecture\", working alone. The workshop is already running on $bus with this exercise's scenario. Read only workshop/README.md, workshop/$ex/README.md and the README of the folder above it, and the pages they link, except SOLUTION.md. Don't read any other file in this folder: no code, no tests, no AGENTS.md. Do the exercise's tasks as an attendee would. You have no browser: use curl for the shop, the sandbox pages, the Developer tools page and the browser tools' HTTP APIs (Grafana at localhost:3000, pgweb at localhost:8081, Kafbat UI at localhost:8090, RabbitMQ management at localhost:15672 with guest/guest, EventCatalog at localhost:3001, Springwolf and Swagger on localhost:8080), and the MCP servers for the 'Ask the agent' part. For each task, report: what you found and the evidence (request and answer, query and rows); where the README gave the answer away instead of letting you discover it; where it left you guessing; which concept you needed that it doesn't explain; which link is broken or points at the wrong line. Only after all tasks, read workshop/$ex/SOLUTION.md and say where your answers differ from it and why. End with a list of concrete changes to the exercise README."
timeout 2400 claude -p "$prompt" --setting-sources project --mcp-config .mcp.json --strict-mcp-config \
  --output-format stream-json --verbose \
  --allowedTools "mcp__grafana" "mcp__postgres" "mcp__kafbat" "mcp__rabbitmq" "Read" "Grep" "Glob" "Bash(curl:*)" \
  > "$out/$run.$bus.attendee.jsonl" 2> "$out/$run.$bus.attendee.err" < /dev/null
