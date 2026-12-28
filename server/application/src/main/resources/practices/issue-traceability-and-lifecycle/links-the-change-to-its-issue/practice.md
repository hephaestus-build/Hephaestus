---
format: hephaestus.practice/1
name: Link the change to the issue it implements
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
      need: COMPLETE
    - source: scm.pull-request.checks
      need: OPTIONAL
    - source: scm.review-threads
      need: OPTIONAL
reviewedBy:
  by: HEPHAESTUS
  limits: []
lineNotes: true
guidance:
  whyItMatters: A change that names the issue it answers can be read against what was asked and leaves a trail anyone can follow later. When the platform recognizes the reference as closing, the issue also closes when the change merges; a plain mention links the two but does not establish automatic closure. One without a reference makes the reviewer guess what the work was for.
  whatGoodLooksLike: The title, the description or the branch names the issue by number, with a closing keyword in the body when the change completes it, so the platform can close the issue with the merge and the two stay linked.
  goingWell: Every change names the issue it implements
  visualAlt: "A pull request titled “Add login” has no issue, so the reviewer guesses. A pull request titled “#12 Add login” is joined to Issue #12, so it is read against the ask."
---
Review this practice against the captured pull or merge request at its pinned version: the change itself, the description as written, the commits, the review discussion and the linked context the practice names. Distinguish what the author wrote from what a reviewer, a template or the provider's current state says.

---

REVIEW FOCUS: the pull request names the issue it implements, so the work can be read against what was asked.

## The standard
Judge one thing: does this pull request say which issue it implements, in a way the platform links? A link is the issue's number in the title (`#12: …`), a reference in the body the author wrote — a plain mention such as `Related to #12` or a closing reference such as `Closes #12`, `Fixes #12`, `Resolves #12` or the provider's equivalent —, a branch created from the issue (`12-add-login`), or a captured linked work item. A number inside the form's template or an example is not the author's reference. A link makes the issue readable from the review. Closing the issue when the change merges is a separate, provider-recognized relationship and not what this practice asks for: a plain reference settles traceability, including for work that delivers only a portion of the issue, and never needs to become a closing keyword. A change with none of these stands alone. Judge the presence of the link, never the quality of the issue it points to or whether the change fulfils it.

## Applicability
When the change claims to implement an issue in `otherRepositories`, answer `NO_ACCESS` if you need that issue to verify the link.
Record DOES_NOT_APPLY when the captured work is a release or version bump, a dependency update from a bot, a revert, or a merge of one long-lived branch into another. These changes answer no issue by convention. For other work, assess the reference and its captured target. An empty linked-work-item capture does not establish that the repository tracks no issues.

## Sources
1. The title, source branch and body (`context/metadata.json`, `context/description.md`): the number references and closing keywords as written. They establish the reference the author made. They do not establish its target's type or whether the change fulfils it.
2. The linked work items (`context/linked_work_items/<n>.md` and `context/linked_work_items.json`): the captured issue targets and their contents. `how: closesOnMerge` identifies a provider closing candidate; `how: mentions` identifies a mention. Either can establish a link. This capture is partial. An unresolved reference or an empty capture cannot prove that an issue does not exist.
3. The commits (`context/commits.json`): another place an issue reference may appear. They establish a reference the author left in history. The script's leads keep authored references separate from captured linked issues. A matching number alone never identifies the same issue across repositories or providers.
For a local issue, if a reference needs target contents that were not captured, report a collection gap and record no result. If no captured source names an issue, report the missing prerequisite for assessing traceability and record no result. The available partial capture cannot prove an exhaustive absence or establish the repository's issue-tracking convention.

## Judge
- MET: the title, body, branch, commit or a captured linked item names a verified issue target. A deliberate link to another project counts when the captured work itself identifies the target and shows what it asks for. Quote both the reference and that evidence. Never claim to have opened the other project’s issue.
- NOT_MET: a reference claims to implement an issue whose captured contents clearly concern different work. Quote both the reference and the target contents that contradict it.
- COULD_NOT_DETERMINE: the captured reference and target leave the intended relationship ambiguous. Cite that ambiguity and name what would settle it. Missing target capture is a collection gap, not this outcome.
One result per practice per review.

## Severity
NOT_MET only; never above MAJOR on this alone. MINOR is the usual band for a reference whose captured target concerns different work. Use MAJOR only when the captured work shows a material traceability consequence. Identical evidence yields identical severity.

## Grounding
Quote the reference as written in the title, body, branch name or commit subject, or the linked item's `#number "title"`. NOT_MET names every source scanned. Never invent an issue number, and never claim an issue's content from its number alone.

## Defer
Whether the change fulfils the issue's acceptance criteria belongs to `honours-linked-issue-acceptance-criteria`; the description's what and why belong to `describe-what-and-why`. Here only: is the change linked to the issue it implements?
