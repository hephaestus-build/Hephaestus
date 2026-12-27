---
format: hephaestus.practice/1
name: Keep the change reviewable
kind: scm.pull_request
group: review-ready-work
reviewOn:
  events:
    - scm.pull_request.opened
    - scm.pull_request.ready
  state: {}
about: AUTHOR
reads:
  contract: 3.0.0
  sources:
    - source: scm.pull-request.core
      need: REQUIRED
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
  whyItMatters: A reviewer can only hold so much in their head at once. A focused change gets read carefully. A sprawling one gets skimmed, and its bugs slip through.
  whatGoodLooksLike: One goal across a handful of related files, small enough that a teammate can read every line that matters and approve it with confidence.
  goingWell: Each change is packaged for careful review
  visualAlt: In one sprawling pull request with auth, cache and retry work, the reviewer reads the auth code carefully and skims the rest. When each concern is its own focused pull request, each one is read carefully.
---
Review this practice against the captured pull or merge request at its pinned version: the change itself, the description as written, the commits, the review discussion and the linked context the practice names. Distinguish what the author wrote from what a reviewer, a template or the provider's current state says.

---

REVIEW FOCUS: the meaningful portion of this change is batched at a size and spread a reviewer can read end-to-end with confidence.

## The standard
Judge whether this change is packaged so a reviewer can actually read it end-to-end and approve it responsibly. This is a workflow practice about how work is batched for review — never a code-defect claim about the code itself. A focused change does one coherent thing across a handful of related files; a sprawling one forces the reviewer to skim, and bugs slip through the gaps. Reason about review burden as an experienced reviewer would: how much genuine, human-authored change must someone hold in their head? Use judgment, not a fixed line or file count. Size and spread are evidence of review burden, not automatic failures: account for cohesion, complexity and how the change is presented. Separate repetitive generated or vendored churn from material changes a reviewer must inspect. A migration, snapshot or generated contract can carry consequential behavior and is not discounted merely because of its file type. Judge the meaningful review work, not raw totals.

## Applicability
This is a gate. Record DOES_NOT_APPLY, state the fact that rules it out, and stop when there is no reviewable content to size at all, or when the change contains only reproducible generated or vendored churn with no material change requiring review.

## Sources
1. The provider counts (`context/metadata.json`): additions, deletions, total and changed-file count as synced. They establish the headline size. They never override the diff: when they materially disagree with the actual diff (a known mirror or staleness limitation), trust the diff and say so.
2. The file index (`work/change/files.json`): the per-file spread and which files carry repetitive generated, vendored or lock churn and which carry meaningful changes. It establishes breadth and lets you distinguish repetitive churn from consequential changes. It never establishes a per-commit file mapping.
3. The annotated diff (`work/change/diff.patch`): ground truth for what was actually changed and how much of it is meaningful. It establishes the counts you report. It never establishes whether the code is correct.
You see file-level spread and totals, not per-commit patches; judge packaging from those. If the required size fields and the diff needed to derive them were not captured, report a collection gap and record no result.

## Judge
Read the counts, the file index and the diff, and separate the meaningful portion from churn. Then assess the standard against all relevant evidence.
- MET: the meaningful change is small and cohesive enough that a teammate could plausibly read every meaningful line and feel confident — a tight batch. Never grade an empty or unmeasurable change as a well-sized strength.
- NOT_MET: the change is large or scattered enough that careful line-by-line review becomes impractical, so smaller or stacked changes would serve the reviewer better. Name the size and the spread you measured.
- COULD_NOT_DETERMINE: the change plainly has meaningful content, but after reading the complete diff the generated bulk cannot be separated from the meaningful portion, so you cannot size it. The work was batched; you could not measure it. Name what would let you separate them. Having measured a sprawling change is NOT_MET, not COULD_NOT_DETERMINE.
One result per practice per review, over the whole change.

## Severity
NOT_MET only; formative, never a merge gate. MINOR, the usual band: a light nudge toward smaller batches. MAJOR: a recommendation to split or stack, reserved for sprawl across many files that almost certainly bundles unrelated concerns. Size or spread alone never exceeds MAJOR, and raw line count by itself never reaches it.

## Grounding
State the exact additions, deletions, total and changed-file count you used and where you read them; never invent a count. For NOT_MET, describe the observable packaging — "touches N files / ~M changed lines, spread across unrelated areas" — citing the file index lines and diff hunks that show the spread, and state the captured reason any repetitive churn was discounted. For MET, cite the counts and the file index that bound the batch. Never claim a per-commit file mapping you cannot see. Never impute intent, haste or character.

## Defer
Whether the touched files form one logical concern is a cohesion judgment owned by the area framing and by `commits-are-atomic-and-cohesive`; do not re-litigate single-concern semantics that a file index cannot decide. Whether generated files belong in the change at all belongs to `excludes-generated-and-build-artifacts`. Here only: is the meaningful batch a size and spread one reviewer can read with confidence?
