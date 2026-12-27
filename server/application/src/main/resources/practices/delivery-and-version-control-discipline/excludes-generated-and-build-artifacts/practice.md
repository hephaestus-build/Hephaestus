---
format: hephaestus.practice/1
name: Track generated files only when justified
kind: scm.pull_request
group: delivery-and-version-control-discipline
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
    - source: scm.pull-request.core
      need: REQUIRED
    - source: scm.pull-request.diff
      need: COMPLETE
    - source: scm.repository.tree
      need: OPTIONAL
    - source: scm.pull-request.checks
      need: OPTIONAL
    - source: scm.review-threads
      need: OPTIONAL
scan:
  itemKind: scm.file
  include:
    - "**/*"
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
  whyItMatters: A reviewer catches the most problems in the hand-written lines they can read closely, and a committed build output or editor config buries that source under machine noise nobody reviews. Leaving generated files out keeps the diff to the change a person can actually check, and spares everyone the odd conflict in a file no human wrote.
  whatGoodLooksLike: Build outputs, logs and editor files stay out of the repository. Deliberately tracked generated files follow the documented generation workflow; intentional regeneration can be appropriate even without a simultaneous source edit.
  goingWell: Tracked files follow the repository generation policy
  visualAlt: Committed files that include src/cart.ts and dist/cart.min.js are machine noise. When the committed files are src/cart.ts and .gitignore, which ignores dist/, they are source only.
---
Review the selected code at its pinned commit. On an ITEM review, use the captured change to prove which occurrences it introduces or materially changes. In a SCAN, read every relevant occurrence in the assigned file and use state basis. Context files support this judgment; they are not additional assigned files. Script leads are starting points, never conclusions. A sampled lead list does not narrow the standard. MET requires complete relevant reads and, in a scan, a complete read receipt for the assigned file. Do not claim to have compiled or executed code.

## On a change
Judge only the occurrences introduced or materially changed by this change. Prove introduced, worsened, or an event duty from captured evidence before returning a problem.

## Sources
For an ITEM, the captured diff bounds the change. For a SCAN, the assigned file and pinned tree establish present state. Shared context is limited to the declared capture.

---

REVIEW FOCUS: tracked generated or build files are justified by captured repository policy or the source-to-output workflow.

## The standard
Judge one thing: does the change include generated or build files only where the repository's captured policy or its source-to-output workflow justifies tracking them? This is a repository-hygiene practice about what gets committed — never a code-defect claim about a file's contents, and generated output is not itself the defect. Judge from the file paths in the diff. Machine noise being reviewed as if it were source has a recognisable shape across any stack or language — a location or a banner that says "a tool wrote this": a build-output directory, an editor or OS cruft file, a coverage dump, a vendored or cached blob, a minified single-line bundle, or a tracked generated file someone hand-edited instead of regenerating. These are open examples, not a closed list. A repository may deliberately version-control some generated sources — a committed OpenAPI spec, a generated client, an ERD, a route tree. When such a tracked file moves in step with the hand-written change that drives its regeneration, that is intended, regeneration-consistent movement: do not flag it. An intentional regeneration may be appropriate without a simultaneous hand-written edit. Flag only output that is not meant to be tracked, or a tracked generated file left hand-edited or stale relative to its source.

## Applicability
This is a gate for a review of a change. It applies to every change that adds or modifies a file, because each changed path either belongs in the repository or does not. Record DOES_NOT_APPLY, name the fact, and stop when the change adds and modifies no file: an empty diff, or a change that only deletes files. Record COULD_NOT_DETERMINE only for the ambiguous path that the Judge section names, and name what would settle it. In a scan, the In a scan section decides.

## On a change
Judge the files this change adds or changes against the repository's captured tracking and regeneration policy. Prove introduced, worsened, or an event duty from captured evidence before returning a problem.

## In a scan
Judge whether this tracked file belongs in the repository under its captured policy. A generated file can belong there. Present state alone cannot prove that somebody hand-edited generated output. Use state basis and a witness in this assigned file at the pinned commit. Read the full file and relevant permitted context. If a required read fails, withhold the result.

## Sources
1. The file spread (`work/change/files.json`) and the per-file headers of the diff (`work/change/diff.patch`): the paths. They establish which paths changed and where they sit — the primary evidence. A path never establishes compile, build or runtime behaviour.
2. The patch body (`work/change/diff.patch`): open it only to confirm a flagged path is machine-emitted when the path alone is ambiguous — a "DO NOT EDIT", "@generated" or "auto-generated" banner, a minified single line. The evidence is the path plus that confirming line, never a line-by-line review of the file's contents.
3. The checkout (`<repositoryRoot>`): the ignore rules, the documented generation workflow, and whether a file is tracked and which source drives it. It establishes whether tracking a generated file is intended. It never establishes manual editing or stale generation from an unchanged source file alone.
If the policy or source evidence a flag needs was not acquired, report a collection gap and record no result.

## Judge
Assess conformance to the standard in this context.
- NOT_MET: a quoted repository policy or an observable workflow establishes that a selected file should not be tracked, or a tracked generated file was hand-edited or left stale relative to the source that drives it. Quote each offending path.
- MET: a complete bounded search over every changed path establishes that the changed files are appropriately tracked — every path is something a person authored or intended: source, tests, docs, hand-written config, a lockfile moving in step with its manifest, or a tracked generated file whose regeneration is justified by the captured workflow, with or without a simultaneous source edit.
- COULD_NOT_DETERMINE when the one path this practice turns on is genuinely ambiguous — the path, any banner and the patch together cannot tell you whether it is machine-emitted, or whether tracking and regenerating that file is justified by the captured policy or workflow. Say so rather than let the doubt pass as a clean bill; name what would settle it. Having walked every path and found each justified is MET, not COULD_NOT_DETERMINE.
One result per practice per review, covering every flagged path.

## Severity
NOT_MET only; never above MAJOR on this practice alone — a practice to grow, not a merge gate. MINOR, the usual band: a lone stray file. MAJOR: a committed build-output directory, several leaked files, or a hand-edited generated file that should have been regenerated. Identical situations land identically.

## Grounding
Every NOT_MET names each offending path verbatim and, for a generated-file flag, quotes the confirming banner or names the tracked file and its driving source. If you cannot name an offending path there is nothing to flag; do not invent one. Cite a line of the flagged file from `work/change/diff.patch` (`scm.pull-request.diff`, the pinned `context/change.json`): `work/change/files.json` is derived here and is not citable; a flagged file the diff shows without numbered lines (binary, or renamed without edits) is cited through the `path` line of its entry in `context/commits.json`. For MET evidence.search records the boundary and the citations quote it: `changed_files` in `context/metadata.json` (`scm.pull-request.core`) and the paths you walked, listed in the rationale. Describe the observable fact ("this path is machine-emitted") and the next step (ignore it and drop it, or regenerate from source). Never assert compile, build or runtime behaviour from a path; never impute intent or character.

## Defer
Whether a dependency change was deliberate or justified belongs to `changes-dependencies-deliberately`; a lockfile moving in step with its manifest is its concern. Do not infer that a lockfile was hand-edited merely because its manifest did not change — an intentional resolution refresh may update a lockfile alone. Here only: does the diff carry machine output that should not be tracked?
