# ADR 0196: A program is shared, and Hephaestus writes first only after the person's yes

**Status:** Accepted
**Date:** 2026-12-24
**Authors:** Hephaestus maintainers
**Supersedes:** [ADR 0168](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0168-a-mentoring-plan-is-an-optional-intent-with-immutable-versions-that-an-admin-publishes-and-assigns-explicitly.md) and [ADR 0169](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0169-an-mcp-client-drafts-a-mentoring-plan-under-its-own-scopes-and-only-the-browser-publishes-it.md)

**Amends:** [ADR 0133](0133-a-check-in-is-an-agreed-contact-with-a-scope.md) decisions 8, 9 and 15 and its update of 2026-11-26, [ADR 0139](0139-the-contact-policy-decides-whether-hephaestus-may-interrupt-a-person-now.md) decisions 3, 4, 9 and 16, [ADR 0110](0110-a-workspace-admins-mcp-client-configures-practices-through-the-workspace-mcp-endpoint.md) decisions 6, 7 and 14, [ADR 0161](0161-a-verified-slack-dm-can-use-personal-context-with-a-grant.md) decision 4, [ADR 0163](0163-the-mentor-builds-a-context-packet-from-current-source-refs.md) (COMMITMENTS)

**Builds on:** [ADR 0202](0202-admins-see-what-hephaestus-does-and-only-a-conversation-with-the-mentor-is-private.md), [ADR 0132](0132-personal-records-are-written-by-the-persons-act-or-noted-from-their-own-words.md)

## Context

A workspace often has something that people work toward: a first release, a new way to review, a good start for new members.
Hephaestus has no place for it.
Thus, it cannot help before a step, and it does not know the next one when a person asks.

ADR 0168 proposed a program for one course, with about ten tables, matching of projects, handoffs and decisions.
That is more than the need: people must see what is next, and get help at a good time.
The real constraint is trust. A message that nobody asked for costs more than a missed reminder.

## Decision drivers

- A correction of the program reaches everybody at once.
- One person can differ without a second program.
- Publishing is not a permission to contact people.
- Silence is a normal result with a reason.
- Admins do not learn who said no, who is late or who asked for help.

## Considered options

