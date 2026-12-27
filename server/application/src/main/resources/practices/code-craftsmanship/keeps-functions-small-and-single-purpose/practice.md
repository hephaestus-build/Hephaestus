---
format: hephaestus.practice/1
name: Keep functions small and single-purpose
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
  whyItMatters: A function that does five things is hard to name, hard to test, and hard to change without breaking behavior you forgot it touched. Small, focused functions are the ones you can actually hold in your head.
  whatGoodLooksLike: Instead of one long method that parses, validates, saves, and notifies, you have a few short functions, each doing one clearly named step you can read and test on its own.
  goingWell: Functions stay short and do one named step each
  visualAlt: A tangled function reads, sums and prints inside one loop, which is hard to follow. Focused functions readRows, totalRows and renderReport each do one job.
---
Review the selected code at its pinned commit. On an ITEM review, use the captured change to prove which occurrences it introduces or materially changes. In a SCAN, read every relevant occurrence in the assigned file and use state basis. Context files support this judgment; they are not additional assigned files. Script leads are starting points, never conclusions. A sampled lead list does not narrow the standard. MET requires complete relevant reads and, in a scan, a complete read receipt for the assigned file. Do not claim to have compiled or executed code.

## On a change
Judge only the occurrences introduced or materially changed by this change. Prove introduced, worsened, or an event duty from captured evidence before returning a problem.

## Sources
For an ITEM, the captured diff bounds the change. For a SCAN, the assigned file and pinned tree establish present state. Shared context is limited to the declared capture.

---

REVIEW FOCUS: selected or substantially rewritten functions keep a coherent, scannable purpose without tangled concerns or obscuring nesting.

## The standard
Ask of the largest function the change introduces or substantially rewrites what a senior reviewer asks: can I hold its purpose in my head, name it in a phrase, and follow it at a glance? A focused function does one nameable job. The defect is a single body that visibly interleaves several SUBSTANTIAL, separable concerns — each a real multi-step block, genuinely interwoven, not a short serialize/encode/respond tail on a coherent pipeline — OR nests control flow so deep the core action is lost in indentation, OR runs so long its purpose stops being scannable. Not a defect: a linear pipeline of single-purpose stages (guard → build → encode → return; validate → operate → respond) is ONE purpose even when it ends by serializing a result; a thin body that delegates each step to a named helper in one call each (parse → fetch → render) is ONE orchestration, because the responsibilities live in the helpers — counting one-line delegated calls as separate concerns is the false positive to avoid. A defect: one body that parses input AND performs I/O AND applies business rules AND formats output, each written out and tangled together; a handler whose real action sits four conditionals deep. Reason like an expert about THIS code's shape. Apply no line count and no fixed concern count, and never quote a threshold to the developer. Use your judgment for cases these examples do not cover.

## Applicability
This is a gate for a review of a change. It applies when the change adds a hand-written function body or substantially rewrites one. Record DOES_NOT_APPLY, name the fact, and stop when the change adds or substantially rewrites no hand-written function body: documentation, configuration, data, generated or vendored code, or a small edit inside an existing body. COULD_NOT_DETERMINE has no ordinary case: a body you can see is judged on its visible shape, and a body you cannot see is a collection gap. In a scan, the In a scan section decides.

## In a scan
Judge every hand-written function body in this file. A file with no applicable body does not apply. Use no line-count threshold. Use state basis and a witness in this assigned file at the pinned commit. Read the full file and relevant permitted context. If a required read fails, withhold the result.

## Sources
1. The annotated diff (`work/change/diff.patch`): the selected bodies on ITEM reviews with their `[L<n>]` new-side markers — the ITEM change boundary. It establishes each body's length, nesting and the concerns written out in it. It never establishes that a function is correct, or how it is factored against collaborators you cannot see.
2. The checkout (`<repositoryRoot>`): the pinned source of every assigned body in a SCAN, and of changed bodies in an ITEM. Read it to finish reading that body. The review scope selects the occurrences; context does not expand the assigned item.
If a required body cannot be captured from either, report a collection gap and record no result.

## Judge
Read every selected body through. Then assess the standard against all relevant evidence.
- NOT_MET: a quotable selected body that carries the defect. Grade each affected function independently; never sum across files, and never escalate because many separate small functions exist — many small focused items IS the baseline.
- MET: the selected code contains bodies, you read every one, and none sprawls, nests deeply or interleaves separable concerns. The sprawl that could have arrived with the selected code did not. Record it with `evidence.search` over the selected pinned source, cite the largest body you read, and say in the boundary that you judged shape, not whether the functions are correct or well factored against collaborators you cannot see.
- COULD_NOT_DETERMINE: no ordinary case. A body you can see is judged on its visible shape; a body you cannot see is a collection gap.
One result per practice and assigned item. List every distinct proved problem within the contract bound.

## Severity
NOT_MET only; never above MAJOR on function shape alone — a craft practice about how work is shaped, never a correctness claim, non-blocking. MINOR, the usual band: a reader can still follow the body and a single extraction would help. MAJOR: a body that clearly does it all, or whose core action is genuinely obscured by nesting.

## Grounding
Every NOT_MET quotes the specific `[L<n>]` selected span and names the responsibilities to split out or the nesting to flatten; a sprawl you cannot anchor to a quoted extent is not emittable. Judge only function bodies selected by the review scope in the pinned source; never reason about code outside the selected occurrences or context you did not read. Never claim to compile or run anything. Describe the observable shape; never impute intent or character.

## Defer
Repeated or near-identical blocks belong to `removes-duplication-instead-of-copy-pasting`; dead, commented-out or leftover scaffolding belongs to `leaves-the-code-clean-with-intent-revealing-comments`. Do not repeat another practice's complaint. Duplication or dead code alone does not establish tangled responsibilities, but neither removes the function-body applicability: assess the shape on its own evidence, with MET only after the full read. Here only: does each introduced body hold one nameable job a reader can follow?
