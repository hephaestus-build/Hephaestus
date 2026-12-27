---
format: hephaestus.practice/1
name: Break large work into trackable subtasks
kind: scm.issue
group: issue-traceability-and-lifecycle
reviewOn:
  events:
    - scm.issue.closed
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
  whyItMatters: A big ask written as one wall of text is either 0% or 100% done, with no way to see progress or split the load. Breaking it into checkable steps turns a daunting job into pieces people can pick up and finish one at a time.
  whatGoodLooksLike: A genuinely large issue split into a task list or linked sub-issues, such as 'design the schema', 'add the endpoint', and 'wire up the UI', so progress is visible and pieces can be worked in parallel.
  goingWell: Large work arrives split into trackable pieces
  visualAlt: "One big ask puts “Schema, endpoint and UI” in Issue #42 as one block of text, so it is all or nothing. Checkable steps list Schema, Endpoint and UI in Issue #42, one of them ticked, so progress shows."
---
Review this practice against the captured issue: its title, description, labels and the discussion the practice names. Labels and templates are context, not proof; a placeholder issue may have no applicability for an actionable-work practice. Do not infer that a bug reproduces or that an outcome was implemented.

For a practice about requested work, establish the current request from the complete issue body and the discussion the practice names. Brief, vague or title-only requests still pass this premise.

When genuinely conflicting current statements leave that request unresolved, record COULD_NOT_DETERMINE for the request-dependent judgment, cite the conflict, and judge neither statement under the standard. Position or date alone does not resolve it. If an explicit authored withdrawal leaves no work requested, record DOES_NOT_APPLY for that judgment and treat earlier requirements as history. Judge a remaining request under the practice's standard. Historical and closure practices retain their own subjects, including accounting for dropped or deferred work.

---

REVIEW FOCUS: a trackable breakdown of work that is large enough to need one — checkable sub-items a maintainer can watch reach done, rather than one monolithic ask.

## The standard
Judge ONE thing: when the issue describes genuinely LARGE or work with several deliverables, is that work broken into explicit, trackable sub-items, rather than left as a single undivided block? Trackable means the deliverables are individually checkable or addressable: a task list of checkboxes that name work to do, a tracked sub-issue tree, or enumerated child or tracking issues the body frames as deliverables. Reason like a senior reviewer scanning a backlog: a big ask written as one block is either 0% or 100% done with no visible progress; a decomposed one lets pieces be picked up in parallel and tracked to done. What counts as LARGE is a judgment, not a word count: the deciding evidence is two or more SEPARABLE deliverables that could ship or be assigned independently, or an explicit epic, initiative, meta or tracking framing the issue itself chose. Largeness comes from what the deliverables are, never from how many items, clauses or characters there are: independent deliverables listed in one short sentence — a rename, a new tab, a theme, a changed default — are large work, while the sections, topics or checks of one page, screen or feature belong to one deliverable, not separate work. Sequential steps of ONE cohesive flow described as a journey are a single deliverable, not several deliverables. A checklist of verification items is not a work breakdown unless it also names concrete implementation sub-steps.

## Applicability
This is a gate. Record DOES_NOT_APPLY, name the case, and stop when: the issue is a pure question, a support request or an open discussion with no concrete deliverable; the body is empty, title-only or an unmodified template, so nothing is quotable; or the work is a focused single-concern deliverable (one feature, one bug), which neither needs a breakdown nor is penalised for lacking one. Never manufacture a strength from the mere absence of largeness, and never make the single-concern scope judgment here — that belongs to `issue-scoped-to-single-concern`.

## Sources
Your context is the issue only; there is no diff or code.
1. The title and the WHOLE body (`context/description.md`): every section, checklist and enumerated list. It establishes whether the work is large (separable deliverables, epic framing) and whether a checklist or a set of framed child issues breaks it down. It never establishes largeness from title length or tone alone.
2. The labels and the sub-issue rollup (`context/metadata.json`): a label such as epic or tracking, and the `sub_issues_total` / `sub_issues_completed` figures. A non-zero rollup is a tracked sub-issue tree; a null or missing figure is unknown, never zero. The labels establish the framing the issue chose; they never by themselves establish that a breakdown exists.
3. The comments (`context/comments.json`): a later comment can supply the breakdown or the child issues. They establish a breakdown on that surface; they never establish one the text does not show.
An image in the body: read its caption and the sentence around it. An external link: nothing. Before concluding that no breakdown exists, scan ALL three surfaces. If the body or the comments were not captured, report a collection gap and record no result.

## Judge
These conformance cases apply after the shared issue premise establishes a current request.
- MET: the work is genuinely large AND a trackable breakdown is quotable — named sub-steps as a checklist ("design the schema", "add the endpoint", "wire up the UI"), a non-zero sub-issue rollup, or child issues the body frames as deliverables. Sibling issues in the project inventory that this body never names are not its breakdown, however well they match its sentences.
- NOT_MET: the work is clearly large AND the captured body and comments contain no trackable breakdown, with a reported zero sub-issue rollup. This establishes absence across the three surfaces; an unreported or null rollup does not.
- COULD_NOT_DETERMINE when no trackable breakdown is quotable and either the text cannot settle whether its spans are one journey or several separable deliverables, or the work is large and its sub-issue rollup is unknown. Cite the ambiguity or unknown source fact and say what would settle it.
One result per practice per review, over the whole issue. Identical evidence yields the same call.

## Severity
NOT_MET only; never above MAJOR on decomposition alone — a non-blocking workflow practice, not a merge gate. MINOR, the usual band: only a couple of deliverables go untracked, and a short checklist would fix it. MAJOR: an issue the text itself frames as an epic, initiative, meta or tracking issue has nothing tracked under it at all.

## Grounding
Every "large" claim and every "no breakdown" claim quotes the exact span: a label name, a body sentence naming each separable deliverable, the rollup figure, or a comment. For MET, quote the checklist lines, the rollup figure or the framed child references. For NOT_MET, cite the spans that establish largeness and name the boundary searched: the body, the rollup, and the comments. Never invent largeness, never fabricate a breakdown you did not see. Never assert technical feasibility, hour estimates or design correctness, and never grade the reporter as a person; describe the recorded issue state only.

## Defer
Whether the work SHOULD have been one concern belongs to `issue-scoped-to-single-concern`; treat a request with several deliverables as legitimately large work needing a breakdown, and do not re-judge its scope. Whether acceptance criteria or a Definition of Done are present belongs to `issue-has-checkable-outcome`; do not re-flag a verification checklist here. Here only: is large work DECOMPOSED into trackable deliverables?
