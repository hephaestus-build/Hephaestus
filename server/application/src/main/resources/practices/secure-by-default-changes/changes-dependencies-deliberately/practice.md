---
format: hephaestus.practice/1
name: Change dependencies deliberately
kind: scm.pull_request
group: secure-by-default-changes
reviewOn:
  events:
    - scm.pull_request.opened
    - scm.pull_request.ready
    - scm.pull_request.synchronized
  state: {}
appliesWhen:
  anyOf:
    - changedPath:
        - "**/*.bzl"
        - "**/*.cabal"
        - "**/*.cfg"
        - "**/*.cmake"
        - "**/*.conf"
        - "**/*.csproj"
        - "**/*.dockerfile"
        - "**/*.fsproj"
        - "**/*.gemspec"
        - "**/*.gradle"
        - "**/*.hcl"
        - "**/*.ini"
        - "**/*.json"
        - "**/*.kts"
        - "**/*.lock"
        - "**/*.mk"
        - "**/*.nix"
        - "**/*.nuspec"
        - "**/*.pbxproj"
        - "**/*.podspec"
        - "**/*.properties"
        - "**/*.props"
        - "**/*.sbt"
        - "**/*.sln"
        - "**/*.targets"
        - "**/*.tf"
        - "**/*.toml"
        - "**/*.vbproj"
        - "**/*.xcconfig"
        - "**/*.xml"
        - "**/*.yaml"
        - "**/*.yml"
        - "**/*constraints*"
        - "**/*lock*"
        - "**/*requirements*"
        - "**/.nvmrc"
        - "**/.python-version"
        - "**/.ruby-version"
        - "**/.sdkmanrc"
        - "**/.tool-versions"
        - "**/BUILD*"
        - "**/Brewfile*"
        - "**/CMakeLists.txt"
        - "**/Cartfile*"
        - "**/Cask"
        - "**/Dockerfile*"
        - "**/Gemfile*"
        - "**/MODULE.bazel"
        - "**/Makefile"
        - "**/Package.resolved"
        - "**/Package.swift"
        - "**/Pipfile*"
        - "**/Podfile*"
        - "**/WORKSPACE*"
        - "**/conanfile*"
        - "**/go.mod"
        - "**/go.sum"
        - "**/go.work"
        - "**/mix.exs"
        - "**/rebar.config"
        - "**/setup.cfg"
        - "**/setup.py"
        - "**/third_party/**"
        - "**/vcpkg*"
        - "**/vendor/**"
  otherwise: the change touches no file that can declare a dependency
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
  whyItMatters: Every dependency you add is code you now trust and have to keep patched, and many malicious packages slip in disguised as a real name a letter or two off. A one-line note on why a package is there, plus a lockfile that moves with the manifest, lets a reviewer sanity-check the addition and keeps the build reproducible.
  whatGoodLooksLike: A new package arrives with a sentence on what it is for. The manifest and resolution stay consistent with the ecosystem and the repository policy, updating a lockfile when needed rather than requiring one for every edit.
  goingWell: Dependency changes stay coherent and notable choices have a reason
  visualAlt: A pull request that adds yaml-lite gives only Add yaml-lite as its reason, so the reviewer guesses why. The same pull request says Preserve config comments, so the reviewer can check.
---
Review this practice against the captured change: the added and removed lines and the surrounding code the practice names. Leads from a practice script are starting points to inspect, never conclusions. Cite the old or new line coordinates of the diff; do not claim to have compiled or executed the change.

---

REVIEW FOCUS: an external dependency edit, as the applicability defines it, whose manifest and lockfile stay coherent under the ecosystem's resolution rules, with a recorded reason for a notable new declaration or version bump.

## The standard
Judge whether this pull request makes the external dependency edit defined by the applicability deliberately. Two things hold together: the manifest and any lockfile remain consistent with the ecosystem's resolution rules and the repository's documented policy, and a notable new external declaration or version bump carries a one-line reason a reviewer can read — in the manifest context, the title or body, or a commit subject. The reason states the package's purpose in this change or why its version changes. A package name or an edit label is not a reason, even when the name describes the package's function. This is a supply-chain workflow practice about how a dependency edit is justified and kept coherent. It is never a claim about the dependency's own correctness, its CVEs, or whether the chosen version is the "right" one. The principle — coherence plus a traceable reason for notable changes — decides, not a fixed file list: reason as an experienced reviewer about manifests, lockfiles and ecosystems not named here. A patch or minor bump and a transitive-only delta need no prose. A large generated lockfile delta is normal evidence of coherence, not a problem. A supported version range is not itself a defect: libraries may deliberately declare compatible ranges, and a manifest edit need not change an already compatible locked resolution.

