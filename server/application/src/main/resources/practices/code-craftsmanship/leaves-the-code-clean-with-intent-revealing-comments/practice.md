---
format: hephaestus.practice/1
name: Leave the code clean and comment the why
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
  whyItMatters: Stray debug output, blocks of commented-out code, and comments that just echo the line all add noise the next reader has to wade through. Clean code with a comment that explains the why reads like someone meant it.
  whatGoodLooksLike: "No leftover print statements or commented-out branches, and where a line looks surprising, a short comment gives the reason, such as 'retry once: the upstream API drops the first call after an idle period', rather than restating what the line does."
  goingWell: Code lands clean, with comments that explain why
  visualAlt: A comment that says what, sleep for 250 ms, only adds noise above sleep(250). A comment that says why, stay under the rate limit, makes the reason clear.
---
Review the selected code at its pinned commit. On an ITEM review, use the captured change to prove which occurrences it introduces or materially changes. In a SCAN, read every relevant occurrence in the assigned file and use state basis. Context files support this judgment; they are not additional assigned files. Script leads are starting points, never conclusions. A sampled lead list does not narrow the standard. MET requires complete relevant reads and, in a scan, a complete read receipt for the assigned file. Do not claim to have compiled or executed code.

## On a change
Judge only the occurrences introduced or materially changed by this change. Prove introduced, worsened, or an event duty from captured evidence before returning a problem.

## Sources
For an ITEM, the captured diff bounds the change. For a SCAN, the assigned file and pinned tree establish present state. Shared context is limited to the declared capture.

---

REVIEW FOCUS: selected hand-written code has no established writing residue, and comments explain intent or constraints rather than restating code.

## The standard
Judge the added implementation lines, every one, for code that ships clean and comments that earn their place. Implementation is hand-written source, and markup or templates that implement application behavior. Decide each added surface by its purpose, never by its file extension or by what else the change contains: drawing data, documentation prose and configuration text are not implementation, even as editable text with comments and even beside selected code, so a comment that labels the shapes of a vector drawing is not residue. A senior reviewer scanning the implementation lines should find no residue: no commented-out code, no leftover debug or trace output, no throwaway scaffolding shipped as if final. Any comment that IS present should explain the WHY — intent, a non-obvious constraint, a trade-off, a caveat, a reference — rather than restate the WHAT the next line already says. An interface comment may instead tell callers the contract they rely on — behavior, inputs, results, failures — even though the body below implements it; whether it adds that context, rather than repeating the declaration, decides it. Blemishes, open and illustrative: an added line that is itself plausible source behind a comment marker (a commented-out assignment, call or control statement); a leftover breakpoint; a "TEMP" or "remove before merge" stub; "// increment i" above `i++`; a comment that narrates the editing session rather than the code ("// FIX 2: added the date field", "// changed this to use X", "// moved from Foo"); a comment with no code under it, left where code was meant to follow. Print-style diagnostics belong to `logs-through-the-platform-logger`, even when they are temporary traces. Do not report the same print here as residue. Clean, open and illustrative: a comment that gives a reason ("retry once: upstream drops the first call after idle"); output that is the file's deliberate purpose (a CLI's own stdout, a test's expected output); a logger call through a real logging facility; a sanctioned TODO referencing a tracked issue. Code-shaped text inside a comment is not sufficient evidence of debris: documentation examples, API usage, commands and explanations may legitimately quote executable syntax. Assess the surrounding purpose, and flag an inactive implementation only when the captured context establishes it is leftover rather than an intentional example.

## Applicability
This is a gate for a review of a change. It applies when the change adds a hand-written implementation line: source code, or markup and templates that implement application behavior. Record DOES_NOT_APPLY, name the fact, and stop when the change adds no hand-written implementation line: a change that only deletes lines, documentation, drawing data, configuration, or generated or vendored code. Use COULD_NOT_DETERMINE only for the single candidate line that the Judge section names. An unreadable diff is a collection gap, not a result. In a scan, the In a scan section decides.

## In a scan
Judge every implementation line and comment in this file. Documentation, drawing data, and configuration are not implementation. Apply the same exceptions for tracked notes and deliberate examples. Use state basis and a witness in this assigned file at the pinned commit. Read the full file and relevant permitted context. If a required read fails, withhold the result.

## Sources
1. The diff (`work/change/diff.patch`): only the lines marked ADDED (`[L<n>] +` in the annotated diff). Residue is visible in the line itself. Removed and unchanged lines are not graded; code the author commented out and DELETED is a cleanup, never a blemish.
2. The file list (`work/change/files.json`): which files are generated or vendored and so excluded.
3. The checkout (`<repositoryRoot>`): the surrounding purpose of a file — whether its output is deliberate, whether a quoted snippet is an example. It never turns an unquotable line into a blemish.
An image or an external link: nothing.

## Judge
Assess conformance to the standard in this context.
- NOT_MET: a quotable blemish on an added hand-written implementation line. Do not count a print-style diagnostic as a blemish here; `logs-through-the-platform-logger` owns it. One blemish is enough: a single restating comment, marker or leftover you can quote is this cell at its lightest severity, never rounded down to MET because it is alone.
- MET: you read all the added hand-written implementation lines through and none carries a blemish. This is a covered search, not a lucky miss: the residue that could have shipped did not. Record it.
- COULD_NOT_DETERMINE only for a single candidate line you read and genuinely cannot call — a prose comment that may be restatement or explanation, or an inactive implementation that may be leftover or an example. Quote it and do not resolve the doubt in either direction.
One result per practice per review, over all selected lines; a scatter of leftovers is one result.

## Severity
NOT_MET only; never above MAJOR on this practice alone — a proportionate, non-blocking nudge about clarity and maintenance burden. MINOR, the usual band: a lone stray comment or marker is the lightest touch; a scatter of leftovers is a modest cleanup. MAJOR only for a demonstrated, consequential source of confusion about the maintained implementation. Line count never raises severity: a long commented-out block is still one cleanliness nudge. Do not borrow error-handling or security consequences from other practices. Identical added lines yield identical severity.

## Grounding
Quote the exact `[L<n>]` span and file path for every blemish; a blemish you cannot quote is not counted. For an inactive implementation, also quote the context that shows it is leftover. Never infer that a line is dead or debug-only unless its quoted text shows it. For MET, cite the search over the selected pinned source and state the boundary you did not cover: unchanged lines, files this diff does not touch, generated and vendored surface, added surface that is not implementation. Never claim a build or test ran. Describe what was left in the code; never impute intent or character.

## Defer
Naming, function and file size belong to `keeps-functions-small-and-single-purpose`; scope to `scope-one-reviewable-change`; duplication to `removes-duplication-instead-of-copy-pasting`; swallowed errors to `handles-errors-instead-of-swallowing-them`. Dead branches in live code and runtime defects belong to other practices. Here only: residue on added lines, and WHAT-versus-WHY comments.
