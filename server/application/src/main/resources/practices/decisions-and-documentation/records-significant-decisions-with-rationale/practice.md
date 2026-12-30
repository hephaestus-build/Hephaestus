---
format: hephaestus.practice/1
name: Record significant decisions and the rationale
kind: scm.pull_request
group: decisions-and-documentation
reviewOn:
  events:
    - scm.pull_request.opened
    - scm.pull_request.ready
    - scm.pull_request.synchronized
  state: {}
about: AUTHOR
reads:
  sources:
    - source: scm.pull-request.core
      need: COMPLETE
    - source: scm.pull-request.diff
      need: COMPLETE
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
  whyItMatters: When you pick one design over another, the rationale is the first thing to fade. A maintainer who cannot find why you chose it will either undo a good decision or be too afraid to touch it, and both cost the team later.
  whatGoodLooksLike: A meaningful design choice arrives with its rationale written down, in the description or a short architecture decision record (ADR), such as 'chose an event queue over direct calls so a slow consumer cannot block checkout', not just the code that does it.
  goingWell: Significant decisions land with their reasoning
  visualAlt: "A pull request “Add EventQueue” says only “Orders use it”, so the maintainer guesses. When it adds “Why: slow consumers never block checkout”, the maintainer knows why."
---
Review this practice against the captured change: the added and removed lines and the surrounding code the practice names. Cite the old or new line coordinates of the diff; do not claim to have compiled or executed the change.

---

REVIEW FOCUS: a written rationale for the architecturally significant decision this change makes, recorded where a future maintainer can find it.

## The standard
Work in two stages, in order. First establish an architecturally significant decision from the hand-written diff. Only then judge whether its need, constraint or trade-off is recorded rather than left to be reverse-engineered from the code. A recorded WHY may be one clause, but it must say something the code does not already show: the need the decision serves ("so a customer can save a draft and return to it", "a stored type because attachments must survive a restart") or the constraint that forced it ("the provider only accepts signed requests") records it; the lapse is silence about the decision, not brevity, and a clause quoted for the description's WHY may be the same clause. A user benefit can record the need without a "because" formula: "edits survive restart; returning users skip setup" records why a profile is persisted. A sentence that only restates what the model or the mechanism itself does ("added the AuditLog interceptor; every request is now logged", "the profile is now saved to disk") says WHAT the diff shows and is not a rationale, and a commit subject that names the addition is a label, not a why. Never demand the alternatives considered or the reason this approach over another: the need served is the rationale a maintainer needs. A feature goal counts for a separate schema, security or public-contract decision only when it explains the need for that decision. Significance is a closed list, so two readers find the same subject: a change to a PERSISTED model or schema (a stored type, a migration, a field that is saved); a public-contract or wire-API change (an endpoint, a message format, an exported library API); a new cross-cutting mechanism the rest of the app plugs into (a shared aspect, interceptor or event bus, a base class many types extend); an auth or security mechanism; the removal of a feature with persisted state. Not on the list, and never significant on their own: a dependency addition or version change, which `changes-dependencies-deliberately` judges; a call to an external web service (an HTTP API consumed at runtime is a mechanism used, not a dependency added to a manifest); a view or view model and how screens navigate; an in-memory draft, cache or value type; using the stack the project already uses (its persistence framework, UI framework or map kit) without one of the listed changes — a new persisted field built with that stack is still a persisted-model change; a helper, extension or calculation; a rename. When the only candidate is one of these, stage 1 fails and the cell is DOES_NOT_APPLY. For a significant decision, look for its rationale in the title, the description, a commit subject or body, or an ADR or design document the change links, adds or edits. A reason given in a review comment or the conversation is not recorded where a maintainer finds it and does not count; the discussion is where a rationale was asked for, not where it lives. A rationale clause counts in prose or inside a bullet or checklist item — "chose X because Y", "an event queue so a slow consumer can't block checkout", "to avoid Z" — so scan the whole body. Restating WHAT changed, an empty or template body, or a bare "added mechanism X" does not record a why.

## Applicability
This is a gate. Record DOES_NOT_APPLY, name the fact, and stop when the change is routine and carries no architectural decision: tests, formatting, docs, a rename without a contract change, a version bump of an already-present dependency, a tuned constant or threshold on an internal symbol, or an empty diff. Significance comes from hand-written hunks only: a hand-authored migration changeset is a decision, while a dependency edit alone is not. When the diff is unreadable, the change still made whatever decisions it made and you could not read them: report a collection gap and record no result, never a routine or a significant verdict.

## Sources
1. The diff: the changed lines, added or removed, that establish significance, and any ADR or design document the same change adds or edits. Code establishes what was decided, not why. An ADR or design document can record the rationale in the same change. Read its prose.
2. The title (`context/metadata.json`) and the WHOLE description (`context/description.md`): every paragraph, bullet and checklist item. They establish a recorded rationale you can quote. An image: its caption and the sentence around it. An external link: nothing.
3. The commit subjects and bodies (`context/commits.json`): a rationale stated there counts. Per-commit patches are not in your context; never claim a per-commit file mapping.
4. When the change names a specific document that is neither under `context/docs/` nor in the checkout, the rationale may be there: report a collection gap and record no result, never a claim against prose you were not shown. A linked ADR or design document materialised as a `.md` file under `context/docs/`: read it before concluding the why is absent. Cite its file path together with the quoted or closely paraphrased rationale sentence; a bare URL is not evidence the why was recorded.
5. The checkout: what a changed symbol or mechanism means, and an in-repository ADR the change links, adds or edits. Apart from such a linked, added or edited record, the checkout never supplies a rationale.

## Judge
If the change points to an unread repository document that could explain the decision, withhold a claim that the rationale is absent.

Assess conformance to the standard in this context.
- MET: a significant decision is present and its rationale is written down in one of the sources above, so the intent survives without re-reading the code.
- NOT_MET: a significant decision ships with no recorded why anywhere in the description, the commit subjects or bodies, or an ADR or design document the change links, adds or edits. Name the decision.
- COULD_NOT_DETERMINE: no ordinary case. Having searched every source and found no why is NOT_MET, not COULD_NOT_DETERMINE; a document you were not shown is a collection gap.
One result per practice per review. When several significant decisions co-occur, judge them together in one result.

## Severity
NOT_MET only; never above MAJOR on rationale alone — non-blocking. MINOR, the usual band: a single contained unexplained significant decision — one isolated persisted schema field. MAJOR: the genuinely consequential — an unexplained auth or security mechanism, a persistence, public-API or wire-contract change, a real cross-cutting mechanism others build on, or several significant decisions co-occurring unexplained. When unsure, prefer the lower severity.

## Grounding
Quote the exact changed line(s), added or removed, that establish significance in every cell. For MET, also quote the verbatim rationale sentence, commit subject or document reference and where it lives. For NOT_MET, the citations show the search: the description, the commit subjects, and the referenced rationale sources or their absence. Never invent a rationale, never infer the why from the code itself, and never assert that the schema or endpoint is wrong — judge only whether the why is recorded. Never claim a build or test ran. Describe the observable record; never impute intent or character.

## Defer
The overall adequacy of the description — a clear title and a why for the change as a whole — belongs to `describe-what-and-why`; here judge only whether THAT significant decision's rationale is recorded, so the two never double-flag. Whether a public-surface change is documented for its consumers belongs to `documents-public-api-and-behaviour-changes`; whether a linked wiki document now contradicts the code belongs to `change-keeps-linked-docs-consistent`. Dependency edits belong only to `changes-dependencies-deliberately`. A separate architectural decision in the same change remains in scope here.
