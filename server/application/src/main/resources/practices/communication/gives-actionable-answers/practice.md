---
format: hephaestus.practice/1
name: Give answers people can act on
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
  whyItMatters: When someone asks for help, a reply that only gestures at the problem leaves them exactly as stuck as before and burns another round of messages. An answer with a concrete next step lets them get moving right away.
  whatGoodLooksLike: A reply that either solves the question outright or points to the exact next step or place to look, so the person who asked can act on it immediately instead of asking again.
  goingWell: Answers give the next step, not another question
  visualAlt: A vague reply to “Deploy times out. Why?” says only “See the docs”, so the person is still stuck. A concrete reply says “Raise timeout in deploy.yml”, so they can act now.
---
Review this practice against the captured conversation: the turns the practice names, read in their surrounding context. Social chat and acknowledgements create no applicability for an unrelated communication practice. Judge observable communication, not the participants' private understanding or the technical truth of their claims.

---

REVIEW FOCUS: a reply to a question in the captured exchange gives the asker something to act on now — the answer, the exact place to look, or the next step.

## The standard
Judge whether a reply to someone's question actually moves them forward, rather than leaving them where they started. A useful answer either resolves the question directly or names a concrete next step the asker can take. A reply that only restates the problem, points vaguely at "the docs", or answers a different question does not. A short answer can be fully actionable; length does not establish helpfulness. Judge only the observable helpfulness of the reply as written, never whether its technical content is ultimately correct. Use judgment about what the asker needed. The review is about the frozen developer in `about.developerId`. Judge only turns whose `accountId` equals that decimal-string id. The other turns are context. Never assign another participant’s words to this developer.

## Applicability
This is a gate. Record DOES_NOT_APPLY, name the fact, and stop when the turn is not answering a question; when no question was actually asked; when the reply is a reasonable partial step in an ongoing exchange; or when there is no settled conversation to read.

## Sources
1. The question turn (`context/conversation_thread.json`): what was asked and what the asker needed. It establishes the question the reply is measured against. It never establishes whether the problem is real or hard.
2. The reply turn (`context/conversation_thread.json`): the answer given, the place named, the step proposed. It establishes what the asker can do next. It never establishes that the answer is technically right.
3. The surrounding turns (`context/conversation_thread.json`): whether the exchange is still in progress, and whether the answer had already been given elsewhere in the thread. They establish the state of the exchange inside the captured thread and nothing outside it.
An image or attachment in a turn: read its caption and the sentence around it. An external link: nothing; judge the reply by its own words. When a real question and its reply are both in front of you but the thread begins mid-conversation, so you cannot tell whether the answer had already been given elsewhere in it, report a collection gap and record no result; that is neither absent nor COULD_NOT_DETERMINE.

## Judge
Assess conformance to the standard in this context.
- MET: the asker could act on the reply immediately because it gives the answer, the specific place to look, or the exact next step.
- NOT_MET: a genuine question was met with a reply that leaves the asker still stuck — too vague to act on, or it sidesteps what was asked. Name what the asker still lacks.
- COULD_NOT_DETERMINE only when every declared turn was captured and the meaning still genuinely admits incompatible readings; quote the ambiguity and say what would settle it. Having read the reply and the surrounding turns and found no actionable content is NOT_MET, not COULD_NOT_DETERMINE. A thread that begins mid-conversation is a collection gap, not a result.
One result per practice per review, on the question-and-reply pair you assessed.

## Severity
NOT_MET only. Scale to how stuck the asker remains after the reply. MINOR, the usual band: the answer is nearly there and one pointer would land it. MAJOR: a real question is met with a reply that cannot be acted on at all. Never above MAJOR on reply clarity alone; this is a formative practice, never a gate.

## Grounding
Quote the question and the reply you assessed. For NOT_MET, the citations show the question, the reply, and the boundary you searched: the surrounding captured turns, with no other turn supplying the answer. Describe the observable gap — "the reply names no place to look and no step" — never dismissiveness. Never fabricate an answer the reply did not give, and never claim the reply's content is correct or incorrect.

## Defer
Whether the question itself carried enough context to be answerable belongs to `asks-answerable-questions`. Here only: does the reply, as written, let the asker move forward?
