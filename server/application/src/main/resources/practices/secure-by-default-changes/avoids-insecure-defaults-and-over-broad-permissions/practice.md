---
format: hephaestus.practice/1
name: Avoid insecure defaults and over-broad permissions
kind: scm.pull_request
group: secure-by-default-changes
reviewOn:
  events:
    - scm.pull_request.opened
    - scm.pull_request.ready
    - scm.pull_request.synchronized
  state: {}
about: AUTHOR
reads:
  sources:
    - source: scm.pull-request.diff
      need: COMPLETE
    - source: scm.repository.tree
      need: OPTIONAL
scan:
  itemKind: scm.file
  include:
    - "**/*"
  exclude: []
  context:
    - "**/*"
  reads:
    sources:
      - source: scm.repository.tree
        need: COMPLETE
reviewedBy:
  by: HEPHAESTUS
  limits: []
lineNotes: true
guidance:
  whyItMatters: A default or permission that ships wider than it needs sits quietly until someone exploits it, and this kind of misconfiguration is among the most common security gaps there is. Starting locked down means you only open what you can justify.
  whatGoodLooksLike: A new endpoint or credential grants exactly the access it needs and no more, with scoped permissions and a specific allowed origin from an allowlist, not an origin reflected back from the request or a blanket wildcard, instead of a permissive default dropped in to make things work.
  goingWell: New access grants exactly what it needs and no more
  visualAlt: With any origin allowed, both app.test and evil.test read the API. With the named origin https://app.test, app.test reads and evil.test cannot read.
---
Review the selected code at its pinned commit. On an ITEM review, use the captured change to prove which occurrences it introduces or materially changes. In a scan, read the whole assigned file and assess every relevant occurrence. Use context files to check the assigned file. Do not claim to have compiled or executed code.

## On a change
Judge only the occurrences introduced or materially changed by this change. Prove introduced, worsened, or an event duty from captured evidence before returning a problem.

## Sources
For an ITEM, the captured diff bounds the change. For a SCAN, the assigned file and pinned tree establish present state. Shared context is limited to the declared capture.

---

REVIEW FOCUS: selected access and exposure settings stay appropriately constrained under the captured boundaries and safeguards.

## The standard
Code should start locked down and open only what it can justify. Hunt the selected lines for a change that ships an insecure default or widens an access or exposure boundary without an adequate, evidenced justification. Judge the SETTING the change adopts, not the data flowing through it, and never as a blanket vulnerability scan. A sink-hunt, not a posture rating: do not read the top-level intent, conclude "looks secure" and stop. Walk these sink classes over the selected lines; they are classes to think in, not a closed value list, so recognise the same shape on any stack:
1. transport, certificate or host verification toggled off;
2. cross-origin, CORS or permission scope widened — a credentialed response that reflects the request Origin back without an allowlist, or a bare wildcard on an authenticated route;
3. a file, resource or object mode made world-readable or world-writable, or otherwise over-broad;
4. a removed or weakened access check, or a new entry point that checks neither the caller nor the required permission. Inspect routes, handlers, jobs and tools that give callers access to private data or actions that require permission.
5. secret or credential exposure — trace dataflow here, do not pattern-match names: inspect EVERY logging, string-interpolation, persistence and URL-building call in the selected lines and ask what the interpolated value can hold at runtime. A print or log of a value that can carry credential material is a leak even when the variable is not named "token": the body of an auth, login, token or credential exchange (a login response that carries the issued token, for example), an Authorization or session cookie header, or a private API credential. Credential material protects access or data through confidentiality. Establish its authority and audience from use and captured contract, not its name, literal form or URL position. Provider-published public identifiers, shared free/test keys and nonfunctional placeholders are not secret merely because committed or logged. Account-specific sandbox/test secrets and flows that can carry private runtime credentials remain in scope. A literal credential that shipped code accepts to authenticate a user or authorize access is an insecure default. Comparing the supplied credential with that literal establishes its authority; no live account or deployment confirmation is needed. A simple or placeholder-looking value still grants access when the authentication code accepts it. Exclude a clearly marked test fixture confined to test code, or a documented nonfunctional placeholder that the shipped authentication path does not accept. Do not infer either exception from the value alone. An ordinary API response or error body, a status code or the name of a missing key carries none;
6. a debug, verbose-error or permissive default shipped to a non-test surface.
Spotting one tightened setting (an ATS flag removed, say) does not discharge the hunt; finish every class. A candidate sink class establishes what to inspect, not an automatic defect. Clean: a setting correctly scoped, least-privilege or tightened; a widening whose quoted purpose and captured constraints establish an appropriate exception. A reason, or a test, sample or local filename, does not by itself make exposure safe: verify the actual boundary, the permitted audience and the applicable safeguards from the captured evidence. The absence of an insecure setting is a clean baseline, not a hardening act.

