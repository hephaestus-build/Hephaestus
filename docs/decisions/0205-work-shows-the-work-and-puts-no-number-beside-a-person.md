# ADR 0205: Work shows the work and puts no number beside a person

**Status:** Accepted
**Date:** 2026-12-31
**Authors:** Hephaestus maintainers
**Supersedes:** [ADR 0201](0201-the-overview-shows-the-work-first-and-gives-nobody-a-position.md)
**Amends:** [ADR 0093](0093-members-see-activity-a-workspace-can-publish-its-public-work-and-private-practice-feedback-has-one-reader.md) (rules 2 to 5)
**Builds on:** [ADR 0202](0202-admins-see-what-hephaestus-does-and-only-a-conversation-with-the-mentor-is-private.md) (rule 3, never a performance instrument)

## Context

ADR 0201 removed the position numbers from the table of people. The table still had a count in each row, and a reader could sort by each count.
Its own consequences say that a reader can then count the rows.
The page also covered only pull requests and issues. Work now also holds Slack threads, Outline documents and FigJam boards.

## Decision drivers

- A row of numbers beside each name compares people, also without a position.
- People ask what moved, what waits for them, and who works on it. The work answers that.
- Totals of a team, a project or the workspace help a team. They compare nobody.

## Considered options

1. **Keep the counts for each person, and remove only the sort.** The reader still reads down the column.
2. **Remove people from Work.** Then nobody can find what a colleague works on.
3. **Group the work by person, with the work and no number (chosen).**

## Decision

1. **Yours** shows what needs the reader first, then the counts of the period, then a table of the work. **Workspace** shows the counts and the table for all work that the reader may read.
2. A count is a total of work. A reader can narrow it with the filters.
3. The table can group the work by type, status, week or person. A group of a person shows the name and the work, without a count and without a chart.
   Enforced by: `work-table.test.ts` ("keeps people in the order of the server, with their page and without a number") and `-activity-route.test.tsx` ("groups the work of everyone by person, each with a link to their page and no number").
4. The reader comes first, then the person with the latest work. The order never comes from a count.
   Enforced by: `WorkItemControllerIntegrationTest#shouldNamePeopleWithoutTheOrderOfTheirNumbersAndOpenTheirClosedWork`.
5. **People** shows who a person is and links to their work. It shows no work and no count of work.
6. A chart can count by day or by week. The calendar of the last year counts the reader's own work or the work of the workspace, never the work of one other person.
   Enforced by: `year-calendars.test.ts` (`yearQuery`).

## Consequences

- Good: no page shows two people with their numbers side by side.
- Good: one table serves the work of every tool.
- Bad: a reader can filter Work to one person, read the counts, and repeat this for another person.
- Bad: the reader's own calendar also shows the days without work.
- Bad: a maintainer who looks for the most active people does not find them here.

## Confirmation

Rules 3, 4 and 6 name their tests. Rules 1, 2 and 5 are `Not enforced.` Review of `WorkPage.tsx` and of the pages under **People** catches a change.

## Revisit trigger

- Members who say that they cannot find who works on something.
- A report that somebody used the counts of one person in a performance review or a grade.

## Sources

- C. Gutwin and S. Greenberg, [A Descriptive Framework of Workspace Awareness for Real-Time Groupware](https://doi.org/10.1023/A:1021271517844), 2002. People ask who, what and where first. This gives rules 1 and 3.
- P. Dourish and V. Bellotti, [Awareness and Coordination in Shared Workspaces](https://doi.org/10.1145/143457.143468), 1992. Information that comes from the work itself helps more than reports that people write. This is why the page lists the work.

## Already priced and declined

- [ADR 0201](0201-the-overview-shows-the-work-first-and-gives-nobody-a-position.md#considered-options): keep the positions and change only the default order.
- [ADR 0201](0201-the-overview-shows-the-work-first-and-gives-nobody-a-position.md#considered-options): show only the timeline.
