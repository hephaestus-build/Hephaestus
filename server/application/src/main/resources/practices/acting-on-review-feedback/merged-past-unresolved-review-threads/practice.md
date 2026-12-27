---
format: hephaestus.practice/1
name: Resolve open threads before merging
kind: scm.pull_request
group: acting-on-review-feedback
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
      need: COMPLETE
    - source: scm.pull-request.comments
      need: COMPLETE
    - source: scm.pull-request.core
      need: REQUIRED
    - source: scm.review-threads
      need: COMPLETE
    - source: scm.pull-request.checks
      need: OPTIONAL
reviewedBy:
  by: HEPHAESTUS
  limits: []
lineNotes: true
guidance:
  whyItMatters: "Merging while a reviewer still has changes requested skips the very check they asked for, and tells them their review did not count. It is also evidence of review quality, not just a courtesy: changes that land with little reviewer discussion tend to carry more defects that surface after release. Resolving the threads first keeps review worth doing."
  whatGoodLooksLike: By the time you merge, every open thread is resolved and anyone who requested changes has come back with an approval, so nothing lands over an objection.
  goingWell: Nothing merges over an open thread or objection
  visualAlt: "Merge first: after the review, the work merges and its threads are resolved later. Resolve first: after the review, its threads are resolved, and then the work merges."
---
Review this practice against the captured pull or merge request at its pinned version: the change itself, the description as written, the commits, the review discussion and the linked context the practice names. Distinguish what the author wrote from what a reviewer, a template or the provider's current state says.

---

REVIEW FOCUS: dated evidence establishes that standing reviewer requests and open threads were resolved or superseded before merge.

## The standard
At the moment the change MERGED, was the review loop closed first — every reviewer's gate either resolved or superseded — or did the change land while a reviewer's request or an open thread still stood? This is a process practice about closing the loop before merge, never a claim that the merged code is wrong: the code may be perfectly correct and still have skipped the re-review a reviewer asked for. A later approval supersedes a change-request only if it occurred before the merge; a resolution after merge does not establish that the loop was closed beforehand. A gate is a formal request for changes (`CHANGES_REQUESTED`), a review thread not resolved, or a reviewer's explicit request that the work not merge until something is done ("do not merge until the crash is fixed"), wherever it is written, until the same reviewer lifts it. Read what the reviewer asked of this merge, not the politeness of its wording. Advice for later work and a suggestion the reviewer plainly leaves to the author's choice are no gate: whether such a comment was answered or taken up belongs to `engaging-with-inline-review-comments`. A thread resolved before the merge is closed, whatever it asked for.

## Applicability
This is a gate. If the change did not merge, record DOES_NOT_APPLY, name that fact, and stop: there is no merged loop to assess. DOES_NOT_APPLY has no other ordinary case.

## Sources
1. The pull request record (`context/metadata.json`): `state`, and `merged_at` when the provider recorded it. It establishes that the change merged and when. It never establishes the review state.
2. The review-decision and thread-resolution records (`context/review_threads.json`): each reviewer's decision, each thread's path, line, resolution and `resolvedAt` when the provider dated it, and their dates. They establish the review state at the merge timestamp when read as dated events: a thread whose `resolvedAt` is after `merged_at` was open at the merge, and the leads from the practice script list it beside the never-resolved ones. A current decision or resolution field is a current-state fact, not automatically a historical one; a latest-state snapshot, a filename or a record count never by itself proves the historical record is complete.
3. The discussion (`context/general_comments.json`, and the inline comments in `context/comments.json`, each carrying the `thread` it belongs to): dated comments that ask for the merge to wait, or explain a supersession or a resolution. They establish a blocking request a reviewer wrote, and why a gate was lifted, when dated. They never turn advice into a gate. The leads from the practice script below these criteria list the merge — who, when — and one row per thread the record does not mark RESOLVED, with its `id`, anchor, opening time and whether it is outdated; it says whether the threads file was captured at all.
The diff (`work/change/diff.patch`) establishes nothing here: never use the code to infer a reviewer's decision. If the change merged but `context/review_threads.json` is absent or truncated, the loop had some state at merge and you could not read it: report a collection gap and record no result. Never treat a missing file as an empty loop.

## Judge
Assess conformance to the standard in this context. Judge the captured gates reviewer by reviewer: each reviewer's own requests and threads, settled or standing at `merged_at`. A reviewer's standing approval dated before the merge supersedes that same reviewer's earlier formal change-request decisions (`CHANGES_REQUESTED`), never another reviewer's. Approval does not lift an explicit hold the reviewer retains or qualifies in the approval or accompanying discussion. A thread resolution dated before the merge closes that thread. `decisionHistoryComplete: false` warns that withdrawn or replaced decisions may be missing from the capture; it is not itself a gate, and it does not undo a dated closure.
- NOT_MET: dated evidence shows a gate still standing at merge — a thread whose `resolvedAt` follows `merged_at`, a thread that nobody resolved (quote its path:line), or a reviewer's change-request or explicit request to hold the merge that the record shows still stood then (name the reviewer, quote the decision or the request). Another reviewer's approval never lifts it.
- MET: every captured gate was settled before the merge, and the required sources were captured without truncation. State the evidence relied on: "merged; reviewer X's change-requests superseded by their approval dated before the merge; every thread resolved before the merge". Record MET without claiming that the review history is exhaustive.
- COULD_NOT_DETERMINE when a captured fact that decides the result is unknown — a change-request with no date that could precede or follow the merge; a latest approval or resolution with no date, so it cannot be placed before the merge; or one reviewer's request beside another reviewer's approval when the captured record cannot settle whether the requester's gate was lifted or replaced before the merge. Name the missing fact. Never record COULD_NOT_DETERMINE for a gate the capture does not show. An approval's time decides only whether it lifted a standing gate: with none, no approval time is needed. A thread whose `resolvedAt` precedes `merged_at` needs no further date, such as when a requested edit took effect.
A missing or truncated required source is a collection gap, not a result.
One result per practice per review, on the single at-merge question.

## Severity
NOT_MET only; never above MAJOR on loop closure alone — non-blocking. MINOR, the usual band: a merely open thread with no standing request, the lighter lapse. MAJOR: landing over a reviewer's still-standing request-changes gate, the heavier miss. Equivalent observed states get equivalent treatment.

## Grounding
For NOT_MET, quote the deciding review evidence and the dated facts that show it still stood at the merge timestamp. For MET, cite the captured bounded review record — the merge timestamp, each captured decision and each thread's resolution with dates — that shows none remained. Describe only the observable state: "merged with N request-changes still standing; thread at <path:line> unresolved at merge". Never "you ignored the reviewer" or "you merged broken code"; never a claim about the code's correctness; never a current open or resolved state offered as proof of the state at merge.

## Defer
Whether threads on an OPEN pull request are being taken up belongs to `engaging-with-inline-review-comments`. Here only: was the loop closed at the moment of merge? Do not double-flag.