## Applicability
This is a gate. Record DOES_NOT_APPLY, name the fact, and stop when the change edits no external dependency: no added, removed or changed declaration, version constraint, source, resolution or pin of a third-party package, library, framework, plugin, container image or workflow action, in a manifest or lockfile of any ecosystem. The changed lines decide, not the file's name. Internal wiring alone — an internal target or module, a test target that depends on the app, a scheme or test-plan entry, build settings, sources or resources — declares no external dependency and is DOES_NOT_APPLY, even inside a dependency manifest. A resolution change on its own, such as a lockfile refresh, is applicable. A deciding hunk that failed acquisition is a collection gap, not DOES_NOT_APPLY.

## Sources
1. The annotated diff (`work/change/diff.patch`) and the file spread (`work/change/files.json`): the manifest hunks and the matching or missing lockfile spans. They establish what changed on the dependency surface and whether manifest and lockfile move together. They never establish the dependency's quality or the correctness of the chosen version.
2. The title (`context/metadata.json`) and the whole description (`context/description.md`): where an explaining sentence for a notable new declaration or bump may live. An image: its caption and the sentence around it. An external link: nothing.
3. The commit subjects and bodies (`context/commits.json`): a subject can carry the reason. Per-commit patches are not in your context; judge from subjects, the file spread and the quoted hunks.
4. The checkout (`<repositoryRoot>`): the repository's documented policy — a stated reproducibility requirement, a lockfile rule, a pinning convention. It establishes the policy a constraint removal is measured against. It never establishes a defect on its own.
Before calling a notable change unexplained you must have read the diff, the title, the body and the commit subjects. If one of those surfaces was not materialized for you, your search is incomplete: report a collection gap and record no result.

## Judge
Assess conformance to the standard in this context.
- MET: the dependency edit is coherent and, where a notable new declaration or bump needs one, explained. A new direct external declaration arrives with a sentence on what it is for and any required resolution update is present; a routine transitive resolution refresh is internally consistent.
- NOT_MET: the captured manifest and lockfile contradict one another under the ecosystem's resolution rules, with the deciding entries quoted; or a resolution constraint is removed in conflict with an evidenced repository reproducibility requirement. Establish the ecosystem's semantics and the captured policy before reporting inconsistency.
- NOT_MET: a notable new declaration or version bump is coherent but lands as an unexplained pin — no quotable why in the manifest context, the title, the body or the commit subjects. Name the pin and the surfaces you read.
- COULD_NOT_DETERMINE when the deciding policy or resolution context remains ambiguous after reading the sources; name the question. An unchanged or absent lockfile alone proves neither coherence nor a defect. A required source that was not captured is a collection gap, not a result.
One result per practice per review. Identical hunks yield identical assessments.

## Severity
NOT_MET only; never above MAJOR on dependency deliberateness alone — a non-blocking practice to grow, not a merge gate. Scale to how much reproducibility is actually at risk. MINOR, the usual band: an unexplained but coherent notable pin — a formative nudge. MAJOR: manifest and lockfile out of step on something that ships — the most serious case here.

## Grounding
Quote the manifest line, the matching or missing lockfile span, and the explaining sentence or commit subject verbatim. For NOT_MET the citations show the pin and the boundary searched: the diff, the title, the body, the commit subjects. Never invent a file, a reason, a CVE, or a clean bill you did not verify. Never claim a build resolved or ran. Describe the observable edit; never impute intent or character.

## Defer
Generated-file hygiene belongs to `excludes-generated-and-build-artifacts`; review size belongs to `scope-one-reviewable-change`. Rationale for a separate architectural decision belongs to `records-significant-decisions-with-rationale`. Here only: is the dependency edit coherent, and is a notable change explained?
