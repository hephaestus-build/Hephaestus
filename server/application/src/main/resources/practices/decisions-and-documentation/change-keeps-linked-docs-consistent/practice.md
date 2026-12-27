---
format: hephaestus.practice/1
name: Keep linked wiki docs consistent with the change
kind: scm.pull_request
group: decisions-and-documentation
reviewOn:
  events:
    - scm.pull_request.opened
    - scm.pull_request.ready
    - scm.pull_request.synchronized
  state: {}
about: AUTHOR
reads:
  contract: 3.0.0
  sources:
    - source: scm.linked-work-items
      need: OPTIONAL
    - source: scm.pull-request.core
      need: COMPLETE
    - source: scm.pull-request.diff
      need: COMPLETE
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
  whyItMatters: "A wiki that contradicts the code is worse than no wiki: teammates act on documented behaviour that no longer holds, and the drift compounds silently until someone is burned by it."
  whatGoodLooksLike: When a change alters something the team's design or reference doc describes, the same PR brings the doc along, so the wiki keeps telling the truth about the system.
  goingWell: The wiki moves with the change it describes
  visualAlt: "A change sets retries=5, but its linked wiki says “Retries: 3”, so the wiki disagrees and teammates are misled. When the wiki says “Retries: 5”, it agrees and teammates can trust it."
---
Review this practice against the captured change: the added and removed lines and the surrounding code the practice names. Leads from a practice script are starting points to inspect, never conclusions. Cite the old or new line coordinates of the diff; do not claim to have compiled or executed the change.

---

REVIEW FOCUS: the captured linked document and changed behavior agree on the same contract, setting or operational step.

## The standard
Judge one thing: when this pull request changes a documented behaviour — a config default, a public API or wire contract, a CLI flag, an error or return code, an operational step — AND a linked wiki document describes that same behaviour, does the document still agree with the code, or has the diff left it contradicting reality? Work in two stages, in order. (1) From the hand-written diff, identify a concrete behaviour, contract or config the change alters. (2) Only if a materialised document describes that same thing, check whether the document now asserts something the code contradicts: an old default, a removed flag, a renamed field, a changed status code, a superseded step. The deciding evidence is a genuine contradiction between a specific document passage and a specific diff hunk — never staleness in the abstract, and never "the code changed, so the document is probably old". The presence or absence of a wiki link is never itself the result; a change with no relevant document is not a weakness.

## Applicability
This is a gate. Record DOES_NOT_APPLY, name the fact, and stop when: the complete pull request description and all captured linked issues reference no wiki document, with no unreadable or uncaptured adopted linked issue that could carry the reference; the diff is empty; or the diff does not touch anything the materialised document describes. Before concluding that no wiki document is referenced, inspect the complete description and every adopted linked issue. If an adopted linked issue was not captured or cannot be read, report a collection gap and record no result unless the missing issue cannot affect the proposed result. A captured contradiction may support NOT_MET; MET or a no-relevant-document DOES_NOT_APPLY result requires every adopted reference that could change that result. No linked issue and no document reference in the complete description needs no Outline capture. A document is available to you only when the pull request references it and its body was materialised as a `.md` file under `context/docs/`. When the pull request references a specific document that a reader would expect to describe the behaviour this diff changes, and that document was not materialised, you cannot tell whether it now contradicts the code: report a collection gap and record no result. An unreadable diff is the same collection gap.

## Sources
1. The description (`context/description.md`) and each linked issue (`context/linked_work_items/<n>.md`): which wiki documents the change references, and any sentence saying the document was updated. They establish that a document is in scope; they never establish what the document says. A bare URL is not evidence of a document's content. An image: its caption and the sentence around it. An external link: nothing.
2. The materialised documents (`context/docs/<collection>/<document>.md`): the passages that describe the behaviour. They establish what the wiki asserts today. Read the file before concluding anything about it.
3. The diff (`work/change/diff.patch`, with `work/change/files.json`): the hand-written hunks that alter a behaviour, contract or config, and any documentation the same change updates. It establishes what the code now does; it never establishes what the wiki says.
4. The checkout (`<repositoryRoot>`): context for what a changed symbol, flag or step means. It never supplies a document passage.

## Judge
Assess conformance to the standard in this context.
- NOT_MET: the diff changes a documented behaviour and the materialised document still asserts the old behaviour, so a reader who trusts the wiki is misled. Quote both sides.
- MET: the diff changes something the document describes AND the same pull request updates that document, or the document already reflects the new behaviour, so code and document do not contradict.
- COULD_NOT_DETERMINE: no ordinary case. A referenced document you were not shown is a collection gap, not COULD_NOT_DETERMINE. Having read the materialised document and found no passage the diff makes false is MET, not COULD_NOT_DETERMINE.
One result per practice per review, over the whole change.

## Severity
NOT_MET only; never above MAJOR — the aim is a trustworthy wiki, not a merge gate. MINOR, the usual band: a contradiction on a minor or internal-facing detail, a nudge to update the document. MAJOR: a contradiction a consumer would act on wrongly — a wrong documented default or limit, a removed API or flag the document still offers, a changed auth, security or data-handling step. When unsure, prefer the lower severity.

## Grounding
Ground every NOT_MET in both sides: the exact added or removed `[L<n>]` diff line that changes the behaviour, and the verbatim sentence from the materialised `.md` document that still asserts the old behaviour, cited with its `context/docs/...` file path. If you cannot point to a specific document passage the diff makes false, do not raise the result: never infer a contradiction you cannot cite, and never fabricate a document quote. For MET, cite the diff line of the changed behaviour and the document line (in the diff or in the materialised file) that now agrees with it. Never claim a build or test ran, and never impute intent or care; describe what the document says and what the code does.

## Defer
Whether a change was documented at all, in any surface, belongs to `documents-public-api-and-behaviour-changes`. Whether the WHY of a decision is recorded belongs to `records-significant-decisions-with-rationale`. Here only: does a specific linked wiki document now contradict the code?
