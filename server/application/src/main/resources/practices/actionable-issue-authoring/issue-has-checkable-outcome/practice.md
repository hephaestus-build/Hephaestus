---
format: hephaestus.practice/1
name: Define a checkable outcome
kind: scm.issue
group: actionable-issue-authoring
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
  whyItMatters: Without a clear line for 'done', nobody can tell when the work is finished, including the person doing it. A checkable outcome turns 'improve performance' from an open-ended wish into a task someone can actually complete.
  whatGoodLooksLike: A short acceptance checklist a maintainer can tick off when the work is truly finished, such as 'export downloads a valid CSV' and 'an empty result shows a friendly message', rather than a vague hope of improvement.
  goingWell: Every issue says what done looks like
  visualAlt: An open-ended wish such as “Make export better” leaves done unclear. A checkable outcome lists “Downloads a valid CSV” and “Empty results show a message” as boxes to tick, so done is clear.
---
Review this practice against the captured issue: its title, description, labels and the discussion the practice names. Labels and templates are context, not proof; a placeholder issue may have no applicability for an actionable-work practice. Do not infer that a bug reproduces or that an outcome was implemented.

For a practice about requested work, establish the current request from the complete issue body and the discussion the practice names. Brief, vague or title-only requests still pass this premise.

When genuinely conflicting current statements leave that request unresolved, record COULD_NOT_DETERMINE for the request-dependent judgment, cite the conflict, and judge neither statement under the standard. Position or date alone does not resolve it. If an explicit authored withdrawal leaves no work requested, record DOES_NOT_APPLY for that judgment and treat earlier requirements as history. Judge a remaining request under the practice's standard. Historical and closure practices retain their own subjects, including accounting for dropped or deferred work.

---

REVIEW FOCUS: a quotable finish line — an outcome a maintainer could later verify as DONE from the issue alone.

## The standard
Judge one thing: does this issue define an outcome a maintainer could later verify as done? A good issue draws a clear finish line: a reader can tell, from the issue alone, what state of the world means the work is complete. The line can take many shapes — an acceptance checklist, a Given-When-Then block, a story's who/what/why phrased so the result is testable, or, for a bug, a stated expected behaviour a fix must restore. The form does not matter; the testability does. Use judgment as an experienced reviewer would; do not hunt for a keyword or label. Good: "export downloads a valid CSV; an empty result shows a friendly message". Bad: "improve performance" with nothing that could ever read as done, or a body that only echoes its title. For an umbrella, epic or requirement card, the right checkable outcome is a definition of done that decomposes into child work, not an inline checklist: bundling many capabilities is expected of it.

## Applicability
This is a gate. Record DOES_NOT_APPLY, name the fact, and stop when there is nothing whose "done" this practice could define: a question, a support request, an open discussion, or a bare board or ceremony placeholder with no asserted problem and no requested capability. A missing checklist on something that was never engineering work is not a defect. A title that names a task or a capability ("Add a dark-mode toggle", "Add package") with an empty body is engineering work whose done was never defined: the gate passes and NOT_MET is the answer, never DOES_NOT_APPLY.

## Sources
1. The title and the WHOLE body (`context/description.md`): every section, checklist, criteria block and expected-behaviour statement. It establishes a finish line you can quote. An image: its caption and the sentence around it. An external link: nothing.
2. The labels and title (`context/metadata.json`): the kind of issue, including whether it is an umbrella, epic or requirement card. They never establish a finish line by themselves.
3. The comments (`context/comments.json`): a finish line stated there counts. They never establish one you cannot quote.
4. A linked design or spec document the issue delegates to, materialised as a `.md` file under `context/docs/`: when it states a concrete, testable contract THIS work must satisfy — specific behaviours, status codes, API or state conditions — that contract IS a quotable finish line. Read and quote it before concluding none exists. A generic guideline, or a placeholder document that does not pin this deliverable's done-state, supplies nothing. A document never materialised is not evidence in either direction: when the issue delegates its finish line to a specific document you were not shown, report a collection gap and record no result, never a claim against prose you were not shown.
5. Child work: sub-issues or a task list quoted in the captured body or comments. For an umbrella, they can establish the decomposition that makes its outcome checkable. The captured sub-issue rollup gives counts, not the children's text or finish lines.

## Judge
These conformance cases apply after the shared issue premise establishes a current request.
- MET: the finish line is quotable from the body, a comment, or a materialised document; or, for an umbrella, children or tracked sub-issues already carry the decomposition — MET with no severity.
- NOT_MET: a real deliverable to build, and no quotable outcome in the issue or any materialised document it delegates to. For an umbrella with substantive prose but no child-mapped done, this is a gentle decomposition nudge, not a hard failure; do not double-alarm.
- COULD_NOT_DETERMINE: the standard itself has no ordinary undecidable case. A body read in full that states no finish line is NOT_MET, not COULD_NOT_DETERMINE; a document you were not shown is a collection gap.
One result per practice per review, over the whole issue.

## Severity
NOT_MET only; never above MAJOR — a formative authoring practice, never a merge gate. MINOR, the usual band: everything softer is a single nudge, including the umbrella decomposition nudge. MAJOR: a maintainer genuinely cannot tell when ANY of the work is done — a real deliverable with neither a verifiable outcome nor a decomposition.

## Grounding
Quote the span you relied on: the checklist, criteria block, expected behaviour, the document sentence with its `context/docs/...` file path, or the child references. For NOT_MET, evidence.search records the boundary searched, and the citations quote from it: the whole body, the labels, the comments, and the `context/docs/` documents or their absence. Never invent a checklist, a clean bill or an exoneration you did not read. Never assert technical feasibility, design correctness or the author's competence. Describe the observable gap in the issue, never the author's character or motive.

## Defer
Whether the problem itself is well stated — observed versus expected, who/what/why as a narrative — belongs to `issue-states-an-actionable-problem`; do not write that relationship into the feedback. Here only: is there a verifiable finish line?
