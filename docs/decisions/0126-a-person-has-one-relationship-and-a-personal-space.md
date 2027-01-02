# ADR 0126: A person has one relationship and a personal space

**Status:** Accepted
**Date:** 2026-11-24
**Authors:** Felix T.J. Dietrich

**Amended by:** [ADR 0157](0157-the-mentor-core-keeps-what-the-person-saves-and-each-answer-shows-what-it-used.md#update--2026-11-27-a-personal-goal-belongs-to-the-account) for account-owned goals. The [amendment of 2026-12-05](#amendment-of-2026-12-05-the-personal-space-is-retired) (accepted, Felix 12-05 call) retires the personal space and, with the ADR 0157 amendment of 2026-12-06, the leaving window. The [amendment of 2026-12-05](#amendment-of-2026-12-05-a-personal-allowance-and-explicit-sponsorship) (accepted, Felix 12-05 call) sets the personal allowance and explicit sponsorship. [ADR 0180](0180-a-workspace-ends-on-one-date-and-its-archive-stays-readable.md) (accepted, Felix 12-05 call) adds an archived state beside the suspension of decision 7.

**Funding amendment (accepted):** The [funding amendment of 2026-12-05](#amendment-of-2026-12-05-a-personal-allowance-and-explicit-sponsorship) changes decision 5. The size of the allowance and the caps stay open.

**Builds on:** [ADR 0084](0084-every-statement-on-workspace-data-binds-its-workspace.md) (SQL tenancy), [ADR 0187](0187-a-person-signs-in-to-one-account-across-workspaces.md) (one account), ADR 0124 (proposed in #4866)

**Relates to:** [ADR 0129](0129-learning-travels-as-the-persons-own-words-to-authorized-workspaces.md) (what travels into the personal space), [ADR 0134](0134-the-authorization-recheck-runs-at-three-boundaries-with-two-authorization-generations.md) (the person's authorization generation)

## Context

On main, a person has one account and is a member of team workspaces ([ADR 0088](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0088-a-person-signs-in-through-an-instance-login-provider-and-is-one-account.md)).
Every row that holds work data belongs to one workspace, and SQL enforces it ([ADR 0084](0084-every-statement-on-workspace-data-binds-its-workspace.md)).
Nothing belongs to the person across workspaces.

A career outlives a team and an employer.
Goals, lessons and growth need a home that no team owns.
If a team removes the person, that home must stay.
The real constraint is that SQL tenancy stays literal: a second tenancy model would need a second set of isolation tests.

## Decision drivers

- What the person learns stays theirs when they move to another team.
- One tenancy model and one set of isolation tests.
- An employer cannot cut a person off from their learning.
- The operator controls the model spend.

## Considered options

1. **A separate account for each employer or team.** Learning stays behind at every move. The person must start again.
2. **A personal store outside the workspaces.** It needs its own tenancy, its own queries and its own isolation tests. Every module must learn a second kind of owner.
3. **Personal records as rows of the account, with no workspace.** The workspace statement inspector cannot protect them, and a run could read them beside team data without a tenancy check.
4. **One relationship for each account, and a personal space that is a workspace of kind `PERSONAL` (chosen).**

## Decision

Option 4.

1. **One relationship for each person on an instance.** It belongs to the account. It holds the help settings, the change-feed sequence and the person's authorization generation.
2. **Every workspace-owned row has exactly one workspace.** One run reads one workspace. SQL tenancy stays literal.
3. **The personal space is a workspace of kind `PERSONAL`.**
   - It has one member, its owner, and no team connections.
   - Its slug is `me--` and 16 random characters. A team slug cannot take that form.
   - A guard runs before any controller. Staff routes accept only team workspaces.
4. **The personal space exists from the first need.** The first personal record, transfer or grant creates it, in one idempotent transaction. Sign-up creates nothing.
5. **Runs in the personal space are on by default.**
   - Every personal-space run uses the instance's binding for its purpose and one instance payer key. A personal space has no binding of its own.
   - All personal spaces share the instance-funded cap that the instance admin sets. The three gates of [ADR 0083](0083-each-purpose-uses-one-governed-model-and-every-call-is-counted.md) enforce it.
   - An operator can turn them off with one instance switch.
   - Turning runs off never removes storage or access.
6. **Leaving keeps the learning.**
   - When a team removes a person, the person gets a 30-day leaving window with a scoped session.
   - In that window, the person can transfer their own words ([ADR 0129](0129-learning-travels-as-the-persons-own-words-to-authorized-workspaces.md)) and download their data.
   - The team cannot close that window.
   - A person whose identity is removed gets a verified portability address.
7. **Absorption and erasure suspend the space.** They run while the workspace is `SUSPENDED`. Main's filter already hides a space that is not active. No new status exists.
8. **Personal-space records enter Slack one at a time, by the person's act.** No turn takes them to Slack on its own.
   - The Slack detail level **Full** is the person's grant for records of the Slack-connected workspace only. ADR 0123 (proposed in #4862) owns that list.
   - Full never reads a personal-space record.
   - This decision owns the rule. Check-ins and other Slack turns point here.

### What this changes in other ADRs

- [ADR 0084](0084-every-statement-on-workspace-data-binds-its-workspace.md) stays. The personal space is a workspace, so every rule of it applies.
- [ADR 0088](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0088-a-person-signs-in-through-an-instance-login-provider-and-is-one-account.md) stays. The relationship adds account-level rows beside the account. It adds no second account.
- [ADR 0083](0083-each-purpose-uses-one-governed-model-and-every-call-is-counted.md) stays. Its gates at submission, claim and model call read one payer key for all personal spaces.

## Consequences

- Good: one tenancy model covers team and personal data. `DataIsolationArchitectureTest` and the inspector protect both.
- Good: a person who leaves a team keeps their learning.
- Good: no empty personal spaces exist for people who never need one.
- Bad: every admin and staff route needs the team-only guard. A route that forgets it can show a personal space to staff. A test covers each route.
- Bad: personal-space runs cost the operator model calls that no team pays for. The instance switch and the one cap are the only controls in 1.0.
- Bad: the leaving window keeps a scoped session alive for 30 days after the team removed the person.

## Confirmation

Not enforced. The implementing issues add the checks below, and review of each implementing pull request catches a missing one. They are:

- A guard test fails when a staff route answers for a workspace of kind `PERSONAL`.
- A provisioning test fails when two parallel first needs create two personal spaces.
- A slug test fails when a team workspace can take a slug of the form `me--`.
- A leaving test fails when a removed member cannot use the scoped session within 30 days. It also fails when they can after it.
- A switch test fails when turning personal-space runs off removes a record or access.
- A budget test fails when two personal spaces together pass the one instance-funded cap.
- A Slack route test fails when a Slack turn reads a personal-space record without the person's act. The test runs at Full and at Notice.

## Amendment of 2026-12-05: the personal space is retired

**Status of this amendment:** Accepted (Felix, 12-05 call): V1 and C3 decide it. It reverses the rejection of option "personal records as rows of the account" in this ADR's considered options.

[ADR 0132](0132-personal-records-are-written-by-the-persons-act-or-noted-from-their-own-words.md), amendment of 2026-12-05, makes a person's records and mentoring history account-owned.
[ADR 0129](0129-learning-travels-as-the-persons-own-words-to-authorized-workspaces.md), amendment of 2026-12-05, retires the copy into a personal space.
[ADR 0131](0131-a-person-has-one-conversation-in-each-workspace-and-its-answers-stream.md), amendment of 2026-12-05, lets a person ask with no workspace.
Nothing is left that needs a workspace of its own for one person.

- **Decisions 3 and 4.** No personal space is created. The `PERSONAL` workspace kind has no use and goes away in the cutover. Nothing creates one today.
- **The personal view is a surface.** It shows the account's own records and history. It is not a workspace and owns no record.
- **Decision 6.** The leaving window is retired ([ADR 0157](0157-the-mentor-core-keeps-what-the-person-saves-and-each-answer-shows-what-it-used.md), amendment of 2026-12-06). A person who leaves keeps their own records and history, and can download them.
- **Decision 8 stays,** read for the person's own records instead of personal-space records. ADR 0123 decision 5 still decides the **Full** level. Proposed [ADR 0161](0161-a-verified-slack-dm-can-use-personal-context-with-a-grant.md) would replace both if accepted.
- **Decisions 1, 2, 5 and 7 stay.** The relationship belongs to the account. Every workspace-owned row keeps one workspace.

**Confirmation of this amendment** (added by its implementing issues): a provisioning test fails when any act creates a workspace of kind `PERSONAL`.

## Amendment of 2026-12-05: a personal allowance and explicit sponsorship

**Status of this amendment:** Accepted (Felix, 12-05 call). Private use charges the person or an explicit sponsorship. It never charges the workspace only because a turn read its sources.

**Decision 5.** The default for personal runs is a personal allowance for each account, under the instance cap.
Hephaestus shows the person how much of their allowance remains.

A workspace can offer sponsorship for a named purpose.
The person chooses that payer for the purpose when they send the request.
Workspace membership alone grants no sponsorship.
The receipt shows which payer covered the run.

The payer and processing authorization are separate facts ([ADR 0178](0178-ai-processing-is-authorized-for-each-purpose-under-the-tightest-rule.md#decision), R6).
Hephaestus checks each before the call.
If the chosen payer cannot fund the run, Hephaestus stops and gives the reason.
A new attempt with a different payer needs the person's explicit choice and the authorization and binding that R6 requires.

## Revisit trigger

- A person needs connections in the personal space, such as a personal repository. The space then needs person-owned connections.
- Most operators turn personal-space runs off because of cost.

## Sources

- OpenAI, [Memory FAQ, Business version](https://help.openai.com/en/articles/9295112-memory-faq-business-version). Without a merge, "your personal workspace, conversations, and memories will remain separate". This confirms that a personal space apart from the team workspace is what people expect.
