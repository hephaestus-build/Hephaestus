---
format: hephaestus.practice/1
name: Use adaptive colors so every appearance works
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
  whyItMatters: "A screen built from literal colors is right in one appearance and wrong in the other: white text vanishes on a light background, a hard-coded card stays white in Dark Mode, and every screen has to be revisited when the palette changes. Semantic and asset colors adapt on their own, and the whole app follows one palette."
  whatGoodLooksLike: Text, backgrounds and fills use colors that adapt — SwiftUI's standard colors such as `.green`, UIKit's dynamic colors such as `UIColor.systemTeal` — semantic colors (`.primary`, `.secondary`, `Color(.systemBackground)`), materials, the accent color or named asset colors with light and dark variants; a literal is used only where the color belongs to the content, such as text over a fill the same view sets.
  goingWell: Colors adapt to light and dark appearance alike
  visualAlt: With text in .black, Coffee €3 shows in light appearance and vanishes in dark. With text in .primary, Coffee €3 shows in both light and dark.
---
Review the selected code at its pinned commit. On an ITEM review, use the captured change to prove which occurrences it introduces or materially changes. In a SCAN, read every relevant occurrence in the assigned file and use state basis. Context files support this judgment; they are not additional assigned files. Script leads are starting points, never conclusions. A sampled lead list does not narrow the standard. MET requires complete relevant reads and, in a scan, a complete read receipt for the assigned file. Do not claim to have compiled or executed code.

## On a change
Judge only the occurrences introduced or materially changed by this change. Prove introduced, worsened, or an event duty from captured evidence before returning a problem.

## Sources
For an ITEM, the captured diff bounds the change. For a SCAN, the assigned file and pinned tree establish present state. Shared context is limited to the declared capture.

---

REVIEW FOCUS: the selected interface takes its colors from colors that resolve per appearance — standard and dynamic system colors, semantic styles, materials, the accent color or asset colors with both appearances — not from literals that hold one value.

## The standard
Judge each color the selected code contains to SwiftUI views by what it resolves to, never by its spelling. A literal holds one value in every appearance: a color built from fixed components (`Color(red:green:blue:)`, `Color(white:)`, `Color(hex:)` or another hex-parsing initializer, `UIColor(red:green:blue:alpha:)`), white or black (`Color.white`, `.black`), a fixed UIKit constant such as `UIColor.green` or `UIColor.gray`, or a color converted from one of these (`Color(uiColor: .green)`), with or without opacity. An adaptive color resolves per appearance: SwiftUI's standard colors, which Apple documents as context-dependent (such as `Color.green` or `.gray` where a `Color` is expected); UIKit's dynamic colors (such as `UIColor.systemGreen`, `UIColor.label`, `UIColor.link`, or one built with `UIColor(dynamicProvider:)`); semantic styles (`.primary`, `.secondary`); materials (`.regularMaterial`); the accent (`.accentColor`, `.tint`); and an asset color whose colorset carries a dark appearance. These are examples of each kind, not complete lists. One spelling can name different types: `.green` passed to `foregroundStyle` is SwiftUI's standard color, while `Color(.green)` converts UIKit's fixed `UIColor.green` unless the app defines an asset of that name. A name the app defines — a `Color` or `UIColor` extension, an asset, a property named like a system color — is whatever its definition says. Read the expression's type and, for the app's own names, the definition or colorset; when neither the diff nor the checkout settles it, the color is unclassified. A literal is not a lapse where the color is the content: text or a symbol over a fill or image the same view sets, a brand color deliberately constant, a shadow or a translucent scrim over an image. Judge the selected lines only.

## Applicability
This is a gate for a review of a change. The Applies when gate already records DOES_NOT_APPLY when the change touches no Swift source file. Past that gate, the practice applies when the added lines contain a color expression that SwiftUI view code uses: a `Color` or `UIColor` value, a semantic style, a material, the accent or a color name the app defines. Record DOES_NOT_APPLY, name the fact, and stop when the added lines contain no such color expression. Record COULD_NOT_DETERMINE only when a color that decides the outcome stays unclassified: an asset whose colorset the checkout does not carry, or an app-defined name whose definition it does not show. Name it. In a scan, the In a scan section decides.

## In a scan
Judge every color expression in SwiftUI views in this file. Read named definitions and colorset appearances. A file with no applicable color expression does not apply. Use state basis and a witness in this assigned file at the pinned commit. Read the full file and relevant permitted context. If a required read fails, withhold the result.

## Sources
1. The diff (`work/change/diff.patch`) with `[L<n>]` markers: each added color expression and the modifier chain it sits in — what it colors (text, background, fill) and what fill the same view sets around it. It establishes the literal and its role. It never establishes an unchanged view's colors.
2. The checkout (`<repositoryRoot>`): the asset catalog (`*.xcassets/<name>.colorset/Contents.json`) for a named color's appearances, and a color extension (`Color+App.swift`) a name may resolve to. Read it to classify a name; a `Color("x")` whose colorset has only one appearance is a literal in disguise.
3. The leads from the practice script below these criteria: the added color lines it found, each under the first shape its text shows, and, for each named asset color, whether its colorset has a dark appearance. A shape is spelling, not a type: leads, never conclusions, and a line holding several colors is listed once.
If the diff is truncated where a view body is edited, report a collection gap and record no result.

## Judge
Enumerate the added color expressions first, then assess the standard.
- MET: every added color is adaptive, or a literal only where the color is the content. Quote a representative adaptive color or a permitted literal and its content role.
- NOT_MET: an added literal colors text on a system background, a screen or card background, or a fill the rest of the interface adapts around — one appearance baked in. Quote the line and name what it colors.
- COULD_NOT_DETERMINE: a color the outcome turns on stays unclassified — an asset whose colorset the checkout does not carry, or an app-defined name whose definition it does not show; name it.
One result per practice per review, on each distinct proved problem. count the rest in the summary.

## Severity
NOT_MET only; never above MAJOR on this alone — non-blocking. MINOR, the usual band: one literal text or fill color on a secondary element. MAJOR: a screen or card background, or the primary text of a screen, hard-coded to one appearance. Identical evidence yields identical severity.

## Grounding
Quote the `[L<n>]` color line and, when the role matters, the fill or background line of the same view; for an asset color, the colorset's appearances. Never call a color a literal without its line, nor classify one from its spelling alone; never call an asset or app-defined color adaptive without its colorset or its definition.

## Defer
Labels, fonts and colour-only state belong to `makes-ui-accessible-by-default`. Whether a text color reads well against the fill behind it is a contrast question, not this one: an adaptive color adapts even where a pairing reads poorly. Here only: does the color hold in both appearances?
