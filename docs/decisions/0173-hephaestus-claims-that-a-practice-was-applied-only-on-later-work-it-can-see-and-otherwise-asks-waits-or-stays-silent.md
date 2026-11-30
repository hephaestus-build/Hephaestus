# ADR 0173: Hephaestus claims that a practice was applied only on later work it can see, and otherwise asks, waits or stays silent

**Status:** Proposed
**Date:** 2026-12-01
**Authors:** Felix T.J. Dietrich

**Amends:**

- [ADR 0130](0130-a-practice-has-a-portable-identity-and-growth-counts-independent-pieces-of-work.md) decisions 7 and 10. A growth point records the help before its review. Fading counts only later work with no recorded help.
- [ADR 0157](0157-the-mentor-core-keeps-what-the-person-saves-and-each-answer-shows-what-it-used.md) decisions 5 and 17. The goal line names later work. A goal follow-up still comes when no later work is in view.

**Builds on:** [ADR 0124](0124-hephaestus-gives-practice-feedback-with-a-conversation-and-practices-are-the-unit.md) decision 4, [ADR 0085](0085-an-observation-has-one-of-four-outcomes-and-standing-reads-the-newest-decision.md), [ADR 0125](0125-hephaestus-is-never-a-performance-instrument.md) and [ADR 0165](0165-a-team-reviews-immutable-submitted-versions-within-its-own-scope.md) decision 7

**Relates to:** [ADR 0162](0162-a-team-owns-its-growth-record-in-its-workspace.md) (team growth), [ADR 0163](0163-the-mentor-builds-a-context-packet-from-current-source-refs.md) (the basis of a turn), [ADR 0168](0168-a-mentoring-plan-is-an-optional-intent-with-immutable-versions-that-an-admin-publishes-and-assigns-explicitly.md) (plan intent)

## Context

