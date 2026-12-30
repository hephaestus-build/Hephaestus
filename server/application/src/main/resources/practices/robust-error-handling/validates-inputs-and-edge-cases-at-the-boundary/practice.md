---
format: hephaestus.practice/1
name: Validate inputs and edge cases at the boundary
kind: scm.pull_request
group: robust-error-handling
reviewOn:
  events:
    - scm.pull_request.opened
    - scm.pull_request.ready
    - scm.pull_request.synchronized
  state: {}
about: AUTHOR
reads:
  sources:
    - source: scm.pull-request.diff
      need: COMPLETE
    - source: scm.repository.tree
      need: OPTIONAL
scan:
  itemKind: scm.file
  include:
    - "**/*.swift"
    - "**/*.kt"
    - "**/*.kts"
    - "**/*.java"
    - "**/*.ts"
    - "**/*.tsx"
    - "**/*.mts"
    - "**/*.cts"
    - "**/*.js"
    - "**/*.jsx"
    - "**/*.mjs"
    - "**/*.cjs"
    - "**/*.cs"
    - "**/*.go"
    - "**/*.rs"
    - "**/*.py"
    - "**/*.rb"
    - "**/*.php"
    - "**/*.m"
    - "**/*.mm"
    - "**/*.c"
    - "**/*.h"
    - "**/*.cc"
    - "**/*.cpp"
    - "**/*.cxx"
    - "**/*.hpp"
  exclude: []
  context:
    - "**/*"
  reads:
    sources:
      - source: scm.repository.tree
        need: COMPLETE
reviewedBy:
  by: HEPHAESTUS
  limits: []
lineNotes: true
guidance:
  whyItMatters: "Data from a user, a file, or another service will not always arrive in the shape you expected: it can be empty, null, negative, or huge. Checking it where it enters means a clear rejection instead of a confusing crash three layers deep."
  whatGoodLooksLike: Code that needs an external value in a specific shape first asks what happens if it is missing or out of range and handles that on purpose, so an empty list or a malformed payload meets a clean guard instead of a null-pointer surprise.
  goingWell: External values meet a guard before a use that depends on their shape
  visualAlt: When the input count is 0, return total / count crashes with a divide by zero. With if count == 0 reject, the zero count gets a clear error and no crash.
---
Review the selected code at its pinned commit. On an ITEM review, use the captured change to prove which occurrences it introduces or materially changes. In a scan, read the whole assigned file and assess every relevant occurrence. Use context files to check the assigned file. Do not claim to have compiled or executed code.

## On a change
Judge only the occurrences introduced or materially changed by this change. Prove introduced, worsened, or an event duty from captured evidence before returning a problem.

## Sources
For an ITEM, the captured diff bounds the change. For a SCAN, the assigned file and pinned tree establish present state. Shared context is limited to the declared capture.

---

REVIEW FOCUS: Check the obvious failure case where the code uses a boundary value.

## The standard
Code that uses a value from outside the program handles the obvious bad case on purpose.

A consuming site requires both facts.

1. **Boundary.** The code receives a value that the program did not make itself.
2. **Use.** An operation on that value can fail or give a wrong result if the input has the wrong shape.

Boundary values include request parameters, bodies and headers. Text a person types counts once the code parses it or uses it as a number. Decoded network and file data count, including data files that ship with the program. A stored list that a user fills also counts. Include reads from the environment, configuration or defaults. A result from a third-party or remote call counts even when the argument was local.

The check belongs where the value enters the program. Exclude parameters and props of the program’s own functions, views and components. This exclusion holds even when a caller passes on outside data. Also exclude framework callback arguments, view state, local counters and collections, sentinels, literals, constants and values that a control bounds.

The operation indexes, slices, divides, converts to an integer or finds a minimum, maximum or average. A call to logic that requires a minimum length also counts. Require a length check only when the operation needs one. A value merely forwarded, stored or displayed as the type it already has is not a consuming site: an empty string saved or shown breaks nothing. Comparisons, returns, sorts, filters and counts also do not qualify. A wrong rule, comparison or classification is a logic error. Do not report it here.

For example, new code reads the second item of an array from an API without a check. A response with one item breaks that read. A function that sorts an array from another function in the program has no boundary there. An empty array also sorts correctly.

