---
format: hephaestus.practice/1
name: Keep each commit to one logical change
kind: scm.pull_request
group: delivery-and-version-control-discipline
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
    - source: scm.pull-request.core
      need: COMPLETE
    - source: scm.pull-request.diff
      need: REQUIRED
    - source: scm.pull-request.checks
      need: OPTIONAL
    - source: scm.review-threads
      need: OPTIONAL
reviewedBy:
  by: HEPHAESTUS
  limits: []
guidance:
  whyItMatters: Mixing unrelated changes in a commit makes selective review, reverts and backports harder. Keeping changes separable makes the history more useful; clear commit subjects help a reader understand that intended separation.
  whatGoodLooksLike: Separate commits for separate ideas, such as 'Fix off-by-one in pagination' in one and 'Rename helper for clarity' in another, so each can be reviewed, reverted, or backported on its own.
  goingWell: Each commit holds one logical change and no more
  visualAlt: One mixed commit, “Fix paging, reformat”, touches paging.ts and format.ts, so a revert takes both. Separate commits, “Fix paging” and “Reformat”, each touch one file, so each reverts alone.
---
Review this practice against the captured pull or merge request at its pinned version: the change itself, the description as written, the commits, the review discussion and the linked context the practice names. Distinguish what the author wrote from what a reviewer, a template or the provider's current state says.

---

REVIEW FOCUS: how the pull request's commits are partitioned — each commit one cohesive logical change, as its authored subject and body describe it and its own files show.

## The standard
Judge one thing: whether the commits are SPLIT so each one captures a single logical change, rather than one commit tangling separable work into a bundle a reviewer cannot follow, revert, or cherry-pick on its own. One logical change is one piece of work with everything it needs: a feature with its model, view, view model, test, asset, the manifest entry for the package it uses and the navigation that reaches it; a fix with its test; a diagram with the README line that embeds it; one document's sections revised for one reason. That is one concern however many clauses or files name it ("parse the header and validate it"). Two concerns are two pieces of work that each make sense alone: two features or user stories, two unrelated fixes, behavioural work beside a chore (a reformat or lint sweep, a rename or move sweep, a dependency bump, tooling or editor settings), or code beside an unrelated document or course deliverable. Several cohesive commits in one pull request is fine here, and a chore or a revert in its own commit is the partition working, not a tangle. Decide what is separable as an experienced reviewer would; there is no fixed word list. This is a workflow practice about how the history is partitioned, never a code-defect claim.

## Applicability
This is a gate. Record DOES_NOT_APPLY, name which case, and stop when there was no split to judge: no authored non-merge commit remains: every entry is an automatic merge commit (two or more `parents`, or a "Merge ..." subject).

## Sources
1. The commits (`context/commits.json`): each subject, full body, `parents` and the `files` it touched against its first parent, with status and line counts. They establish the author's partition — what each commit says it holds and what it actually touched. A commit whose files carry a second piece of work its subject does not name — a whole source-tree rename or a new view under a README subject, a user-story rewrite under a diagram subject — is a tangle the subject hides; the supporting files of the work it does name never are. `git show <sha>` in the checkout gives its patch when the file list is not enough.
2. The per-file changed-line spread of the whole change (`work/change/files.json`, `work/change/diff.patch`): the overall breadth the commits together cover.
Read subjects, bodies and each commit's files together and judge conservatively. The leads from the practice script below these criteria list every authored commit as one row — its subject's shape (bare, a repeat, joined clauses, cut off), how many files it only moved, and the files it edited with their line counts — as places to look, never verdicts: joined clauses are punctuation, not a count of concerns. If `context/commits.json` is unavailable, report a collection gap and record no result; uncollected subjects are never authored silence and never COULD_NOT_DETERMINE.

## Judge
Assess conformance to the standard in this context.
- MET: every commit holds one logical change, as its subject, body and files show. Looks like a lapse but is not: "Add order history, and adjust the order fetch" where the adjustment returns what the new history reads; "Rewrite the README goal for the new scope, update its user stories" revising one README for one reason; "Update class diagram: add Invoice, drop method signatures" revising one diagram; a feature commit that also edits `project.yml` for its package; README commits later reverted, each on its own. Each is one concern.
- NOT_MET: at least one commit holds two concerns — its subject or body names both ("Extract the card views, replace deprecated colour calls everywhere": a refactor and an API sweep; "add formatter settings + start the settings screen"), or its files carry one its subject does not name. Quote the deciding subject with its short SHA, name the two pieces of work, and name the path that shows an unnamed one.
- COULD_NOT_DETERMINE when a bare or vague subject ("fixes", "ccc", "Improve MR") leaves a commit's content open and neither its files nor its patch settle whether it holds one piece of work or two; name the commit and the missing distinction. A broad commit under a vague subject is not a tangle by breadth alone; a narrow one whose files show a single piece of work is cohesive.
One result per practice per review, over the whole series, including a single authored commit that can be cohesive or bundled.

## Next step
Look forward. Name the separate pieces of work, and ask that the next piece gets its own commit. Never ask to split, reorder, rebase, squash or force-push commits that are already pushed.

## Severity
NOT_MET only; never above MAJOR on commit atomicity alone — a formative practice, not a merge gate. MINOR, the usual band: a single commit bundles separable work, and splitting it would isolate each concern. MAJOR: the history broadly tangles, so a reviewer cannot reason about or revert one concern at a time.

## Grounding
Every claim cites the commit record that supports it: quote the deciding subject(s) verbatim, each with its short SHA, for NOT_MET, and name any path from that commit's `files` that shows the unnamed concern; cite the subjects whose partition you accepted for MET. Never claim a per-commit file mapping you cannot observe. Cite the corresponding subject, SHA and file entries in the captured `context/commits.json` files. Never cite a diff line for this result, and never record COULD_NOT_DETERMINE because the subjects have no line of their own to cite. Describe the observable split; never impute intent or character, and never frame a tangle as a defect in the code.

## Defer
Overall pull request size, and a pull request carrying several features in separate commits, belong to `scope-one-reviewable-change`; a large but cohesive partition can be a strength here. Subject wording belongs to `commit-subjects-explain-each-change`; a vague subject alone establishes neither cohesion nor a tangle. A generated or editor file swept into a commit (`.idea/`, `.DS_Store`, a regenerated `Info.plist`) belongs to `excludes-generated-and-build-artifacts`. Here only: does each commit hold one logical change?
