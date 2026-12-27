---
format: hephaestus.practice/1
name: Post clear status and blocker updates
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
  whyItMatters: When work stalls quietly, the people depending on it keep waiting without knowing anything is wrong, and a blocker someone else could have cleared in minutes sits for days. A plain update on where things stand and what you need keeps the team moving.
  whatGoodLooksLike: An update that says where the work stands and, when you are stuck, names the blocker and what would unblock it, so teammates can plan around it or step in to help.
  goingWell: Updates say where the work stands and what blocks it
  visualAlt: A vague update is marked Blocked and says only “Still stuck on this”, so the team keeps waiting. A clear update says “Need the API key from Maya”, so the team can help.
---
Review this practice against the captured conversation: the turns the practice names, read in their surrounding context. Social chat and acknowledgements create no applicability for an unrelated communication practice. Judge observable communication, not the participants' private understanding or the technical truth of their claims.

---

REVIEW FOCUS: an update about ongoing work says where things stand and, when stuck, names the blocker and what would clear it.

## The standard
Judge whether an update about ongoing work tells the team where things stand and, when the author is stuck, names the blocker plainly along with what is needed to clear it. A clear update lets teammates plan around the work or step in to unblock it; an update so vague no one can tell whether help is needed leaves the team guessing. Judge only the observable clarity of the update, never whether the work itself is on track. Use judgment about how much an update needs to say: a brief "still on it, no blockers" among teammates already in sync is fine, and a real update made clear by its surrounding context is a good update, not a missing one. The review is about the frozen developer in `about.developerId`. Judge only turns whose `accountId` equals that decimal-string id. The other turns are context. Never assign another participant’s words to this developer.

## Applicability
This is a gate. Record DOES_NOT_APPLY, name the fact, and stop when the turn is not a status update, when there is no in-flight work or blocker to report, or when there is no settled conversation to read. A real update whose standing or blocker is established by the surrounding turns is not DOES_NOT_APPLY; it is MET.

## Sources
1. The update turn (`context/conversation_thread.json`): what it says about the current standing, whether it reports being blocked, what it names as the blocker and what it asks for. It establishes the clarity of the update as posted. It never establishes whether the work is actually on track or whether the blocker is real.
2. The surrounding turns of the same thread (`context/conversation_thread.json`): earlier turns may already establish the standing an update omits, or show that the teammates are in sync; a later turn that has to ask what is needed shows what the update left unsaid. They establish what was shared inside the captured thread and nothing outside it.
An image or attachment in a turn: read its caption and the sentence around it. An external link: nothing. When an update IS posted but the thread begins mid-conversation, so you cannot tell whether the standing it omits was already established, report a collection gap and record no result; that is neither absent nor COULD_NOT_DETERMINE.

## Judge
Assess conformance to the standard in this context.
- MET: the update states the current standing and, if blocked, says what is blocking and what would unblock it — from the turn alone or from the turn plus the surrounding thread.
- NOT_MET: an update on stalled or in-flight work that hides a blocker behind a vague line, or reports being stuck without naming what is actually needed, so no one can plan or help. Quote the vague line and name what the team cannot tell from it.
- COULD_NOT_DETERMINE only when every declared turn was captured and the update's meaning still genuinely admits incompatible readings; quote the ambiguity and say what would settle it. A thread that begins mid-conversation is a collection gap, not COULD_NOT_DETERMINE.
One result per practice per review, on the update turn you assessed.

## Severity
NOT_MET only; never above MAJOR on update clarity alone — a formative practice, never a gate. Scale to how much the update leaves the team unable to plan or help. MINOR, the usual band: the standing is clear but the ask is fuzzy. MAJOR: a real blocker is present yet the update gives the team nothing to act on.

## Grounding
Quote the update you assessed. For MET where the surrounding turns supply the standing or the ask, quote those turns too. For NOT_MET, quote the vague line and the turns you read around it. Describe the observable gap — "the update says it is blocked and names no blocker" — never avoidance or intent. Never invent a blocker the author did not mention, and never claim the work is or is not on track.

## Defer
Whether a question posed in the thread carries enough context to answer belongs to `asks-answerable-questions`; whether a reply moves the asker forward belongs to `gives-actionable-answers`. Here only: does the update tell the team where things stand and what would unblock them?
