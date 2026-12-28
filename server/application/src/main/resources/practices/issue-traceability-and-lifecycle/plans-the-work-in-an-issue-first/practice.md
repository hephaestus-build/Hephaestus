---
format: hephaestus.practice/1
name: Record the plan before the first commit
kind: scm.pull_request
group: issue-traceability-and-lifecycle
reviewOn:
  events:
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
      need: REQUIRED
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
  whyItMatters: A tracked issue written before the first recorded commit gives reviewers a prior statement of the work. Commit timestamps provide a recorded ordering, not proof of when someone actually started thinking or coding.
  whatGoodLooksLike: The tracked issue this change implements has an opening timestamp no later than the earliest captured commit author timestamp. The record names both times without inferring intent or unrecorded work.
  goingWell: The issue exists before the first recorded commit
  visualAlt: "Commit first: the first commit comes before the issue opens. Issue first: the issue opens before the first commit."
---
Review this practice against the captured pull or merge request at its pinned version: the change itself, the description as written, the commits, the review discussion and the linked context the practice names. Distinguish what the author wrote from what a reviewer, a template or the provider's current state says.

---

REVIEW FOCUS: the tracked issue this change implements exists no later than the earliest captured authored commit, without inferring actual work-start or motive.

## The standard
Judge one thing: did the issue this pull request implements exist no later than the first recorded commit? The earliest captured commit author date (`context/commits.json`, `authoredAt`) is the recorded timing proxy. It does not establish when actual work began, and the pull request creation time is a handoff time, not a substitute for it. The issue's opening is its `createdAt` in the linked work item. An issue opened before the first captured commit precedes that recorded step; an issue opened after it follows that step. Neither timing establishes the author's intent or the order of unrecorded work. Judge only the recorded order of the two dates, never the quality of the issue or of the change.

## Applicability
When the change implements an issue in `otherRepositories`, answer `NO_ACCESS` if you need its opening time.
This is a gate. Record DOES_NOT_APPLY, name the fact, and stop when: no named issue is one this pull request implements — a captured item or one among the `unresolvedReferences` or `otherRepositories` — because the description names none, or rules each out (`Not related to #N`, an aside about other work); or the change is of a kind that answers no issue by convention — a release, a bot dependency update, a revert. For a local issue, use these candidates: one captured as this repository's closing candidate (`how: closesOnMerge`, including a link made in the provider's UI), or named by a closing keyword, the title, the branch or the author's own `Related to #N`. One named only by `Related to` counts when the description or the issue shows this change delivers a portion of that issue's work, not when the sentence is about other work. A number the leads do not list is no applicability — a bare `#N`, a `Related to` in a quotation, code or HTML comment, an aside about another project. A related issue is captured as a mention, not a closing candidate: never say it closed or will close with this merge. Whether an issue is linked at all belongs to `links-the-change-to-its-issue`; here the linked issue is the applicability.

## Sources
1. The linked work item (`context/linked_work_items/<n>.md`, its opening line `Opened <time>`, and `linked_work_items.json`, `createdAt`): when the issue was opened. It establishes the plan's date.
2. The commits (`context/commits.json`, `authoredAt`): author dates of recorded commits. Require a usable author date for every captured commit and compare the earliest; neither a commit date nor a handoff timestamp substitutes for missing author dates. These dates do not establish actual work-start.
3. The pull request record (`context/metadata.json`): the identity of the reviewed work, never a substitute start time.
4. The leads from the practice script below these criteria: each candidate issue, how it was named, its opening time, the earliest commit's author date and the hours between them, computed; read the two dates from it and check them against the sources above.
Failed or missing required linked-work-item or commit capture is a collection gap and produces no result. Successfully captured records with missing native dates leave the timing COULD_NOT_DETERMINE.

## Judge
Assess conformance to the standard in this context.
- MET: the issue's `createdAt` is no later than the earliest captured commit's usable `authoredAt`, and every captured commit has a usable author date. Quote both times.
- NOT_MET: the issue's `createdAt` is later than the earliest captured commit's usable `authoredAt`, and every captured commit has a usable author date. Quote both times.
- COULD_NOT_DETERMINE: the complete captured commit record is empty or any captured commit has no usable author date, so the timing proxy cannot be established; or the issue this change implements has no opening time here — its number is among the `unresolvedReferences`, so this repository holds no synchronized issue under it, or its linked item carries no `createdAt`. Record as the open question which issue that is and when it was opened, and as what would settle it that issue's opening time in this repository; never claim it exists, predates the work or closes. Or several named issues remain plausible as the one this change implements, their dates fall in different outcomes, and the description and issues do not settle which. Name them; never choose the favourable one.
One result per practice per review, on the issue the change implements; when several plausible issues fall in the same cell, on the one a closing candidate names, else the title, else the branch, else the `Related to`.

## Severity
NOT_MET only; never above MINOR on this alone — non-blocking. Calibrate the nudge to the recorded planning gap and its coordination cost; elapsed time alone does not establish an intention or raise severity.

## Grounding
Cite the linked item's `Opened <time>` line and the reviewed pull request record; cite the earliest usable author date and SHA from the captured `context/commits.json` files. Never infer an order from issue and pull request numbers; never read a commit date where an author date exists.

## Defer
Whether the change names its issue belongs to `links-the-change-to-its-issue`; whether the issue states a checkable outcome belongs to `issue-has-checkable-outcome`. Here only: did the issue exist before the first recorded commit?