A review of one version can be strong, and a follow-up on the same pull request can show a fix.
That fix is a repair of the same work. It does not show that the person applies the practice on new work.
Learning shows on later work, and transfer to a new context is not automatic ([Barnett and Ceci 2002](https://doi.org/10.1037/0033-2909.128.4.612)).

Goals and continuity are the parts of the design that reach later work (ADR 0157, ADR 0162).
Three gaps remain in the accepted decisions:

- ADR 0130 fades help after three independent pieces of work. It does not ask whether Hephaestus helped on that work before its review.
- The repeat occasion often happens outside the records. Another person takes the next task, or the work happens in a meeting, an unconnected tool or another workspace.
- ADR 0157 decision 17 skips a goal follow-up with nothing to say. A person whose later work is out of view then never gets the follow-up that they agreed to.

The real constraint: a claim about application must rest on later work that Hephaestus can see.
The design must not favour people whose work is easy to trace.

## Decision drivers

- Feedback earns trust or it is not sent. A missing record is never a claim about someone's work.
- Assisted performance is not learning. A person who did well with help can do worse without it ([Bastani et al. 2025](https://doi.org/10.1073/pnas.2422633122)).
- Each context judges work under its own practice versions.
- No new required workflow, no learner profile and no record that exists only for research.
- People who work outside the connected tools get the same respect and the same agreed contact.

## Considered options

1. **A strong review and one follow-up on the same work, with no goals and no history.** It is simple and covers much of the value. It cannot tell repair from application, it cannot fade help, and it is silent when the repeat occasion is elsewhere. Kept as the default when a person has no goal.
2. **Count every later observation, with or without help.** Fading then rewards help that Hephaestus gave on that work. Rejected.
3. **Exclude from feedback all work that Hephaestus helped with.** Help loses its value. Rejected: only the claim of application and fading exclude it.
4. **Read missing later work as not applied.** It penalises people whose work is out of view. Rejected.
5. **Collect more activity to close the gap,** such as editor or calendar events. It is monitoring ([ADR 0125](0125-hephaestus-is-never-a-performance-instrument.md)). Rejected.
6. **A global learner profile:** persisted matches of goals to practices across workspaces, or a competency graph. It becomes a mastery engine and a staff instrument. Formal mastery stays with tools that own it, such as Artemis Atlas. Rejected.
7. **Later work, recorded help, local criteria, and ask, wait or stay silent when work is out of view (chosen).**

## Decision

Option 7.

1. **Later work is a different piece of work.** It is not the item of the earlier feedback. The provider created it after the seal of the review behind that feedback.
   - A new version of the same item is a same-work repair. It never supports a claim of application.
   - The canonical item key of [ADR 0130](0130-a-practice-has-a-portable-identity-and-growth-counts-independent-pieces-of-work.md) decision 6 decides "same item". Mirrors are one item.
   - A pull request that replaces a closed one from the same branch is the same work. It is not later work.
   - These claims need later work: a point that fading counts, and the step-back offer (ADR 0157 decision 18).
   - The goal line's next work needs it too (ADR 0157 decision 5).
   - A revisit of a team decision on other work would need it too. ADR 0165 decides only revisits of the same item, and a later update must decide this one.
2. **The server records the help before a review, for the owner of the point only.** Each growth point from a review records `help_before_review`: `NONE_RECORDED`, `EARLIER_FEEDBACK`, `PRIVATE_CHECK` or `CONVERSATION`.
   - A growth point belongs to one person ([ADR 0130](0130-a-practice-has-a-portable-identity-and-growth-counts-independent-pieces-of-work.md) decision 8). Only that person's own rows set its value.
   - `EARLIER_FEEDBACK`: feedback on that practice for an earlier version of the same item reached the point's owner. A Met after it is a repair.
   - `PRIVATE_CHECK`: the point's owner requested a private check of that piece of work, for that practice. It finished before the reviewed version.
   - `CONVERSATION`: a turn of the point's owner committed between the first version of that piece of work and the reviewed version. Its basis holds that piece of work or the practice's definition ([ADR 0163](0163-the-mentor-builds-a-context-packet-from-current-source-refs.md)).
   - For mirrors, the rows of every mirror of the item count.
   - Code derives the value from rows. No model sets it. This amends ADR 0130 decision 7.
   - Only the owner reads the value, like the point itself. No team, staff or shared reader sees it.
   - A team observation makes no growth point ([ADR 0165](0165-a-team-reviews-immutable-submitted-versions-within-its-own-scope.md) decision 7). So no team review, revisit or team view has this value, and no member's private rows reach the team.
3. **Fading counts only later work with no recorded help.** The evidence of ADR 0130 decision 10 counts only points with `NONE_RECORDED`. This amends ADR 0130 decision 10.
   - Text never says "unaided" or "on your own". Help outside Hephaestus is out of view. Text says what the rows hold, such as "with no help from Hephaestus on this work".
4. **Each context judges later work under its own practice versions.** A personal goal belongs to the account and travels. The practices that judge later work belong to the workspace of that work.
   - Hephaestus can match the goal to the workspace's practices in use. It does so when the person asks, or in a turn that reads the goal.
   - The turn reads the goal only through the typed read of ADR 0157 decision 6. The route rules of its update of 2026-11-27 apply.
   - The match is part of that answer.
   - No row stores the match. It grants no read and changes no authority. A persisted link stays the person's act (ADR 0157, update of 2026-11-28).
5. **Out of view is not an outcome, and it is never non-application.** Every mentoring read keeps four states distinct:

   | State | Source | What Hephaestus may say |
   | --- | --- | --- |
   | Does not apply | An observation outcome | The practice did not apply to that work |
   | Could not determine | An observation outcome | It could not tell, and why |
   | Not met | An observation outcome | The problem, with its evidence |
   | Out of view | No reviewed later work | That it cannot see later work. Never that the person did not apply the practice. |

6. **When later work is out of view, Hephaestus asks, waits or stays silent.**
   - **Ask:** the person or the team answers in their own words. The answer is a self-report ([ADR 0124](0124-hephaestus-gives-practice-feedback-with-a-conversation-and-practices-are-the-unit.md) decision 4). It can shape help. It never counts in growth or fading.
   - **Wait:** the next later work that Hephaestus can see answers the question.
   - **Stay silent:** with no agreement and no question, Hephaestus says nothing.
   - A goal follow-up is not skipped only because no later work is in view. Its fixed-text notice then asks one fixed question. This amends ADR 0157 decision 17.
   - A goal with no stored practice link gives the pre-check no practice to look for. Its follow-up then always asks the fixed question.
   - The question follows every rule of a check-in. **Pause until …**, a stopped check-in and a held result apply to it ([ADR 0133](0133-a-check-in-is-an-agreed-contact-with-a-scope.md), [ADR 0139](0139-the-contact-policy-decides-whether-hephaestus-may-interrupt-a-person-now.md), [ADR 0149](0149-a-delivery-experiment-draws-only-unprompted-contact-per-person-and-per-decision.md)).
7. **In mentoring, traceable work gives no advantage over other people.** No mentoring claim, offer, contact or form of help compares people by how much of their work is in view.
   - The rule covers mentoring only. Workspace activity and Practices across the workspace keep their own rules ([ADR 0125](0125-hephaestus-is-never-a-performance-instrument.md)).
   - A person whose later work is out of view can still change help. A goal's own help preference overrides the help mode (ADR 0130 decision 9). The help style is the person's setting (ADR 0157 decision 7).
   - A team's later work never credits a member. A revisit addresses the team, as [ADR 0165](0165-a-team-reviews-immutable-submitted-versions-within-its-own-scope.md) decision 7 says.

### What this changes in other ADRs

- ADR 0130 decision 7: a growth point from a review also records `help_before_review` (decision 2).
- ADR 0130 decision 10: the three pieces of work are later work with `NONE_RECORDED` (decision 3).
- ADR 0157 decision 5: the goal line names a review as later work only under decision 1. A review of a new version of an earlier item shows as a revision of that item.
- ADR 0157 decision 17: a goal follow-up with no later work in view asks one fixed question (decision 6). Other templates keep the skip rule.

## Consequences

- Good: no claim of application rests on a repair of the same work, or on work that Hephaestus helped with.
- Good: a person whose work is out of view still gets the agreed follow-up. No surface reads the gap as failure.
- Good: a goal can meet each new context without a stored profile.
- Bad: fading comes later for people who use private checks often. The person can still set the help mode.
- Bad: help outside Hephaestus stays invisible. "No help recorded" is weaker than "unaided", and the text says only that.
- Bad: a self-report never counts. A person whose work stays out of view never gets a step-back offer from evidence.
- Bad: the on-demand match runs a model on each request. Its result can differ between requests.

## Confirmation

Not enforced. The design is proposed. Each implementing pull request adds its checks, and its review catches a missing one:

- `LaterWorkClaimTest` fails when a new version of the same item, or a mirror of it, counts as later work.
- `HelpBeforeReviewTest` fails when a point records `NONE_RECORDED` after a private check of its item, or after a turn whose basis holds it.
  It also fails when fading counts a point with recorded help.
  It also fails when another person's private check or turn sets the value.
  It also fails when a team or staff route returns the value.
- `OutOfViewTextTest` fails when an out-of-view text says that the person missed, failed or skipped a practice.
- `GoalFollowUpOutOfViewTest` fails when an agreed goal follow-up is skipped only because no later work is in view.
- `GoalMatchPersistsNothingTest` fails when a goal match writes a row other than the turn's own messages and basis.
- `TeamLaterWorkNoMemberCreditTest` fails when a team revisit on later work names a member as the one who applied the practice.

## Revisit trigger

- People stop more than a third of goal follow-ups that asked the fixed question, over four weeks.
- A domain other than software engineering needs a claim from evidence other than reviewed later work.
- A real course needs formal alignment with a mastery model. Then decide an explicit, curated reference to that tool, not a model inside Hephaestus.

## Sources

- Barnett and Ceci, [When and where do we apply what we learn? A taxonomy for far transfer](https://doi.org/10.1037/0033-2909.128.4.612), Psychological Bulletin, 2002. Transfer depends on the context. Decision 4 judges later work under the practices of its own context.
- Bastani et al., [Generative AI without guardrails can harm learning](https://doi.org/10.1073/pnas.2422633122), PNAS, 2025. In a field experiment in high-school mathematics, students with an answer-giving tutor did better while assisted and worse afterwards. Decisions 2 and 3 record help and keep it out of fading.
- Oliveira et al., [AI-assisted code review as a scaffold for code quality and self-regulated learning](https://doi.org/10.1145/3786580.3786956), ICSE SEET, 2026. Its measure of response is a later commit on the same pull request. Decision 1 calls that a repair and not application.
