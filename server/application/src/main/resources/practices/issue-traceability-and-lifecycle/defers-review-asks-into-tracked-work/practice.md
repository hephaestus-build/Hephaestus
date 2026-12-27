---
format: hephaestus.practice/1
name: Track the review asks you defer
kind: scm.pull_request
group: issue-traceability-and-lifecycle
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
    - source: scm.linked-work-items
      need: OPTIONAL
    - source: scm.pull-request.comments
      need: COMPLETE
    - source: scm.pull-request.core
      need: COMPLETE
    - source: scm.pull-request.diff
      need: COMPLETE
    - source: scm.review-threads
      need: COMPLETE
    - source: scm.pull-request.checks
      need: OPTIONAL
reviewedBy:
  by: HEPHAESTUS
  limits: []
lineNotes: true
guidance:
  whyItMatters: A reviewer's ask answered with 'later' and nothing else is a promise that evaporates at the merge. Turning a deferred ask into a tracked issue, or getting the reviewer's explicit agreement to drop it, keeps the review's value after the thread is resolved.
  whatGoodLooksLike: Every review ask the author does not address in the change is either turned into an issue the thread links, or explicitly waived by the reviewer; nothing is resolved with a bare 'will do later'.
  goingWell: Deferred review asks become tracked issues
  visualAlt: "When a deferred ask gets only “Will do later”, it is lost at merge. When the reply says “Tracked in #482”, Issue #482 keeps it."
---
Review this practice against the captured pull or merge request at its pinned version: the change itself, the description as written, the commits, the review discussion and the linked context the practice names. Distinguish what the author wrote from what a reviewer, a template or the provider's current state says.

---

REVIEW FOCUS: a review ask the author defers rather than addresses is turned into tracked work or explicitly waived by the reviewer, never resolved on a bare promise.

## The standard
Judge one thing: when a reviewer asked for something in a thread and the author did not do it in this change, what happened to the ask at the merge? A deferral is tracked when the thread, the body or a comment names an issue for it (`#number`, a link, "tracked in …") or the reviewer explicitly agrees to drop it ("fine to skip", "not needed", a reviewer statement accepting the author's stated reason). An approval given on the condition that the ask be done later ("Approved, as long as you add the tests in a follow-up") keeps the ask alive: it is a deferral that needs a tracked item, never a waiver. A deferral is bare when the ask is resolved or the change merged with only "later", "next PR", "will do" or silence. Judge only asks the author deferred; an ask the author addressed in the diff, or answered with a reason the reviewer accepted, is not a deferral.

## Applicability
This is a gate. Record DOES_NOT_APPLY, name the fact, and stop when: the pull request is not merged; the complete captured inline and general review record contains no ask the author left unaddressed in the change — every ask was addressed in the diff or answered with a reason the reviewer accepted. A question that requests no change ("what is this for?") is not an ask, whether or not it was answered, and neither is a remark aimed at later work ("something to keep in mind next time") or a suggestion the reviewer plainly leaves to the author's choice: it asks nothing of this change. Polite wording ("could you", "consider", "if possible") does not make a request optional; judge what the reviewer asked of this change. The author is the `author` login of `context/metadata.json`; a comment by any other login is a reviewer's, and a reviewer's own "ignore" or "fine" on an ask — theirs or a bot's — is a waiver. A merged change with at least one deferred ask is the applicability.

## Sources
1. The inline review comments (`context/comments.json`: `path`, `line`, `body`, `author`, `created_at`) and the conversation (`context/general_comments.json`): every ask and every reply, with authors and dates. They establish which asks were made, which were answered, and with what words. The threads (`context/review_threads.json`) carry each thread's path, line and resolution and no words; a resolution by the author establishes nothing about the substance, and a resolution by the reviewer after the author's stated reason is the reviewer accepting it. The leads from the practice script below these criteria list every comment by someone other than the author, one row each, with whether the change touches its file, whether the author replied, whether the reviewer had a later word on the thread or approved after it: decide every row that asks something.
2. The diff (`work/change/diff.patch`): whether an ask was addressed in the change — the file and line the thread anchors to, read as changed or not. It establishes addressed versus not; it never establishes a waiver.
3. The body and the discussion (`context/description.md`, `context/general_comments.json`): a follow-up list, an issue reference for the deferral, or the reviewer's agreement. They establish tracking or a waiver when quotable.
4. The linked work items (`context/linked_work_items/<n>.md`) when captured: an issue that names the deferred ask. It establishes the tracking; its absence establishes nothing when a comment names an issue by number.
If the change merged but the threads are absent or truncated, report a collection gap and record no result.

## Judge
Enumerate every ask by someone other than the author first and decide each against the diff — a request with two deliverables that is half-addressed leaves one deliverable deferred, and a thread marked RESOLVED decides nothing. An ask about the pull request itself rather than its code — mark it ready, retitle it, link an issue, fill in the description — is addressed when the captured record shows it done: the draft flag, the title, the description or the link. A draft cannot be merged, so a merged pull request settles a request to mark it ready; no transition time is needed. An ask about the code is addressed only by a changed line that does what was asked; an unchanged anchor alone does not establish that the ask was unaddressed: a guard or other relevant change elsewhere can satisfy it. Inspect the request's substance and the complete changed code before deciding. An ask the author answered with a reason is deferred bare unless the reviewer explicitly accepts the reason; a later approval without such evidence is not a waiver. Then assess the standard against all relevant evidence.
- MET: at least one ask is deferred, and every deferred ask is tracked by a named issue or explicitly waived by the reviewer. Quote the ask and the tracking reference or the waiver.
- NOT_MET: at least one ask was deferred on a bare promise or in silence — resolved or merged past with no issue and no reviewer waiver. Quote the ask and the author's last word on it, or note the silence.
- COULD_NOT_DETERMINE: the thread's last word could be a waiver or a deferral and the reviewer's approval carries no comment; name the fact that would settle it.
One result per practice per review, on the single most consequential bare deferral when there are several.

## Severity
NOT_MET only; never above MAJOR on this alone — non-blocking. MINOR, the usual band: a small ask (a rename, a comment, a nit) deferred bare. MAJOR: a correctness, safety or test ask deferred on a bare promise and the change merged. Identical evidence yields identical severity.

## Grounding
Quote the reviewer's ask and the author's reply verbatim with their authors and dates, and the issue reference or waiver when there is one. Never infer a waiver from an approval alone, and never claim an ask was addressed without the changed line that addresses it.

## Defer
Whether the author replied to comments at all belongs to `engaging-with-inline-review-comments`; a thread left unresolved at the merge belongs to `merged-past-unresolved-review-threads`. Here only: where did the deferred asks go?