A guard is anything on the value's path that rules out the case the site itself needs, in the hunk or in code you can trace to: a count, bounds or empty check (`isEmpty` guards `[0]`, not `[1]` or `[0..<2]`); a zero check before integer division or before a ratio that is shown or converted to an integer; a clamp; do/catch, `try?`, or a `try` that propagates out of a throwing function; a default for an absent value; an early return; a button disabled on the bad case. An operation already total on the bad case needs no guard: a Swift optional the type forces the author to unwrap (`Int(text)`, `.first`, `dict[key]`, `URL(string:)`, `as?`) handled with `if let`, `guard let`, `?.` or `??`; `items[i]` inside `ForEach(items.indices)`. A default counts unless it is an extreme sentinel (`Int.max`, `.infinity`) that reaches output unchanged. Judge the PRACTICE — is the obvious failure handled at all — not an exhaustive lint: a finite check on a decoded Double, or a zero check on a field the source never sends as zero, is not the obvious case.

## Applicability
On a change, apply this practice only if added or modified lines establish both facts for the same value. Otherwise, record DOES_NOT_APPLY and name the missing fact.

## In a scan
Apply both facts to each site in the assigned file. Trace its source and the guards on its path. A file with no boundary consuming site does not apply. Cite the assigned file at the pinned commit. Read the full file and relevant permitted context. If a required read fails, withhold the result.

## Sources
1. The annotated diff: the added and modified lines with their new line numbers and the visible in-diff context. It establishes every consuming site the change introduces — the ITEM change boundary from the added lines — and whether each meets a guard you can see. It never establishes that the guards are sufficient for every input or that callers beyond the diff are safe.
2. The checkout: pinned source around a hunk. Read it when the guard that would decide a site could sit outside the hunk — above a truncated hunk, or in the caller or view that builds the value. It establishes whether such a guard exists. It never establishes that anything was run, compiled or tested.
Per-commit patches are not in your context. If the context a deciding site needs remains unavailable after reading the pinned source, report a collection gap and record no result, rather than asserting absence or inapplicability.

## Judge
Trace each consuming site to its guard.
- NOT_MET: a boundary value is consumed with nothing on its path ruling out its obvious bad case, so a realistic input — an empty or short response array, an empty bundled list, a library the user has not filled yet — crashes the new path or shows a wrong value. For example `Array(items[0..<2])` on a decoded array behind only an `isEmpty` check, or a minimum seeded with `Int.max` and printed while the list is still empty. Quote the exact span of each unguarded site, name the realistic input that breaks it and the missing guard ("count >= 2 before [0..<2]").
- MET: Each consuming site handles its obvious bad case. Looks like a lapse but is not: `a[3]` inside `if a.count >= 4`, or `Int(text)` bound with `guard let`.
- COULD_NOT_DETERMINE: The available evidence does not settle whether a guard protects a visible consuming site. Name the site and what would settle it.
One result per practice per review, covering every unguarded site found.

## Severity
NOT_MET only; never above MAJOR on this practice alone — a practice to grow, not a merge gate. Calibrate to the demonstrated consequence at the boundary and explain the observable risk. MINOR, the usual band: an omission on a low-impact operation. MAJOR: a missing check on a consequential operation, which one site can warrant; several harmless omissions do not escalate on their own. Identical hunks yield identical severity.

## Grounding
On a change, judge only the added and modified lines and their visible in-diff context, plus pinned source you actually read; a site in unchanged code is never charged, even when a changed line feeds it. For NOT_MET, cite the span of each unguarded site. For MET, cite the guards you checked in the selected code. Limit the result to the cases the code shows. Never assert a missing guard you cannot point to; never claim to run, compile or test anything; never invent a clean bill of health. Describe the observable code behaviour, never intent or character.

## Defer
An untrusted value interpolated raw into a URL, query, command or markup belongs to `validates-and-escapes-untrusted-input`. An explicit runtime crash operator belongs to `avoids-unsafe-panics-and-chosen-crashes`: it is neither a guard nor a consuming site here. At a consuming site, an implicit trap stays here: an unchecked subscript or slice, an integer division, a conversion to an integer of a value that can be NaN or infinite. The quality of error handling once input is guarded belongs to `handles-errors-instead-of-swallowing-them`; a catch that merely prevents the crash satisfies the guard here regardless of its body. Do not repeat another practice's complaint, and do not let another kind of defect stand in for this one.
