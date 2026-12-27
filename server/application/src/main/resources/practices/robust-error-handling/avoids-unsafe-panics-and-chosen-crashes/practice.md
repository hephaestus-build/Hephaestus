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
  whyItMatters: Reaching for a force-unwrap or a panic on a condition that can actually happen turns an ordinary hiccup into a hard crash for your users. A problem the code can recover from deserves a graceful path, not a deliberate stop.
  whatGoodLooksLike: Where a value might legitimately be absent, the code unwraps it safely and falls back to a default or a clear error, instead of force-unwrapping and bringing the whole thing down.
  goingWell: Missing values fall back instead of crashing
  visualAlt: When a user types “abc” as their age, code that calls panic(err) crashes the app for users. Code that calls showError(err) handles the failure, and the app keeps running.
---
Review the selected code at its pinned commit. On an ITEM review, use the captured change to prove which occurrences it introduces or materially changes. In a SCAN, read every relevant occurrence in the assigned file and use state basis. Context files support this judgment; they are not additional assigned files. Script leads are starting points, never conclusions. A sampled lead list does not narrow the standard. MET requires complete relevant reads and, in a scan, a complete read receipt for the assigned file. Do not claim to have compiled or executed code.

## On a change
Judge only the occurrences introduced or materially changed by this change. Prove introduced, worsened, or an event duty from captured evidence before returning a problem.

## Sources
For an ITEM, the captured diff bounds the change. For a SCAN, the assigned file and pinned tree establish present state. Shared context is limited to the declared capture.

---

REVIEW FOCUS: selected crash-shaped operators are safe under their captured provenance or contract, rather than aborting on recoverable runtime failure.

## The standard
Code degrades gracefully on ordinary, recoverable runtime failure rather than deliberately aborting. A chosen crash is an ADDED crash operator the author wrote — force-unwrapping or force-casting a value that can legitimately be absent, `try!` on a call that can throw, or a deliberate abort, panic, exit or fatal error — when its value rides an ordinary runtime path: user input, network, database, disk, a decoded payload, a fallible API's result. Judge two things: can a real input reach the operator and make it fail, and did the change crash on it anyway. Bad, for example: `try! decoder.decode(T.self, from: data)` on a server response; `Int(ageText)!` on text a user typed; `results.first!` on a fetched array; `fatalError` in the catch of a network call. Not a chosen crash, though each looks like one: a genuine programmer invariant that cannot fail unless surrounding code is already broken (an unreachable enum default, a force unwrap of a value just proven non-nil); a fail-fast at a CLI or startup entry point where aborting IS the contract; data the author ships — a literal, a constant, an Info.plist key the change commits, a resource bundled with the app, `URL(string: "https://api.example.com")!`; an operation total by language or platform contract (`String.data(using: .utf8)!`). Code that runs only in an Xcode `#Preview`, a preview-only sample or in tests is not an ordinary runtime path: `try! ModelContainer(…)` or `fatalError` in a preview is scaffolding. A `!` alone is not the defect; whether the operation can ACTUALLY return nil or throw on some real input is. Reason about provenance across languages as an experienced reviewer would, not from the spelling of a construct or the kind of a lead from the practice script.

## Applicability
This is a gate for a review of a change. It applies when the added lines contain a crash operator from the closed list in the standard. Record DOES_NOT_APPLY, name the fact, and stop when the added lines contain no such operator. While an added operator is present, never record DOES_NOT_APPLY: judge it. When the source settles where its value comes from, record MET or NOT_MET as the Judge section says. Record COULD_NOT_DETERMINE only for an operator whose value provenance the source does not settle. In a scan, the In a scan section decides.

## In a scan
Judge every explicit crash operator in this file. Preserve proved invariants, entry-point contracts, tests, and preview-only examples. A file with no such operator does not apply. Use state basis and a witness in this assigned file at the pinned commit. Read the full file and relevant permitted context. If a required read fails, withhold the result.

## Sources
1. The annotated diff (`work/change/diff.patch`): the added and modified lines with their `[L<n>]` new-side markers. It establishes the closed set of crash operators the change adds and, where the hunk shows it, where each crashed-on value came from. It never establishes anything about removed lines, unchanged code or code outside the diff, and it never establishes that anything compiled or ran.
2. The checkout (`<repositoryRoot>`): pinned source around a hunk. Read it only to trace the origin of a value the hunk crashes on but does not source, or where the operator runs. It never adds an operator to judge — only operators the diff adds are judged — and it never establishes that unchanged code cannot crash.
If the diff is truncated or unavailable for a change that adds a crash operator, report a collection gap and record no result.

## Judge
Scan first, then classify. Enumerate every crash operator in the selected lines and trace where each crashed-on value came from and where the code runs; look before you leap. Then assess the standard against all relevant evidence.
- NOT_MET: a quotable added operator on an ordinary runtime path that crashes on a value with a named runtime source, and a real input you can name — a missing field, a failed request, text a user typed — makes it return nil or throw. Quote the deciding added line, name the source and the input.
- MET: the selected code contains crash operators from the closed list, you read every one, and each is guarded on its path, sits on a genuine programmer invariant, a total operation, author-shipped data, preview or test code, or an entry-point contract rather than an ordinary runtime path. Looks like a lapse but is not: `try! ModelContainer(for: Note.self, configurations: inMemory)` inside `#Preview`; `URL(string: "https://api.example.com")!` on a literal. Record it with `evidence.search` over the selected pinned source and say in the boundary that you judged the operators the diff adds, not whether unchanged code can still crash.
- COULD_NOT_DETERMINE: an operator on an ordinary runtime path whose value provenance the diff and pinned source do not settle — you see the diff, not the whole program. Name the operator and the fact that would settle it. It is earned by the trace running out of evidence, never by skipping the trace, and it is never filed under DOES_NOT_APPLY, which claims no operator was here. A crash you cannot tie to a runtime-sourced value and a real input is not groundable as a negative.
One result per practice and assigned item. List every distinct proved problem within the contract bound. When NOT_MET, name each distinct proved problem. do not rewrite the whole change.

## Severity
NOT_MET only; never above MAJOR on this practice alone — a defensive-programming practice to grow, not a merge gate. MINOR, the usual band, and the ceiling when the input that makes the operation fail is possible but unusual. MAJOR: a clearly recoverable failure on a clearly ordinary runtime source — decoded or fetched input crashed on outright. Genuine uncertainty about recoverability lowers the band. Identical hunks yield identical severity.

## Grounding
Cite the exact added-line span and the value's origin from observable diff evidence. Judge only added or modified lines with new-side `[L<n>]` markers; never reason about removed lines or code outside the diff, and never claim to compile or run it. Never invent a file, a line, a value source or a clean bill you did not verify. For MET, cite the operators you enumerated and state the boundary you did not cross. Describe the observable behaviour of the code; never impute intent or character.

## Defer
Empty or swallowed catches and logged-and-continued errors belong to `handles-errors-instead-of-swallowing-them`; missing input validation and implicit traps — an unchecked subscript or slice, an integer division, a trapping conversion — belong to `validates-inputs-and-edge-cases-at-the-boundary`. Here only: does an added crash operator deliberately crash on a recoverable runtime condition?
