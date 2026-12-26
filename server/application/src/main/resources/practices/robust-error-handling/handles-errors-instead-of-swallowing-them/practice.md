---
format: hephaestus.practice/1
name: Handle errors instead of swallowing them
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
  whyItMatters: "An empty catch block turns a failure into a silent one: the code carries on as if nothing went wrong, and you find out only when something downstream breaks with no clue why. Surfacing the error saves the 2am debugging session."
  whatGoodLooksLike: A failed call reaches someone who can act. The code passes the error to a caller who can react, records it where a person will notice, or ignores it only for a reason that the code shows.
  goingWell: Failures surface or recover, never get swallowed
  visualAlt: When a call fails and an empty catch ignores the error, nobody learns of it. When the code throws SaveError(e), the caller shows the error.
---
Review the selected code at its pinned commit. On an ITEM review, use the captured change to prove which occurrences it introduces or materially changes. In a SCAN, read every relevant occurrence in the assigned file and use state basis. Context files support this judgment; they are not additional assigned files. Script leads are starting points, never conclusions. A sampled lead list does not narrow the standard. MET requires complete relevant reads and, in a scan, a complete read receipt for the assigned file. Do not claim to have compiled or executed code.

## On a change
Judge only the occurrences introduced or materially changed by this change. Prove introduced, worsened, or an event duty from captured evidence before returning a problem.

## Sources
For an ITEM, the captured diff bounds the change. For a SCAN, the assigned file and pinned tree establish present state. Shared context is limited to the declared capture.

---

REVIEW FOCUS: selected failure paths keep their meaningful failure information visible or are safely absorbed under the Standard.

## The standard
When the selected code contains an error, rejection, invalid-input or required-result path, establish the operation and what its failure means from its captured contract, caller or owned state. Optional syntax, a defensive branch or an ordinary no-selection result alone does not establish failure.

The failure should stay visible: surfaced to a caller who can react, or recorded with enough context to diagnose it. It is handled when rethrown, returned, forwarded, wrapped with context, meaningfully recorded, or safely absorbed under the conditions below. A record may be a noticeable log, failure metric or error state the UI reads. Returning the operation's own failure result through a declared result interface propagates it: a failable parse's nil returned unchanged has not discarded an Error the operation never supplied. A captured caller is not needed to establish that return; downstream reaction is not proved. Reducing errors to one recognizable failure or unavailable result preserves their failure information when no required work remains unfinished; distinct details are needed only when the captured contract or caller requires a different response to them. That coded failure indicator needs no intent comment. A catch of one named, expected failure that maps it to the declared result is handled: `catch (UserNotFoundException e) { return false; }` says what `false` means. A catch of every failure around required work that changes state, communicates or authenticates must keep the cause: with `catch (Exception e) { return false; }` and no record, a caller sees `false`, but nobody can tell a refused request from an outage or a bug, so the failure is swallowed. The source itself can establish that absorbing the failure of optional, best-effort work is safe; so can a comment or docstring that states why, unless the source contradicts it. No comment excuses dropping the failure of required work, and a word such as "handled" or "ignore" states no reason. A success-looking default needs failure surfaced or recorded unless the captured source establishes why absorbing it is safe. The try? syntax alone settles neither safety nor failure.

Expected cancellation is not a failure: work the program itself cancels, because a newer request superseded it or its owner went away, ends early by design, and ending it quietly is control flow that needs no comment, log or error state. The source must establish that cause — what cancels the work, and that its successor or owner then governs the state — and an error's type or name alone does not. If the captured source genuinely leaves the cause or state ownership unknown, record COULD_NOT_DETERMINE and name what would settle it. A cancellation that the source shows leaves a caller waiting or a state showing unfinished work that nothing replaces is judged as a failure.

A failure is swallowed when its meaningful failure information is discarded and neither surfaced, recorded nor safely absorbed. Examples are an empty catch, unused error, ignored failure result, dropped rejection or bare return leaving required work unfinished. An empty-value check does not swallow a failure already recorded by its handler. A valid fixed URL adds no runtime-dependent parse failure. A runtime parse or network request may fail, but how that failure is handled is a separate judgment. Judge the selected code's handling as a craft practice, not a syntax sweep.

