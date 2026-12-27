---
format: hephaestus.practice/1
name: Merge only after someone else approved
kind: scm.pull_request
group: issue-traceability-and-lifecycle
reviewOn:
  events:
    - scm.pull_request.merged
  state: {}
about: MERGER
reads:
  contract: 3.0.0
  sources:
    - source: scm.general-review-comments
      need: OPTIONAL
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
  whyItMatters: "A change merged before anyone approved it skips the one check the team agreed on: a second pair of eyes before the code is everyone's. It is also how a reviewer's outstanding request for changes gets buried. Waiting for the approval, and re-requesting it after a rework, is what keeps the review real."
  whatGoodLooksLike: The person who merges does so after an approval from someone other than the author that is still current — no later request for changes, no dismissal — and after a rework asks for the approval again before merging.
  goingWell: Nothing merges without a current approval from someone else
  visualAlt: "Merged without approval: a pull request has only a reviewer’s “Looks good”, so the team check is skipped. Merged after approval: the reviewer’s “Approved” comes first, so the team check is kept."
---
Review this practice against the captured pull or merge request at its pinned version: the change itself, the description as written, the commits, the review discussion and the linked context the practice names. Distinguish what the author wrote from what a reviewer, a template or the provider's current state says.

---

REVIEW FOCUS: the merge happens after a current approval from someone other than the author, and never over an outstanding request for changes.

## The standard
Judge one thing about the moment this pull request merged: was there, at that moment, an approval from another person — an account other than the author's whose decision is not marked `bot` — that still stood? An approval stands when it was submitted before the merge and nothing later withdrew it — no dismissal, no revocation (`UNAPPROVED`) and no request for changes by the same reviewer after it. A request for changes stands when it was submitted before the merge and no later approval by the same reviewer replaced it. A decision marked `bot` is an automated account's recorded act, never another person's review: its approval is not an approval here, and its request for changes does not stand against another person's approval. A complete bounded event record with no dismissal, revocation or later request for changes establishes no recorded withdrawal within that boundary. A latest-state snapshot alone does not establish complete historical event coverage. Merging with a standing approval and no standing request for changes is the practice; merging with none, or over a standing request for changes, is the lapse. Judge the decisions as recorded, never whether the review was thorough — that belongs to the review practices. That the author presses the merge button on their own pull request is the ordinary course in most teams and is never the lapse here; the only lapse is merging without another person's standing approval. The subject is the person who merged, whether or not that person authored the change.

## Applicability
Record DOES_NOT_APPLY when the pull request is not merged. For merged work, assess the captured review decisions at merge. A pull request with a reviewer requested, a review decision or a review comment meets the review prerequisite; a decision marked `bot` is still a review decision for this gate. No requested reviewer, review decision or review thread does not establish that the repository works without review. Do not infer a single-person project from those absences.

## Sources
1. The pull request record (`context/metadata.json`): `merged_at`, `merged_by`, `author`. It establishes who merged and when. When `merged_by` is absent, record no result: the review cannot name the merger. A different recorded merger is still the subject.
2. The review decisions (`context/review_threads.json`, `reviewDecisions` oldest first: `state`, `author`, `submittedAt`, `body` when one was written, `dismissed`) and the threads: each captured decision with its author and time. `decisionHistoryComplete` is `false`, since a decision withdrawn or replaced earlier may be missing. `submittedAt` is the decision event time, absent when unknown. On GitLab, a native approval date is recovered from a standing approval after merge; a native date before `merged_at` is therefore a positive witness that the approval stood at merge. Last-known rows alone do not establish current review readiness when `metadata.json` omits `review_decision`. Do not erase a sufficient historical witness merely because current readiness later became unknown. The record's silence about a withdrawal never proves that none happened. A current `DISMISSED` state or `dismissed` flag with no withdrawal time establishes only the state at capture, not whether dismissal preceded merge. A dismissal withdraws only the decision of the reviewer it belongs to. On GitHub, a dismissed review keeps its original state beside `dismissed`; a `DISMISSED` state alone leaves that original state unknown. On GitLab, the sync records `DISMISSED` only on an approval row, never on a request for changes. A `truncated` record is a collection gap for this practice. The leads from the practice script below these criteria list the merge and one row per decision with `beforeMerge`, `isAuthor`, `dismissed` and `bot` computed, and each reviewer's last captured decision apart: decide from the rows, and quote the decision and the merge from the record.
If `merged_at` or the decisions are unavailable, report a collection gap and record no result.

## Judge
Assess conformance to the standard in this context, reviewer by reviewer: first whether another person's approval stood at merge, then whether another person's request for changes stood or may have stood at merge. Each reviewer's own rows decide that reviewer's standing: one reviewer's dismissal, withdrawal or unknown time never unsettles another reviewer's confirmed approval, and `decisionHistoryComplete: false` alone neither withdraws a confirmed approval nor stands for a request for changes.
- MET: at least one confirmed standing APPROVED decision by another person — a login other than the author's, not marked `bot` — submitted before `merged_at`, with no later dismissal, revocation or request for changes by that reviewer, and no captured request for changes by another person that stood or may have stood at merge. An approval marked `bot` never makes this cell. Who pressed merge does not enter into it. Quote the approval and the merge time.
- NOT_MET: evidence that covers the merge moment establishes no qualifying approval, or establishes another person's request for changes that still stood at merge. Absence of a human approval in a current snapshot, including a snapshot with only bot approvals, does not establish absence at merge when historical coverage is incomplete. Quote the merge time and the evidence that settles the state at that moment. History the record does not hold never decides this cell.
- COULD_NOT_DETERMINE: the captured record cannot settle a deciding event's order or standing membership at merge. When no approval by another person is confirmed as standing, this includes an approval by another person that is undated, dated after `merged_at` or dismissed with no dated withdrawal — an earlier approval may have stood at the merge and been replaced since — and absent human approvals with incomplete historical coverage: a previously standing human approval may have been withdrawn after merge. Even beside a confirmed approval, it includes another person's captured request for changes, or a dismissed decision whose original state is unknown, that may have stood at merge because the record cannot settle its time or its replacement. Current review readiness and historical approval-at-merge are separate facts. An original review submission timestamp does not date a later withdrawal. A truncated required record is a collection gap, not COULD_NOT_DETERMINE.
One result per practice per review.

## Severity
NOT_MET only; never above MAJOR on this alone — non-blocking. MINOR, the usual band: merged with no approval where a reviewer was requested and had not answered. MAJOR: merged over a standing request for changes, or after an approval was dismissed and not renewed. Identical evidence yields identical severity.

## Grounding
Quote `merged_at`, `merged_by` and each decision as recorded with its `author`, `state` and `submittedAt`. Identity is the login as recorded, compared as text: the same login is the same account. Whether an account is automated is the captured `bot` marker, never the login's shape or a display name; a decision without the marker counts as its reviewer's own. Never infer that a reviewer is the author from a display name, a repository path or a namespace; never infer an approval from a comment or a thumbs-up; never treat the author's own approval as one.

## Defer
Whether review threads were resolved belongs to `merged-past-unresolved-review-threads`. Here only: did another person approve before the merge?
