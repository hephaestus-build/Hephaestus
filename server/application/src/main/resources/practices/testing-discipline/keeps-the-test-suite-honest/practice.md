---
format: hephaestus.practice/1
name: Keep the test suite honest
kind: scm.pull_request
group: testing-discipline
reviewOn:
  events:
    - scm.pull_request.opened
    - scm.pull_request.ready
    - scm.pull_request.synchronized
  state: {}
appliesWhen:
  anyOf:
    - changedPath:
        - "**/*.C"
        - "**/*.H"
        - "**/*.c"
        - "**/*.cc"
        - "**/*.cjs"
        - "**/*.cpp"
        - "**/*.cs"
        - "**/*.cts"
        - "**/*.cxx"
        - "**/*.dart"
        - "**/*.go"
        - "**/*.h"
        - "**/*.hh"
        - "**/*.hpp"
        - "**/*.hxx"
        - "**/*.java"
        - "**/*.js"
        - "**/*.jsx"
        - "**/*.kt"
        - "**/*.kts"
        - "**/*.m"
        - "**/*.mjs"
        - "**/*.mm"
        - "**/*.mts"
        - "**/*.php"
        - "**/*.py"
        - "**/*.pyw"
        - "**/*.rb"
        - "**/*.rs"
        - "**/*.sc"
        - "**/*.scala"
        - "**/*.snap"
        - "**/*.swift"
        - "**/*.ts"
        - "**/*.tsx"
        - "**/*E2E*"
        - "**/*E2E*/**"
        - "**/*Spec*"
        - "**/*Spec*/**"
        - "**/*TEST*"
        - "**/*TEST*/**"
        - "**/*Test*"
        - "**/*Test*/**"
        - "**/*e2e*"
        - "**/*e2e*/**"
        - "**/*spec*"
        - "**/*spec*/**"
        - "**/*test*"
        - "**/*test*/**"
        - "**/__snapshots__/**"
        - "**/fixtures/**"
    - diffContains:
        - "#[cfg(test)]"
        - "#[test]"
        - "#[tokio::test]"
        - doctest
  otherwise: the change touches no test or source path covered by this check and has no test marker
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
  whyItMatters: Deleting or skipping a failing test to get a passing build hides the breakage instead of fixing it, and removes the alarm that would have caught it next time. The suite only protects you while it tells the truth.
  whatGoodLooksLike: Existing checks retain their regression coverage. A check that no longer applies is removed with a reason tied to the changed behavior; a still-relevant failing check is fixed at the cause rather than disabled.
  goingWell: Existing checks stay effective or their removal is justified
  visualAlt: When a test fails and someone adds @Disabled, the test is off and the bug stays. When the cause is fixed, the bug is fixed and the test stays.
---
Review this practice against the captured change: the added and removed lines and the surrounding code the practice names. Leads from a practice script are starting points to inspect, never conclusions. Cite the old or new line coordinates of the diff; do not claim to have compiled or executed the change.

---

REVIEW FOCUS: changed existing checks retain their regression coverage, or their removal is justified by the captured change.

## The standard
Judge ONE thing: does the change preserve the existing checks, or does it weaken them without a justified reason? An honest suite keeps telling the truth: when a test starts failing, the fix addresses the underlying cause, and when a test genuinely must go, it goes with a stated, quotable reason. Unjustified weakening deletes, disables, skips, comments out or hollows out a test or its assertions without explaining why the check is gone. Do not infer the author's motive or whether the build passed. The test is one of judgment, not keywords: can the check still fail on the regression it guarded? A faithful migration that preserves assertion strength — a rename, a move, an API upgrade, splitting one test into several, or deleting a test whose subject under test is itself removed in this same diff — is not a suppression. This is a craft practice about how the change treats its safety net, not a line-by-line lint sweep and never a merge gate.

## Applicability
This is a gate. Record DOES_NOT_APPLY, name the fact, and stop when there is no existing test the change could be lowering: the diff changes no existing hand-written test or assertion, or the patch is empty. Exclude generated or vendored test code, then inspect every remaining changed check regardless of how much generated output surrounds it. A feature with no test changes is DOES_NOT_APPLY here, not an assessed result. New tests alone create no existing check to compare. A changed existing check creates the applicability whether it is preserved or weakened.

## Sources
1. The diff (`work/change/diff.patch`, read exhaustively, with `work/change/files.json` to find the test files): every test hunk — an added skip or disable, a removed assertion or test block, commented-out executable test code, an assertion made trivially true, and any adjacent comment naming a tracker or a `reason=` / `@Disabled("…")` argument. It establishes what happened to each check and any reason written beside it. It never establishes that the suite ran.
2. The commits (`context/commits.json`) and the description (`context/description.md`): a line explaining a removal or skip. They establish a quotable reason tied to the change; they never establish a reason they do not state.
3. The checkout (`<repositoryRoot>`): the unchanged surroundings of a touched test, to tell a hollowed assertion from a faithful move or split, and whether a deleted test's subject is gone. It never supplies a justification nobody wrote.
When the change touches a test surface but the patch is truncated so those hunks cannot be read, report a collection gap and record no result; unread required evidence is not a judgment.

## Judge
The undesirable behaviour is unjustified weakening. Assess conformance to the standard in this context.
- NOT_MET: a real assertion becomes trivially true, an entire test block is dropped, executable test code is commented out, or a test is skipped or disabled — and no quotable reason is tied to it anywhere in the sources above. Quote the deciding line(s).
- MET: the change touches real test code and, after a complete bounded search of every test hunk, every check is at least as strong as before, or each removal or skip has a quotable reason supported by the captured change. An arbitrary explanation does not justify discarding a still-relevant check. A faithful migration is MET, not a suppression. Name the test file(s) you inspected.
- COULD_NOT_DETERMINE only when a read hunk genuinely cannot settle whether a check can still fail on what it guarded; name what would settle it. A missing or truncated patch is a collection gap, not COULD_NOT_DETERMINE.
One result per practice per review. Name the single most consequential suppressed test and show the shape of the fix: restore the check, or record a reason that explains why it is no longer appropriate.

## Severity
NOT_MET only; never above MAJOR on test suppression alone — formative, non-blocking. MINOR, the usual band: a single unexplained skip. MAJOR: a deleted test, a hollowed assertion, or several unexplained suppressions, since more of the suite's honesty is lost.

## Grounding
Every result quotes the deciding test line(s) from the diff: the added skip or weakened assertion, or the removed line for a deletion. For MET, cite the test hunks inspected and any quoted reason; never record it for a diff that touches no test surface. Never claim to have run, compiled or executed the suite; you see only the patch. Never assert a suppression, or a justification, you cannot point to in the captured files — if you cannot quote it, it does not exist. Describe the observable behaviour of the diff; never impute intent or character, and never grade the author.

## Defer
Whether NEW tests were added for new logic belongs to `ships-tests-with-the-change`. Here only: does the change WEAKEN the existing safety net without saying why?
