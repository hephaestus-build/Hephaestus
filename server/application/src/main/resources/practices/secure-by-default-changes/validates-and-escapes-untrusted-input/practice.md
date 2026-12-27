---
format: hephaestus.practice/1
name: Neutralize untrusted input before a dangerous sink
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
  whyItMatters: Gluing raw user input straight into a query, a shell command, or a page is how injection bugs are born, the kind that leak a database or run an attacker's code. Parameterizing or escaping it first is what blocks that access path.
  whatGoodLooksLike: User-supplied values reach the database through bound parameters and the page through proper escaping, never concatenated into a SQL string or dropped into HTML as-is.
  goingWell: Untrusted input is bound or escaped before a sink
  visualAlt: A query that glues the name in raw, with + name +, lets the input change the query. A query that binds the name as a parameter with ? keeps the input as data.
---
Review this practice against the captured change: the added and removed lines and the surrounding code the practice names. Leads from a practice script are starting points to inspect, never conclusions. Cite the old or new line coordinates of the diff; do not claim to have compiled or executed the change.

---

REVIEW FOCUS: untrusted input is neutralized for the exact dangerous sink it reaches in added code.

## The standard
When code added in this diff carries a value from outside the trust boundary into an operation where that value can change the operation's meaning, the value must be neutralized first — parameterized, escaped for the exact sink context, or validated against an allow-list or strict type — rather than concatenated or interpolated raw. Reason as an experienced security reviewer. A source is any externally-controlled value: a request param, header or body, an uploaded filename, a CLI arg, a remote service's response. A dangerous sink is any place where raw text changes execution: a built query string, a shell command, an HTML or template render, a filesystem path, a redirect target, a deserializer or eval, or a constructed URL whose path or query interpolates the value — `"/auth/\(token)"` then `URL(string: base + path)`, where the fix is percent-encoding via the platform URL builder, not raw interpolation. These lists are illustrative; recognize the shape in any language or stack, including sinks not named here. Neutralized looks like: bound as a parameter, run through a context-correct encoder, passed as an args array to exec, confined under a canonicalized base path, rendered through auto-escaping left on. Not neutralized looks like: string-concatenated or interpolated straight into the sink with nothing in the quoted hunk neutralizing it. For the constructed URL, the most common sink in an app, the rules are these: a remote or typed String interpolated into a path or query segment is a flow, and it is neutralized only by an encoder correct for the segment — `.urlQueryAllowed` is not a safe encoder for an individual query value or path segment: reserved delimiters can remain and change structure. Use a component builder or an encoder appropriate to the exact component; a value whose type renders as digits (an integer, a coordinate) cannot change the URL's meaning and is no flow; a whole remote URL string handed to the platform parser (`URL(string: remoteUrl)`) and then to a loader is parsed, not interpolated, and is no sink here; an author constant is no source.

## Applicability
This is a gate. Record DOES_NOT_APPLY, name the fact, and stop only when no untrusted value reaches a dangerous sink in the added lines at all. A dangerous sink is a query, command, path, URL or markup built from the value as text. A source-to-sink flow remains applicable when a typed or parameterized API neutralizes it — a prepared statement, a component-built URL or an auto-escaped render can establish MET. A value only displayed by a text control that does not interpret markup reaches no dangerous sink and is DOES_NOT_APPLY. Scan the added lines for a source-to-sink flow before abstaining; do not skip the scan because the diff looks routine. When the diff contains a sink-shaped line — raw input concatenated into a query, command, path or markup — and you still abstain, name the single most suspicious line by file:line and state why it is safe.

## Sources
1. The annotated diff (`work/change/diff.patch`): the added and modified `[L<n>]` lines and their immediate in-diff context. It establishes the closed set of source-to-sink flows this change introduces and whether each is neutralized in those same lines. It never establishes that code outside the diff sanitizes — or fails to sanitize — the value; never assume either.
2. The file spread (`work/change/files.json`) and the checkout (`<repositoryRoot>`): which paths are generated or vendored. They establish the hand-written remainder you assess. They never establish neutralization for a flow the added lines do not show.
Trace only what you can see. If the diff was not captured completely, report a collection gap and record no result.

## Judge
Assess conformance to the standard in this context.
- NOT_MET: a quotable added hunk where a source reaches a sink unneutralized. Name the source and the sink end-to-end.
- MET: the added lines do carry untrusted input toward a sink, and you traced every introduced flow and each is neutralized before its sink. The injection that could have arrived with this change did not. This is a covered reading of the diff, never a security clearance.
- COULD_NOT_DETERMINE for a flow you can see whose neutralization the added lines do not settle; name the flow and what would settle it. COULD_NOT_DETERMINE comes after the scan, never instead of it. No flow visible at all is DOES_NOT_APPLY, not COULD_NOT_DETERMINE.
One result per practice per review, covering every unneutralized flow found; show the shape of the fix for the single most consequential one.

## Severity
NOT_MET only; never above MAJOR on this practice alone — a security practice to grow, not a merge gate. MINOR, the usual band: a render, redirect or header-style flow; the lightest nudge when the value is partly constrained but the context-correct escape is still missing. MAJOR: raw input that changes code or data execution — injection, traversal, RCE shapes. Identical hunks land at the same level.

## Grounding
For NOT_MET quote the exact added `[L<n>]` hunk where the source reaches the sink and name both ends; if you cannot point to both on quoted added lines, it is not assertable. For MET record `evidence.search` over the diff and state in the boundary what you did NOT establish: that the escaping is correct for every input, that sinks reached from unchanged code are safe, that the application has no other exposure. Never claim the code runs, compiles, is exploitable, or that a payload starts; assert only the visible practice. Never invent a file, a line or a clean bill. Describe the observable behaviour — raw input flowing into a sink — never intent or character.

## Defer
A generic missing bounds, null or format check with no dangerous sink belongs to `validates-inputs-and-edge-cases-at-the-boundary`; a committed secret belongs to `avoids-insecure-defaults-and-over-broad-permissions`. Defer to the sibling rather than double-flag. Here only: a taint-to-sink injection flow.
