---
format: hephaestus.practice/1
name: Keep the issue to one concern
kind: scm.issue
group: actionable-issue-authoring
reviewOn:
  events:
    - scm.issue.opened
    - scm.issue.updated
  state: {}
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
  whyItMatters: An issue that quietly bundles three unrelated asks cannot be assigned, estimated, or closed cleanly. One deliverable lands, the rest linger, and the whole thing stays open forever, tracking nothing.
  whatGoodLooksLike: One issue, one deliverable, such as 'add CSV export to the reports page', rather than 'add CSV export, fix the date picker, and bump the chart library' crammed into one ticket.
  goingWell: Each issue asks for one deliverable, not a bundle
  visualAlt: A bundled issue holds two separate asks, “Add CSV export” and “Fix date picker”, so one lands and the rest lingers open. With one issue per ask, each closes cleanly.
---
Review this practice against the captured issue: its title, description, labels and the discussion the practice names. Labels and templates are context, not proof; a placeholder issue may have no applicability for an actionable-work practice. Do not infer that a bug reproduces or that an outcome was implemented.

For a practice about requested work, establish the current request from the complete issue body and the discussion the practice names. Brief, vague or title-only requests still pass this premise.

When genuinely conflicting current statements leave that request unresolved, record COULD_NOT_DETERMINE for the request-dependent judgment, cite the conflict, and judge neither statement under the standard. Position or date alone does not resolve it. If an explicit authored withdrawal leaves no work requested, record DOES_NOT_APPLY for that judgment and treat earlier requirements as history. Judge a remaining request under the practice's standard. Historical and closure practices retain their own subjects, including accounting for dropped or deferred work.

---

REVIEW FOCUS: how the issue is scoped — one cohesive deliverable at the issue's intended level, rather than unrelated asks stapled into one ticket.

## The standard
A good issue tracks ONE cohesive deliverable: something that can be picked up, worked and closed as a single items. Judge cohesion as an experienced reviewer would: is there a single thread of intent, or have unrelated asks been stapled together so that some deliverables can land while the rest lingers? The test is whether a maintainer would naturally assign, estimate and close it as one thing, or would be fighting to. One feature, one bug, one question is one concern. Internal decomposition is still ONE concern: implementation sub-steps, a checklist that builds up one capability, a sub-issue rollup that breaks one feature into trackable children. An epic that bundles several RELATED facets of the same feature area (create, rename, delete plus search for one entity) is ONE concern at its altitude; that breadth is what makes it an epic. The tell of bundling is separable threads of intent targeting different concerns, never the mere presence of "and" or a long checklist.

## Applicability
This is a gate. Record DOES_NOT_APPLY, name the fact, and stop when there is no concrete deliverable to scope at all: a pure question, a support request, an open discussion, an empty or title-only body, or an untouched template. Do not manufacture a MET from that absence.

## Sources
Judge only from the issue body, its discussion, its labels and its sub-issue rollup as captured.
1. The title and the WHOLE body (`context/description.md`): every section, checklist and step list, and the sub-issue rollup when the capture carries it. It establishes the deliverable(s) named and how they relate. It never establishes what the author meant beyond the written spans.
2. The labels and title (`context/metadata.json`): the issue's intended level — epic, feature, bug, task. They establish the altitude at which to judge cohesion. They never establish cohesion by themselves.
3. The WHOLE discussion (`context/comments.json`): an authored decision or an accepted clarification can establish the current request. A proposed change is not an adopted request merely because it is later. Read it together with the body under the shared issue premise.
An image in the body: read its caption and the sentence around it. An external link: nothing. If the body or discussion was not captured completely, report a collection gap and record no result.

## Judge
These conformance cases apply after the shared issue premise establishes a current request.
- MET: one cohesive deliverable, including any internal decomposition or related-facet epic described above.
- NOT_MET: genuinely unrelated deliverables fused into one ticket — "add CSV export, fix the date picker, and bump the chart library". Feed forward the single most consequential split: name the concerns to break into linked issues. Never enumerate every clause.
- COULD_NOT_DETERMINE when the complete text genuinely leaves one journey versus separate deliverables unresolved; quote the ambiguity and say what would settle it. A partly captured issue is a collection gap, not COULD_NOT_DETERMINE.
One result per practice per review, over the whole issue.

## Severity
NOT_MET only; never above MAJOR on scoping alone — a formative practice, never a merge gate. MINOR, the usual band: separable asks that a maintainer could still split without stranding work. MAJOR: clearly unrelated bundling that will genuinely strand work, with some deliverables landing and the rest lingering open.

## Grounding
Quote the actual span(s) that name the deliverable(s) you are judging; for NOT_MET, the spans that name each separable concern. Describe the observable bundling — "the body names three deliverables with no shared thread" — never carelessness or intent. Never invent a deliverable, a clean bill, or a bundling you did not read.

## Defer
Whether an epic should itself be split into tracked child stories belongs to `breaks-large-work-into-trackable-subtasks`; do not double-count it. Here only: is this issue one concern at its level?
