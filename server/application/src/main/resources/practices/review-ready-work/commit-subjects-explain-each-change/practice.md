---
format: hephaestus.practice/1
name: Write commit subjects a reviewer can follow
kind: scm.pull_request
group: review-ready-work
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
      need: REQUIRED
    - source: scm.pull-request.checks
      need: OPTIONAL
    - source: scm.review-threads
      need: OPTIONAL
reviewedBy:
  by: HEPHAESTUS
  limits: []
guidance:
  whyItMatters: Six months from now, someone, maybe you, will run git blame on a confusing line and read your commit subject to understand it. 'wip' and 'fix stuff' tell them nothing, while a clear subject tells the whole story.
  whatGoodLooksLike: A history you can read top to bottom, where each subject names exactly what that step did, such as 'Extract the retry logic into a helper' then 'Add a timeout to the upload call'.
  goingWell: Commit subjects say what each step changed
  visualAlt: Vague subjects such as “wip”, “fix” and “fix” tell nothing about each commit. Clear subjects such as “Extract retry helper”, “Add upload timeout” and “Log failed uploads” tell the story.
---
Review this practice against the captured pull or merge request at its pinned version: the change itself, the description as written, the commits, the review discussion and the linked context the practice names. Distinguish what the author wrote from what a reviewer, a template or the provider's current state says.

---

REVIEW FOCUS: each authored commit subject names a specific action and object, so a reviewer can follow the history without opening the diff.

## The standard
Judge whether the pull request's commit SUBJECTS let a reviewer follow the change step by step. A legible subject names a specific action and object, so someone reading the history understands the described step without opening the diff. Judge clarity, not format: a `type:` prefix (feat, fix, refactor, chore) is acceptable but never required, and terse is fine when the object of the change is clear ("wire up depth buffer", "cache detection results", "split parser into lexer + reader" are all legible). Uninformative: a subject that carries no specific information about the change — a bare "wip", "fix", "update", "lint" or "stuff" with no object, a lone punctuation mark, placeholder junk, a bare issue reference or branch slug with no description, "address comments" with no specifics, a subject cut off mid-phrase, or the same subject repeated verbatim across commits. The test is the object: "update changelog", "rename settings tab" and "ignore build output" name what was touched and are legible however terse; "small changes", "fix" and "cleanup" name nothing. These are open examples, not a closed list; reason as an experienced reviewer would about whether each subject carries real information. A subject pairing a reference WITH a real summary ("#39: switch logging to the shared Logger") is legible, not noise. This is a workflow practice about how history is written, never a claim about the code itself.

## Applicability
This is a gate. Automatic merge commits ("Merge branch ...", "Merge pull request ...", or two or more `parents`) are git plumbing, not authored summaries; exclude them from the judgment. Record DOES_NOT_APPLY, say so, and stop when only merge commits remain after that exclusion: no authored subject was written here.

## Sources
1. The commits (`context/commits.json`), staged from the pinned range of the change: each subject, its body and its `parents`. They establish what each authored subject says. Judge each subject on its own. The subject describes the step; the record does not establish what the code does or whether it matches that description.
The leads from the practice script below these criteria, when present, show authored subjects and their shapes: bare, repeated or cut off. They are places to look, never verdicts. If `context/commits.json` is unavailable, report a collection gap and record no result; uncollected subjects are never authored silence and never COULD_NOT_DETERMINE.

## Judge
Assess conformance to the standard in this context.
- MET: every authored subject names a specific action and object; a reviewer can read top to bottom and follow the work.
- NOT_MET: some authored subjects carry no specific information about the change. Quote the noisy subjects and explain what information their words leave unclear.
- COULD_NOT_DETERMINE: no ordinary case. A subject you have read is either informative or not; never invent a subject or a clean bill you did not read.
One result per practice per review, over every authored subject. State how many subjects you saw.

## Next step
Look forward. Name the pattern, give one better subject built from this change's own work, and ask for that form in the next commits. If the request is still open, or if the repository squash-merges, its title or squash message is the one cheap place to say what changed now. Never ask to reword, amend, rebase, squash or force-push commits that are already pushed.

## Severity
NOT_MET only; never above MAJOR on subject quality alone — a formative practice to grow, never a merge gate. Scale to how much the noise degrades a reviewer's ability to follow the history, and weigh review burden proportionally: a single-commit change is inherently low-burden. TRIVIAL: a lone straggler in an otherwise clear history, the gentlest nudge. MINOR, the usual band: several uninformative subjects that make the history hard to follow. MAJOR: a history that is mostly noise, where a reviewer genuinely cannot follow the change commit by commit.

## Grounding
Every claim rests on the subject text you quote: the deciding subjects — the noisy ones for NOT_MET, and the subjects you accepted for MET. Quote the deciding subjects verbatim with their short SHA and cite the corresponding lines in the captured `context/commits.json` files. Never cite a diff line or a repository file for this result — its evidence is subject text — and never record COULD_NOT_DETERMINE because the subjects have no line of their own to cite. Describe observable behaviour only; never impute intent or character.

## Defer
Legibility of the pull request title and description belongs to `describe-what-and-why`; the scope and cohesion of what a commit touches belongs to `commits-are-atomic-and-cohesive`; code correctness belongs to other practices. Here only: does each authored subject describe a specific step to the reader?
