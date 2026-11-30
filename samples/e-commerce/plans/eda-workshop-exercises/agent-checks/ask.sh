#!/usr/bin/env bash
# usage: ask.sh <run name> <question> [<follow-up question> ...]
# Asks Claude Code and Codex the questions, one conversation each, in samples/e-commerce with only the shipped agent config.
# AGENTS=claude or AGENTS=codex runs one of them. SERVERS="grafana" (space-separated) limits the MCP servers both get.
# Output goes to $OUT (default: runs/ next to this script).
set -u
here=$(cd "$(dirname "$0")" && pwd)
out=${OUT:-$here/runs}
mkdir -p "$out"
cd "$(git -C "$here" rev-parse --show-toplevel)/samples/e-commerce"
name=$1; shift
servers=${SERVERS:-grafana postgres kafbat rabbitmq}
mcp_config="$out/$name.mcp.json"
python3 - "$mcp_config" $servers <<'PY'
import json,sys
all=json.load(open(".mcp.json"))
all["mcpServers"]={k:v for k,v in all["mcpServers"].items() if k in sys.argv[2:]}
json.dump(all,open(sys.argv[1],"w"))
PY
claude_tools=(); for s in $servers; do claude_tools+=("mcp__$s"); done
codex_off=(); for s in grafana postgres kafbat rabbitmq; do [[ " $servers " == *" $s "* ]] || codex_off+=(-c "mcp_servers.$s.enabled=false"); done
first_id() { python3 -c "import json,sys
for l in open(sys.argv[1]):
  try: d=json.loads(l)
  except: continue
  if d.get(sys.argv[2]): print(d[sys.argv[2]]); break" "$1" "$2"; }
claude_chain() {
  local session="" n=0
  for q in "$@"; do
    n=$((n+1))
    timeout 1200 claude -p "$q" ${session:+--resume "$session"} --setting-sources project --mcp-config "$mcp_config" --strict-mcp-config \
      --output-format stream-json --verbose \
      --allowedTools "${claude_tools[@]}" "Read" "Grep" "Glob" \
      > "$out/$name.q$n.claude.jsonl" 2> "$out/$name.q$n.claude.err" < /dev/null
    session=$(first_id "$out/$name.q$n.claude.jsonl" session_id)
  done
}
codex_chain() {
  local thread="" n=0
  for q in "$@"; do
    n=$((n+1))
    if [ -z "$thread" ]; then
      timeout 1200 codex exec "${codex_off[@]}" --trust --skip-git-repo-check --sandbox read-only --json -o "$out/$name.q$n.codex.answer.md" "$q" \
        > "$out/$name.q$n.codex.jsonl" 2> "$out/$name.q$n.codex.err" < /dev/null
      thread=$(first_id "$out/$name.q$n.codex.jsonl" thread_id)
    else
      timeout 1200 codex exec resume "$thread" "${codex_off[@]}" --trust --skip-git-repo-check --json -o "$out/$name.q$n.codex.answer.md" "$q" \
        > "$out/$name.q$n.codex.jsonl" 2> "$out/$name.q$n.codex.err" < /dev/null
    fi
  done
}
[ "${AGENTS:-both}" != codex ] && claude_chain "$@" &
[ "${AGENTS:-both}" != claude ] && codex_chain "$@" &
wait