## Applicability
On a change, count an entry point in class 4 as an access setting even if no guard changed. Apply this practice when selected lines add, change or remove a setting or exposure call in any class. Include changes that weaken a guard. Record DOES_NOT_APPLY, name the fact, and stop only after you walked every sink class and found that the selected lines touch none. State what you found for the credential-exposure class first. A line that the standard leaves out touches no setting: a value that the captured evidence shows is published for anyone, a nonfunctional placeholder credential, or a credential confined to a test fixture that no shipped target contains. When every candidate line is such a line, record DOES_NOT_APPLY and name the evidence. Never record MET for such a line, and never state that the change is secure. Record MET or NOT_MET only for a setting that the standard covers, when the captured evidence settles it. Record COULD_NOT_DETERMINE only while a fact that decides it stays unresolved, such as where the value comes from, what it contains or who can reach it, and name the fact that would settle it. In a scan, the In a scan section decides.

## In a scan
Judge every applicable setting, entry point and exposure call in this file against the six sink classes. Establish the boundary and permitted audience. A file with none of these does not apply. Cite the assigned file at the pinned commit. Read the full file and relevant permitted context. If a required read fails, withhold the result.

## Sources
1. The annotated diff: the added lines with their markers, and any removed or weakened guard line. It establishes every candidate sink the change introduces — a closed corpus you can walk — and any in-diff comment or profile guard that justifies a widening. It never establishes that the existing configuration is sound, that unchanged settings are safe, or that the system has no other exposure.
2. The checkout: pinned source around a hunk. Read it when the boundary, audience or safeguard that would decide a candidate line sits outside the hunk (a dev profile, a network policy, the route's auth wrapper). It establishes the constraints an exception rests on. It never establishes that anything was run, compiled or tested.
Never infer a setting from a filename or a count you cannot quote.

## Judge
Walk every sink class first. For class 4, read the captured route group, middleware, filters and security configuration. Check how sibling routes restrict access.
- A guard that covers this access is sufficient. A route is also acceptable if captured evidence shows that this access is public by design.
- If captured code points to a guard for this access but its effect is unclear, record COULD_NOT_DETERMINE. Name the file or fact that would settle it.
- If the checkout is missing or unreadable and the diff leaves access unclear, record COULD_NOT_DETERMINE. Say what the checkout would resolve.
- After you read the checkout, record NOT_MET if access requires permission and nothing captured shows or points to a guard.

Then assess the standard.
- NOT_MET: a setting or entry point creates inappropriate exposure under the captured constraints, or the change weakens or removes a necessary guard. Report a missing access check only if you read the checkout.
- MET: the selected lines touch at least one setting or entry point in the six classes, you walked every class over them, and none was touched insecurely. A COVERED search over a closed corpus, not an impression: an unwalked class makes it a false claim rather than an incomplete one. Name the classes of settings you checked in the selected code. State what the review could establish. A report on a search, never a security clearance.
- COULD_NOT_DETERMINE: a candidate sink line is visible but the fact that would settle it is not; name the line and what would settle it. Never file an unreadable sink under DOES_NOT_APPLY.
Before either abstention, state in the rationale what you found for the credential-exposure class (5). One result per practice per review; with several issues, name each distinct proved problem.

## Severity
NOT_MET only; never above MAJOR on this practice alone — a security-hygiene practice to grow, not a merge gate. MINOR, the usual band: a lower-blast-radius misconfiguration. MAJOR: a meaningfully widened blast radius — disabled verification, credentialed origin-reflection or wildcard exposure, a removed or loosened auth guard, or exposed credential material — when the captured boundaries establish consequential exposure. Use MAJOR when a new entry point without a check lets callers read or change other people’s private data. Grade what the captured code lets the caller reach. Do not lower severity for a safeguard that nothing captured points to. A merely asserted internal or dev rationale does not reduce that consequence; an evidenced appropriate exception is not a negative to grade at all. Do not sum severities.

## Grounding
Name the file. On a change, quote the exact added line or the removed or weakened guard line. For a missing check, quote the line that adds the entry point. In a scan, quote its definition. State which check the captured code did not show. Never claim that the entry point is open in production or that anyone used it. A claim that a setting was added, removed, hardened or mitigated must quote the changed line that does it. An appropriate exception must quote both the justification and the constraints that support it, and it does not remove an otherwise present review applicability. Never claim to run, compile or test; never invent a file, a line or a clean bill of health. Point forward to the safer default: verification on; the exact origin named instead of `*`; the toggle behind a dev profile; the least-privilege mode; the required access check added or restored. Talk about the configuration, never the contributor.

## Defer
Whether untrusted input is escaped or validated belongs to `validates-and-escapes-untrusted-input`. A missing or placeholder usage description in `Info.plist` belongs to `declares-permissions-truthfully-at-point-of-use`, not to this practice. An access scope wider than the feature needs remains in scope here. Credential exposure stays here, graded by Severity above. If captured evidence cannot settle confidentiality or authority, record COULD_NOT_DETERMINE and name the deciding missing fact.
