# ADR 0180: A workspace ends on one date, and its archive stays readable

**Status:** Accepted
**Date:** 2026-12-06
**Authors:** Felix T.J. Dietrich

**Not built yet.** A workspace archive would keep access after the end date.
**Accepted by:** Felix, 12-05 call (W7.6 and W7.7). The caps, the funding model and the payer transfer stay open, Felix (R8).

**Amends:** [ADR 0178](0178-ai-processing-is-authorized-for-each-purpose-under-the-tightest-rule.md) R6, through its [amendment of 2026-12-06](0178-ai-processing-is-authorized-for-each-purpose-under-the-tightest-rule.md#amendment-of-2026-12-06-proposed-a-sponsorship-has-a-scope) (the sponsorship period). [ADR 0126](0126-a-person-has-one-relationship-and-a-personal-space.md) decision 7 (it says that no new status exists, and this ADR adds an archived state beside suspension). The change to ADR 0178 R6 takes effect when the amendment of 2026-12-06 of ADR 0178 is accepted.

**Builds on:** [ADR 0157](0157-the-mentor-core-keeps-what-the-person-saves-and-each-answer-shows-what-it-used.md) (the person keeps what they save)

**Relates to:** [ADR 0131](0131-a-person-has-one-conversation-in-each-workspace-and-its-answers-stream.md), [amendment of 2026-12-06](0131-a-person-has-one-conversation-in-each-workspace-and-its-answers-stream.md#amendment-of-2026-12-06-one-mentoring-history-and-each-turn-has-one-work-context) (deleting a conversation)

## Context

A course, a project or a contract ends. A standing team does not.
Today a workspace is active, suspended or purged.
A suspended workspace hides all its history from its members, and erasure uses the same state (ADR 0126 decision 7).
So no state lets members read their history while new automated work stops.

No workspace has an end date today. Funding, reviews, feedback and access cannot follow the end of the work.
Retention is a different fact. Each record kind keeps its own retention (decision 9).

The real constraint: one fact, the end of the work, has two effects that people expect together: the archive and the end of a sponsorship.
Access is a different fact. It must not change by accident when the work ends.

## Decision drivers

- An admin enters an end date once.
- Members keep reading what they could read before the end.
- Funding, access and retention stay separate effects, each with its own reverse.
- An ended workspace sends no new proactive feedback.
- A standing team needs no date and sees no change.

## Considered options

1. **Reuse suspension for the end.** No new state. Members lose all history at the end, and the state already means maintenance, billing and erasure.
2. **A separate date for funding and for the archive.** Each effect is exact. The admin enters the same fact twice, and the dates drift apart.
3. **Close access at the end.** Simple to explain. Members lose the record of their own work, and a late grade or a review dispute has no place.
4. **One optional end date with two effects, a readable archive state, and access closure as a separate act (chosen).**

## Decision

Option 4.

1. **One optional end date, at workspace level.** A workspace can have one end date. A project has no end date of its own. A workspace can hold several teams and repositories, with no lifecycle setting for each.
2. **The end date has two effects:**
   - The workspace archives on the day after the end date.
   - A sponsorship with a period ends at the end date, unless its sponsor set an earlier date (ADR 0178 R6, after its amendment of 2026-12-06).
     Whether a sponsorship has a period depends on the funding model, whose caps stay open, Felix (R8).
3. **The end date does not close access.** Membership, team membership and host grants do not change at the end. Closing access is a separate act with its own audit row.
4. **One entry, one summary.** The admin enters the date once. Before the admin saves, one summary shows the archive day and the sponsorship end.
5. **An archived workspace stays readable.** Each member keeps read access to what they could read before.
6. **An archived workspace starts no automated work.** It starts no automated review, sends no proactive feedback or reminder, writes no digest and accepts no new review request.
   - Work in progress stops at the archive. Nothing new is sent once the authority for it ends. A delivery write that started keeps its readback ([ADR 0151](0151-each-external-write-has-one-delivery-key-and-is-read-back-never-retried-blindly.md)).
   - A sponsorship that ends during a thread stops the next model call.
   - A delivery that stops because the workspace ended records its own stop reason. It is not the reason of a disabled workspace.
7. **The end date is the one control.** An admin can move or clear it. Clearing it after the end returns the workspace to active.
   This restarts no sponsorship and restores no access that a separate act closed. It brings back no record that retention or erasure removed.
8. **Suspension stays separate.** A suspended workspace stays hidden, as ADR 0126 decision 7 says. Archive and suspension are different states.
9. **Retention follows the record kind.** Each record kind has one retention rule, which names its purpose and its source. The [data retention reference](../admin/data-retention.mdx) holds the periods. An archive does not make history last longer than its retention.
10. **A person keeps their own records.** Goals, accepted next steps and retained reflections stay when access ends. They live with the account, as the goal does (V1, [ADR 0132](0132-personal-records-are-written-by-the-persons-act-or-noted-from-their-own-words.md), amendment of 2026-12-05). They are in the person's own words ([ADR 0157](0157-the-mentor-core-keeps-what-the-person-saves-and-each-answer-shows-what-it-used.md), amendment of 2026-12-06). A link to a workspace record shows "Source unavailable" when access ends. No evidence is copied.

### Open, Felix (R8)

- **Role and payer transfer.** A change of owner exists today. A change of payer needs explicit approval by the new payer. No debt or payer change happens without it.

### Who pays, and the open funding model

**Decided (Felix, 12-05 call).** A team review uses the project or team budget. Private use charges the person or an explicit sponsorship, never the workspace only because a turn read its sources ([ADR 0178](0178-ai-processing-is-authorized-for-each-purpose-under-the-tightest-rule.md) R6).

**Open, Felix (R8).** The caps and the funding model. The table compares them, and none is chosen.

| Option | For | Against | Fits |
| --- | --- | --- | --- |
| A workspace purse with a monthly cap (built: the instance purse and the workspace's own-provider purse, `LlmBudgetService`) | Built and simple | One heavy user can use all of it. It shows no purpose. | A standing team |
| Optional earmarks for a purpose, a team or a project inside the pool | The sponsor's intent is visible. Private mentoring keeps its share. | More setup. An earmark can stay unused. | A course with teams, mixed purposes |
| An allowance for each person inside a sponsorship | Each person gets the same share. It matches the personal allowance. | The sponsor must not see each person's use. | Education, independent professionals |
| A monthly recurring cap (the same built purse caps, seen as a recurring grant) | Built | It does not match a course with an end | A standing organization |
| One total for the period up to the end date | It matches a course or a project | The total can run out early. It needs decision 1. | A course, a project |

Hephaestus does not assume one of these.
No option adds a second time control beside the end date.

## Consequences

- Good: an admin enters one date, and its two effects stay together.
- Good: members keep the record of their own work after the end.
- Good: a standing team sets no date and sees no change.
- Bad: a new lifecycle state touches every gate that reads the workspace status.
- Bad: an archive with a 400-day retention loses its oldest history while members still read it. The summary must say so.
- Bad: work in progress stops at the end, so a review that runs across the end date has no Result.

## Confirmation

Not enforced. The implementing issues add these checks:

- A test fails when the archive day or the sponsorship end does not follow the end date.
- A test fails when the end date changes the retention of a record. Retention follows decision 9 alone.
- A test fails when the end date changes a membership.
- A test fails when an archived workspace starts an automated review or sends proactive feedback.
- A test fails when a member of an archived workspace cannot read what they read before.
- A test fails when clearing the end date does not restore automated work.
- A test fails when an archived workspace accepts a new review request.
- A test fails when a model call starts after the sponsorship ended.

## Revisit trigger

- A workspace needs two different ends for two kinds of work.
- Admins move the end date often to keep automated work running.
- Members ask to read an archived workspace after their access closes.

## Sources

- GDPR Article 5(1)(e), storage limitation: personal data stay "for no longer than is necessary". Decision 9 keeps retention per record kind and does not extend it at the archive. [GDPR](https://eur-lex.europa.eu/eli/reg/2016/679/oj)
