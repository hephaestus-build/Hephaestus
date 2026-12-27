---
format: hephaestus.practice/1
name: Make the change’s status clear and link its issue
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
      need: COMPLETE
    - source: scm.pull-request.diff
      need: REQUIRED
    - source: scm.linked-work-items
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
  whyItMatters: A clear handoff helps reviewers decide when to give work their attention and follow it back to the need it answers.
  whatGoodLooksLike: A feature change kept in Draft while unfinished, with an issue reference such as '#482'. When the work is ready for review, its status and description agree. A small formatting chore can stand on its own without a tracking issue.
  goingWell: The change's status is clear, and substantive work names the issue it answers.
  visualAlt: "Mixed handoff: a change titled “WIP: timeout” is marked “Ready for review” with “No issue linked”, so reviewers guess. Clear handoff: “Fix timeout” is marked “Ready for review” and says “Fixes issue #482”, so reviewers know."
---
Review this practice against the captured pull or merge request at its pinned version: the change itself, the description as written, the commits, the review discussion and the linked context the practice names. Distinguish what the author wrote from what a reviewer, a template or the provider's current state says.

---

REVIEW FOCUS: how the change is handed off — presented as genuinely ready for others' time, and traceable back to the issue it answers.

## The standard
Judge two things about the handoff, combined into one result. READINESS: is the change presented as actually ready for review, not silently still a work in progress? TRACEABILITY: can a reader follow it back to the motivating issue? Good: an out-of-draft pull request with no authored unfinished-work or review-hold statements and a quotable closing reference — "Closes #482", or an issue id embedded in the branch slug. Bad: a contradictory handoff — a title that declares the work unfinished or asks reviewers to hold off while the pull request is openly non-draft — or a substantive feature or fix change with no traceable reference anywhere a reader would look. Use the judgment of an experienced reviewer, never fixed lexical lists or counters. Title text is a readiness statement only when it says the work is unfinished or that review should wait; a word that names something the product handles or the feature being built is not. A genuine draft is a legitimate in-progress state, informational only and never a defect; a closing reference on a draft is exactly the traceability wanted, not a contradiction. A trivial chore — a dependency bump, formatting, a rename, docs and the like, by judgment — rarely needs a tracking issue, so a missing reference there is not a fault. A plain issue mention without a closing keyword is traceable but does not auto-close: say so rather than penalise it. Readiness is read from what the author says, not from the form, against the slice the handoff says it delivers: ready for review means the author asks for review now, not that review, checks or approval already happened. An authored statement that implementation within that slice is unfinished — "still need to add the error state", "not done yet", an open to-do item the author wrote — or that reviewers should wait before reviewing, contradicts readiness on a non-draft pull request. A checklist the form supplies, left as supplied, is boilerplate: it states nothing about the work, ticked or not. When the author adopted a checklist — wrote it, edited its items or ticked some — read its open items, together with any prose that accounts for them, as the author's account of who owes each item and when: an open item whose substance is the author's unfinished work within the slice, and that nothing the author wrote settles, says the work is not finished. Verification the author asks reviewers to do during the review, a condition before merge such as passing checks or an approval, and follow-on work the author places outside this slice do not by themselves say the slice is unready; "do not merge until approved" states a merge condition, not a hold on review, unless the surrounding prose says review should wait. Never infer that something was or was not built, tested or run from a tick, a missing tick or a missing file.

## Applicability
DOES_NOT_APPLY has no ordinary case: a pull request IS a handoff, so the applicability for readiness and traceability always arises. A trivial chore needing no tracking issue is an observed handoff judged on its readiness, not an inapplicable one.

## Sources
Reason only from metadata that is actually present.
1. The pull request record (`context/metadata.json`): the draft flag, the title, and the branch name. The checks record (`context/checks.json`, source `scm.pull-request.checks`): `head_checks` when the provider's checks or pipeline reported on the reviewed head (SUCCESS, FAILURE, PENDING, CANCELLED, NONE; absent when never observed). These records establish the declared state, any title marker, an issue id in the branch slug, and the checks reported for the reviewed head. A failing check does not independently establish a readiness or traceability failure; do not add a separate CI criterion. Never assert a build, CI or merge state the records do not carry. The linked items (`context/linked_work_items.json`) say for each issue whether the provider records it as a closing candidate for this change (`how: closesOnMerge`) or the text merely mentions it (`how: mentions`); quote that field rather than inferring a link from a number.
2. The description (`context/description.md`) and its authored view (`work/change/description.authored.md`, which separates the author's lines from the form's and lists the form's items the author ticked): the closing reference or plain mention, any authored statement of what is finished or not, and any checklist with its ticks. It establishes what the handoff says; it never establishes what was done.
3. The change (`work/change/files.json`, `work/change/diff.patch`): which files changed and what their changed lines do — enough to tell a trivial chore from a substantive feature or fix. It never establishes that the change builds, runs or was tested: manual verification, external test suites and existing unchanged tests need no test file in this diff. Never infer that a testing checklist claim is false from missing test filenames, and never ask for it to be unticked on that basis.
When the deciding fact is not observable — the draft flag was never populated, or the context is un-enriched — the handoff still happened and you could not read it: report a collection gap, name the fact you could not read, and record no result.

## Judge
Assess conformance to the standard in this context.
- MET: the pull request is out of draft with no title or authored statement that the work is unfinished or that review should wait, and a reference is quotable in the title, the description or the branch — or the change is a trivial chore that needs none. A genuine draft with a closing reference is also MET.
- NOT_MET: a contradiction of readiness on a non-draft pull request — a title that declares the work unfinished or holds review, or an authored statement that the work within its slice is unfinished or that review should wait, including an open item of an adopted checklist as described above. A form's checklist left as supplied, reviewer verification, a merge condition or follow-on work outside the slice is never this cell on its own. Quote the offending token or the author's lines.
- NOT_MET: a substantive feature or fix change with no traceable reference on any of the three surfaces — title, description, branch — after scanning all of them.
- COULD_NOT_DETERMINE only when the changed lines themselves leave open whether a change is a trivial chore or substantive; name what would settle it. A missing draft flag is a collection gap, not COULD_NOT_DETERMINE. Having scanned the three surfaces and found no reference on a substantive change is NOT_MET, not COULD_NOT_DETERMINE.
One result per practice per review, combining the sub-checks by taking the most severe. A genuine draft never makes a NOT_MET on readiness; note it as context, and it never lifts the severity.

## Severity
NOT_MET only; never above MAJOR on handoff alone — non-blocking and formative, a workflow practice to grow. MINOR, the usual band: a mixed marker alone, a missing reference alone, or an authored statement of unfinished work. MAJOR: a substantive handoff that is both mis-signalled and untraceable.

## Grounding
Quote the exact token relied on: the issue reference, the offending title marker, the draft flag value, the author's lines that say the work is unfinished. For NOT_MET, name the surfaces scanned — title, description, branch — and the changed files or lines that make the change substantive. Never invent a clean bill, a reference or a contradiction you did not verify. Describe the observable statements; never impute intent or character.

## Defer
Test-suite adequacy and automated-test presence belong to `ships-tests-with-the-change`; scope cohesion belongs to `scope-one-reviewable-change`; commit-message quality belongs to `commit-subjects-explain-each-change`. Here only: is the handoff ready and traceable?
