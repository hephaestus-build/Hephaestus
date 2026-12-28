---
format: hephaestus.practice/1
name: Confirm the linked issue's outcome
kind: scm.pull_request
group: issue-traceability-and-lifecycle
reviewOn:
  events:
    - scm.pull_request.merged
  state: {}
appliesWhen:
  anyOf:
    - merged: true
  otherwise: the record of this pull request shows it open, not merged
about: AUTHOR
reads:
  contract: 3.0.0
  sources:
    - source: scm.general-review-comments
      need: OPTIONAL
    - source: scm.linked-work-items
      need: REQUIRED
    - source: scm.pull-request.core
      need: COMPLETE
    - source: scm.pull-request.diff
      need: REQUIRED
    - source: scm.pull-request.checks
      need: OPTIONAL
    - source: scm.review-threads
      need: OPTIONAL
reviewedBy:
  by: HEPHAESTUS
  limits: []
lineNotes: true
guidance:
  whyItMatters: A linked issue with its outcome unconfirmed tells the next person little about what was delivered. After a change merges, recording what landed and naming what moves elsewhere keeps the tracker true.
  whatGoodLooksLike: "After a change merges, its linked issue accounts for what landed: delivered outcomes are marked or reported, any remainder is named, and the issue's state matches."
  goingWell: The linked issue accounts for merged work
  visualAlt: "A merged pull request says only “Added search” and linked Issue #57 has nothing ticked, so the tracker is stale. When Search is ticked and the pull request says “Export deferred to #318”, the tracker is current."
---
Review this practice against the captured pull or merge request at its pinned version: the change itself, the description as written, the commits, the review discussion and the linked context the practice names. Distinguish what the author wrote from what a reviewer, a template or the provider's current state says.

---

REVIEW FOCUS: for merged work, the captured record confirms the linked issue's stated outcome — its adopted outcome items reported as delivered or named as deferred — so the tracker accounts for what was delivered.

## The standard
Judge one thing about this merged pull request: does the captured record bring the linked issue's own definition of done into line with what landed? The merge establishes the applicability; this review assesses confirmation in the capture, not the issue body at merge time. An issue that stated a checkable outcome (an acceptance checklist, a Definition of Done, a Given-When-Then block, tracked sub-issues) is confirmed when the captured record accounts for each outcome item the change adopts — reported as delivered or named as deferred — in the issue, in the pull request body, or in a closing comment. Content decides, not form: a tick, a checked item, an authored delivery bullet or a sentence counts when its wording substantively names a specific adopted outcome item, even under a template heading and while the issue's own boxes stay unticked; no checkbox, heading, closing word or formula is required. A check that names none of the items (builds, reviewed, lint clean), a bare closing reference, a line that names only the feature ("added the search screen"), or an inventory of changes whose link to the items must be inferred from the code confirms nothing about them. Work that delivers a portion of what it adopts is confirmed only when the delivered portion is named and the rest is named as deferred; an adopted item left unmentioned is unaccounted for. It need not close the issue or tick an item twice. Assess only this bookkeeping act, never whether the work is correct: a tick or a delivery line is the author's report, not proof that an item works, was checked or is fulfilled, nor of when it was made; an unticked item may describe delivered work, and a ticked one may not.

## Applicability
When the change implements an issue in `otherRepositories`, answer `NO_ACCESS` if you need the issue to check the outcome.
This is a gate. Record DOES_NOT_APPLY, name the fact, and stop when: the pull request is not merged; a complete linked-work inventory establishes no relevant item, or the linked item states no checkable outcome you can quote (a task list, an acceptance or Definition-of-Done block, a Given-When-Then, or a non-zero sub-issue rollup); or the linked item was closed as not planned, duplicate or superseded, since its outcome was deliberately abandoned. A linked item with an outcome and a merge are the applicability — every captured item this change explicitly implements, closing candidates and adopted partial work alike; a mention alone does not establish that this change must account for the item; the leads from the practice script list each with its items and ticks. A user story without a task list, an outcome heading or sub-issues is no applicability, however plainly the diff delivers it.

## Sources
1. The pull request record (`context/metadata.json`): `state` and `merged_at`. It establishes that and when the change merged. It never establishes the issue's state.
2. Each linked item (`context/linked_work_items/<n>.md`: number, title, state, body; `how` in `linked_work_items.json` says whether the provider records it as a closing candidate): the checkable outcome as written, with its ticks as captured. It establishes what was stated and which items are ticked. Confirmation captured after the merge counts. A missing confirmation describes this capture; it does not establish that confirmation never happened or that it was missing at merge time. Its body is the text as mirrored at capture, and its opening and closing dates are not when any line of it was written. A closed state alone confirms nothing; the ticks or the words do.
3. The body (`context/description.md`) and the discussion (`context/general_comments.json`): a done/deferred account as the standard describes it. They establish what the author said was delivered. They never establish that it was.
4. The diff (`work/change/diff.patch`): read only to ground a heavier severity when a named item is plainly not touched. It never establishes that an item is met.
If the linked item's body or the record's merge time is unavailable, report a collection gap and record no result.

## Judge
Assess conformance to the standard in this context.
- MET: the capture accounts for every adopted outcome item as the standard says, as delivered or deferred. Quote the ticks, lines or sentence that name each item. Judge the recorded done/deferred mapping, not whether the code actually delivers the item.
- NOT_MET: the change merged, the linked item states a checkable outcome, and the capture leaves at least one adopted item unaccounted for as the standard says — unticked and unnamed, whether the issue is closed or open. Quote the unaccounted items and the merge time.
- COULD_NOT_DETERMINE: complete captured text leaves the done/deferred mapping genuinely ambiguous; name the deciding question. A truncated capture of a required checklist is a collection gap and produces no result.
One result per practice per review.

## Severity
NOT_MET only; never above MAJOR on this alone — non-blocking. MINOR, the usual band: one or two items left unaccounted for in the capture with the work plainly delivered, or an authored account that names the outcome loosely. MAJOR: most of the stated outcome is unaccounted for in the captured closed issue, or the captured issue is open with nothing said. Identical evidence yields identical severity.

## Grounding
Quote the outcome items from the linked item as written, the tick state, the merge time from the record, and any authored line that accounts for them. Never claim an item is met, unmet or accounted for from the code; never infer a tick that is not in the capture; never read a closed state as a tick. Credit a tick or an authored line in the item's body or the description as captured; say it was there before, at or after the merge only when independently dated evidence establishes that, since the creation date of a body, a description or a comment alone does not date text edited later. A later capture that confirms the outcome does not undo an earlier result that read it unconfirmed; each stands for the capture it read.

## Defer
Whether a closing pull request's own handoff says which acceptance criteria it covers belongs to `honours-linked-issue-acceptance-criteria`; the issue's own closing decision, when someone closes it by hand, belongs to `issue-closed-with-unmet-outcome`. Here only: does the captured record confirm the linked issue's outcome for the merged work?
