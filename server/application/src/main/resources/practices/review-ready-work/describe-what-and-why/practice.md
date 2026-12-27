---
format: hephaestus.practice/1
name: Describe what changed and why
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
    - source: scm.pull-request.checks
      need: OPTIONAL
    - source: scm.review-threads
      need: OPTIONAL
reviewedBy:
  by: HEPHAESTUS
  limits: []
guidance:
  whyItMatters: Your reviewer was not in your head when you wrote the code. A sentence on why you made the change spares them from reverse-engineering your intent from the diff, and missing that rationale is one of the most common things that leaves a reviewer confused.
  whatGoodLooksLike: A title like 'Cache user lookups to cut the dashboard load time' with a body that opens 'The dashboard re-fetched every user on each render, so it stuttered on large teams.'
  goingWell: Every description says what changed and why
  visualAlt: A pull request titled “Cache user lookups” gives no reason, so the reviewer guesses why. The same pull request with “Dashboard stalls on big teams” in its description states the reason, so the reviewer knows why.
---
Review this practice against the captured pull or merge request at its pinned version: the change itself, the description as written, the commits, the review discussion and the linked context the practice names. Distinguish what the author wrote from what a reviewer, a template or the provider's current state says.

---

REVIEW FOCUS: the title and description state what this change does and a concrete reason why it exists, so a reviewer is oriented before opening the diff.

## The standard
Judge ONE thing: can a reviewer understand WHAT this pull request changes and WHY from the title and description alone? Good orientation is a specific, imperative title naming the concrete change, plus a quotable clause in the title or description stating the motivation — the problem it solves, the prior pain, the user impact, the goal or a constraint. A story-id or tag prefix such as "[Feat] US5.2: …" does not make a title generic; only a truly contentless title does — "fix", "wip", "update", a bare branch or issue reference. The WHY is why the CHANGE exists — the problem, user goal, request or constraint the whole change answers. A reason attached to one sub-decision inside it ("moved the helpers into their own folder to match the naming", "chose API X because it is not deprecated") explains that choice, not the change, and does not supply the WHY on its own; a requirement or user-story line quoted in the body ("As a runner I want to see my route on a map") does, because it names the goal the change serves. Reason connectives ("so that", "because", "to avoid", "in order to") are common but NOT required: a clause that simply names a problem or goal ("the dashboard re-fetched on every render") states the WHY. A rationale inside a bullet, a details block or a checklist item counts exactly as one in prose; a dedicated heading is welcome but not required. A title such as "Cache user lookups to stop dashboard stalls" already supplies both action and reason; do not demand a second reason in the body. Repetition does not erase a stated reason, and a brief description needs no extra prose to fill a heading. A restatement of the action alone ("Update node" / "to update node") supplies no motivation, and neither does a schedule: a course day, a sprint, a milestone or a ticket number in the title ("Sprint 3: …", "Milestone 2: …") says when the work was due, not why it exists. Nor does a closing reference: "Closes #N" links the work, and the linked issue's objective is the issue's text, not the description's — the WHY is quoted from the title or description itself. A sentence that restates the title in the first person ("I added the export screen as planned"), or that only names the feature, mechanism or components built ("the report can now be exported as CSV"), is the WHAT again, not a reason. A natural statement of the user goal, the effect for users or the task the change serves is a WHY, even in the same clause as the WHAT ("Let organisers export results so they can share them with their team"); it needs no separate sentence and no account of prior pain. The description's own checked feature bullets name what the change does; they supply the WHY only where a bullet states a user goal or problem rather than a component built.

## Applicability
DOES_NOT_APPLY has no ordinary case: every pull request calls for this description. Never record DOES_NOT_APPLY, and never claim a missing explanation from text you could not read.

## Sources
1. The title (`context/metadata.json`): it establishes what the change is named and can itself carry the WHY. It never establishes a motivation that is not written in it.
2. The description as written (`context/description.md`): every section, bullet, nested list, details block and checklist item, not only a "Why" heading. It establishes the WHAT and the WHY the change states. It never establishes a reason the diff would suggest but the text does not say. `work/change/description.authored.md` lists which of its lines the author wrote and which are the merge request template's own (headings, checklist labels, placeholders, comments); a template line is not the author's word, and a WHY is quoted from the author's lines.
Judge from these two and nothing else. Never read the diff to supply a rationale the description did not write. A missing body is not an empty one: if the title or body were never captured, report a collection gap and record no result. A bare reference or a clause that delegates rationale elsewhere does not state the reason on these two surfaces. Judge the authored title and description, not the unavailable linked content. Breadth of the change, when severity needs it, comes from the file and line counts in `context/metadata.json`.

## Judge
Scan the WHOLE description before deciding anything is absent. Then assess the standard against all relevant evidence.
- MET: a title that names the actual feature, area or fix, AND a quotable clause in the title or body stating WHY. Read title and body together: a concrete problem, impact, goal or constraint in either supplies the motivation.
- NOT_MET: an explanation is supplied but misleads — it orients the reviewer toward a different change than the one described. Quote the misleading clause.
- NOT_MET: the WHY is required and missing — the body is empty or template, or the only candidate clauses restate the action. Name which is missing: a title that names nothing, a body that names no reason, or both. An empty body and a restatement require different evidence and different feedback; say which you found.
- COULD_NOT_DETERMINE: you genuinely cannot tell a restatement from a motivation AND that clause is the only candidate WHY. Quote it and do not resolve the doubt in either direction. Having read the whole title and body and found no reason is NOT_MET, not COULD_NOT_DETERMINE.
One result per practice per review.

## Severity
NOT_MET only; never above MAJOR on this practice alone — a formative practice, not a merge gate. Calibrate by review cost, not by counters. MINOR, the usual band: a small, single-file change with a thin description; a generic-but-harmless title atop an otherwise informative body, the lightest case; a body that enumerates what changed but omits the why — it still orients. Toward MAJOR: a contentless body on a broad, multi-file change, the heaviest cost. Do not inflate a small change with a thin description.

## Grounding
To claim the WHY is observed, quote the exact rationale clause verbatim from the title or body. To call it absent, cite the boundary: the title, and the body quoted or stated to be empty or template, with every bullet, nested list and checklist item read. Never fabricate a verdict on a field you cannot see. Never claim what the diff does; the description is the subject. Talk about the description — "the description names no reason" — never about the author, and never impute intent.

## Defer
Code quality belongs to the craft practices; how the commits are partitioned belongs to `commits-are-atomic-and-cohesive`; conduct in review threads belongs to `engaging-with-inline-review-comments`; whether a reviewer can verify the change belongs to `states-how-to-verify-the-change`. Here only: does the description orient a reviewer on what and why?
