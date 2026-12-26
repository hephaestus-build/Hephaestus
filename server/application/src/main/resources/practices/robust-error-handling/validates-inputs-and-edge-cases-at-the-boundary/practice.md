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
  contract: 3.0.0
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
    contract: 3.0.0
    sources:
      - source: scm.repository.tree
        need: COMPLETE
reviewedBy:
  by: HEPHAESTUS
  limits: []
lineNotes: true
guidance:
  whyItMatters: "Data from a user, a file, or another service will not always arrive in the shape you expected: it can be empty, null, negative, or huge. Checking it where it enters means a clear rejection instead of a confusing crash three layers deep."
  whatGoodLooksLike: Code that reads an external value first asks what happens if it is missing or out of range and handles that on purpose, so an empty list or a malformed payload meets a clean guard instead of a null-pointer surprise.
  goingWell: External values meet a guard before they are used
  visualAlt: When the input count is 0, return total / count crashes with a divide by zero. With if count == 0 reject, the zero count gets a clear error and no crash.
---
Review the selected code at its pinned commit. On an ITEM review, use the captured change to prove which occurrences it introduces or materially changes. In a SCAN, read every relevant occurrence in the assigned file and use state basis. Context files support this judgment; they are not additional assigned files. Script leads are starting points, never conclusions. A sampled lead list does not narrow the standard. MET requires complete relevant reads and, in a scan, a complete read receipt for the assigned file. Do not claim to have compiled or executed code.

## On a change
Judge only the occurrences introduced or materially changed by this change. Prove introduced, worsened, or an event duty from captured evidence before returning a problem.

## Sources
For an ITEM, the captured diff bounds the change. For a SCAN, the assigned file and pinned tree establish present state. Shared context is limited to the declared capture.

---

REVIEW FOCUS: selected consuming sites handle the obvious bad case of values they do not control.

## The standard
Judge whether added or modified code that consumes a value it does not control handles the obvious failure case on purpose, instead of assuming a happy path. A boundary value enters from outside the local logic: a request param, body or header; text a user typed, once it is parsed or used as a number; a decoded network or file payload, including a bundled data file; a collection filled at runtime, such as a response array or a stored list the user populates; an env, config or defaults read; the result of a third-party or RPC call. Not a boundary value: a parameter of the app's own function or view, a framework callback's arguments, view state the code owns, an author literal or constant, and a value a control already bounds (a Slider or Stepper range, a Picker over an enum). A site is in scope only when the same change also USES that value — indexes or slices it, divides by it, converts it to an integer, aggregates it, or passes it into logic that assumes a shape. A value merely forwarded, stored or displayed as the type it already has is not a consuming site: an empty string saved or shown breaks nothing.
A guard is anything on the value's path that rules out the case the site itself needs, in the hunk or in code you can trace to: a count, bounds or empty check (`isEmpty` guards `[0]`, not `[1]` or `[0..<2]`); a zero check before integer division or before a ratio that is shown or converted to an integer; a clamp; do/catch, `try?`, or a `try` that propagates out of a throwing function; a default for an absent value; an early return; a button disabled on the bad case. An operation already total on the bad case needs no guard: a Swift optional the type forces the author to unwrap (`Int(text)`, `.first`, `dict[key]`, `URL(string:)`, `as?`) handled with `if let`, `guard let`, `?.` or `??`; `reduce`, `map`, `filter`, `prefix` or `ForEach` over an empty collection; `items[i]` inside `ForEach(items.indices)`. A default counts unless it is an extreme sentinel (`Int.max`, `.infinity`) that reaches output unchanged. Judge the PRACTICE — is the obvious failure handled at all — not an exhaustive lint: a finite check on a decoded Double, or a zero check on a field the source never sends as zero, is not the obvious case.

## Applicability
This is a gate for a review of a change. It applies when added or modified code consumes a boundary value, as the standard lists them. Record DOES_NOT_APPLY, name the fact, and stop when no added or modified line consumes a boundary value. A parameter that the app's own code supplies is not a boundary value. Record COULD_NOT_DETERMINE only for a consuming site that you can see and whose guard the diff and the pinned source do not settle. In a scan, the In a scan section decides.

