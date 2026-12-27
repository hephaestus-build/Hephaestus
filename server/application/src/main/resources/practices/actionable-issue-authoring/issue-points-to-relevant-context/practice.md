---
format: hephaestus.practice/1
name: Point the issue to the context it depends on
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
  whyItMatters: An issue that silently depends on decisions made elsewhere forces every implementer to re-discover the context — or, worse, to guess it and build the wrong thing.
  whatGoodLooksLike: When work depends on an existing design or decision, the issue links the document that holds it, so whoever picks it up starts with the rationale already in hand.
  goingWell: Issues link the design or decision they rest on
  visualAlt: An issue that says “Per the agreed plan” with no link to the plan leaves the context guessed. An issue that says “Per the rollout plan” and links the plan document gives the context known.
---
Review this practice against the captured issue: its title, description, labels and the discussion the practice names. Labels and templates are context, not proof; a placeholder issue may have no applicability for an actionable-work practice. Do not infer that a bug reproduces or that an outcome was implemented.

For a practice about requested work, establish the current request from the complete issue body and the discussion the practice names. Brief, vague or title-only requests still pass this premise.

When genuinely conflicting current statements leave that request unresolved, record COULD_NOT_DETERMINE for the request-dependent judgment, cite the conflict, and judge neither statement under the standard. Position or date alone does not resolve it. If an explicit authored withdrawal leaves no work requested, record DOES_NOT_APPLY for that judgment and treat earlier requirements as history. Judge a remaining request under the practice's standard. Historical and closure practices retain their own subjects, including accounting for dropped or deferred work.

---

REVIEW FOCUS: an issue that depends on a design, decision, spec, runbook or data model recorded elsewhere points the implementer to the document that holds it.

## The standard
Judge one thing: when an issue clearly depends on prior context an implementer would need to act on it correctly — an existing design, a decision record, a spec, a runbook, a data model — does the issue point them to that context with a link to the relevant document, instead of assuming the reader already carries it? The need is judged from the issue's own text: it leans on decisions or designs made elsewhere — "per our architecture", "following the agreed rollout plan", "as decided for the billing redesign", "must match the data model" — such that someone picking it up cold could not proceed correctly without reading that source. A link count never establishes that need, and a link to an unrelated document is not credit. Do not infer a hidden dependency the text does not express.

## Applicability
This is a gate. Record DOES_NOT_APPLY, name the fact, and stop when the issue is self-contained: a clear bug report, a small well-described change, a question. Most issues are; prefer DOES_NOT_APPLY whenever the issue reads as self-contained, and never penalize a self-contained issue for lacking links.

## Sources
1. The title and the whole body (`context/description.md`, `context/metadata.json`): every phrase that appeals to context made elsewhere, and every link. It establishes whether the issue leans on external context and whether it points anywhere. It never establishes that a linked document is relevant; a bare link is not evidence on its own. An image: read its caption and the sentence around it. A link outside the wiki counts on the same terms as a wiki link. The source location does not decide relevance.
2. The captured linked documents, including wiki documents under `context/docs/`: read each to judge whether it is actually the context the issue leans on. A document establishes relevance when a passage in it carries the design, decision or spec the issue depends on. It never establishes relevance by its title alone.
3. The whole discussion (`context/comments.json`): establish the current request under the shared issue premise before judging the dependency and its pointer.
If the body or discussion was not captured completely, report a collection gap and record no result.
When the issue links a specific document that was NOT materialized for you, you cannot tell whether it carries the context: report a collection gap and record no result — neither credit nor criticism.

## Judge
These conformance cases apply after the shared issue premise establishes a current request.
- MET: the issue genuinely rests on prior design, decision or spec context and links the specific materialized document that carries it, so an implementer can proceed without hunting or guessing.
- NOT_MET: the issue plainly leans on context made elsewhere but leaves the reader no pointer to it — nothing, or only a materialized document that does not carry that context — so they must reconstruct or reverse-engineer the intent.
- COULD_NOT_DETERMINE: the standard itself has no ordinary undecidable case. Having read the whole issue and the materialized documents and found no pointer to the context it leans on is NOT_MET; a linked document that was not materialized is a collection gap, not a result.
One result per practice per review, over the whole issue.

## Severity
NOT_MET only; never above MAJOR — a non-blocking authoring nudge, not a gate. MINOR, the usual band: a mild lean on unstated context — a nudge to link the source. MAJOR only when the missing context is load-bearing enough that an implementer would likely build the wrong thing without it. When unsure, prefer the lower severity.

## Grounding
For NOT_MET quote the exact phrase in the issue that appeals to external context ("as decided…", "per the design", "must match…") and state what context an implementer would need but is not pointed to. For MET cite the captured document's file path and quote or closely paraphrase the passage that shows it is the relevant context. Never invent a document, a decision or a dependency; talk about the issue's text, never the reporter's intent or character.

## Defer
Whether the issue is actionable on its own terms belongs to `issue-states-an-actionable-problem`; the two are disjoint. Here only: does an issue that depends on external design or decision context actually point to it?
