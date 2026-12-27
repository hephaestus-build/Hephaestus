---
format: hephaestus.practice/1
name: Explain consequential review judgments
kind: scm.pull_request_review
group: constructive-code-review
reviewOn:
  events:
    - scm.pull_request_review.submitted
  state: {}
about: REVIEWER
reads:
  contract: 3.0.0
  sources:
    - source: scm.general-review-comments
      need: COMPLETE
    - source: scm.pull-request.comments
      need: COMPLETE
    - source: scm.pull-request.core
      need: REQUIRED
    - source: scm.pull-request.diff
      need: REQUIRED
    - source: scm.repository.tree
      need: OPTIONAL
    - source: scm.review-threads
      need: COMPLETE
    - source: scm.pull-request.checks
      need: OPTIONAL
reviewedBy:
  by: HEPHAESTUS
  limits: []
lineNotes: true
guidance:
  whyItMatters: A short explanation makes the basis of an important approval or concern available to the author and other reviewers. A bare approval alone does not show what was checked; it also does not prove that the reviewer failed to read the change.
  whatGoodLooksLike: For a consequential authorization change, a reviewer names the permission check they considered and explains why it addresses the concern, or asks a specific unresolved question. A routine change with no material concern may need only a brief approval.
  goingWell: Reviews that call for reasoning get it in writing
  visualAlt: A teammate asks “Can non-admins delete users?”. A bare approval says only “LGTM”, so its basis is hidden. An approval with a reason says “Blocked by requireAdmin”, so its basis is visible.
---
Review this practice against the captured pull or merge request at its pinned version: the change itself, the description as written, the commits, the review discussion and the linked context the practice names. Distinguish what the author wrote from what a reviewer, a template or the provider's current state says.

---

REVIEW FOCUS: a review whose captured context called for written reasoning carries a substantive comment grounded in the change.

## The standard
Judge the written explanation accompanying a review, not whether the reviewer read or understood the change. A substantive comment makes the reviewer's reasoning inspectable: it names or quotes a concrete diff element — a path, a symbol or a term that actually appears in the diff or summary you can see — or asks a real clarifying question about the change. One such comment is enough; polish, tone and specificity are not graded here. A bare approval or acknowledgement ("LGTM", "+1", a lone thumbs-up) supplies no written reasoning, but it does not establish that the review was careless or superficial. Written reasoning is owed only when the captured context establishes a need for it: a request to explain a consequential trade-off, or a documented review requirement. Change size or risk alone does not make commentary mandatory. A reviewer is anyone whose login differs from the pull request author. Discount machine noise and empty ceremony: a comment or decision the record flags `bot` is not human review, and a content-free approval is not engagement. The flag is the provider's classification of the account; a login's shape decides nothing.

## Applicability
This is a gate. This practice judges REVIEWER activity, never the changed code; "a big PR got little review" is not a result. Record DOES_NOT_APPLY, name the fact, and stop when no review has happened yet (no reviewer comment and no approval), when `context/review_threads.json` has no review decision and no substantive reviewer comment survives the author-exclusion filter, or when the context demonstrates no need for an explanation and none was supplied. An unreviewed or draft pull request is never a substandard review; do not manufacture praise or criticism from a bare approval.

## Sources
1. The review decisions (`context/review_threads.json`) and the inline diff comments (`context/comments.json`), with their authors. They establish who reviewed, what was approved, and any inline reasoning. An empty inline thread never establishes missing reasoning across the other sources, nor an unperformed review.
2. The general comments (`context/general_comments.json`): the conversation and discussion notes. The substance of a review may live here rather than inline; read whatever review notes are materialized, under whatever heading, before concluding nothing substantive exists. They also establish a request for an explanation, when one was made.
3. The description and metadata (`context/description.md`, `context/metadata.json`): the author's login for the reviewer filter, and any documented review requirement or trade-off the change raises. They never establish that reasoning was written.
4. The diff (`work/change/diff.patch`) and the checkout (`<repositoryRoot>`): whether a comment's named path, symbol or term actually appears in the change, and the real size of the change once obviously generated or vendored bulk (lockfiles, generated clients, migrations, snapshots) is discounted — a "big" diff that is mostly generated is smaller than its line count. They never make commentary mandatory on their own.
Judge from the review notes and the change-size evidence present in your context; do not claim per-comment or per-line facts you cannot see. Missing or incomplete required sources are a collection gap with no result; never read a missing count as zero.

## Judge
assess the standard against all relevant evidence, after inspecting every declared source of review comments.
- MET: an applicable review includes a substantive comment grounded in the change, inline or in the discussion.
- NOT_MET: the captured context establishes that written reasoning was demonstrably required or requested, the review was approved without it, and every declared review-comment source holds nothing but bare approvals or acknowledgements.
- COULD_NOT_DETERMINE only when the captured requirement or explanation remains genuinely ambiguous after every available source is inspected; name the unresolved question. Having read every source and found no reasoning where none was demonstrably required is DOES_NOT_APPLY, not COULD_NOT_DETERMINE.
One result per practice per review. Equivalent inputs yield equivalent calls.

## Severity
NOT_MET only; never above MAJOR — a non-blocking practice. Severity reflects the concrete coordination or decision-recording consequence of the missing explanation, never an assumption about how carefully the reviewer read. MINOR, the usual band: the missing reasoning costs the team little to recover. MAJOR: the missing reasoning leaves a consequential decision with no inspectable basis for the author or other reviewers.

## Grounding
Cite the written comment for MET, and the diff element it names when it names one. For NOT_MET, cite the context that establishes why an explanation was needed, the approval that supplied none, and the boundary: every declared review-comment source inspected. Never invent a comment, a file, a size or a clean bill you did not verify. Neither a not-yet-reviewed change nor an approval without commentary establishes a superficial review; describe what was written, never how the reviewer read.

## Defer
Whether the comments were specific and well-worded belongs to `leaves-useful-specific-review-comments`; whether the author acted on them belongs to `engaging-with-inline-review-comments`. Do not double-flag them here. Here only: does the written explanation meet its demonstrated purpose?
