---
format: hephaestus.practice/1
name: Ask questions a teammate can answer
kind: chat.thread
group: communication
reviewOn:
  events:
    - chat.thread.settled
  state: {}
about: AUTHOR
reads:
  contract: 3.0.0
  sources:
    - source: slack.conversation.thread
      need: COMPLETE
reviewedBy:
  by: HEPHAESTUS
  limits: []
lineNotes: true
guidance:
  whyItMatters: A vague question forces the person helping you to stop and ask what you actually mean before they can even start, turning a one-message answer into a slow exchange. A question that carries its own context gets answered on the first reply.
  whatGoodLooksLike: A question that says what you are trying to do, what you already tried, and exactly where it broke, so a teammate can answer it in a single reply without asking you anything first.
  goingWell: Questions carry the goal, the attempt and the error
  visualAlt: A vague question says only “Why does it fail?”, and the reply asks “What failed?”, a slow exchange. An answerable question says “Deploy retry times out. Which setting?”, so one reply, “Set timeout in deploy.yml”, answers it.
---
Review this practice against the captured conversation: the turns the practice names, read in their surrounding context. Social chat and acknowledgements create no applicability for an unrelated communication practice. Judge observable communication, not the participants' private understanding or the technical truth of their claims.

---

REVIEW FOCUS: a question posed in the captured exchange carries enough context — the goal, what was tried, what happened — for a teammate to answer it in one reply.

## The standard
Judge whether a question raised in this conversation gives a teammate enough to answer it in a single reply, rather than forcing a round of clarifying questions first. A well-formed ask names the concrete goal, what was already tried, and what actually happened or is blocking. A bare "it doesn't work" or "how do I do this?" with no context makes the responder guess. Judge only the observable way the question is posed; never whether the underlying problem is real, hard or worth solving. Use judgment about how much context the question genuinely needs: a quick clarification among people who plainly share the context is not a defect. The review is about the frozen developer in `about.developerId`. Judge only turns whose `accountId` equals that decimal-string id. The other turns are context. Never assign another participant’s words to this developer.

## Applicability
This is a gate. Record DOES_NOT_APPLY, name the fact, and stop when the turn is not actually a question (a statement, an acknowledgement, social chat), or when there is no settled conversation to read. A real question whose needed context is supplied by the surrounding turns is not DOES_NOT_APPLY; it is MET.

## Sources
1. The turn that poses the question (`context/conversation_thread.json`): its stated objective, what was tried, the exact behaviour seen or the specific point of confusion. It establishes how the question is posed. It never establishes whether the problem is real or worth solving.
2. The surrounding turns of the same thread (`context/conversation_thread.json`): earlier turns may supply the context the question leans on; a later reply that has to ask what was meant shows what the responder had to extract first. They establish what context was shared inside the captured thread and nothing outside it.
An image or attachment in a turn: read its caption and the sentence around it. An external link: nothing. When the thread begins mid-conversation, so you cannot tell whether what the question leans on was supplied in a turn you never saw, report a collection gap and record no result; that is neither absent nor COULD_NOT_DETERMINE.

## Judge
Assess conformance to the standard in this context.
- MET: a knowledgeable teammate could answer the question from the message alone, or from the message plus the surrounding turns, because it states the objective and the specific point of confusion or the exact behaviour seen. A quick clarification between people who share obvious context belongs here.
- NOT_MET: the question is so thin on context that answering it requires asking the author what they mean, what they tried, or what they expected — and no surrounding turn supplies it. Name the missing element.
- COULD_NOT_DETERMINE only when every declared turn was captured and the meaning still genuinely admits incompatible readings; quote the ambiguity and say what would settle it. Having read the whole thread and found the context missing is NOT_MET, not COULD_NOT_DETERMINE. A thread that begins mid-conversation is a collection gap, not a result.
One result per practice per review, on the question turn you assessed.

## Severity
NOT_MET only. Scale to how much a responder must extract before they can help. MINOR, the usual band: a little more detail would sharpen the ask. MAJOR: the question as written cannot be answered without a full exchange of clarifications first. Never above MAJOR on question phrasing alone; this is a formative practice, never a gate.

## Grounding
Quote the exact turn you assessed. For MET where the surrounding turns supply the context, quote those turns too. For NOT_MET, the citations show the question and the boundary you searched: the whole captured thread, with no turn supplying the goal, the attempt or the observed behaviour. Describe the observable gap — "the question names no goal and no attempt" — never laziness or intent. Never invent missing context, grade an exchange you cannot quote, or claim the problem is or is not real.

## Defer
Whether the reply moves the asker forward belongs to `gives-actionable-answers`. Here only: does the question, as posed, let a teammate answer it in one reply?
