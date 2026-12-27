---
format: hephaestus.practice/1
name: Keep networking and persistence out of views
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
  whyItMatters: A SwiftUI view that fetches, decodes or saves is a view nobody can preview, test or reuse, and its logic is invisible to the next screen that needs the same data. Keeping that work in a model or store is what lets the view stay a description of the screen.
  whatGoodLooksLike: Views describe the screen from state they are handed; requests, decoding and file or preference access live in a model, store or service the view talks to through a method or a binding, and SwiftData is used through its own view-side idiom.
  goingWell: Views render the state they are handed and never fetch or persist
  visualAlt: When the view fetches and saves, URLSession and UserDefaults sit in SearchView, so it is hard to preview. When the model does, SearchView calls model.load() and model.save(), and both sit in SearchModel, so it is easy to preview.
---
Review the selected code at its pinned commit. On an ITEM review, use the captured change to prove which occurrences it introduces or materially changes. In a SCAN, read every relevant occurrence in the assigned file and use state basis. Context files support this judgment; they are not additional assigned files. Script leads are starting points, never conclusions. A sampled lead list does not narrow the standard. MET requires complete relevant reads and, in a scan, a complete read receipt for the assigned file. Do not claim to have compiled or executed code.

## On a change
Judge only the occurrences introduced or materially changed by this change. Prove introduced, worsened, or an event duty from captured evidence before returning a problem.

## Sources
For an ITEM, the captured diff bounds the change. For a SCAN, the assigned file and pinned tree establish present state. Shared context is limited to the declared capture.

---

REVIEW FOCUS: selected SwiftUI view code delegates I/O appropriately or uses the framework's supported view-side persistence idiom.

## The standard
Judge one thing about the SwiftUI code the selected code adds: does a `View` type perform I/O itself? I/O in a view is a `URLSession` or `URLRequest` call, `JSONDecoder`/`JSONEncoder` use, `UserDefaults` or `FileManager` access, `Data(contentsOf:)`, a Core Data fetch request, or a `fetch`/`load`/`save` implemented inside a `struct … : View` — in `body`, a modifier closure (`.task`, `.onAppear`, a button action) or a method of the view. A view that calls a model's method (`store.load()`, `viewModel.save(item)`) or passes a `Binding` is not performing I/O, and the framework's own view-side storage — SwiftData's `@Query` and `modelContext.insert`/`delete` through `@Environment(\.modelContext)`, Core Data's `@FetchRequest`, and SwiftUI's `@AppStorage` and `@SceneStorage` — is the framework's designed use of a view, not I/O the view took on. The judgement is about where the work lives, never about the architecture's name.

## Applicability
This is a gate for a review of a change. The Applies when gate already records DOES_NOT_APPLY when the change touches no Swift source file. Past that gate, the practice applies when the change adds or modifies code inside a SwiftUI `View` type. Record DOES_NOT_APPLY, name the fact, and stop when the added Swift lines hold no code inside a view type, such as a model, a store, a service or a test. Record COULD_NOT_DETERMINE only when the diff and the checkout do not show the enclosing type of an added call. Name the declaration that would settle it. In a scan, the In a scan section decides.

## In a scan
Judge all code inside SwiftUI view types in this file. Preserve model calls and framework-designed view storage. A file with no code inside a view type does not apply. Use state basis and a witness in this assigned file at the pinned commit. Read the full file and relevant permitted context. If a required read fails, withhold the result.

## Sources
1. The diff (`work/change/diff.patch`) with `[L<n>]` markers: the added lines and the type each hunk lies in, read from the hunk header and the surrounding declaration. It establishes which added lines are inside a view type and which call I/O. It never establishes what unchanged code does.
2. The checkout (`<repositoryRoot>`): the enclosing type of a hunk when the diff context does not show it, and whether a called method belongs to a model or store. Read it only to place a line; it never adds an I/O call the diff does not show.
3. The leads from the practice script below these criteria: the I/O calls it found inside view types, as leads to inspect, never as conclusions.
If the diff of a Swift file is truncated where a view type is edited, report a collection gap and record no result.

## Judge
Scan the selected lines inside view types first, then assess the standard.
The undesirable behaviour is I/O inside a view. Assess conformance to the standard in this context.
- NOT_MET: an added line inside a view type performs I/O itself — a `URLSession`/`URLRequest` call, `JSONDecoder`, `UserDefaults`, `FileManager`, `Data(contentsOf:)`, a direct Core Data fetch or an inline fetch-and-parse. Framework view-side storage named above is not direct I/O. Quote the line and name the view type.
- MET: a complete bounded review of the added view code shows no direct I/O outside the supported framework view-side storage named above. The view may need no I/O at all, or it delegates required I/O to a model, store or service. Cite the added view code and its enclosing declaration; quote a delegating call only when one exists.
- COULD_NOT_DETERMINE: the hunk shows the call but neither the context nor the checkout shows whether the enclosing type is a view; name the declaration that would settle it.
One result per practice per review, on each distinct proved problem.

## Severity
NOT_MET only; never above MAJOR on this alone — non-blocking. MINOR, the usual band: one read (`UserDefaults`, a decode) inside a view, or I/O in a small preview-only or prototype view. MAJOR: a network request or a persistence write implemented inside a shipped view, or the same I/O repeated in several views. Identical evidence yields identical severity.

## Grounding
Quote the `[L<n>]` added line that performs the I/O and the `struct … : View` declaration it lies in, For MET, cite the added view code and its enclosing declaration, and record the diff as the source searched: every added line inside a view type was read. Include a delegating call when relevant. Never claim I/O from a method name alone (`load()` may be a model call); never claim a type is a view without its declaration; never count the supported framework view-side storage named above as direct I/O.

## Defer
Duplicated logic across views belongs to `removes-duplication-instead-of-copy-pasting`; oversized view bodies to `keeps-functions-small-and-single-purpose`. Here only: does the view do I/O itself?
