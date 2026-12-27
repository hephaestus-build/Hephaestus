---
format: hephaestus.practice/1
name: State a problem a maintainer can act on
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
  whyItMatters: Clear descriptions help the next maintainer understand the requested change or problem. They reduce guesswork and give planning and discussion a useful starting point.
  whatGoodLooksLike: A bug report that reads 'uploading a 0-byte file returns 500, I expected a clear validation error' and lists the exact steps to reproduce, so a maintainer can start straight away. Or a request that names one concrete capability with who it helps and why, such as 'reviewers lose track of which files changed in large diffs, so add a per-file changed-lines summary to the review view'.
  goingWell: Issues state a problem a maintainer can act on
  visualAlt: "A vague issue says only “It doesn’t work”, so the maintainer guesses. An actionable issue says “Empty file upload returns 500” and “Expected: validation error”, so the maintainer can start."
---
Review this practice against the captured issue: its title, description, labels and the discussion the practice names. Labels and templates are context, not proof; a placeholder issue may have no applicability for an actionable-work practice. Do not infer that a bug reproduces or that an outcome was implemented.

For a practice about requested work, establish the current request from the complete issue body and the discussion the practice names. Brief, vague or title-only requests still pass this premise.

When genuinely conflicting current statements leave that request unresolved, record COULD_NOT_DETERMINE for the request-dependent judgment, cite the conflict, and judge neither statement under the standard. Position or date alone does not resolve it. If an explicit authored withdrawal leaves no work requested, record DOES_NOT_APPLY for that judgment and treat earlier requirements as history. Judge a remaining request under the practice's standard. Historical and closure practices retain their own subjects, including accounting for dropped or deferred work.

---

REVIEW FOCUS: the issue, read on its own, lets a maintainer picture the work at the scope it states and begin.

## The standard
Judge whether the issue states enough for a maintainer to begin the kind of work it requests. A specific title must locate the work. Its body, comments or a materialized document it delegates to must state the following core:

- Defect, including an untyped issue asserting a malfunction: actual behaviour, expected behaviour and a concrete reproduction path. Steps, a stack trace, an exact error or a failing test can provide that path.
- Capability request: a concrete requested behaviour a maintainer can begin building. Who benefits, why, an acceptance block, a design and a specification are not additional prerequisites.
- Epic, umbrella or requirement card: substantive scope at that level; implementation detail can live in child work.

A concrete, quotable acceptance-criteria, Definition-of-Done or Given-When-Then block can supply the core on its own. Assess other forms by the kind of work they actually request.

## Applicability
This is a gate. Record DOES_NOT_APPLY, name the fact, and stop when there is no work-kind to judge: a pure question or open discussion that asserts no defect and requests no capability. Do not demand reproduction steps of a discussion. A title that names a task or a capability ("Add a dark-mode toggle", "Update the setup guide") is engineering work even when the body is empty: the gate passes and the empty body is the lapse, never DOES_NOT_APPLY.

## Sources
1. The title and the WHOLE body (`context/description.md`): every section, template field, step list and criteria block. It establishes the kind of work and the substance stated inline. An image: read its caption and the sentence around it. An external link: nothing.
2. The title and labels (`context/metadata.json`): a deliverable-type label names the kind of work. It never establishes substance by itself; an empty template echoing the title under such a label is still empty.
3. The comments (`context/comments.json`): evidence from the captured issue; substance stated there counts. They never establish substance you cannot quote from them.
4. Linked design, decision or spec documents (`context/docs/`): when the issue delegates its substance to a document materialized here, read it. A concrete capability or interface the document actually specifies is substance an implementer can start from; count it as observed rather than demanding the issue restate it inline. A generic document or a placeholder marker that does not concretely pin THIS work supplies nothing.
When the issue delegates its substance to a specific named document that was NOT materialized, you cannot tell whether that substance exists: report a collection gap and record no result, never a claim against prose you were never shown. If the issue text was not captured completely, the same.

## Judge
These conformance cases apply after the shared issue premise establishes a current request.
- MET: a specific title locates the work and its kind's core is genuinely present and quotable — inline, in a comment, or in a materialized document the issue delegates to.
- NOT_MET: the title does not locate the work, or a required element of its kind's core is missing because the issue delegates to nothing and states none itself, or the materialized document is generic or a placeholder. Name the missing element.
- COULD_NOT_DETERMINE: the standard itself has no ordinary undecidable case. A complete but empty or vague body is an assessed gap — NOT_MET — not COULD_NOT_DETERMINE; an incomplete capture is a collection gap, not a result.
One result per practice per review, over the whole issue.

## Severity
NOT_MET only; never above MAJOR — a non-blocking authoring-practice nudge, not a merge gate. Identify the missing required elements of this standard before assigning severity.

Severity depends on the kind of work.

- Defect: MINOR when the issue states a concrete observable malfunction or a reproduction path. A stated concrete malfunction establishes a defect's core even without reproduction steps. MAJOR when the issue states neither a concrete observable malfunction nor a reproduction path.
- Capability request, epic or card: MINOR when the requested work is concrete and startable but its title does not locate it. MAJOR when the work is unstartable because no concrete capability or scope is stated.

An empty body, a placeholder or repetition of a vague title supplies no core.

## Grounding
Every element you call present must be quotable from the captured issue — the title, the body, a comment, or the materialized document; an element you cannot quote is absent. For NOT_MET, evidence.search records the boundary you searched, and the citations quote from it: the whole body, the labels, the comments, and the `context/docs/` documents or their absence. Never invent content and never grant a clean bill you did not verify. Describe the observable gap — "the body names a symptom but no reproduction path" — never the reporter's intent or character.

## Defer
Whether the issue has a checkable or measurable outcome belongs to `issue-has-checkable-outcome`. Here only: can a maintainer picture the work and start?
