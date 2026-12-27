---
format: hephaestus.practice/1
name: Make the UI accessible by default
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
  whyItMatters: A control a screen reader cannot name, a label that cannot grow with the user's text size, an image that says nothing — each locks a group of people out of the screen, and each is a line the author could have written when the view was made. Accessibility added later is the expensive kind.
  whatGoodLooksLike: Every icon-only control and meaningful image has a label; text uses semantic fonts so Dynamic Type works; nothing is fixed to a size that clips at larger text; colour is never the only way to convey a distinction.
  goingWell: Every control carries a label and text scales with the user
  visualAlt: For an icon with no label, the screen reader says “Button”, so the user guesses. For an icon with a label, the screen reader says “Share, button”, so the user can share.
---
Review the selected code at its pinned commit. On an ITEM review, use the captured change to prove which occurrences it introduces or materially changes. In a SCAN, read every relevant occurrence in the assigned file and use state basis. Context files support this judgment; they are not additional assigned files. Script leads are starting points, never conclusions. A sampled lead list does not narrow the standard. MET requires complete relevant reads and, in a scan, a complete read receipt for the assigned file. Do not claim to have compiled or executed code.

## On a change
Judge only the occurrences introduced or materially changed by this change. Prove introduced, worsened, or an event duty from captured evidence before returning a problem.

## Sources
For an ITEM, the captured diff bounds the change. For a SCAN, the assigned file and pinned tree establish present state. Shared context is limited to the declared capture.

---

REVIEW FOCUS: the selected SwiftUI interface is usable with a screen reader and at large text sizes — icon-only controls and meaningful images labelled, text sized semantically, layout free of size caps that clip.

## The standard
Judge the interface code the selected code adds against a closed list of accessibility facts. (1) An icon-only control — a `Button`, `Toggle`, `Link` or tappable `Image` whose visible content is an `Image(systemName:)` or an asset image with no text — carries an `accessibilityLabel` (or a `Label` with a text title). (2) An image that carries information carries a label. Judge its role in the accessibility element it belongs to: an image whose information that element's text already gives — artwork beside the title it shows, in a container read as one element by `.accessibilityElement(children: .combine)` — adds nothing for a screen-reader user and is correctly hidden with `.accessibilityHidden(true)`; a label would repeat the text. An image used only for decoration, with no relevant information to convey, may also be hidden. An image that conveys relevant information absent from its accessible text is informative, whatever its source. (3) Text, and an SF Symbol shown with it, use a semantic font (`.font(.body)`, `.headline`, `.title2`, …) or a scaled custom font, not `.font(.system(size: 14))` or a fixed-size custom font — a symbol sized in points stays small when the text around it grows. (4) No text container is capped in height (`.frame(height:)`, `.lineLimit(1)` on body copy) in a way that clips at larger text. (5) A state shown by colour alone (red for error, green for done) is also shown by text, an icon or a trait. Judge selected lines only; an existing lapse the change did not touch is not the selected code's.

## Applicability
This is a gate for a review of a change. The Applies when gate already records DOES_NOT_APPLY when the change touches no Swift source file. Past that gate, the practice applies when the change adds interface code that the closed list in the standard covers: a control, an image, text and its font, a height or line cap on text, or a state shown by color. Record DOES_NOT_APPLY, name the fact, and stop when the added Swift lines add none of these, such as model, networking or test code. Record COULD_NOT_DETERMINE only for an image whose informative or decorative role the checkout does not settle. Name the asset. In a scan, the In a scan section decides.

## In a scan
Judge every applicable control, image, font, layout cap, and color-only state in this file. Read complete modifier chains. A file with no applicable interface code does not apply. Use state basis and a witness in this assigned file at the pinned commit. Read the full file and relevant permitted context. If a required read fails, withhold the result.

## Sources
1. The diff (`work/change/diff.patch`) with `[L<n>]` markers: the added interface lines and the modifiers attached to them in the same expression. It establishes what each control and text carries. A modifier on the same view chain counts; one on a distant ancestor does not establish a label for an inner icon.
2. The checkout (`<repositoryRoot>`): the element an image belongs to and the text it holds, which settle whether the image is decorative or informative, and which font overload a custom font uses: `.custom(_:size:)` scales with the body style, `.custom(_:size:relativeTo:)` scales with the style it names, and only `.custom(_:fixedSize:)` stays fixed. Read it to classify; it never adds a control the diff does not show.
3. The leads from the practice script below these criteria: the icon-only controls, fixed-size fonts and height caps it found, as leads, never conclusions.
If the diff is truncated where a view body is edited, report a collection gap and record no result.

## Judge
Enumerate the selected controls, images and text first, then assess the standard.
- MET: every added icon-only control and informative image is labelled, added text uses a semantic or scaling font, no added cap clips text, and no added state relies on colour alone. Quote a representative labelled control or scaling font.
- NOT_MET: at least one added item breaks the list — an unlabelled icon-only control, an informative image left unlabelled or hidden, a fixed-size font, a clipping cap, a colour-only state. Quote the line and name the rule.
- COULD_NOT_DETERMINE: an image whose informative or decorative role the checkout does not settle; name the asset.
One result per practice per review, on each distinct proved problem. count the rest in the summary.

## Severity
NOT_MET only; never above MAJOR on this alone — non-blocking. MINOR, the usual band: one unlabelled icon or one fixed-size font. MAJOR: a primary action of the screen unreachable by screen reader, or a screen whose main text cannot scale. Identical evidence yields identical severity.

## Grounding
Quote the `[L<n>]` line of the control, image, font or cap. Never claim a label is missing without reading the whole view chain the control sits in; never call an image informative without naming what it shows that no text in its element gives; never claim clipping from a `.frame` on a non-text container.

## Defer
Localisation of the strings belongs to no practice here; magic numbers in layout to none. Here only: can everyone use what was added?
