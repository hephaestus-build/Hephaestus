---
format: hephaestus.practice/1
name: State how to verify the change
kind: scm.pull_request
group: review-ready-work
reviewOn:
  events:
    - scm.pull_request.opened
    - scm.pull_request.ready
  state: {}
about: AUTHOR
reads:
  contract: 3.0.0
  sources:
    - source: scm.general-review-comments
      need: OPTIONAL
    - source: scm.linked-work-items
      need: OPTIONAL
    - source: scm.pull-request.core
      need: COMPLETE
    - source: scm.pull-request.diff
      need: COMPLETE
    - source: scm.repository.tree
      need: OPTIONAL
    - source: scm.review-threads
      need: OPTIONAL
    - source: scm.pull-request.checks
      need: OPTIONAL
reviewedBy:
  by: HEPHAESTUS
  limits: []
lineNotes: true
guidance:
  whyItMatters: A reviewer who knows where to start, what to do and what to expect can check the change in minutes and trusts what they see. Without that, they either guess at a procedure, skip the check, or ask — and the change waits.
  whatGoodLooksLike: "A change to the filter sheet whose description says: open Discover, apply two types, relaunch — the filters are still applied; clear them — the default list is back. The steps name the screen, the action and what success looks like, and the linked issue's acceptance criteria say the same."
  goingWell: Every change says how to check that it works
  visualAlt: A change that says only “Fixed the login flow” leaves the check out, so the change waits. A change that lists “Open login”, “Enter wrong password” and “Expect error message” is checked in minutes.
---
Review this practice against the captured pull or merge request at its pinned version: the change itself, the description as written, the commits, the review discussion and the linked context the practice names. Distinguish what the author wrote from what a reviewer, a template or the provider's current state says.

---

REVIEW FOCUS: for the material effect of this change, a reviewer who knows the repository's documented setup can find where to start, what to do and what to expect — from what the author supplied or explicitly adopted.

## The standard
Judge ONE check, for the main material effect in the patch: the one the title, description or adopted issue says the change is for, else the bulk of it. It is communicated when three elements are available, each from any permitted source: an ENTRY (a command, a screen, a named test, an authored preview, a documented setup step), an ACTION (run, tap, enter, configure, restart, or — for an appearance-only change — render and inspect) and an EXPECTED RESULT (a stated requirement, an assertion, a visible state, a persisted value). A sentence that names where to look and what is now there — "the settings screen now shows a dark-mode switch", "the chart now shows a weekly total", "verify the list updates" — is an entry and an expected result; do not demand a literal value or a numbered step list on top of it. A list of the types added ("a service, a DTO and a view model") is neither, and so is "fixed the login flow" without the failure it removes or what now happens. The lapse is a material effect with nothing anywhere saying what success looks like. "Testing: N/A" or an empty heading is evidence of nothing; read every source below.

## Applicability
This is a gate. When the change is one of these kinds and nothing else, record DOES_NOT_APPLY, name the kind, and stop: these have no runtime result to check. The kinds: an empty diff; whitespace, formatting or unchanged file moves; planning prose; a conceptual diagram and its explanatory README; README prose that explains architecture or tool usage without an operational procedure; scaffolding — a template "Hello World" view nothing references, a control still holding Xcode's placeholder tokens, the deletion of template files the project does not reference. Scaffolding beside a material effect is never the main effect. Judge the patch, not the title; a documentation change that adds setup or run instructions IS material. Material effects: behaviour, appearance, navigation, persistence, configuration or project settings (build manifests, dependencies, ignore patterns, editor settings that run commands), tests, build scripts, and operational documentation (setup, run, deploy).
If the author adopted an issue in `otherRepositories` and you need it to check the entry, action or expected result, answer `NO_ACCESS`.

