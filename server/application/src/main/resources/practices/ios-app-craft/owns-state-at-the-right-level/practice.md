---
format: hephaestus.practice/1
name: Own SwiftUI state at the right level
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
  whyItMatters: "State declared in the wrong place is the root of the bugs that make SwiftUI feel unpredictable: a model recreated on every render, a value copied into two views that drift apart, a derived value stored and forgotten. Declaring each piece of state where it is owned keeps the screen a function of its data."
  whatGoodLooksLike: Value state a single view owns is `@State`; a shared model is `@Observable` and injected through the environment or passed down, never recreated in a child; a child that edits a parent's value takes a `Binding`; a derived value is computed, not stored.
  goingWell: Each piece of state lives at the level that owns it
  visualAlt: "Cart per view: ListView and BadgeView each create their own Cart(), so the views drift apart. Cart passed down: CartView creates Cart() once and passes the cart to both child views, so the views agree."
---
Review the selected code at its pinned commit. On an ITEM review, use the captured change to prove which occurrences it introduces or materially changes. In a SCAN, read every relevant occurrence in the assigned file and use state basis. Context files support this judgment; they are not additional assigned files. Script leads are starting points, never conclusions. A sampled lead list does not narrow the standard. MET requires complete relevant reads and, in a scan, a complete read receipt for the assigned file. Do not claim to have compiled or executed code.

## On a change
Judge only the occurrences introduced or materially changed by this change. Prove introduced, worsened, or an event duty from captured evidence before returning a problem.

## Sources
For an ITEM, the captured diff bounds the change. For a SCAN, the assigned file and pinned tree establish present state. Shared context is limited to the declared capture.

---

REVIEW FOCUS: each piece of SwiftUI state declared where it is owned — view-local values as `@State`, shared models observed and injected, edits through `Binding`, derived values computed rather than stored.

## The standard
Judge the state declarations the selected code adds to SwiftUI views against four rules. (1) A value one view owns and mutates is `@State` (or `@AppStorage` for a persisted setting); a `let` or plain `var` that the view mutates is a lapse. (2) A model shared by more than one view is one object: `@Observable` (or `ObservableObject`) created once by its owner and reached through `@Environment`, `@Bindable` or a passed reference — a child view that creates its own instance of a shared model (`@State private var store = Store()` in a child, `StateObject` for a model the parent already holds) is a lapse. (3) A child that edits a parent's value takes a `Binding` (`@Binding`, `$value`), not a copy it mutates. (4) A value derivable from other state (a count, a filtered list, a formatted string) is a computed property, not a second stored variable kept in sync by hand. Judge declarations and how they are wired, never naming or file layout.

## Applicability
This is a gate for a review of a change. The Applies when gate already records DOES_NOT_APPLY when the change touches no Swift source file. Past that gate, the practice applies when the change adds or changes a state declaration in a SwiftUI view, or a connection that passes state between views: a binding, or a model that a view creates, observes or injects. Record DOES_NOT_APPLY, name the fact, and stop when the added Swift lines add or change no such declaration or connection. Record COULD_NOT_DETERMINE only when the diff and the checkout cannot tell whether a model is shared or owned by this view alone. Name the type and the fact that would settle it. In a scan, the In a scan section decides.

## In a scan
Judge every SwiftUI state declaration and state connection in this file against the same four standards. Read parent and model definitions when needed. A file with no applicable declaration or connection does not apply. Use state basis and a witness in this assigned file at the pinned commit. Read the full file and relevant permitted context. If a required read fails, withhold the result.

## Sources
1. The diff (`work/change/diff.patch`) with `[L<n>]` markers: the added declarations and the wiring that hands state between views (`init` arguments, `.environment(…)`, `$` bindings). It establishes what was declared where. It never establishes what unchanged views hold.
2. The checkout (`<repositoryRoot>`): whether a model type is `@Observable`, whether a parent already owns an instance a child recreates, and whether a stored value is derivable from other declared state. Read it to place a declaration; it never adds a declaration the diff does not show.
3. The leads from the practice script below these criteria: the declarations it found inside view types, as leads, never conclusions.
If the diff is truncated where a view's declarations are edited, report a collection gap and record no result.

## Judge
Enumerate the added state declarations first, then assess the standard.
- MET: every added declaration follows the four rules — local values `@State`, shared models observed once and injected, edits through bindings, derived values computed. Quote the declaration you accepted as the representative.
- NOT_MET: a declaration breaks a rule — a mutable stored property in a view without `@State`; a child creating a second instance of a model the parent owns; a copied value the child mutates where a `Binding` was needed; a stored value kept in sync by hand with the state it derives from. Quote the declaration and name the rule.
- COULD_NOT_DETERMINE: whether a model is shared or owned by this view alone cannot be told from the diff and the checkout; name the type and the fact that would settle it.
One result per practice per review, on each distinct proved problem.

## Severity
NOT_MET only; never above MAJOR on this alone — non-blocking. MINOR, the usual band: a derived value stored, or a mutable `var` that should be `@State` in a leaf view. MAJOR: a shared model recreated in a child (state that silently resets or diverges), or a copied value edited where the parent's value was meant to change. Identical evidence yields identical severity.

## Grounding
Quote the `[L<n>]` declaration and, for a shared-model lapse, the parent's declaration of the same model. Never claim a model is shared without a second view that holds it; never claim a value is derivable without naming the state it derives from.

## Defer
I/O inside views belongs to `keeps-views-free-of-networking-and-persistence`; concurrency belongs to `uses-structured-concurrency-safely`. Here only: is the state declared where it is owned?
