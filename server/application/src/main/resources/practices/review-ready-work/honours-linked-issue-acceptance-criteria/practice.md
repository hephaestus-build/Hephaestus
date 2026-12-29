---
format: hephaestus.practice/1
name: Say which acceptance criteria are done
kind: scm.pull_request
group: review-ready-work
reviewOn:
  events:
    - scm.pull_request.merged
    - scm.pull_request.opened
    - scm.pull_request.ready
  state: {}
about: AUTHOR
reads:
  contract: 3.0.0
  sources:
    - source: scm.linked-work-items
      need: REQUIRED
    - source: scm.pull-request.core
      need: COMPLETE
    - source: scm.pull-request.diff
      need: REQUIRED
    - source: scm.repository.tree
      need: OPTIONAL
    - source: scm.pull-request.checks
      need: OPTIONAL
    - source: scm.review-threads
      need: OPTIONAL
reviewedBy:
  by: HEPHAESTUS
  limits: []
lineNotes: true
guidance:
  whyItMatters: When you close an issue, everyone assumes its whole checklist is done. A quick note on what you finished and what you left for later spares your reviewer from re-checking each item, and keeps the unfinished work from quietly disappearing.
  whatGoodLooksLike: "A line in the description such as 'Closes #57: login and reset are done here, the rate-limit item moves to #61', so the change can be checked against its own definition of done."
  goingWell: Each change says which acceptance criteria it met
  visualAlt: "A pull request says “Closes #57” with its criteria unmentioned, so all are assumed done. A pull request that also notes Login and Reset as done and “Rate limit deferred to #61” lets nothing get dropped."
---
Review this practice against the captured pull or merge request at its pinned version: the change itself, the description as written, the commits, the review discussion and the linked context the practice names. Distinguish what the author wrote from what a reviewer, a template or the provider's current state says.

---

REVIEW FOCUS: a pull request that closes a tracked work item with checkable acceptance criteria says which of those criteria it satisfies and which it defers.

## The standard
Judge ONE thing: when a change CLOSES a tracked work item that carries checkable acceptance criteria — a Definition-of-Done or acceptance-criteria heading, a task list, a Given-When-Then block, an enumerated must/should list — can a reviewer tell from the pull request itself which criteria this change satisfies and which are deferred? A good handoff maps the change to those criteria: "Closes #57: login and reset done here; rate-limit deferred to #61", or a checked task list mirroring the item's entries, so the change can be confirmed against its own done-list without reverse-engineering. This is a delivery and traceability practice about how the change is handed off — never a code-defect claim and never an assertion that a criterion is unmet.

## Applicability
When a closing reference names an issue in `otherRepositories`, answer `NO_ACCESS` only if the description alone cannot establish the mapping.
This is a gate. The applicability exists only when the authored handoff claims to close a tracked item that carries a quotable, checkable criterion. Record DOES_NOT_APPLY, name what ruled it out, and stop when the linked item you could read carries no closing entry with a checkable criterion: no closing reference at all, or an item that states no checkable criterion — a title alone, a user story ("As a …, I want …"), or prose with no list, checklist or acceptance section is not a checkable criterion. A candidate item alone does not open the applicability, and neither does a body that references an item without a checkable criterion. How an item is referenced — a closing keyword, a bare mention, a branch number — is a syntax fact, not adoption: inspect the exact mention in context, since examples, templates and code may name unrelated work.

## Sources
1. The description (`context/description.md`) and the title (`context/metadata.json`): the closing reference and any done/deferred mapping — a checked task list, a Given-When-Then or DoD block, a sentence naming what is done and what moves elsewhere. They establish what the handoff says. They never establish whether a criterion is met.
2. The source branch (`context/metadata.json`) and the commits (`context/commits.json`): further places a work-item number may appear. They establish how the item is referenced, nothing more.
3. Each linked item (`context/linked_work_items/<n>.md`: number, title, url, state, labels, body; `how` in `linked_work_items.json`): the criteria block to map against. It establishes whether a checkable criterion exists and its exact wording. It never establishes that the pull request adopted it; the closing reference in the text or the provider's own link (`how: closesOnMerge`) does that.
4. The diff (`work/change/diff.patch`): the touched-file set, read only to ground a heavier severity. It never establishes that a criterion is met or unmet.
If the linked items were not captured, you cannot tell whether there was a done-list to map to: when the body carries a closing reference but no mapping and the item's criteria are unreadable, report a collection gap and record no result. The MET path does not depend on that file: a body that carries a closing reference together with an explicit checked task list, Given-When-Then or DoD block mapping the change to enumerated criteria is judged from the body alone.

## Judge
Assess conformance to the standard in this context.
- MET: the closing pull request maps the change to the item's criteria — stating what is done here and what is deferred. The mapping may be implicit: a body whose statements name the substance of each criterion as done (or deferred) honours it, and a checklist that copies the criteria is a mapping; a checklist format is never required. A template's own Definition of Done — items about the merge request's form (title format, lint, a local build, screenshots) rather than the item's criteria — maps nothing, however many of its boxes are ticked. Quote the closing reference and the criteria span.
- NOT_MET: a quotable closing reference to an item with a checkable criteria block, and the body neither names the substance of the criteria as done nor defers them — a restatement of the title, an empty template, or a body that speaks of something else. Frame it as a forward-looking handoff request — "state which of #N's criteria this satisfies and which are deferred" — never as a failure.
- COULD_NOT_DETERMINE: the captured text leaves genuinely open whether the mention closes the item; name the question that would settle it. Having read the body and the item and found no mapping is NOT_MET, not COULD_NOT_DETERMINE.
One result per practice per review. Use your judgment as an experienced reviewer for cases not enumerated here.

## Severity
NOT_MET only; never above MAJOR on this practice alone — non-blocking. MINOR, the usual band: a single nudge to state coverage. MAJOR only when, having actually scanned the touched-file set in the diff, you can ground a plausible gap: a concrete quoted criterion has no corresponding surface in the touched files — the item requires an error state and the diff adds only the happy path — and the body does not mark it deferred. Phrase even this as "state whether <criterion> is in scope here or deferred". When you cannot ground a gap, stay MINOR. Identical inputs yield identical severity.

## Grounding
Every result quotes the work-item number, its closing reference, and the exact criterion span from the linked item's body, citing the item's url. For NOT_MET, the citations show the closing reference, the criteria block, and the body read through without a mapping. You have the diff and an excerpt, not the running system: never claim to have run, compiled or verified the change, and never assert a specific criterion is unmet, missing or broken — you point at a handoff gap, not at correctness. Never invent or demand a criterion the item never stated. Describe what the body says against what the item states; never impute intent or character.

## Defer
Whether the issue itself is well written belongs to the issue-authoring practices (`issue-has-checkable-outcome`); the pull request description in general belongs to `describe-what-and-why`; marking the change ready and linking its issue at all belongs to `ready-and-traceable-handoff`. Here only: does the closing change say which stated criteria it covers?