## Sources
Read all of these before judging; an element found anywhere here counts as author-supplied.
1. The title and the WHOLE description (`context/description.md`): every section, checklist and step list, not only a "Testing" heading. A captured image that can be inspected may communicate a visual expected result; its caption or surrounding text can independently state one. An image reference or heading alone does not establish what the image shows. If the image is the only candidate evidence and required acquisition failed, report a collection gap; if it was acquired but cannot be interpreted, state the unresolved question.
2. A linked issue the author adopted (`context/linked_work_items/<n>.md`): named with a closing keyword (Closes, Resolves, Fixes #N) in the author's own prose, the title or branch was created from it, or the description says the change implements it. Its acceptance criteria are expected results; its steps and title are the author's instructions. A "#N" inside a template's example or comment, a number without "#", or an issue only found by number search is NOT adopted.
3. The patch (`work/change/diff.patch`): an authored preview, story, runnable sample or executable test is an ENTRY for the view or items it exercises. A preview is live: rendering it and using the view's own controls (a toggle, a field) is an ACTION; it does not establish navigation from other screens, callbacks or persistence.
4. The repository's documented setup (README, CONTRIBUTING, a documented generate/build/run route in `<repositoryRoot>`): prerequisites and generic run/build steps; do not demand them repeated. For a project-configuration change (a renamed target, a build manifest, package additions) that route IS the check, and a project that generates and builds with the new configuration is its expected result.
5. The author's own words in the discussion (`context/general_comments.json`, `context/review_threads.json`) where they state a check or a prerequisite. A reviewer's report of testing is NOT the author's instructions.
The implementation can confirm reachability or contradict an instruction; it never supplies instructions by itself: a view's own literal text is not a stated expected result.

## Judge
After the applicability gate, assess the standard against all relevant evidence.
- MET: the main material effect has an entry, an action and an expected result across the sources, and following them would let a reviewer see the effect. This holds when the description says "N/A", when the elements are split between a title, a preview, an issue and a screenshot, and when secondary effects have no check. Looks like a lapse but is not: "put your own OpenAI key in Secrets.xcconfig" — a declared prerequisite belongs in a good check.
- NOT_MET: followed as written, the check for the main effect cannot be performed as communicated or checks the wrong thing: it describes a different change than the patch makes (a button said to do nothing navigates), names a control or screen the code lacks, needs a secret, input or device no source says how to obtain (a key the code reads from an untracked file), or declares "no UI change" when the UI changes. An adopted issue's criterion the change does not implement, or a slip the title and code correct ("player" for "team"), is not misleading while the rest of the check reaches the effect. Quote the instruction and the contradicting code or fact.
- NOT_MET: no source supplies a usable check for the main material effect AND it needs running, interacting, configuring or observing to confirm. Name the missing element(s). A preview alone for an interactive change, with no stated or shown result, is absent.
- MET also applies when the author explicitly removed or refused a harmful or plainly unnecessary procedure and the remaining verification is adequate. Removal alone and an empty heading do not establish conformance.
- COULD_NOT_DETERMINE when successfully captured sources leave a deciding fact genuinely unresolved; state the question that would settle it. Failed acquisition of an adopted issue needed to settle the check is a collection gap, not COULD_NOT_DETERMINE. Having read every source and found no usable check for a material effect is NOT_MET.
One result per practice per review; keep the same check in the summary, the evidence and the rationale.

## Severity
NOT_MET only; almost always MINOR: a bounded addition or correction fixes it — one missing element, one misleading detail, one undocumented prerequisite. MAJOR: a significant effect is unverifiable as communicated, or the instruction sends the reviewer to a materially wrong check. CRITICAL only for a communicated procedure that demonstrably risks production data loss or live-credential disclosure; never hypothetical.

## Grounding
Cite the exact lines that supply each element: description or issue lines, the diff lines of a preview or test, the screenshot reference, README lines. For a claim based on absence, evidence.search records the boundary you searched and the citations show the diff lines of the effect that needs the check. Never claim a build, test or app run was executed. Judge the instructions, not correctness: a clear check that would expose a defect is still a useful check.

## Defer
Whether the description explains what and why (`describe-what-and-why`), whether tests exist (`ships-tests-with-the-change`), and whether the code is correct belong to other practices. Here only: can a reviewer verify the material effect from what the author communicated?