## In a scan
Judge every site in this file that consumes a boundary value. Trace its source and the guards on its path. A file with no boundary consuming site does not apply. Use state basis and a witness in this assigned file at the pinned commit. Read the full file and relevant permitted context. If a required read fails, withhold the result.

## Sources
1. The annotated diff (`work/change/diff.patch`): the added and modified lines with their `[L<n>]` new-side markers and the visible in-diff context. It establishes every consuming site the change introduces — the ITEM change boundary from the added lines — and whether each meets a guard you can see. It never establishes that the guards are sufficient for every input or that callers beyond the diff are safe.
2. The checkout (`<repositoryRoot>`): pinned source around a hunk. Read it when the guard that would decide a site could sit outside the hunk — above a truncated hunk, or in the caller or view that builds the value. It establishes whether such a guard exists. It never establishes that anything was run, compiled or tested.
Per-commit patches are not in your context. If the context a deciding site needs remains unavailable after reading the pinned source, report a collection gap and record no result, rather than asserting absence or inapplicability.

## Judge
Scan the selected lines for a boundary value that gets consumed and trace each to its guard; then assess the standard.
- NOT_MET: a boundary value is consumed with nothing on its path ruling out its obvious bad case, so a realistic input — an empty or short response array, an empty bundled list, a library the user has not filled yet — crashes the new path or shows a wrong value. For example `Array(items[0..<2])` on a decoded array behind only an `isEmpty` check, or a minimum seeded with `Int.max` and printed while the list is still empty. Quote the exact `[L<n>]` span of each unguarded site, name the realistic input that breaks it and the missing guard ("count >= 2 before [0..<2]").
- MET: the ordinary result when the change consumes boundary values: you walked every consuming site and each handles its obvious bad case. Looks like a lapse but is not: `a[3]` inside `if a.count >= 4`; `Int(text)` bound with `guard let`; `try decoder.decode` in a throwing function whose caller catches; `pages[index]` when the only way in is a button disabled while `pages` is empty; `offset / 250` in a gesture. The claim is about the coverage of your reading, nothing about correctness.
- COULD_NOT_DETERMINE for a consuming site you can see whose guard the diff and the pinned source do not settle; name the site and what would settle it. Having walked every site and found each guarded is MET, not COULD_NOT_DETERMINE. Missing required context is a collection gap, not a result.
One result per practice per review, covering every unguarded site found.

## Severity
NOT_MET only; never above MAJOR on this practice alone — a practice to grow, not a merge gate. Calibrate to the demonstrated consequence at the boundary and explain the observable risk. MINOR, the usual band: an omission on a low-impact operation. MAJOR: a missing check on a consequential operation, which one site can warrant; several harmless omissions do not escalate on their own. Identical hunks yield identical severity.

## Grounding
Judge only the added and modified lines and their visible in-diff context, plus pinned source you actually read; a site in unchanged code is never charged, even when a changed line feeds it. For NOT_MET, cite the `[L<n>]` span of each unguarded site. For MET, record `evidence.search` over the selected pinned source and state in the boundary what you did NOT establish: that the guards are sufficient, that they cover every case, that callers beyond the diff are safe. Never assert a missing guard you cannot point to; never claim to run, compile or test anything; never invent a clean bill of health. Describe the observable code behaviour, never intent or character.

## Defer
A value interpolated raw into a URL, query, command or markup belongs to `validates-and-escapes-untrusted-input`. A crash operator the author wrote — `x!`, `try!`, `as!`, `fatalError`, `unwrap()` — belongs to `avoids-unsafe-panics-and-chosen-crashes`: it is neither a guard nor a consuming site here. An implicit trap stays here: an unchecked subscript or slice, an integer division, a conversion to an integer of a value that can be NaN or infinite. The quality of error handling once input is guarded belongs to `handles-errors-instead-of-swallowing-them`; a catch that merely prevents the crash satisfies the guard here regardless of its body. Do not repeat another practice's complaint, and do not let another kind of defect stand in for this one.
