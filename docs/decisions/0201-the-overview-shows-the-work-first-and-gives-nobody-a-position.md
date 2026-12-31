# ADR 0201: The overview shows the work first and gives nobody a position

**Status:** Superseded by [0205](0205-work-shows-the-work-and-puts-no-number-beside-a-person.md)
**Date:** 2026-12-24
**Authors:** Hephaestus maintainers

**Amends:** [ADR 0093](0093-members-see-activity-a-workspace-can-publish-its-public-work-and-private-practice-feedback-has-one-reader.md) (rules 4 and 5)

**Builds on:** [ADR 0202](0202-admins-see-what-hephaestus-does-and-only-a-conversation-with-the-mentor-is-private.md) (rule 3, never a performance instrument)

## Context

Workspace activity opened with a table of people, sorted by **Contributions**, with the positions 1, 2, 2, 4.
ADR 0093 says in its consequences that such a table is a leaderboard in function.
A person opens the page to find the work that moved and the people behind it. A sum answers neither.

## Decision drivers

- People who work together ask who works on what, and where. Information from the work itself answers that.
- A person can still find a colleague, and can still sort by each count.
- A position is a comparison of people that no reader asked for.

## Considered options

1. **Keep the positions, and change only the default order.** Each sort by a count shows the leaderboard again.
2. **Show only the timeline.** It answers what moved, but not what one person works on.
3. **The newest work first, then the people with their last work, and no position in any order (chosen).**

## Decision

1. The overview opens with **Moved last**: at most five rows, one for each pull request or issue, the newest first. It is the first page of the timeline, not a read of its own.
2. Only the act of a person moves work up. An act of an automation alone does not.
   Enforced by: `ActivityControllerIntegrationTest#shouldNotMoveWorkUpWhenOnlyAnAutomationActsOnIt`.
3. Members see the **Last work** of each person, and the table starts with the newest. The last work comes only from the repositories that the counts read.
   Enforced by: `ActivityControllerIntegrationTest#shouldNameTheLatestWorkOfEachPersonInTheRange`, and the story `Default` of `ActivityPeopleTable.stories.tsx` for the order.
4. No table of people has a position number, on Workspace activity or on the public activity page. People with equal values are in name order, in both directions of a sort. A missing value is not zero: it is last in both directions.
   Enforced by: the stories `EqualValuesByName` and `NoLastWork` of `ActivityPeopleTable.stories.tsx`.
5. Workspace activity has no column and no sort for active weeks. The weekly charts of a person have them. The public page keeps its column until its own redesign.
6. The public page names no work in its list of people.
   Enforced by: the DTO. `PublicActivityDTO` has no field for it.

## Consequences

- Good: the page answers "what moved?" and "who works on it?" without a click.
- Good: a sorted table no longer states who is first.
- Bad: a reader can still sort by a count and count the rows.
- Bad: a person who worked on a large item last week is below a person who commented today.
- Bad: the overview reads the timeline in addition to the people.

## Confirmation

`ActivityControllerIntegrationTest#shouldNotMoveWorkUpWhenOnlyAnAutomationActsOnIt` and `#shouldNameTheLatestWorkOfEachPersonInTheRange` fail when the server breaks rules 2 and 3.
The stories `EqualValuesByName` and `NoLastWork` fail when the table breaks rule 4. The stories of `MovedLast.stories.tsx` hold rule 1.
The stories `Default` and `PublicPage` fail when a column **Position** returns. Under another name, review of `ActivityPeopleTable.tsx` catches it.

## Revisit trigger

- Members who say that they cannot find the active people.
- A new source of work that is not a pull request or an issue.

## Sources

- C. Gutwin and S. Greenberg, [A Descriptive Framework of Workspace Awareness for Real-Time Groupware](https://doi.org/10.1023/A:1021271517844), 2002. People ask who, what and where first. This gives rules 1 and 3.
- P. Dourish and V. Bellotti, [Awareness and Coordination in Shared Workspaces](https://doi.org/10.1145/143457.143468), 1992. Information that comes from the work itself helps more than reports that people write. This is why the page derives both from the ledger.
