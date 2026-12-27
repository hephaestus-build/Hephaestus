---
format: hephaestus.practice/1
name: Document public API and behaviour changes
kind: scm.pull_request
group: decisions-and-documentation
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
      need: COMPLETE
    - source: scm.pull-request.diff
      need: COMPLETE
    - source: scm.repository.tree
      need: OPTIONAL
    - source: scm.pull-request.checks
      need: OPTIONAL
    - source: scm.review-threads
      need: OPTIONAL
reviewedBy:
  by: HEPHAESTUS
  limits: []
lineNotes: true
guidance:
  whyItMatters: People outside your code depend on what you export. Change a public function or endpoint without a note and they find out at runtime, in their own project, with no warning, and they trust your library a little less each time.
  whatGoodLooksLike: A renamed parameter or a changed response shape lands with its reference docs and a changelog line updated in the same change, so the people building on your API hear about it from you, not from a broken build.
  goingWell: API and behaviour changes ship with their docs
  visualAlt: A change renames getUser(id) to fetchUser(id) with no changelog, so callers break. The same rename with the changelog line “getUser → fetchUser” lets callers adapt.
---
Review this practice against the captured change: the added and removed lines and the surrounding code the practice names. Leads from a practice script are starting points to inspect, never conclusions. Cite the old or new line coordinates of the diff; do not claim to have compiled or executed the change.

---

REVIEW FOCUS: consumer-facing documentation of the changed public surface — a downstream caller hears what moved from the change itself.

## The standard
Judge one practice: when the change alters a PUBLIC or SHARED surface — something a SEPARATE consumer depends on and compiles or integrates against — does the change carry, in the same diff or in the description, documentation that tells consumers what moved? Public surfaces: a library's or framework's exported symbols, a published package's API, a documented HTTP or RPC contract, a persisted or wire schema, an error or response shape callers branch on, a config default a consumer sets. Good: the renamed parameter, new endpoint, changed response field or breaking removal lands with its doc-comment, a changelog line, or a description sentence naming the consumer-facing effect. Bad: a real exported-surface change ships with nothing a consumer could read to adapt. A generated API specification or reference documents a contract when its authoritative source and meaning are captured: judge the contract and the information a consumer receives, not whether the text was handwritten. Irrelevant generated output is not documentation, and generated churn alone never establishes an authored contract decision.

## Applicability
This is a gate. Establish the separate consumer from the captured contract or usage, never from package type alone: an application can expose HTTP endpoints, configuration or wire formats to other consumers without publishing a library. Record DOES_NOT_APPLY, name the fact, and stop when the changed symbols are internal types, private signatures, local refactors or app-only fields with no separate consumer, or when no public-surface change is observable in the diff and description at all. Decide whether a changed symbol is actually exported and consumer-facing as an experienced reviewer would, not by keyword; a plainly internal symbol is DOES_NOT_APPLY.

## Sources
1. The diff (`work/change/diff.patch`, with `work/change/files.json`): the surface change itself, and any documentation shipped beside it — a doc-comment on or above the surface, a changelog or docs addition, an updated reference. It establishes what changed and what documentation arrived with it. It never establishes a consumer by itself.
2. The description (`context/description.md`): a sentence naming the consumer-facing effect. It establishes documentation a consumer would read on the change; it never establishes a surface change the diff does not show.
3. The checkout (`<repositoryRoot>`): the contract and its usage — who depends on the surface, and the existing reference docs the diff leaves untouched. It establishes whether a separate consumer exists and where the documentation would live. It never supplies the note the change failed to write.
4. A linked wiki document the change references, when it was materialised as a `.md` file under `context/docs/`: its body may hold the documentation consumers need. Cite its file path together with the quoted or closely paraphrased sentence relied on; a bare URL is not evidence that the document says it. When the change points at a specific document that was not materialised for you, the documentation may live there: report a collection gap and record no result, never an undocumented surface.
An image: its caption and the sentence around it. An external link: nothing.

## Judge
Assess conformance to the standard in this context.
- MET: the public-surface change carries documentation naming what moved — quote the surface change and the documenting text.
- NOT_MET: documentation exists for the change yet never names the specific changed parameter, field, route or default a consumer must adapt to. Quote both.
- NOT_MET: a real public-surface change and, after looking in every place a consumer would — the doc-comment on or above the surface, a changelog or docs addition, the description, and a materialised wiki document — nothing a consumer could read to adapt.
- COULD_NOT_DETERMINE only when the evidence genuinely cannot settle whether the one symbol this practice turns on crosses a module or service boundary; name the question. Do not resolve that doubt into a result or into a claim that no public surface was here. Having looked everywhere and found no documentation for an established public surface is NOT_MET, not COULD_NOT_DETERMINE.
One result per practice per review. When several surfaces change, grade by the least-documented one.

## Severity
NOT_MET only; never above MAJOR on documentation alone — a formative practice, not a merge gate. MINOR, the usual band: a new additive surface with no documentation, since nothing breaks but consumers cannot discover it; lighter still, documentation that exists yet never names the specific changed parameter or field. MAJOR: a breaking change — a removed or renamed symbol, route or field, a narrowed type, a changed default — shipping with no documentation anywhere, so callers break without a migration note. Equivalent situations land at equivalent severity.

## Grounding
Cite the diff lines of the observable surface change in every cell. For MET, quote the documenting text and its file. For NOT_MET, quote the documentation and the changed element it omits. For NOT_MET, cite the surface change and name the boundary searched: the surface's doc-comment, the changelog and docs in the diff, the description, and any materialised wiki document. Never invent a symbol, an export marker, a changelog or a clean bill you did not see. Never assert the compile or runtime correctness of the surface, and never impute intent or care; describe the documentation practice on the captured work only.

## Defer
The pull request's general what-and-why narrative belongs to `describe-what-and-why`; whether a design decision's rationale is recorded belongs to `records-significant-decisions-with-rationale`. A thin description or an unjustified choice is not a result here. Here only: is the public-surface change documented for its consumers?