1. **One program without personal changes.** Each exception becomes a second program.
2. **One copy for each person.** A correction does not reach people who already started. Some tools for mentoring programs work like this ([Together](https://help.togetherplatform.com/en-us/articles/15877755-program-maintenance-managing-content)).
3. **One shared program with a few personal changes.** Chosen.

## Decision

### The program

1\. A program is one document: a name, what people work toward, a start and an end, steps, and moments. The app and MCP clients use the same document, the same check and the same preview.

2\. A step has a date, or a number of days. The days count from the latest of three dates: the start of the program, the day the person joined the workspace, and the day an admin added them to the program. Thus, nobody starts with a step that is already late. A moment is a time around a step, or a weekly time.

3\. The document has no field for a person. The people that a program is for, and the person to ask for help, are stored beside it. Thus, a name can go without a change of the text. A published version does not change, with one exception: the erasure of a person takes the words that name or quote this person out of each draft and each version. Only admins see who a program is for. The export of a person's data is the exception: it names each program that names this person, also a draft. Each version says which admin wrote it. The erasure of this admin removes that reference, and the text stays, because it belongs to the workspace.

4\. The keys of steps and moments stay the same in each version. A published step keeps its name under its key, because a person can already be done with it. A new requirement is a new step. Its due date can change.

5\. An admin publishes a program in the app. An MCP client can read, draft, check and preview a program. It cannot publish.

6\. The preview shows the whole program for four invented people. It uses the same function as a real moment. It calls no model and reads no person.

### The person

7\. A person can mark a step as done, leave it out, or move it some days later. “Left out” stands beside the other changes, so a step that the person brings back keeps what they did before. The days are stored as a difference, so they move along with the step. These changes affect only the help of Hephaestus for this person. The later days can pass the end of the program.

8\. Hephaestus writes first about a program only after the person said yes to that program. Before that, the program is visible, and no message waits.

9\. The yes covers the person's own conversation in the app. Slack and email each need their own yes.

10\. A person can also write steps for themself. Only that person reads them.

11\. No admin page shows a person's answers, changes, reasons or messages ([ADR 0202](0202-admins-see-what-hephaestus-does-and-only-a-conversation-with-the-mentor-is-private.md) rule 2).

### When Hephaestus writes first

A message about a program is a contact of its own kind. For it, the rules below replace the table of ADR 0139 decision 3.

12\. One plain function decides, before any model runs, and again directly before the text is shown. It stays silent without a yes, during a pause, and for a step that is done or left out.

13\. In quiet hours, the moment waits until they end, also when that is the morning after the program's last day. Then the function decides again. For messages about a program, this replaces ADR 0139 decision 9, where only the notification waits. A message that was written the evening before can have old facts.

14\. A moment that is more than 12 hours late is missed. It is never sent later, and the conversation gets no entry for it. This replaces ADR 0133 decisions 8 and 9.

15\. At most one message about a program waits unread. This replaces the question after three unanswered messages (ADR 0133 decision 15). It ends nothing and guesses nothing about the person. This changes ADR 0139 decision 16, by which an unanswered message never lowers contact.

16\. A person gets at most one message a day about programs, in all workspaces together. ADR 0139 decision 4 caps only notifications. For programs, the message itself has the limit.

17\. No schedule is stored. Due moments follow from the program and the person's changes. Each due moment is stored once, with its result: spoken, silent with a reason, or missed.

18\. Hephaestus writes the message for the person's situation. The fixed text of ADR 0133 (update of 2026-11-26) does not apply to a program.

19\. A program starts no review.

### MCP permissions

20\. Each MCP tool has exactly one scope, and every check compares that scope. Programs have their own scopes. A permission for practices reaches no program tool, and the other way round.

21\. The approval page lists each scope with its own choice. An existing approval gets no new scope.

## Consequences

- Good: a changed date is right for everybody at once, and no job has to move a schedule.
- Good: an admin can publish without the fear of messages to everybody.
- Bad: a person who never looks at the program gets no help from it.
- Bad: a person who does not open a message gets no later one until they do.
- Bad: an admin cannot see if a program helps. Only the people can tell them.

## Confirmation

- `ProgramValidationTest` fails when an incomplete document, a double key, a moment without its step or another name for a published step passes the check (decision 4).
- `ProgramScheduleTest` fails when days count from an earlier date than the latest of the three (decision 2), when the person's later days do not move along with the step, or when a moved step makes a second moment.
- `SpeakFirstTest` fails when Hephaestus may write without a yes, during a pause, in quiet hours, too late, beside an unread message or twice a day.
- `ProgramPreviewTest` fails when the preview differs from that function.

- `ProgramRoutesIntegrationTest` fails when a name stays after its person left, when a new version changes an old one, or when the words that name an erased person stay in a draft or a version (decision 3). It also fails when a change by an admin adds a message, a task or an unfinished event to the tables where they start, or when an answer to a person names somebody else of the audience.
- For the changes of a person, the same test fails in these cases:
  - The days later do not move along with the date of the step, the person cannot take a change back, or a step that they bring back is not as it was (decision 7).
  - A change is lost when a new version leaves its step out and a later one has the same key again (decision 4).
  - Another member, an admin, the audit log or a query of another account sees a change, or an answer for admins differs after one (decision 11).
- `StoredRefusalDatabaseTest` fails when the database accepts a change of a published version that is more than the removal of words or of the author (decision 3).

Decision 3 is enforced. Of decision 5, the routes let only an admin publish, and no MCP tool for programs exists yet. Decision 7 is enforced for the page of a person. No message uses these changes yet. Of decision 4, three parts are enforced: a version has each key once, a published step keeps its name, and a change waits for its key. Nothing refuses a new version that gives the same step another key. Of decision 11, the changes are enforced. No route holds an answer, a reason or a message about a program yet.

The rest of decision 4, decisions 8 to 10, 17 to 21, the MCP part of decision 5, the rest of decision 11 and the second question of decision 12 are not enforced yet. The pull request that brings each part adds its test.

## Revisit trigger

- Few people say yes, although they read the program.
- People say that a program message came at a bad time.
- Workspaces ask for a third kind of moment.

## Sources

- Klasnja et al., [Efficacy of contextually tailored suggestions for physical activity](https://pmc.ncbi.nlm.nih.gov/articles/PMC6401341). Suggestions had a strong effect at first, and no visible one by day 28. So decisions 15 and 16 keep messages rare.
- Braze, [Quiet hours](https://www.braze.com/docs/user_guide/messaging/messaging_fundamentals/quiet_hours). A held message is sent later without a new check of who should get it. Decision 13 differs on purpose.
- Instructure, [Canvas source code for overrides](https://github.com/instructure/canvas-lms/blob/master/lib/assignment_override_applicator.rb). A personal override holds its own date and wins over the shared one. Decision 7 stores a difference instead.

## Already priced and declined

From [ADR 0168](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0168-a-mentoring-plan-is-an-optional-intent-with-immutable-versions-that-an-admin-publishes-and-assigns-explicitly.md):

- No program store: Hephaestus would not know what is next.
- A program as a review setup or as a practice: a program would get the power to judge.
- A program as a person's goal: a goal is the person's own words.
- A published program that is edited in place: nobody could see what changed.
- A roster sync or invitations from the program: it makes Hephaestus a learning management system.
- A project of one person as a team, and people from provider roles: decision 3 names people directly.
- One choice between a time, an event and a handoff: a program has no handoffs, and each moment stands alone.
- Programs in the practice repository: a second editor before the first one works.

One option that ADR 0168 rejected is now chosen: a new version applies to everybody at once. A program binds no evidence and no decision, so nothing old changes with it.

From [ADR 0169](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0169-an-mcp-client-drafts-a-mentoring-plan-under-its-own-scopes-and-only-the-browser-publishes-it.md):

- Plan tools under the scope for practices: old approvals would reach programs.
- A second MCP endpoint: a second approval and a second way to revoke it.
- A tool that publishes: the admin is not present at that time.
- A link that carries the selected people: names in the browser history. The draft is on the server, so its page needs no such link.
