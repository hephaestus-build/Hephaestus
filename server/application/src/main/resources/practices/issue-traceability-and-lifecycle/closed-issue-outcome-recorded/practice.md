---
format: hephaestus.practice/1
name: Record the outcome of a closed issue
kind: scm.issue
group: issue-traceability-and-lifecycle
reviewOn:
  events:
    - scm.issue.closed
    - scm.issue.updated
  state:
    state:
      - CLOSED
about: AUTHOR
reads:
  contract: 3.0.0
  sources:
    - source: scm.issue.comments
      need: COMPLETE
    - source: scm.issue.core
      need: COMPLETE
reviewedBy:
  by: HEPHAESTUS
  limits: []
lineNotes: true
guidance:
  whyItMatters: A closed issue is where the team looks to learn what was delivered. When its record says which items were done and what happened to the rest, the next person neither guesses nor repeats the digging.
  whatGoodLooksLike: Once an issue is closed, its list is ticked as far as the work went or a comment confirms what was done, and anything not done is named as dropped or deferred.
  goingWell: Each closed issue records what became of its outcome
  visualAlt: "Silent close: closed Issue #57 has nothing ticked and no comment, so others guess. Recorded close: Search is ticked and a comment says “Export deferred to #64”, so others know."
---
Review this practice against the captured issue: its title, description, labels and the discussion the practice names. Labels and templates are context, not proof; a placeholder issue may have no applicability for an actionable-work practice. Do not infer that a bug reproduces or that an outcome was implemented.

For a practice about requested work, establish the current request from the complete issue body and the discussion the practice names. Brief, vague or title-only requests still pass this premise.

When genuinely conflicting current statements leave that request unresolved, record COULD_NOT_DETERMINE for the request-dependent judgment, cite the conflict, and judge neither statement under the standard. Position or date alone does not resolve it. If an explicit authored withdrawal leaves no work requested, record DOES_NOT_APPLY for that judgment and treat earlier requirements as history. Judge a remaining request under the practice's standard. Historical and closure practices retain their own subjects, including accounting for dropped or deferred work.

---

REVIEW FOCUS: the authored record of a closed issue — its body and discussion as captured now — accounts for the outcome the issue states.

## The standard
Judge one bookkeeping act on an issue that is CLOSED as this review reads it: do its body and discussion, as they stand now, account for the outcome the issue itself states? An outcome is stated when the issue gives an observable completion condition you can quote: an acceptance item, a Definition of Done, a Given-When-Then scenario, or an explicit outcome statement in its title or prose. A concrete title alone can state that condition; no checklist or separate body is required. A topic or activity name without a discernible completion condition does not state a checkable outcome, so there is no closure accounting to assess here. A stated item is accounted for when it is ticked, or when the body or a comment clearly confirms it done — a short confirmation is enough when it unambiguously covers the item — or, if it was not done, explicitly says which work was dropped or deferred. A remainder needs accounting only when there is one. Judge what the record says, never whether the work was done or done correctly: a tick or a confirmation records a claim, and an unticked item may describe finished work. The closed state or a closing pull or merge request accounts for nothing by itself, and a statement that names the feature counts only for the items it plainly covers. The person who closed the issue may not be its author; describe the record, never who failed to write it.

## Applicability
This is a gate. Record DOES_NOT_APPLY, name the fact, and stop when: the captured issue is not closed; its current disposition is not planned, duplicate or superseded; or it states no checkable outcome you can quote. The current disposition is the current `state_reason`, or a comment that clearly speaks to the present close; a comment from before an earlier reopen does not decide it, and `completed` alone does not disprove an explicit current disposition statement: some providers synthesize it for every non-duplicate closure. If current statements genuinely conflict, use COULD_NOT_DETERMINE.

## Sources
1. The issue record (`context/metadata.json`): `state`, `state_reason` and `closed_at` as captured when this review ran. They establish the current state and disposition, never what any field said at the close.
2. The title and body (`context/description.md`): the stated outcome and its ticks as they stand now.
3. The discussion (`context/comments.json`): the mirrored comments with their author, `created_at` and `updated_at`, as they stand now; Hephaestus's own comments are left out. A comment can account for an item as fully as a tick. Its dates say when it was written and last edited, never that it existed at the close.
Sub-issue counts and other progress figures are not authored statements and decide nothing here; a sub-issue the body or a comment refers to counts only through what that text says. All of it is the record now; never claim what was true when the issue was closed. If the issue record or the discussion was not captured, or the discussion was captured incompletely, report a collection gap and record no result.

## Judge
Assess conformance to the standard in this context.
- MET: every stated item is ticked or accounted for in the body or discussion. Quote the ticks or the text that accounts for them.
- NOT_MET: the issue is closed, states a checkable outcome, and a portion of it is neither ticked nor accounted for in the body or discussion. Quote the unaccounted items.
- COULD_NOT_DETERMINE: complete captured text leaves it genuinely ambiguous whether a statement covers an item, or what the current disposition is; name the deciding question.
One result per practice per review, on the issue's current authored record.

## Severity
NOT_MET only; never above MAJOR on this alone — non-blocking bookkeeping. MINOR, the usual band: a few stated items neither ticked nor accounted for. MAJOR: most of the stated outcome neither ticked nor accounted for. Identical evidence yields identical severity.

## Grounding
Quote the stated items as written, their tick state, the `state` value, and any text you rely on with its author and dates, and say that this is the record as captured now. Never claim an item was or was not delivered, never claim the record looked this way at the close, and never read the closed state as a tick.

## Defer
Whether the issue stated a checkable outcome in the first place belongs to `issue-has-checkable-outcome`; whether a merged change brought its linked issue's outcome into line belongs to `merge-confirms-the-linked-issue-outcome`; what the record showed at the moment of the close is a question for a person (`issue-closed-with-unmet-outcome`). Here only: does the closed issue's current authored record account for its stated outcome?
