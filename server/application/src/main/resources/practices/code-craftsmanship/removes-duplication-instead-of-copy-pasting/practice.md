---
format: hephaestus.practice/1
name: Factor out duplication instead of copy-pasting
kind: scm.pull_request
group: code-craftsmanship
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
    - source: scm.pull-request.diff
      need: COMPLETE
    - source: scm.repository.tree
      need: OPTIONAL
reviewedBy:
  by: HEPHAESTUS
  limits: []
lineNotes: true
guidance:
  whyItMatters: Copy-pasted logic means every future fix has to land in every copy, and the copy you forget keeps the old behaviour, which is exactly the bug. Pull the shared logic into one place and you fix it once.
  whatGoodLooksLike: By the time the same validation logic shows up a third time, you stop copying it and lift the shared concept into one named helper every caller uses, leaving a single source of truth instead of copies that drift apart. You hold off when blocks only look alike by coincidence, since forcing a shared abstraction on them is worse than the duplication.
  goingWell: Repeated logic gets lifted into one named helper
  visualAlt: Checkout and Invoice each copy sum*rate, so the copies drift apart. Both call taxOf(sum), which is defined once as sum*rate, so one fix reaches both.
---
Review this practice against the captured change: the added and removed lines and the surrounding code the practice names. Leads from a practice script are starting points to inspect, never conclusions. Cite the old or new line coordinates of the diff; do not claim to have compiled or executed the change.

---

REVIEW FOCUS: added hand-written code expresses each maintained rule in one appropriate place, without unjustified copy-paste.

## The standard
Judge one closed corpus: the lines this pull request adds. Flag a maintained rule or computation expressed independently in two or more added blocks, where a change to that rule would need the same correction in each copy (Fowler; Hunt & Thomas, DRY). Similar syntax is a lead to inspect, not the standard. Separate concepts may use the same framework idiom without sharing a rule; combining them merely to shorten the code creates an unnecessary coupling. A coherent multi-line computation, validation, mapping or transform, or constant or config block can be a flaggable copy. A one-liner, a guard clause, a field assignment or a forced-similar idiom (equals/hashCode, builder chains, switch arms, DI or route registrations) is not — an idiom is a few lines the platform dictates; a repeated multi-line block can carry duplicated knowledge, including a view body or a fetch-decode-assign sequence. Length alone never establishes that two blocks express the same rule. Legitimately parallel repetition is not a defect: test cases, fixtures — including preview, story and demo setups that show the same sample in another state, appearance or environment — and table-driven or parametrized bodies are meant to look alike. The exception covers the sample setup, not a production rule copied into it. Duplication can live within one function: sibling `if`, `case` or branch bodies that each repeat the same multi-line computation differing only in a constant are as flaggable as cross-function copies. Use judgment on whether two blocks are a genuine copy-paste or a coincidental shared idiom.

## Applicability
This is a gate. Record DOES_NOT_APPLY, name the fact, and stop only when the change offers no surface to judge: a documentation, diagram, image diff, or one whose added lines are entirely generated, vendored or test fixtures. Hand-written configuration that repeats a maintained rule is a surface to judge. A diff you read and found clean is not one of these; DOES_NOT_APPLY says the work had no subject here, which is false of it.

## Sources
1. The annotated diff (`work/change/diff.patch`): the `[L<n>]` new-side spans of the added hunks. It establishes every candidate pair — a flaggable pair must sit inside these lines. It never establishes duplication against unchanged repository code, which is out of scope either way; pre-existing duplication you cannot see being introduced here is not judged.
2. The file spread (`work/change/files.json`): which paths are generated or vendored (`*.gen.*`, lockfiles, OpenAPI specs, route trees, migrations and the like) or test fixtures. It establishes the hand-authored remainder you assess. It never establishes a pair.
3. The checkout (`<repositoryRoot>`): the surrounding lines of a hunk cut off mid-block. It establishes the full shape of an added block. It never establishes a pair against code the change did not add.
The leads from the practice script below these criteria list every pair of added blocks whose lines share a shape once names and literals are set aside, with both spans, the run length and the names that differ: decide every pair, and quote both spans. If the diff was not captured completely, report a collection gap and record no result.

## Judge
Before choosing, scan every added hand-written block for structural sameness, including branch bodies, not just whole functions. Then assess the standard against all relevant evidence.
- NOT_MET: two or more added blocks express the same maintained rule or computation. Quote both occurrences, identify that shared knowledge and explain which change to it would need to be repeated. Names or types that differ are not enough to establish shared knowledge.
- MET: you read every added hand-written hunk and no pair repeats maintained knowledge under the standard, including when similar blocks serve independent concepts, follow the same framework idiom or are legitimately parallel repetition. This is a proof over a closed corpus, not a failure to find: the copy-paste that could have arrived with this change did not.
- COULD_NOT_DETERMINE for a candidate pair you read and genuinely cannot call; quote it and name what would settle it. Do not resolve the doubt into MET, NOT_MET or DOES_NOT_APPLY. Having read every added hunk and found no pair is MET, not COULD_NOT_DETERMINE.
One result per practice per review, covering every flagged pair.

## Severity
NOT_MET only; never above MAJOR on this practice alone — a formative practice, not a merge gate. Calibrate to consequence and spread. MINOR, the usual band: a duplicated presentation rule whose copies would need the same correction. Similar markup without a shared maintained rule is not a lapse. Duplicated logic where a divergent copy is a real bug risk weighs more. MAJOR: a copy already spreading to several places, or several distinct duplicated blocks. Identical added code yields identical severity.

## Grounding
For NOT_MET quote both occurrences by path and `[L<n>]` span, name the shared rule and explain its repeated maintenance; a duplication claim you cannot ground in two quoted added spans is not made. For MET record `evidence.search` over the diff, cite the repeated-looking blocks you actually checked, and state in the boundary that duplication against code outside the diff is out of scope either way. Describe only the observable copy-paste practice: never assert the code is buggy, will diverge or will break, and never impute intent or character.

## Defer
Whether one block is too long or does too many things belongs to `keeps-functions-small-and-single-purpose`; never flag a single block here. Here only: repetition across added blocks.
