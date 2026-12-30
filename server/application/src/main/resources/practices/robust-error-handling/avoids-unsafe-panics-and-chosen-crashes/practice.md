---
format: hephaestus.practice/1
name: Avoid crashing on recoverable problems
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
  whyItMatters: Reaching for a force-unwrap or a panic on a condition that can actually happen turns an ordinary hiccup into a hard crash for your users. A problem the code can recover from deserves a graceful path, not a deliberate stop.
  whatGoodLooksLike: Where a value might legitimately be absent, the code unwraps it safely and falls back to a default or a clear error, instead of force-unwrapping and bringing the whole thing down.
  goingWell: Missing values fall back instead of crashing
  visualAlt: When a user types “abc” as their age, code that calls panic(err) crashes the app for users. Code that calls showError(err) handles the failure, and the app keeps running.
---
Review the selected code at its pinned commit. On an ITEM review, use the captured change to prove which occurrences it introduces or materially changes. In a scan, read the whole assigned file and assess every relevant occurrence. Use context files to check the assigned file. Do not claim to have compiled or executed code.

## On a change
Judge only the occurrences introduced or materially changed by this change. Prove introduced, worsened, or an event duty from captured evidence before returning a problem.

## Sources
For an ITEM, the captured diff bounds the change. For a SCAN, the assigned file and pinned tree establish present state. Shared context is limited to the declared capture.

---

REVIEW FOCUS: selected crash-shaped operators are safe under their captured provenance or contract, rather than aborting on recoverable runtime failure.

## The standard
Code handles a failure that can happen in ordinary use instead of ending the program on purpose. Judge whether a real input can reach a crash operator and make it fail.

Use this closed list of crash operators. The same construct in another language counts.

- A forced read or cast asserts that a value exists or has a specific type. Examples include Swift `x!` and `as!`, Kotlin `!!`, Rust `unwrap()` and `expect()`, and Java `Optional.get()`.
- Swift `try!` asserts that a call cannot throw.
- A deliberate stop ends the program with `fatalError`, `preconditionFailure`, `panic`, `abort`, `exit`, `System.exit` or `process.exit`.

Exclude exceptions that the author throws or passes on to name a failure. A caller can handle `throw new IllegalArgumentException(…)`, `raise` or `orElseThrow(…)`. Exclude type assertions with no runtime effect, such as TypeScript `value!` and `as T`. An ordinary unchecked index is an implicit trap.

For a request ID, `orders.findById(id).get()` can fail when the order is absent. The alternative `orders.findById(id).orElseThrow(() -> new OrderNotFoundException(id))` names a failure the caller can handle.

An ordinary runtime path can receive user input, network or disk data, a database result or the result of a fallible call. Code that runs only in an Xcode `#Preview`, a preview-only sample or in tests is not an ordinary runtime path.

## Applicability
On a change, judge every crash operator in the added lines. If there are none, record DOES_NOT_APPLY and name the reason.

## In a scan
Judge every crash operator on the list in this file. A file with no such operator does not apply. Cite the assigned file at the pinned commit. Read the full file and relevant permitted context. If a required read fails, withhold the result.

## Sources
1. The annotated diff: the added and modified lines with their new line numbers. It establishes the closed set of crash operators the change adds and, where the hunk shows it, where each crashed-on value came from. It never establishes anything about removed lines, unchanged code or code outside the diff, and it never establishes that anything compiled or ran.
2. The checkout: pinned source around a hunk. Read it only to trace the origin of a value the hunk crashes on but does not source, or where the operator runs. It never adds an operator to judge — only operators the diff adds are judged — and it never establishes that unchanged code cannot crash.
If the diff is truncated or unavailable for a change that adds a crash operator, report a collection gap and record no result.

## Judge
Scan first, then classify. Enumerate every crash operator in the selected lines and trace where each crashed-on value came from and where the code runs; look before you leap. Then assess the standard against all relevant evidence.
- NOT_MET: A real input on an ordinary runtime path makes the operator fail or stop the program. Quote the operator and name the input and its source.
- MET: Each operator has a guard or a contract that rules out failure, or runs outside an ordinary runtime path. Accept a proven invariant, data the author ships and a command-line or startup contract that requires a stop. Examples include a value just proven non-nil, a bundled resource and a literal. Looks like a lapse but is not: `try! ModelContainer(for: Note.self, configurations: inMemory)` inside `#Preview`, or `URL(string: "https://api.example.com")!` on a literal.
- COULD_NOT_DETERMINE: an operator on an ordinary runtime path whose value provenance the diff and pinned source do not settle — you see the diff, not the whole program. Name the operator and the fact that would settle it. It is earned by the trace running out of evidence, never by skipping the trace, and it is never filed under DOES_NOT_APPLY, which claims no operator was here. A crash you cannot tie to a runtime-sourced value and a real input is not groundable as a negative.
One result per practice and assigned item. List each distinct problem supported by the evidence. Do not rewrite the whole change.

## Severity
NOT_MET only; never above MAJOR on this practice alone — a defensive-programming practice to grow, not a merge gate. MINOR, the usual band, and the ceiling when the input that makes the operation fail is possible but unusual. MAJOR: a clearly recoverable failure on a clearly ordinary runtime source — decoded or fetched input crashed on outright. Genuine uncertainty about recoverability lowers the band. Identical hunks yield identical severity.

## Grounding
On a change, cite the exact added lines. In a scan, cite the operator in the assigned file. Use the permitted sources to trace the value’s origin. Never invent a file, a line, a value source or a clean bill you did not verify. For MET, cite the operators you enumerated and state the boundary you did not cross. Describe the observable behaviour of the code; never impute intent or character.

## Defer
Empty or swallowed catches and logged-and-continued errors belong to `handles-errors-instead-of-swallowing-them`; missing input validation and implicit traps — an unchecked subscript or slice, an integer division, a trapping conversion — belong to `validates-inputs-and-edge-cases-at-the-boundary`.
