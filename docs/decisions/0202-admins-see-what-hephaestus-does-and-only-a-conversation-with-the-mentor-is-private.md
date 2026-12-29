# ADR 0202: Admins see what Hephaestus does, and only a conversation with the Mentor is private

**Status:** Accepted
**Date:** 2026-12-28
**Authors:** Hephaestus maintainers

**Supersedes:** ADR [0051](https://github.com/hephaestus-build/Hephaestus/blob/5a87a060a797a95c9249df1fd1a906b575acff8a/docs/decisions/0051-practices-across-the-workspace-counts-developers.md), [0125](https://github.com/hephaestus-build/Hephaestus/blob/5a87a060a797a95c9249df1fd1a906b575acff8a/docs/decisions/0125-hephaestus-is-never-a-performance-instrument.md) and [0197](https://github.com/hephaestus-build/Hephaestus/blob/5a87a060a797a95c9249df1fd1a906b575acff8a/docs/decisions/0197-no-staff-route-returns-private-content-and-a-conversation-cannot-be-shared-with-an-admin.md)

**Amends:** [ADR 0172](0172-an-admins-mcp-client-reads-how-hephaestus-performs-in-aggregate-and-explains-one-review-only-with-consent.md) (its limits of 2026-12-07 on counts and on `explain_review` end)

## Context

The old rule was that no staff route can tell anything about one person.
It treated a result as a fact about a person. A result is about the work, like a failed check, and the readers of the work see the work.
The rule hid the product from the people who run it.
It also grew: minimum counts, times without a clock, vague reasons, and tests that only guard these.

## Considered options

1. **Keep the old rule, with exceptions.** Each exception needs its own route, reason and test.
2. **Show everything, also conversations.** A person then cannot ask the Mentor an honest question.
3. **Show what Hephaestus does, and keep the conversation private (chosen).**

## Decision

1. **An admin of a workspace sees everything that Hephaestus does and writes there.** This includes the names of the people and the work.
   This covers each review, result, step, feedback text, reason, failure, time, token count and cost.
   It also covers who turned AI off, who disagreed and why, and who uses the Mentor and at what cost.
2. **One thing is private: a person's conversation with the Mentor, and what they write for themselves there.**
   Examples are goals, plans and private notes. An answer to feedback from before this decision ships also stays closed, with its rating and note. An edit does not open it. An answer that starts later is open.
3. **Hephaestus is never a performance instrument.** It has no score, ranking or comparison of people.
   An admin can filter a list by person. A person's own practice standing stays with that person.
4. **Access follows the workspace and the work.** Workspaces are separate. A repository has the readers that it has on the provider. Hephaestus reads a Slack channel only after consent.
5. **A person can get their data and have it erased.** No log holds a secret.

A minimum count applies only where numbers leave a workspace: 5 people on the public usage page, and 20 in a research dataset.
The product does not explain what it hides.

**The code on 2026-12-28 still follows the old rule in many places.** The pages for users and admins describe that code.
For a board review, admins see only who asked for it, the status, the cost, the coverage and the day. They do not see the board, its title or its results.

[#8255](https://github.com/hephaestus-build/Hephaestus/pull/8255) changes the Overview, and [#8289](https://github.com/hephaestus-build/Hephaestus/pull/8289) and [#8295](https://github.com/hephaestus-build/Hephaestus/pull/8295) change the other admin pages. A later pull request removes the rest. Each one changes the pages that describe its part.

## Consequences

- Good: an admin can see why a review failed, what it cost and whom it reached.
- Good: one sentence says what is private.
- Bad: an admin can read all results of one person, and can misuse them. Rule 3 and the [intended purpose](../admin/intended-purpose.mdx) forbid it. No code prevents it.
- Bad: ADR 0125 placed Hephaestus outside the high-risk class of the EU AI Act because no admin sees one person. The case now rests on rule 3 and the intended purpose. An operator checks its works agreement again.
- Bad: some people will disagree less, because an admin reads it.

## Confirmation

`StaffRoutesReturnNoPrivateContentTest` fails when an admin route returns a type of the conversation, a plan or a goal. It still guards more than rule 2.
`DataIsolationArchitectureTest` guards the separate workspaces of rule 4.

Rule 3 gets one short test with the pull request that opens personal reviews to admins. It fails when a list for admins sorts or totals outcomes by person. Until that test is on main, review catches it.

Not enforced: rule 1. Review catches a hidden fact.

## Revisit trigger

- A works council, a data protection authority or a court objects to rule 1.
- An admin uses results to grade or compare people.

## Sources

- [EU AI Act](https://eur-lex.europa.eu/eli/reg/2024/1689/oj), Annex III, point 4(b): systems that evaluate the performance of workers are high-risk. This gives rule 3.
- [GDPR](https://eur-lex.europa.eu/eli/reg/2016/679/oj), Articles 15 and 17: access and erasure. This gives rule 5.
