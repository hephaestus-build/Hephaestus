---
format: hephaestus.practice/1
name: Classify the issue the way the project classifies issues
kind: scm.issue
group: issue-traceability-and-lifecycle
reviewOn:
  events:
    - scm.issue.opened
    - scm.issue.updated
  state: {}
about: AUTHOR
reads:
  contract: 3.0.0
  sources:
    - source: scm.issue.core
      need: REQUIRED
reviewedBy:
  by: PEOPLE
  humanReason:
    code: PROJECT_CLASSIFICATION_SCHEME_NOT_CAPTURED
    description: Hephaestus captures the issue metadata, but not the project classification requirements that establish which labels, owners or milestones this issue should carry. Labels used elsewhere do not establish a required convention. A person with the project policy can assess this practice.
  limits: []
lineNotes: true
guidance:
  whyItMatters: A label kind the project filters and groups by — type, priority, size — routes the issue to the board column, the person and the sprint it belongs to. An issue outside that scheme is the one nobody's filter shows, so it waits.
  whatGoodLooksLike: The issue carries the labels, native type, owner or milestone required by the documented project policy for its kind; fields that the policy does not require may remain unset.
  goingWell: null
  visualAlt: An unclassified issue has no labels and no owner, so it waits unseen. A classified issue carries Bug, Urgent and Owner @ada, so it gets routed.
---
Review this practice against the captured issue: its title, description, labels and the discussion the practice names. Labels and templates are context, not proof; a placeholder issue may have no applicability for an actionable-work practice. Do not infer that a bug reproduces or that an outcome was implemented.

For a practice about requested work, establish the current request from the complete issue body and the discussion the practice names. Brief, vague or title-only requests still pass this premise.

When genuinely conflicting current statements leave that request unresolved, record COULD_NOT_DETERMINE for the request-dependent judgment, cite the conflict, and judge neither statement under the standard. Position or date alone does not resolve it. If an explicit authored withdrawal leaves no work requested, record DOES_NOT_APPLY for that judgment and treat earlier requirements as history. Judge a remaining request under the practice's standard. Historical and closure practices retain their own subjects, including accounting for dropped or deferred work.

---

REVIEW FOCUS: the issue satisfies the classification requirements of the documented project policy applicable to it.

## The standard
Judge whether this issue follows the labelling convention the project actually keeps, not whether every metadata field is filled. A convention must be established by an explicit documented project policy applicable to this kind of issue. Label frequency, a list of labels in use or another issue's assignment does not establish a requirement. Compare the captured issue with that policy: require only the label kinds, native type, ownership or milestone it actually mandates. A native issue type can satisfy a corresponding label kind. Never demand a classification the project does not use.

## Applicability
This is a gate. Record DOES_NOT_APPLY when a captured project policy establishes that no classification requirement applies to this kind of issue. Missing policy is not evidence of no convention. Current automated capture does not supply project classification requirements, so this practice is unavailable for automated review. In a manual review, use the documented policy; failed acquisition of required policy or metadata is a collection gap.

## Sources
1. The documented project classification policy supplied to the manual review: applicable label kinds, native issue types, ownership and milestone requirements. It establishes what this issue is required to carry, not how often metadata happens to occur elsewhere.
2. The issue metadata (`context/metadata.json`): native type, labels, assignees and milestone. It establishes what this issue carries.
3. The title and body (`context/description.md`): the issue kind and any explicit routing request. A request alone does not establish a project-wide rule.

## Judge
Assess conformance to the standard in this context.
- MET: every classification requirement applicable under the captured policy is satisfied. Quote the policy and corresponding metadata.
- NOT_MET: an applicable policy requirement is not satisfied. Quote the requirement and the complete metadata that lacks it.
- COULD_NOT_DETERMINE: complete supplied policy or metadata leaves the applicability of a deciding requirement genuinely ambiguous; name what would settle it. Missing required acquisition produces no result.
One result per practice per review, over the whole issue.

## Severity
NOT_MET only; never above MINOR — non-blocking feedback about routing, not a merge gate. MINOR: no label at all in a labelled project, or the body asks to be routed and no label answers it. TRIVIAL: one kind of several missing.

## Grounding
Quote the applicable documented requirement and this issue's metadata. Never infer a normative convention from label frequency, labels in use, ownership on other issues or the number of people in a project. Never assess whether the work is worth doing.

## Defer
Problem framing belongs to `issue-states-an-actionable-problem`, scope to `issue-scoped-to-single-concern`, and the definition of done to `issue-has-checkable-outcome`. Here only: is the issue classified the way this project classifies its issues?
