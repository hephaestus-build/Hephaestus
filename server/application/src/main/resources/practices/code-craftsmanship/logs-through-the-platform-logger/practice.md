---
format: hephaestus.practice/1
name: Log through the platform logger, not print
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
  whyItMatters: Print-style diagnostics bypass the platform's logging facilities. The platform logger — `Logger` on Apple platforms, `Log`/Timber on Android, SLF4J on the JVM, `logging` in Python, a logger module in Node — lets application diagnostics be collected and filtered where the app runs.
  whatGoodLooksLike: Diagnostics in application code go through the platform's logger. `print`, `console.log`, `println` and `System.out` are left to output a program means to print — a command-line tool, a script, a build step, a test, a playground or a `#Preview` — or to a `DEBUG`-only block.
  goingWell: Application code logs through the logger, never print
  visualAlt: print("Save failed") writes plain text Save failed to the console, with no level to filter by. log.error("Save failed") writes ERROR Save failed to the platform log, so it is filterable by level.
---
Review the selected code at its pinned commit. On an ITEM review, use the captured change to prove which occurrences it introduces or materially changes. In a SCAN, read every relevant occurrence in the assigned file and use state basis. Context files support this judgment; they are not additional assigned files. Script leads are starting points, never conclusions. A sampled lead list does not narrow the standard. MET requires complete relevant reads and, in a scan, a complete read receipt for the assigned file. Do not claim to have compiled or executed code.

## On a change
Judge only the occurrences introduced or materially changed by this change. Prove introduced, worsened, or an event duty from captured evidence before returning a problem.

## Sources
For an ITEM, the captured diff bounds the change. For a SCAN, the assigned file and pinned tree establish present state. Shared context is limited to the declared capture.

---

REVIEW FOCUS: diagnostic messages selected go through the platform's logger, not through print-style output, in application code.

## The standard
Judge one thing about the selected application code: when it reports a diagnostic — a state, an error, a step reached — does it use the platform's logger or print-style output? Print-style output is the closed list `print(`, `debugPrint(`, `dump(` (Swift), `printf(` (Objective-C), `println(`/`print(` (Kotlin), `System.out.println`/`System.err.println`/`printStackTrace()` (JVM), `console.log/debug/info/warn/error` (TypeScript and JavaScript in application code), `print(` (Python). A logger is `Logger(subsystem:category:)`, the `os_log` functions or `NSLog`/`NSLogv`, which write to the Apple system log (Swift and Objective-C), Android's `android.util.Log` (`Log.v/d/i/w/e/wtf`, whatever its tag) or Timber, SLF4J/Log4j/`java.util.logging`, a `winston`/`pino`/framework logger, Python `logging`. Print-style output is not a lapse where it is the program's output: a command-line tool, a script, a build step, a test, a playground, a `#Preview`, or a `DEBUG`-only block (`#if DEBUG`) that removes itself from release. Exclude credential-bearing diagnostics that `avoids-insecure-defaults-and-over-broad-permissions` owns. The scope paragraphs select which diagnostic calls to judge.

## Applicability
This is a gate for a review of a change. It applies when the added lines contain a diagnostic call that the standard judges: a print-style call from the closed list, or a platform logger call. Record DOES_NOT_APPLY, name the fact, and stop when the added lines contain no such call. A diagnostic that can carry credential material is not one this practice judges: `avoids-insecure-defaults-and-over-broad-permissions` owns it. When every added diagnostic is such a call, record DOES_NOT_APPLY and name it, and never record MET for it. Record COULD_NOT_DETERMINE only when the decision turns on whether a file is an application target or a tool, and neither the diff nor the checkout tells. Name that file. In a scan, the In a scan section decides.

## In a scan
Judge every diagnostic call in this file. Preserve deliberate program output and platform logger calls. A file with no diagnostic call does not apply. Use state basis and a witness in this assigned file at the pinned commit. Read the full file and relevant permitted context. If a required read fails, withhold the result.

## Sources
1. The diff (`work/change/diff.patch`) with `[L<n>]` markers and the file list (`work/change/files.json`): each added print-style or logger call, the file it lands in, and whether a `#if DEBUG` or a test target encloses it. It establishes what was added where. It never establishes what an unchanged file does.
2. The checkout (`<repositoryRoot>`): whether the project already has a logger (`Logger(` definitions, a logging dependency in the manifest) and whether the file is an application target or a tool. Read it to classify the file and to say whether the print was written beside an existing logger.
3. The leads from the practice script below these criteria: the print-style and logger calls it found per file, and whether the checkout defines a logger, as leads, never conclusions.
If the diff is truncated where the calls are added, report a collection gap and record no result.

## Judge
Enumerate the added diagnostic lines first, then assess the standard.
- MET: every added diagnostic in application code goes through the platform logger, and any print-style call is the program's output or `DEBUG`-only. Quote a representative logger call.
- NOT_MET: an added print-style call reports a diagnostic in application code that ships — outside a CLI, script, test, preview or `DEBUG` block. Quote the line and the file.
- COULD_NOT_DETERMINE: whether a file is an application target or a tool cannot be told from the diff or the checkout; name the file.
One result per practice per review, on each distinct proved problem. count the rest in the summary.

## Severity
NOT_MET only; never above MAJOR on this alone — non-blocking. MINOR, the usual band: one or two prints in application code. MAJOR: an error path reported only by print, or a print that emits personal data. Credential exposure belongs to the security practice named below. Identical evidence yields identical severity.

## Grounding
Quote the `[L<n>]` call and its file; for NOT_MET say why the file is application code (its target, its `import SwiftUI`/`UIKit`, its path). Never claim a print is debugging output without the line; never claim a file is a tool without the fact that makes it one.

## Defer
An error swallowed rather than reported belongs to `handles-errors-instead-of-swallowing-them`; a secret in a message to `avoids-insecure-defaults-and-over-broad-permissions`; a leftover debugging line of another kind to `leaves-the-code-clean-with-intent-revealing-comments`. Do not report the same credential-bearing diagnostic here when `avoids-insecure-defaults-and-over-broad-permissions` owns its exposure. Here only: does the diagnostic go through the logger?
