---
format: hephaestus.practice/1
name: Leave specific, actionable review comments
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
  whyItMatters: "'This looks off' leaves the author guessing what to change and why. A comment that points at the exact line and names the concern gets fixed, while a vague one just slows the change down."
  whatGoodLooksLike: A note anchored to the line that says 'this throws when items is empty, so guard the loop or return early on a null list', so the author knows exactly what to do next.
  goingWell: Review comments name the line and the fix
  visualAlt: On items.get(0) in return items.get(0);, a vague comment says only “Fix this”, and the author is left guessing. A specific comment says “Throws on empty list, return early”, so the author can act.
---
Review this practice against the captured pull or merge request at its pinned version: the change itself, the description as written, the commits, the review discussion and the linked context the practice names. Distinguish what the author wrote from what a reviewer, a template or the provider's current state says.

---

REVIEW FOCUS: the substantive comments a reviewer wrote on this pull request each point at something concrete and tell the author what to do about it.

## The standard
Judge the craft of the comments a reviewer wrote — never whether the reviewer's claim about the code is correct, and never the author's code. A useful comment names a specific construct or anchors to a real line AND states an actionable substance: what is wrong, what to change, a concrete alternative, or a pointed question a maintainer can actually answer. A vague comment is a content-free gesture that leaves the author guessing: "this is messy", "fix this", "cleanup", a bare "?". Inline (diff-anchored) notes and conversation-tab notes meet the same standard. A blunt but specific comment is useful here; a polite but vague one is not. A reviewer comment is one whose author differs from the pull request author in the metadata.

## Applicability
This is a gate. The practice judges reviewer activity, not the changed code: "a big pull request got little review" is not a result, and an unreviewed or draft pull request is never a substandard review. Build one list of every review note in your context, wherever it is carried — inline arrays, general or conversation notes, any discussion thread rendered in the captured review text. Set aside the notes that carry no reviewer-craft evidence: the author's own self-notes; automation output (a comment the record flags `bot`: an access token, an app, a review service — the reviewer craft judged here is a person's); bare approvals or acknowledgements ("LGTM", "+1"); author-uptake or status replies that report what was done rather than ask for a change; off-topic chatter unconnected to anything this diff touches. When no substantive reviewer comment survives, the applicability never arose, whether or not `context/review_threads.json` records a bare approval — the common case for a freshly opened pull request: record DOES_NOT_APPLY, name the fact, and stop — never absent. Do not abstain merely because a field name or flag is missing while a real reviewer comment is plainly visible: read it and judge it.

## Sources
1. The inline review comments (`context/comments.json`): each comment's author, body and path:line anchor. The review decisions (`context/review_threads.json`) add the body a reviewer wrote with an approval or a request for changes. They establish the diff-anchored comments and their positions.
2. The conversation notes (`context/general_comments.json`): each note's author and body. A conversation note has no position; it establishes only author and body.
3. The pull request metadata (`context/metadata.json`): the pull request author, which separates reviewer comments from author notes.
4. The annotated diff (`work/change/diff.patch`): the hunk a comment anchors to. Read it to confirm the comment points at something real. It never establishes whether the comment's claim is correct; assess the comment, not the code.
If the captured record shows a review happened but the comment bodies were not materialized for you, reviewer craft exists that you could not read: report a collection gap and record no result.

## Judge
assess the standard against all relevant evidence over the substantive reviewer comments that remain.
- MET: every substantive comment is specific and actionable — the author can tell what to change.
- NOT_MET: vague comments leave the author guessing — from a stray straggler among useful notes to a review that is predominantly empty gestures. Quote each one.
- COULD_NOT_DETERMINE: no ordinary case. A comment you can read is judged; one you cannot read is a collection gap.
One result per practice per review, over all the substantive reviewer comments together.

## Severity
NOT_MET only; never above MAJOR on comment quality alone — a workflow practice, not a merge gate. Scale to how much of the review is content-free. MINOR, the usual band: a stray vague straggler; a lone unhelpful comment is a light cost, never a serious one. MAJOR: a review that is predominantly empty gestures, leaving the author unable to act. Equivalent situations yield equivalent severity.

## Grounding
Quote verbatim every comment you call vague — with its path:line for an inline comment; by author and body for a conversation note, which has no position, so never invent a file:line for it. Quote at least one useful comment when one exists. Never call a comment vague without quoting it; never fabricate a comment to avoid looking idle. Talk about the comments; never grade the reviewer as a person or impute intent.

## Defer
Whether the author took the comments up or left threads open belongs to `engaging-with-inline-review-comments`; tone and politeness belong to `reviews-respectfully-asks-rather-than-demands`. Here only: could the author act on what the reviewer wrote?
