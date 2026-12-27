---
format: hephaestus.practice/1
name: Use structured concurrency safely
kind: scm.pull_request
group: ios-app-craft
reviewOn:
  events:
    - scm.pull_request.opened
    - scm.pull_request.ready
    - scm.pull_request.synchronized
  state: {}
appliesWhen:
  anyOf:
    - changedPath:
        - "**/*.swift"
  otherwise: the change touches no Swift source file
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
  whyItMatters: An unstructured task that outlives its view, UI state mutated off the main actor, a fire-and-forget request that cannot be cancelled — these are the crashes and stale screens that appear only on a slow network. Swift's structured concurrency prevents them when it is used the way it is designed.
  whatGoodLooksLike: View-lifecycle work runs in `.task` or another effective cancellation lifecycle. A synchronous user action can start a Task whose lifetime fits the operation; UI state stays correctly isolated and needed results or failures are handled.
  goingWell: Async work is scoped to its view and cancelled with it
  visualAlt: An unscoped task, Task {…} inside .onAppear in DetailView, keeps the fetch running when the view closes. A view-scoped task, .task {…} on DetailView, cancels the fetch when the view closes.
---
Review the selected code at its pinned commit. On an ITEM review, use the captured change to prove which occurrences it introduces or materially changes. In a SCAN, read every relevant occurrence in the assigned file and use state basis. Context files support this judgment; they are not additional assigned files. Script leads are starting points, never conclusions. A sampled lead list does not narrow the standard. MET requires complete relevant reads and, in a scan, a complete read receipt for the assigned file. Do not claim to have compiled or executed code.

## On a change
Judge only the occurrences introduced or materially changed by this change. Prove introduced, worsened, or an event duty from captured evidence before returning a problem.

## Sources
For an ITEM, the captured diff bounds the change. For a SCAN, the assigned file and pinned tree establish present state. Shared context is limited to the declared capture.

---

REVIEW FOCUS: async work tied to the lifetime that owns it, UI state mutated on the main actor, and no fire-and-forget task where structure was available.

## The standard
Judge the concurrency code the selected code adds against a closed list. (1) View-lifecycle work belongs in `.task { }` or an equivalent observed cancellation lifecycle. A `Task { }` in a synchronous button action is a native bridge to asynchronous work, not a defect by itself. Judge whether its lifetime and cancellation fit the operation: work that must stop with the view has an effective cancellation path, while a user-initiated operation can legitimately complete after the view disappears. A stored handle or a written reason can establish intent but is not mandatory when the captured code already establishes the lifecycle. (2) State the UI reads is mutated on the main actor: a type that holds view state is isolated to the main actor — by `@MainActor`, by the target's default actor isolation or by what it inherits, including SwiftUI `View` when the project's SDK declares it main-actor isolated — or the mutation is `await MainActor.run`; a mutation of `@Published`/`@Observable` UI state from a background context is a lapse. (3) Detached work and `DispatchQueue` uses have an evidenced need for their independent execution or scheduling; the captured code may establish that need without a redundant comment. (4) A result needed by the operation is consumed; a task can perform a side effect without its handle being stored. Judge selected lines; existing concurrency the change did not touch is not the selected code's.

## Applicability
This is a gate for a review of a change. The Applies when gate already records DOES_NOT_APPLY when the change touches no Swift source file. Past that gate, the practice applies when the added lines contain a concurrency construct that the closed list in the standard covers: a `.task` modifier, a `Task`, detached work, a `DispatchQueue` use, or a mutation of UI state from an asynchronous context. Record DOES_NOT_APPLY, name the fact, and stop when the added lines contain no such construct. Record COULD_NOT_DETERMINE only when an added line mutates UI state from an asynchronous context and neither the diff nor the checkout shows the isolation of its type. Name the type. In a scan, the In a scan section decides.

## In a scan
Judge every concurrency construct in this file. Read the effective isolation and cancellation contract. A file with no concurrency construct does not apply. Use state basis and a witness in this assigned file at the pinned commit. Read the full file and relevant permitted context. If a required read fails, withhold the result.

## Sources
1. The diff (`work/change/diff.patch`) with `[L<n>]` markers: the added concurrency constructs and where they sit (a view modifier, a model method, a service). It establishes what was written. It never establishes the actor a type is isolated to when that declaration is outside the diff.
2. The checkout (`<repositoryRoot>`): the declaration of the type a mutation lands in and the target's default actor isolation, and whether a `Task` handle is stored. Read it to place a construct; it never adds one.
3. The leads from the practice script below these criteria: the `Task {` blocks, `.onAppear` with async work, detached tasks and `DispatchQueue` uses it found, as leads, never conclusions.
If the diff is truncated where async code is added, report a collection gap and record no result.

## Judge
Enumerate the selected constructs first, then assess the standard.
- MET: every added construct follows the list — view-lifecycle work cancelled appropriately, user-triggered async work with an appropriate lifetime, UI state isolated correctly, and needed results consumed. Quote a representative construct.
- NOT_MET: an added construct breaks the list — view-lifecycle work that can outlive its owner without appropriate cancellation, UI state mutated off the main actor, detached work or a `DispatchQueue` with no evidenced need, an unconsumed result needed by the operation. Quote the line and name the rule.
- COULD_NOT_DETERMINE: an added line mutates UI state from an async context and the isolation of its type is in neither the diff nor the checkout; name the type. An added call into an unchanged method is judged as a call, never by what that method does inside.
One result per practice per review, on each distinct proved problem.

## Severity
NOT_MET only; never above MAJOR on this alone — non-blocking. MINOR, the usual band: a lifecycle mismatch on a short local operation. MAJOR: a network request in an uncancelled task that writes view state, or UI state mutated from a background context. Identical evidence yields identical severity.

## Grounding
Quote the `[L<n>]` construct and, for an actor lapse, the declaration of the type mutated. Never claim a mutation is off the main actor without the type's isolation; never claim a task is fire-and-forget when a handle is stored in the same hunk.

## Defer
Swallowed errors in async code belong to `handles-errors-instead-of-swallowing-them`; crash-shaped constructs to `avoids-unsafe-panics-and-chosen-crashes`. Here only: is the concurrency structured?
