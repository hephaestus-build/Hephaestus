---
format: hephaestus.practice/1
name: Include tests with the change
kind: scm.pull_request
group: testing-discipline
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
      need: OPTIONAL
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
  whyItMatters: Automated tests preserve checked behavior as the code changes and catch regressions without repeating every manual check. Shipping a focused test with a behavior change or defect fix gives later contributors a repeatable check of the behavior the change is meant to keep.
  whatGoodLooksLike: New logic arrives with a test beside it, and a bug fix comes with a test that fails on the old code and passes on the new, proving the behaviour is what you say it is.
  goingWell: New logic and fixes arrive with a test beside them
  visualAlt: A change to signIn.ts with no test breaks unnoticed. The same change with a test, rejects wrong password, stays checked.
---
Review this practice against the captured change: the added and removed lines and the surrounding code the practice names. Leads from a practice script are starting points to inspect, never conclusions. Cite the old or new line coordinates of the diff; do not claim to have compiled or executed the change.

---

REVIEW FOCUS: a test for the changed production behaviour arriving in the same change.

## The standard
Judge one workflow practice: when the change introduces non-trivial production behaviour, does a test for THAT behaviour arrive in the same diff? You are not hunting for missing edge cases, doing a lint sweep or re-judging the change's size; you are asking whether the new logic ships locked in by a test that could observe it. Production behaviour: a new function or endpoint, a new branch or computation, a changed validation or state transition. A covering test plausibly exercises that behaviour: it touches the same symbol, endpoint or path, or asserts the corrected result. A bug fix is strongest when it ships a test that would fail on the old code and pass on the new. Judge the PRESENCE and plausible linkage of a covering test, never its naming, readability or assertion style.

## Applicability
This is a gate. Record DOES_NOT_APPLY, name the fact, and stop when there is no production surface to judge: the diff is empty, or — after setting aside generated, vendored, lock and migration files, which are neither production logic nor a test of it — it is test-only, docs-only, config-only, or a pure rename, format or type-only change with no quotable added behaviour. Layout is not behaviour: a view, control or style change with no branch, computation or state transition — a button whose action is empty, a title, a colour, a spacing — leaves nothing a test could observe, and is DOES_NOT_APPLY. A test-only change does not establish the applicability.

## Sources
This is decided from the diff alone.
1. The diff (`work/change/diff.patch`) with the file list (`work/change/files.json`): classify each changed file as production or test by its path and name, using judgment about test conventions across languages. The production hunks establish the behaviour added or changed; the test hunks establish whether a test names the same symbol, endpoint or path, or asserts the corrected result. Neither establishes that any test ran.
2. The commits (`context/commits.json`): subjects that say what the change does, such as naming a fix. They establish the shape of the change; they never establish a per-commit mapping, since per-commit patches are not in your context.
3. The checkout (`<repositoryRoot>`): existing tests near the changed code, for context on where a covering test would live. The absence of a repository-wide test inventory is never a reason to abstain: load-bearing, testable logic shipped into a repository with no test target at all is the lesson, and is judged, not abstained from.
If a required portion of the production or test diff is truncated or unavailable, report a collection gap and record no result.

## Judge
Assess conformance to the standard in this context.
- MET: the diff adds or changes real production behaviour and the same diff adds or updates a test that plausibly exercises it. Quote the production line and the test span that names the shared symbol or asserts the corrected result.
- NOT_MET: the diff adds testable production behaviour, and no test in the same diff exercises it — after scanning every test file in the diff. Never manufacture untested logic to force this cell.
- COULD_NOT_DETERMINE only when the complete captured evidence leaves the relationship between a test and the changed behaviour genuinely ambiguous; name what would settle it. Having scanned every test file in the diff and found none that covers a quotable behaviour is NOT_MET, not COULD_NOT_DETERMINE. A truncated diff is a collection gap, not COULD_NOT_DETERMINE.
One result per practice per review, on the single most consequential untested behaviour when there are several.

## Severity
NOT_MET only; never above MAJOR on this alone — non-blocking. Reason about consequence, never a line count. MINOR, the usual band: a single small, focused piece of untested logic that one test would pin. MAJOR: a defect fix shipping with nothing to lock the corrected behaviour in, or substantial or branching untested logic. Identical evidence yields identical severity.

## Grounding
Quote the exact added span relied on: the `[L<n>]` production line embodying the behaviour, and for MET the `[L<n>]` test span naming the shared symbol. NOT_MET requires the quoted untested production line AND a stated scan of the diff's test files confirming that none covers it — that scan is the boundary. Never invent a test, a file or a clean bill you did not read. Never claim a test ran or passed, and never claim a per-commit mapping you did not observe. Describe the observable delivery; never impute intent or character.

## Defer
Change size belongs to `scope-one-reviewable-change`; weakening an EXISTING suite belongs to `keeps-the-test-suite-honest`. Here only: did a test for the new behaviour ship with it?