## Applicability
This is a gate for a review of a change. It applies when the added or modified code contains an error, rejection, invalid-input or required-result path, as the standard defines it. Record DOES_NOT_APPLY, name the fact, and stop when the added or modified code contains no such path. Optional syntax, a defensive branch or an ordinary no-selection result alone does not establish one. A change that only deletes code adds no failure path. Record COULD_NOT_DETERMINE only as the Judge section says: an actual failure path whose handling the captured source does not show. In a scan, the In a scan section decides.

## In a scan
Judge every applicable failure path in this file. Establish whether each operation can fail and whether its failure stays visible. A file with no applicable failure path does not apply. Use state basis and a witness in this assigned file at the pinned commit. Read the full file and relevant permitted context. If a required read fails, withhold the result.

## Sources
1. The annotated diff (`work/change/diff.patch`): the added and modified lines with their `[L<n>]` new-side markers and the visible in-diff context. It establishes every failure path the change adds — the ITEM change boundary from the added lines — and where each error goes. It never establishes that the handling is CORRECT, that the recovery works, or that paths outside the diff behave.
2. The checkout (`<repositoryRoot>`): pinned source around a hunk. Read it when where a caught error goes, or what downstream does with the missing value, sits just outside the hunk. It never establishes that anything was run, compiled or tested.
Per-commit patches are not in your context; reason from what the diff shows. If the change adds a failure path but the relevant diff is truncated or unavailable, report a collection gap and record no result: unread required evidence establishes neither absence nor uncertainty in the work.

## Judge
Enumerate the added operations and their error, invalid-input and required-result paths. Catches, try shortcuts, guards, optional bindings, early returns, failure results and fallbacks are leads to inspect, not proof of failure. Establish what fails and where it goes from the value origin, captured contract, caller or state, then apply the Standard to all actual paths. Do not assume a clean surface from a glance.
- NOT_MET: quote the added hunk that discards failure information or leaves required work unfinished. Without a quotable discard or unfinished state, you do not have a result.
- MET: failure paths are added and each is handled under the Standard. Record evidence.search over the selected pinned source and the boundary of what is visibly returned, recorded or safely absorbed, not that downstream handling or recovery works.
- COULD_NOT_DETERMINE: an actual failure path whose relevant handling the captured source genuinely does not show; name that path and what would settle it. Optional syntax or missing external knowledge alone is not this result.
One result per practice and assigned item. List every distinct proved problem within the contract bound. Name each distinct proved problem.

## Severity
NOT_MET only; never above MAJOR on this practice alone — a formative practice to grow, never a merge gate. MINOR, the usual band: a swallow on a best-effort or clearly secondary path — cleanup, teardown, optional telemetry, or a failure merely logged a touch too quietly. MAJOR: a swallow that hides a real fault from the caller or user, on a path that persists, communicates, authenticates, parses or otherwise carries consequence. Several distinct swallows, together hiding more of the change's failures, lean MAJOR. Apply these bands to the path's source-established role and consequence, not its syntax. The examples of consequential operations do not by themselves make an optional or best-effort path MAJOR.

## Grounding
Judge only added or modified constructs (new-side [L<n>] markers); never grade pre-existing context or assume unseen code. Cite the added failure and discard or unfinished state for NOT_MET; for MET, cite its returned result, recorded error or evidenced safe absorption, with the source scan and its boundary. Do not claim a caller reacted, a UI displayed it or recovery worked without evidence.

Known language and API semantics can explain the captured operation, type, value origin or state; cite that captured anchor. A specific guarantee or possible failure of an exact API is a factual premise, not a conclusion from a guard or name. Use only semantics you can establish for that operation; do not invent a documented contract or claim to have read documentation you did not read. If those semantics are uncertain, distinguish that uncertainty from what the source shows and apply the Standard. Missing knowledge is not a fault in the work. Types and fixed values visible in source can establish a case without execution. Never claim to run, compile or test, invent an exoneration or give an unverified clean bill. Describe observable behavior, not intent or character.

## Defer
Whether inputs and edge cases are validated belongs to `validates-inputs-and-edge-cases-at-the-boundary`; a deliberate fail-fast crash on an unrecoverable state belongs to `avoids-unsafe-panics-and-chosen-crashes`. A printed failure with diagnostic context is recorded, not swallowed. Logger choice belongs to `logs-through-the-platform-logger`. Here only: does an added failure stay visible, or is it dropped?
