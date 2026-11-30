"""usage: python3 steps.py <run .jsonl> [...]
Lists every tool call an agent made (Claude Code stream-json or Codex --json), with errors, then its final answer.
A claim in the answer without a call behind it is a claim to question."""
import json, sys

def steps(path):
    calls, answer, stats = [], None, None
    for line in open(path):
        try: d = json.loads(line)
        except ValueError: continue
        item = d.get('item') or {}
        if d.get('type') == 'item.completed':
            kind = item.get('type')
            if kind == 'mcp_tool_call':
                calls.append(f"{item.get('server')}.{item.get('tool')} {json.dumps(item.get('arguments'))[:160]}"
                             + (' -> ERROR' if item.get('error') else ''))
            elif kind == 'command_execution':
                calls.append('shell: ' + item.get('command', '')[:160])
            elif kind == 'agent_message':
                answer = item.get('text')
        elif d.get('type') == 'assistant':
            for c in d['message']['content']:
                if c.get('type') == 'tool_use':
                    calls.append(f"{c['name']} {json.dumps(c['input'])[:160]}")
        elif d.get('type') == 'user':
            for c in d.get('message', {}).get('content', []):
                if isinstance(c, dict) and c.get('type') == 'tool_result' and c.get('is_error'):
                    calls.append('   -> ERROR ' + json.dumps(c.get('content'))[:160])
        elif d.get('type') == 'result':
            answer, stats = d.get('result'), (d.get('num_turns'), d.get('duration_ms'), d.get('subtype'))
    print(f'== {path}: {len([c for c in calls if not c.startswith("   ")])} calls', stats or '')
    for c in calls: print(' -', c)
    print('== ANSWER'); print(answer); print()

for p in sys.argv[1:]: steps(p)
