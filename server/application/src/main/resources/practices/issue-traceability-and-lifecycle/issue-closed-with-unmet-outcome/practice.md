---
format: hephaestus.practice/1
name: Confirm the outcome before closing the issue
kind: scm.issue
group: issue-traceability-and-lifecycle
reviewOn:
  events:
    - scm.issue.closed
  state: {}
about: AUTHOR
reads:
  contract: 3.0.0
  sources: []
reviewedBy:
  by: PEOPLE
  humanReason:
    code: AT_CLOSE_STATE_NOT_CAPTURED
    description: Hephaestus reads an issue as it stands when the review runs, after the close. Its checklist, sub-issue progress and comments can all change after the close, and the issue can be reopened and closed again, so what Hephaestus reads cannot show what was still open when it was closed. Whether the outcome was confirmed at that close needs a person who saw it.
  limits: []
lineNotes: true
guidance:
  whyItMatters: Closing an issue tells the whole team it is handled. Closing it with a checklist item still unticked or sub-issues still open drops that work quietly, and someone hits the gap later expecting it to be done.
  whatGoodLooksLike: Before closing, every acceptance item is checked and every tracked sub-issue is finished, or a comment says plainly what is being dropped and why, so 'closed' honestly means done.
  goingWell: null
  visualAlt: "Issue #57 is closed with Search ticked, Export open and a comment that says only “Done, closing”, so the gap is found later. Closed and explained, the comment says “Closing: export not needed”, so there are no surprises."
---
Review this practice against the captured issue: its title, description, labels and the discussion the practice names. Labels and templates are context, not proof; a placeholder issue may have no applicability for an actionable-work practice. Do not infer that a bug reproduces or that an outcome was implemented.

For a practice about requested work, establish the current request from the complete issue body and the discussion the practice names. Brief, vague or title-only requests still pass this premise.

When genuinely conflicting current statements leave that request unresolved, record COULD_NOT_DETERMINE for the request-dependent judgment, cite the conflict, and judge neither statement under the standard. Position or date alone does not resolve it. If an explicit authored withdrawal leaves no work requested, record DOES_NOT_APPLY for that judgment and treat earlier requirements as history. Judge a remaining request under the practice's standard. Historical and closure practices retain their own subjects, including accounting for dropped or deferred work.

---

REVIEW FOCUS: evidence dated to the close accounts for the issue's stated outcome, through confirmed completion or an explained remainder.

## The standard
When an issue is CLOSED as done, judge whether its own stated definition of done was confirmed at that close — every checkable acceptance item ticked and every tracked sub-issue finished — or whether a remainder was named at the close. Assess this single closure decision only, never the work: an empty checkbox may simply never have been ticked while the work was genuinely done. A closing comment that says plainly what is being dropped or deferred and why accounts for the remainder. The question is about the record as it stood at the close, and only evidence dated to that close can answer it. Never assert compile, runtime or correctness behaviour; there is no diff or code here.

## Applicability
This is a gate. Record DOES_NOT_APPLY, name the fact, and stop when evidence dated to this close shows the issue was not closed as done: closed as not-planned, wontfix, duplicate, superseded or deferred. The current `state_reason`, body and rollup describe the latest state, not this close, so they cannot settle whether this close was done or stated a checkable outcome; when nothing dated to the close does, the gate is unresolved and the Judge records COULD_NOT_DETERMINE. DOES_NOT_APPLY belongs to scope facts dated to the close, never to evidence you could not read or could not date.

## Sources
1. The issue record (`context/metadata.json`): state, `state_reason`, `closed_at`, labels and the sub-issue rollup. `closed_at` dates the close and nothing else. The body, labels and rollup are their values when the review read them, which is after the close; they never show their values at the close.
2. The title and body (`context/description.md`): the current text. A checkbox can be ticked, unticked or added after the close, and the issue can be reopened and closed again, so a current checkbox is not a checkbox at the close.
3. Comments (`context/comments.json`): `created_at` dates when a comment was written, not its present text, which may since have been edited; a comment written after the close is never a disposition at the close.
When the comments or the issue record were not captured, report a collection gap and record no result.

## Judge
The undesirable behaviour is closing as done with a stated outcome unmet and unaccounted for. Assess conformance to the standard in this context.
- NOT_MET: evidence dated to this close shows a done-item still open at it — an unchecked acceptance or Definition-of-Done line, or a rollup short of complete — and nothing at the close names where that remainder went.
- MET: evidence dated to this close shows every checkable item ticked and every tracked sub-issue completed, or a remainder named at the close.
- COULD_NOT_DETERMINE: the issue was closed as done or with an unrecorded disposition, and the only record of its checklist, rollup or closing comments is the one read after the close. Name the undated fact. Never decide either cell from the current body, the current rollup or current comment text, whichever way they point.
One result per practice per review, on the single at-close question. Do not infer a longitudinal or developer-wide pattern from this one issue.

## Severity
NOT_MET only; never above MAJOR on outcome confirmation alone — non-blocking. MINOR: an open sub-issue rollup alone. MAJOR: an unconfirmed acceptance or Definition-of-Done condition with nothing at the close accounting for it. A remainder named at the close is not a negative. Identical inputs yield identical severity.

## Grounding
Every claim cites an exact quoted span and says what dates it: the state or `state_reason` value, the `closed_at` timestamp, and for either assessed cell the at-close evidence of each item it relies on. A Could not determine result cites what was read, states that it is dated after the close, and records the unresolved question in its open questions. Describe only observable state — "closed as done with '<quoted line>' still unchecked at the close" — never a charge against the closer. Never fabricate a checklist, a clean bill or a disposition.

## Defer
Whether a NEW or OPEN issue defines a checkable outcome belongs to `issue-has-checkable-outcome`. Here only: was the stated outcome confirmed at the close?
