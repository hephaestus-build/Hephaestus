---
format: hephaestus.practice/1
name: Respond to each review comment
kind: scm.pull_request
group: acting-on-review-feedback
reviewOn:
  events:
    - scm.pull_request.merged
    - scm.pull_request.synchronized
  state: {}
appliesWhen:
  anyOf:
    - hasItems: scm.review-threads
    - hasItems: scm.review-decision-bodies
    - hasItems: scm.inline-review-comments
    - hasItems: scm.general-review-comments
  otherwise: the captured review discussion has no comments or written review decisions
about: AUTHOR
reads:
  contract: 3.0.0
  sources:
    - source: scm.general-review-comments
      need: COMPLETE
    - source: scm.pull-request.comments
      need: COMPLETE
    - source: scm.pull-request.core
      need: COMPLETE
    - source: scm.review-threads
      need: COMPLETE
    - source: scm.pull-request.checks
      need: OPTIONAL
reviewedBy:
  by: HEPHAESTUS
  limits: []
lineNotes: true
guidance:
  whyItMatters: A reviewer spent real attention pointing at a specific line. When the thread just sits there, they cannot tell whether you agreed, fixed it, or missed it, and they will hesitate before putting in that effort again.
  whatGoodLooksLike: Every reviewer comment gets a visible response, either a follow-up commit that addresses it or a short reply like 'Good catch, switched to the shared client in a2b1c3', so no thread sits unanswered.
  goingWell: Every reviewer comment gets a visible answer
  visualAlt: A reviewer asks something. With no response, the reviewer guesses what happened. With a visible response such as “Fixed in a2b1c3”, the reviewer knows.
---
Review this practice against the captured pull or merge request at its pinned version: the change itself, the description as written, the commits, the review discussion and the linked context the practice names. Distinguish what the author wrote from what a reviewer, a template or the provider's current state says.

---

REVIEW FOCUS: the author visibly engages with each substantive reviewer request within the captured review record.

## The standard
Judge one practice: when a reviewer left a substantive comment in an inline thread, in the conversation or in a review decision body — a question or a change request on this work — did the author visibly engage with it rather than leave it sitting silent? The standard is ENGAGEMENT, not agreement and not completeness. A loop is closed by any visible response: a reply that fixes it; a reply that declines with a stated reason; a clarifying question back; a pointer to a commit or SHA that addresses it; a thread the reviewer or the author marked resolved; a global "Done" or "Addressed" posted after the review batch, even unanchored and unresolved; a request about the pull request itself that the record shows carried out — the description, title or link edited as asked, or a draft marked ready, which a merge also shows since a draft cannot be merged; or the reviewer's own later note saying the point was taken up ("Thanks, all addressed"). A bare later approval or "Looks good" says the reviewer accepted the work, not that the author engaged. Looks like a lapse but is not: resolved nitpicks followed by the reviewer's "Thanks, all addressed", despite a leftover template header. Bad: a question or change request on this work with no reply, no resolution and no commit that plausibly addresses it — "What does this attribute mean?" still unanswered when the work merged.

## Applicability
This is a gate. Reviewer input is a note whose author login differs from the pull request author character-for-character; a note by the pull request author is never reviewer input, and the author gets no credit for replying to themselves. Treat a human's login as a real reviewer whatever its shape (a numeric or token-like login is still a person on a provider that anonymises accounts). A comment the record flags `bot` (an access token, an app, a review service; this tool's own notes are never in the record) is reviewer input when it asks something of the change: silence toward an automated problems is the same open loop. A note is substantive only when it asks something of this change. It asks nothing when it is praise, thanks, an acknowledgement ("LGTM", "+1", "Looks good"), an explanation, or help addressed to someone else; nor when it is advice the reviewer attached to their own approval — the same reviewer approved after it with no commit or author note between them — that defers itself to later work ("for next iteration", "next time", "in general", "be mindful") or explicitly leaves the choice to the author ("optional", "non-blocking nitpick"). Polite wording such as "consider" or "if possible" alone does not make a substantive request optional. Such a note asks something again when it makes the approval conditional ("approving once X is fixed") or asks a question. An author who wrote no note at all is not an identity problem: the author's side is then the commits, the resolutions and the description. Record DOES_NOT_APPLY, name the fact, and stop when no note asks something of this change: a freshly opened pull request, or a reviewer's "Approved. Two ideas for next time: …" posted with their approval. One exception: when the same login is recorded on a comment and on the reply that answers it (a known mirror limitation that collapses identities), you cannot tell whether a reviewer spoke at all — that is COULD_NOT_DETERMINE, never DOES_NOT_APPLY. A reviewer login that differs from the author's is never that case.

