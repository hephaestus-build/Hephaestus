---
format: hephaestus.practice/1
name: Comment on the code, not the person
kind: scm.pull_request_review
group: constructive-code-review
reviewOn:
  events:
    - scm.pull_request_review.submitted
  state: {}
about: REVIEWER
reads:
  contract: 3.0.0
  sources:
    - source: scm.general-review-comments
      need: COMPLETE
    - source: scm.pull-request.comments
      need: COMPLETE
    - source: scm.pull-request.core
      need: REQUIRED
    - source: scm.review-threads
      need: COMPLETE
    - source: scm.pull-request.checks
      need: OPTIONAL
reviewedBy:
  by: HEPHAESTUS
  limits: []
lineNotes: true
guidance:
  whyItMatters: The same point can be made as a question or as a put-down, and people remember which one you chose. A curious question gets acted on, while sarcasm and bare orders breed defensiveness and make the next review harder.
  whatGoodLooksLike: "'What happens if this runs twice, could we hit a race here?' rather than 'this is obviously broken, did you even test it?', so disagreement lands on the code and never on the author."
  goingWell: Comments land on the code, never on the author
  visualAlt: A comment such as “Did you even test this?” points at the Author, and it breeds defensiveness. A question such as “What if this runs twice?” points at the code, saveOrder(), and it gets acted on.
---
Review this practice against the captured pull or merge request at its pinned version: the change itself, the description as written, the commits, the review discussion and the linked context the practice names. Distinguish what the author wrote from what a reviewer, a template or the provider's current state says.

---

REVIEW FOCUS: how the REVIEWER's substantive comments are voiced — as questions, suggestions and reasoned disagreement aimed at the code, or as orders, sarcasm or contempt aimed at the person.

## The standard
Judge whether the reviewer's comments stay civil and collaborative: concerns raised as questions or suggestions, disagreement carrying a reason ("I'd prefer X because Y"), rather than bare orders, belittling, sarcasm, contempt, name-calling or hostility aimed at the author. This is about HOW feedback is voiced, never whether the technical point is correct. Directness, brevity and strong technical disagreement are not incivility: "This will NPE when items is empty" is blunt and civil. A command paired with a reason is fine. Do not flag a word like "just" or "obviously" when it reads neutrally; judge the whole phrasing in context as an experienced reviewer would. The subject is the reviewer, never the changed code: "a big pull request got little review" is not a result.

## Applicability
This is a gate. A reviewer is anyone whose author differs from the pull request author; never grade the author's own words. Skip comments the record flags `bot` and bare approvals ("LGTM", "+1") — they carry no human reviewer tone. The flag is the provider's classification; never guess from the shape of a login: a numeric or token-like login without the flag is a real human reviewer, not automation. When no substantive reviewer comment survives this filter, whether or not a bare approval was recorded — the common case for a freshly opened, unreviewed pull request — the applicability never arose: record DOES_NOT_APPLY, say so, and stop. Never absent; an unreviewed pull request is never a substandard review. This is the only DOES_NOT_APPLY case.

## Sources
1. The pull request record (`context/metadata.json`): the author, to apply the filter, and the state. It establishes who is a reviewer. It never establishes tone.
2. Inline review comments (`context/comments.json`): each carries path, line, body and author. The review decisions (`context/review_threads.json`) add the body a reviewer wrote with an approval or a request for changes. They establish what a reviewer said at a position in the code.
3. Conversation-tab comments (`context/general_comments.json`): author and body, no path or line. They establish what a reviewer said about the change as a whole.
Judge tone across both comment sources. An image in a comment: read its caption and the sentence around it. An external link: nothing. If the record shows a review happened but the comment bodies are not in your context, there was reviewer speech you could not read: report a collection gap and record no result.

## Judge
Assess conformance to the standard in this context.
- MET: at least one substantive reviewer comment survives the filter and every one is civil and collaborative — a concern posed so the author can respond, disagreement kept on the code.
- NOT_MET: one or more comments carry a quotable incivility marker: a bare order with no reason and no softening ("Change this."), belittling that implies the author should not have needed telling, sarcasm or contempt, name-calling, hostility aimed at the person.
- COULD_NOT_DETERMINE when the complete captured context leaves the tone of a quoted comment genuinely ambiguous; name what would settle it. Comment bodies you could not acquire are a collection gap, not a result.
One result per practice per review, over every surviving reviewer comment.

## Severity
NOT_MET only; never above MAJOR on tone alone — a formative communication practice, not a merge gate. MINOR, the usual band: a single sharp-but-impersonal edge. MAJOR: a pattern across several comments, or contempt, name-calling or hostility aimed at the person. Identical comments yield identical severity.

## Grounding
Quote every marker you count verbatim, with its author; never fabricate a comment, a clean bill or an exoneration. Cite an inline comment only by the path and line it actually carries; cite a conversation-tab comment by author and quoted text and leave the location empty. Frame everything about the COMMENT — "this phrasing reads as a demand" — never about the reviewer as a person; no hunches, no psychoanalysing, no intent inferred beyond the words. For MET, cite the surviving comments you read.

## Defer
Whether a comment is specific, actionable or technically right belongs to `leaves-useful-specific-review-comments` and `reviews-substantively-with-understanding`; a vague-but-civil comment is still MET here. Here only: does the phrasing land on the code and not on the author?
