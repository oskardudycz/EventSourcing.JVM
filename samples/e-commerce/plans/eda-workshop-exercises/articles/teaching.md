# How the exercises teach: research

Read on 29 November 2026 by Claude in the main session, at Oskar's request: "You can also research in the internet of best pracices of teaching and exercises, but not some bs marketing materials but stuff like "training from the back of the room"". Each point says where it came from; the quotes are short and exact, the rest is paraphrase.

## Sources

- Sharon Bowman, *Training From the Back of the Room! 65 Ways to Step Aside and Let Them Learn*, Pfeiffer, 2008: <https://oreilly.com/library/view/training-from-the/9780787996628>. Not read in full; the points below come from three summaries:
  - Carlton Nettleton, "The 4Cs": <https://appliedframeworks.com/blog/the-4cs-connection-content-concrete-practice-conclusion>
  - Jenny Tarwater on brain-based learning, InfoQ, 2018: <https://www.infoq.com/news/2018/07/brain-based-learning>
  - Pair-programming workshop glossary: <https://pair-programming-workshop.github.io/docs/glossary/training_from_back_of_the_room>
- Paul A. Kirschner, John Sweller, Richard E. Clark, "Why Minimal Guidance During Instruction Does Not Work", *Educational Psychologist* 41(2), 2006, 75–86: <https://caseresources.hsph.harvard.edu/resource/why-minimal-guidance-during-instruction-does-not-work>; their reply to the commentaries (Schmidt et al.; Hmelo-Silver et al.), 2007: <https://ntnu.no/wiki/download/attachments/8324914/sweller_kirschner_clark_reply_ep07.pdf>
- Manu Kapur and Ido Roll on productive failure: <https://www.unh.edu/teaching-learning-resource-hub/sites/default/files/media/2023-06/itow-productive-failure-kapor.pdf>; Sinha and Kapur, meta-analysis of 53 studies (166 comparisons), *Review of Educational Research*, 2021, summarised at <https://www.weforum.org/stories/2021/09/students-who-productively-fail-learn-more/>

## What they say

- **The 4Cs (Bowman).** A session goes Connections, Concepts, Concrete Practice, Conclusions. Connections: learners "make connections with what they already know, or think they know". Concepts: new information, short and multi-sensory. Concrete Practice: learners "actively practice a new skill using the new information" and teach others. Conclusions: learners summarize, evaluate, and commit to using it. The questions behind them (Tarwater, quoting Bowman): "What does the learner already know?", "What does the learner need to know?", "How can they demonstrate they know it?", "How will they use it?"
- **The learner does the talking (Bowman).** "The person speaking is doing the most learning!" Of the "Six Trumps": talking over listening, writing over reading, shorter over longer. Keep input segments "ten minutes or less"; direct instruction a minority of the time (the glossary says 20-30%).
- **Guided, not minimal (Kirschner, Sweller, Clark).** For novices, pure discovery is less effective and efficient than guidance designed for them, because of working memory and the difference between experts and novices. Their critics (problem-based and inquiry learning) answer that it works with scaffolding, which both sides accept.
- **Productive failure (Kapur).** Trying a problem before the instruction beats instruction first for conceptual understanding, when the instruction follows and builds on the attempts. "Failure" means the learners usually don't find the full solution on their own. Design matters: scaffolding the attempts helps; it didn't help young children.

## What it means for the exercises

- **Connections:** each README starts with "From your own work": a question about the attendee's own systems, before the problem.
- **Concepts:** the "Why" stays short: the problem as a story, the goal, the background (the general problem as the articles describe it, the words, the articles to read). Never the solution: attendees discover it from the outside in (Oskar, 29 November 2026).
- **Concrete Practice:** the tasks say what they are about and where to look, never the answer. The hints scaffold the search (where to look, what to compare), as Kirschner, Sweller and Clark and the scaffolding replies ask; they never say what to find.
- **Conclusions:** each README ends with "Wrap up", before the solution link, written for that exercise. The workshop runs on Zoom, mostly in groups; Oskar prefers groups of 2 to 4, and working alone also works (29 November 2026). So the group agrees, per case, on whether anything needs to change and what shows it, and answers one question about a system they work on. Groups that did the same exercise compare answers and ask each other what shows them; someone alone writes their answers down before reading the solution.
- **The explanation comes after the attempt:** `SOLUTION.md`, or the trainer's debrief, explains the mechanism with the code and the articles, after the attendee tried, as productive failure needs.