## Sources
1. The inline comments (`context/comments.json`: `path`, `line`, `body`, `author`, `created_at`, and `thread` and `in_reply_to` where the provider records them) and the threads (`context/review_threads.json`: each thread's resolution state and who resolved it, and `reviewDecisions`: the written review decision, its author and date). Check each decision body for requests from its reviewer. Scan the ENTIRE record for a later author note that answers a comment. The leads from the practice script below these criteria list every note by someone other than the author, inline and conversation, one row each, with the author's replies, the resolution, the reviewer's later note, the reviewer's approval after it and what came between, whether it came after the hand-off, and the commits after it: decide every row.
2. The general comments (`context/general_comments.json`): conversation-level questions and change requests, and author replies posted outside a thread. Same partition, same scan.
3. The pull request author and state (`context/metadata.json`): the login to partition by, the description as captured, and whether and when the work merged or closed.
4. The commits (`context/commits.json`: each with its message, `committedAt` and the `files` it touched): a follow-up commit counts as uptake when it comes after the comment and touches the commented file, or when its message observably ties to the comment — a shared path or a shared concrete term. Uptake is judged on the request's substance, not its letter. When a commit is the only candidate response, read its changed lines before crediting it: a later commit on the file says the file moved, not that the ask was taken up.
A visible reply, resolution or fulfilled workflow request can settle engagement without commit history. When no such response is captured, unavailable commits cannot establish that no change addressed the request: report that collection gap and record no result.
An image: its caption and the sentence around it. An external link: nothing. When a substantive reviewer comment is visible but the facts that would settle its uptake are not, report a collection gap and record no result.

## Judge
Assess conformance to the standard in this context.
- MET: every substantive reviewer comment has a visible response of one of the kinds above; a resolution or the reviewer's settling note counts whatever the head still shows. Quote the reply, the resolution marker, or the matching commit-message phrase.
- NOT_MET: at least one substantive reviewer comment drew no response of any kind in the complete captured record while the work remains open, or was posted before the work merged or closed and remained unanswered. Name the single most consequential open thread, quote it, and point forward to replying in-thread or pushing a fix; a missing same-line reply, RESOLVED mark or commit reference alone is never the deciding clause.
- COULD_NOT_DETERMINE: the collapsed-identity case above, or when the only substantive notes were posted after the work merged or closed and drew no reply here — their uptake would sit in later work this record does not carry. Name the question. A note posted before the hand-off with no response found anywhere is NOT_MET, not COULD_NOT_DETERMINE.
One result per practice per review, over all reviewer comments; an unanswered note posted after the hand-off is set aside when earlier notes decide.

## Severity
NOT_MET only; never above MAJOR on this alone — a formative practice, not a merge gate. MINOR, the usual band: an open question on still-open work. MAJOR: an ignored change request, or an open loop on work already handed off — merged or closed.

## Grounding
Quote the reviewer comment in every cell. When you assert uptake, quote the reply, the resolution marker, the reviewer's settling note or the commit-message phrase that ties to it; never infer uptake from a commit's mere presence or timing. Never invent a reply, a resolution, or a clean bill you did not verify. Describe the state of the work — "this thread is still open" — never the person, and never impute intent or a causal outcome.

## Defer
Whether the resulting code is correct or the fix complete belongs to other practices. Merge timing and merging past unresolved threads belong to `merged-past-unresolved-review-threads`. Here only: was each substantive reviewer comment engaged with?
