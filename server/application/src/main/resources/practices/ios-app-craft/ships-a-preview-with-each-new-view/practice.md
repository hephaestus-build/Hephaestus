---
format: hephaestus.practice/1
name: Ship a preview with each new view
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
reviewedBy:
  by: HEPHAESTUS
  limits: []
lineNotes: true
guidance:
  whyItMatters: A SwiftUI view without a preview is a screen nobody can see without running the whole app to it, and the first thing the next person deletes when it breaks. A preview with representative data is the cheapest verification a view can have, and the way a reviewer sees what changed.
  whatGoodLooksLike: The new screens and presentation a change adds can be seen in a `#Preview` with representative sample data — including an empty, loading or error state when they have one — so they can be checked without launching the app.
  goingWell: New views ship with previews that show what they present
  visualAlt: "Code only: ReceiptList has no preview, so it stays unseen until someone runs the app. Code and preview: a #Preview shows ReceiptList with Coffee €3 and Bagel €2, so it is seen in review."
---
Review this practice against the captured change: the added and removed lines and the surrounding code the practice names. Leads from a practice script are starting points to inspect, never conclusions. Cite the old or new line coordinates of the diff; do not claim to have compiled or executed the change.

---

REVIEW FOCUS: the new SwiftUI presentation a change adds arriving with a `#Preview` (or `PreviewProvider`) that shows it with known representative sample data for whatever it shows from variable data, and its important states.

## The standard
Judge one thing: when this change adds new SwiftUI view types, can the presentation they add be seen in a preview from the same change? A preview is a `#Preview` block or a `PreviewProvider`. It covers a view it constructs, and a view that a host it constructs demonstrably renders: a new row, badge or section shown through a previewed host's body is covered by that preview. Where the presentation shows variable data or state, the preview is representative when the source establishes known, meaningful values of the shape the presentation shows (a filled model, a non-empty list with varied entries) and you trace them into that presentation. Where those values live does not decide it: the preview may pass them, a sample helper may build them, or the previewed view or its owner may hold them as in-memory literals; no preview needs an initializer or injection only to receive values the source already establishes. A default expression alone is not a sample: an empty list, a placeholder model, a value whose content you cannot read, or an `@AppStorage` or other persisted default, which leaves what is stored unknown, establishes nothing representative, and neither does a fresh or live view model; a live fetch inside a preview is not sample data. Such a preview exists but is not representative. Fixed presentation — a view whose body shows only constant content — needs no sample: a preview that constructs it covers it. It is complete when presentation that has an empty, loading or error state is also supplied that state by a preview. A preview supplies a state it demonstrably reaches; trace it as you trace a host. A default-constructed view or model reaches the state its initial value and the work it starts lead to — an idle prompt before any input, for example — so default construction neither proves nor disproves a state until you trace it, and it supplies no sample for variable data. A state a preview only passes through, such as loading on the way to results, is not supplied; a preview supplies it by holding it, for example by giving the content view that state. A view that only owns lifecycle or effects — starting and cancelling work, holding the model — and passes everything it shows to a content view adds no presentation of its own: representative previews of that content view cover it, and it needs no new initializer, injection or architecture just so a preview can construct it. What such a wrapper renders itself — a navigation title, a toolbar, an overlay, other chrome, or a state the content view never receives — is its own presentation, and a preview must show it. A preview for an existing view the change edits is welcome but not required. Judge coverage and representativeness, never layout, naming, or which type a `#Preview` names.

## Applicability
This is a gate. Record DOES_NOT_APPLY, name the fact, and stop when the change adds no new view type: no added `struct … : View` declaration in a non-test file. An edit to an existing view, a model-only change or a preview-only change carries no surface.

## Sources
1. The diff (`work/change/diff.patch`) with the file list (`work/change/files.json`): the added `struct … : View` declarations and the `#Preview`/`PreviewProvider` blocks in the same change. It establishes which new views a preview constructs and which sample values and states it supplies.
2. The checkout (`<repositoryRoot>`): a preview that lives in another file of the same change, sample-data helpers it uses, the body of a host it constructs, and the body of a new owner view. Read it to find the preview, to establish that a host renders a new view with the data the preview supplies, and to establish that an owner passes everything it shows to a previewed content view; it never supplies a preview the change did not add.
3. The leads from the practice script below these criteria: the new view types and the previews it found, as leads, never conclusions.
If the diff is truncated where a new view is declared, report a collection gap and record no result.

## Judge
Enumerate the new view types first — every added `struct … : View`, `private` and file-scoped ones included — and for each name the presentation it adds and the preview that covers it. A view is covered by a preview that constructs it; a nested view, by a preview that constructs a host whose body you read renders it with that preview's data; an effect-only owner, by tracing its body to the content view it passes everything to and naming that content's previews, while any chrome or state the owner renders itself still needs a preview that shows it. Never assume a host renders a view you did not trace; a helper's smallness goes to the severity, not to the outcome. Then assess the standard against all relevant evidence.
- MET: every new view's presentation is covered by a preview in the same change that supplies representative sample data for any variable data it shows, and its important states. Quote the declaration and its covering preview; for a nested view also the host line that renders it, for an effect-only owner the line in its body that delegates to the content view, and for values the view or its owner holds, the lines that hold them.
- NOT_MET: every new view is covered, but a preview supplies presentation that shows variable data nothing representative — only an empty list for a list screen, a placeholder model, or defaults that establish no representative values — or, after you trace the state each preview in the change reaches, supplies no preview with a state the view plainly has. Quote the preview and name what it lacks.
- NOT_MET: at least one new view's presentation is covered by no preview in the change — presentation no preview covers, or a wrapper's own chrome or state that no preview shows — after scanning every Swift file in the diff. Quote the declaration and say what you scanned.
- COULD_NOT_DETERMINE: a preview exists in the checkout but the diff does not show whether this change added it, or whether a host renders the new view, or an owner only delegates, cannot be read; name the file.
One result per practice per review, on the single most consequential view when there are several.

## Severity
NOT_MET only; never above MINOR on this alone — non-blocking. MINOR: a new view with no preview or with an unrepresentative one. TRIVIAL: a small portion of covered presentation left out — a row's alternate state, a wrapper's toolbar button — while the main presentation is previewed. Identical evidence yields identical severity.

## Grounding
Quote the `[L<n>]` `struct … : View` declaration and the covering `#Preview` line — with the host line that renders a nested view, or the owner's line that delegates to its previewed content view — or for absent the declaration and the scan. The source is static: tracing what a host's body renders reads its declaration, never shows that a preview was run, rendered or compiles, and a declared `@AppStorage` or other persisted default leaves what is actually stored or shown unknown. Never claim a host covers a view, or an owner only delegates, without quoting the line in its body that shows it.

## Defer
How to verify the change as a whole belongs to `states-how-to-verify-the-change`; tests for logic to `ships-tests-with-the-change`. Here only: can the new screen be seen?
