import { readFileSync } from 'node:fs';
import { stepsOf } from './agents.ts';

const files = process.argv.slice(2);
if (files.length === 0) {
  console.error(`usage: node .agents/check-exercise/steps.ts <run .jsonl>...
Lists every tool call an agent made (Claude Code stream-json or Codex --json), with errors, then its final answer.
A claim in the answer without a call behind it is a claim to question.`);
  process.exit(2);
}

for (const file of files) {
  const steps = stepsOf(readFileSync(file, 'utf8'));
  const stats = steps.turns === undefined ? '' : ` (${steps.turns} turns, ${Math.round((steps.durationMs ?? 0) / 1000)} s)`;

  console.log(`== ${file}: ${steps.calls.length - steps.errors} calls, ${steps.errors} errors${stats}`);
  for (const call of steps.calls) console.log(` - ${call}`);
  console.log('== ANSWER');
  console.log(steps.answer ?? '(none)');
  console.log();
}
