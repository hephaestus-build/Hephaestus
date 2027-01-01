# ADR 0198: The server has ten modules, and each rule has one owner

**Status:** Superseded by [ADR 0210](0210-the-server-has-twelve-modules-and-each-uses-only-lower-ones.md)
**Date:** 2026-12-25
**Authors:** Hephaestus maintainers
**Accepted by:** a coordinator decision of 2026-12-25.

**Supersedes:** [ADR 0188](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0188-twelve-verticals-as-closed-modules-one-integration-framework.md), [ADR 0192](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0192-instance-is-a-low-module-and-other-owners-implement-its-report-contracts.md)

**Builds on:** [ADR 0193](0193-reviews-judges-the-mentor-speaks-and-delivery-acts.md) (Reviews judges, the Mentor speaks, Delivery acts)

**Relates to:**

- [ADR 0138](0138-domain-modules-own-rows-and-rules-and-agent-modules-host-runs.md) (its rule stays, its map does not)
- [ADR 0075](0075-a-transaction-is-one-use-case-and-talks-to-nothing.md) (transactions)
- [ADR 0084](0084-every-statement-on-workspace-data-binds-its-workspace.md) (workspace isolation)
- [ADR 0134](0134-the-authorization-recheck-runs-at-three-boundaries-with-two-authorization-generations.md) (the check before each paid call)

> 2026-12-28. The tests now list each use by module and type or table. A second class of the same module needs no new line. The list of published types and `PublishedTypesArchTest` are gone.
>
> 2026-12-31. Each module and its package have the same name now. Three modules below have another name today: Delivery is Actions, the Mentor is Mentoring, and Instance is Operations. AI is one package, `ai`. Calibration is the package `reviews.calibration`.

## Context

ADR 0188 put each package below one of twelve owners. The folders are now clear. The borders are not.

- AI Models implements interfaces that Agent Runs declares, and each has one implementation. The two change together.
- Calibration has two operations and no table.
- Operations stores settings that other modules obey. Each of these modules needs an interface to read its own setting.
- The Mentor uses more than 150 types of Reviews, and Reviews counts and selects feedback in its own SQL.
- More than one place answers the same question, for example if work for a person may go on ([#7493](https://github.com/hephaestus-build/Hephaestus/issues/7493)).

A move of packages alone changes little.
By our count, the new borders have only about 6 % fewer uses between modules in the Java code than the old ones.
The gain comes from narrow interfaces, and from the second copies that can then go.

## Decision drivers

- A person gets the same answer to the same question everywhere.
- One change of behavior touches one module.
- What was told to a person can always be found, corrected and erased.
- A lower module knows nothing of a higher one.

## Considered options

1. **Keep twelve modules and only narrow their interfaces.** It costs the least. AI stays divided at a line that every change crosses, and Calibration stays a module without data.
2. **Ten modules, with feedback in the Mentor.** **Chosen.**
3. **A module of its own for feedback, between Reviews and the Mentor.** Reviews and the Mentor get smaller. But a conversation and feedback must agree about what a person was told, and who may read it. In the count this option had the most uses against the direction.
4. **A module for privacy.** It would read or delete the rows of all others. Erasure is a duty of each owner. Accounts only starts it and knows when it is complete.
5. **Fewer, larger modules, for example Reviews with Practices.** Fewer interfaces, but a definition and its application would change in one place without a border between them.

## Decision

The modules, from the lowest to the highest. A module may use each module above it in this table.

| Module | What only this module decides |
| --- | --- |
| Accounts | Who somebody is, what they allow, and when a removal is complete |
| Workspaces | Who belongs to a workspace, in which role, and if the workspace runs, pauses or closes |
| Connections | If Hephaestus may use an account at a provider now, and with which credential |
| Delivery | If and when a message leaves, and if it arrived |
| AI | Which model a run can use and how much a call can cost |
| Work | What an item is, in which version, and who may see it |
| Practices | What a practice says, which version is in use, and where its feedback may go |
| Reviews | What the work shows about the practices, and if a result is true now |
| Mentor | What a person or a team is told, the answers to their questions, and what a mentoring plan says |
| Instance | Which figures, research data and reports about the installation leave it |

The platform holds mechanisms only. It has no endpoint and no product noun, and it depends on no module.

**Borders**

1. Only the owner of a table reads and writes it. This includes functions, triggers and erasure.
   A list that must join the data of two modules can read a database view that the owner publishes.
2. A lower module that needs a decision of a higher one declares an interface. The higher module implements it.
3. A module publishes interfaces, records, enumerations, annotations, exceptions and events. It never publishes an entity, a repository, a controller or a bean.
4. The owner of a run decides when to start it. AI checks permission before each purchase.
   It records dispatch and settles the charge before the workflow uses the answer.
   If dispatch is uncertain, AI keeps the reserved amount and prevents another purchase.
   Delivery checks permission before sending a message and owns the receipt.
5. Reviews locks the people in account order before it locks the review.
   If the recipients changed, it starts the check again.
   Reviews stores each accepted result and the notification for each eligible recipient in one transaction.
   When Reviews withdraws a result, it invalidates dependent text in the same transaction.
6. The Mentor processes each result once per recipient and decides what to say.
   It checks current access and holds a shared lock on each cited result while it stores the text.
   It checks the sources again before delivery.
7. One question of Workspaces decides if work for a person, a team or a workspace may go on. No module keeps a list of its own for it.
8. A setting is stored by the module that obeys it.
9. Each owner of personal data implements one erasure interface of Accounts. A new table without an owner fails the build.
10. One table in the contributor guide gives the order of the locks. A change that needs another order changes this table first.

**Code**

- Each module is one package below `de.tum.cit.aet.hephaestus`. The only other package there is `platform`.
- An adapter for a provider is a folder of the module that uses it. The core of a module names no provider.
- The migration classes that a released changelog names keep their old names in `src/migrations/java`.
- The parts inside a module are free, with two exceptions. In Reviews, only the check of an answer creates a result. In the Mentor, feedback comes only from accepted results or from a recorded reason for silence.

The contributor guide has one picture of the server and one of [each module](https://github.com/hephaestus-build/Hephaestus/blob/cc46786ccce9b1361234a4b018a72e8dcd684a7f/docs/contributor/modules/index.mdx), with its interfaces.
A step that changes a module or an interface changes the picture and the table too.
No test compares these pictures with the code yet. A test for this follows.

The steps that change how questions are answered and how feedback is written update ADR 0131, 0158 and 0160 themselves.

The change goes in steps. A part moves only together with the change that needs it, and package names come last.

## Consequences

- Good: a question about a person, a run or a message has one place in the code. Second copies can go.
- Good: a module can be tested without the modules above it.
- Bad: the Mentor stays large. Feedback and conversation share the rule for the reader, the memory of what was told and the way to send. If the shared part does not become real, the module is too wide.
- Bad: an error in the question to the owner of a run or a message stops reviews and answers together.
- Bad: for some months the code has old and new borders. The list of open places is public and only gets shorter.
- Bad: a slow Mentor makes the mark of a result slow, because both are in one transaction.

## Confirmation

- `ModulithVerificationTest`, `PublishedTypesArchTest` and `RepositoryOwnershipArchTest` check the modules as they are packaged today, which are twelve. They cover dependencies, published types, and the use of entities and repositories.
- `ModuleBordersArchTest` knows the ten modules. It refuses a new use of a class of a higher module. It also reads the SQL in the source. It refuses a new class that writes a table of another module or reads a table of a higher one.
- `ForeignKeyDirectionDatabaseTest` checks the functions, the triggers and the foreign keys of the migrated schema. It also refuses a table without an owner module.
- The files in `borders/` list the uses that remain. `vp run gate:architecture-debt` refuses more uses than the base has, unless the map of the packages changes. The older lists for tables and foreign keys are empty, and their files go with [#7546](https://github.com/hephaestus-build/Hephaestus/issues/7546).
- Rules 4 to 9 get their tests with the steps that build them. They are sub-issues of [#7479](https://github.com/hephaestus-build/Hephaestus/issues/7479).
- Rule 10: [#7549](https://github.com/hephaestus-build/Hephaestus/issues/7549).

## Revisit trigger

- Reconsider the Mentor if a second producer of feedback appears.
- Reconsider it also if feedback and conversation still have two rules for the readers of a text after [#7542](https://github.com/hephaestus-build/Hephaestus/issues/7542).
- Reconsider AI if a module needs a model without a run, or a run without a model.
- Reconsider an owner if two modules must coordinate every write to keep one rule.

## Sources

- [Parnas, On the Criteria To Be Used in Decomposing Systems into Modules](https://dl.acm.org/doi/10.1145/361598.361623): a module hides a decision that can change. The table above therefore lists decisions, not data.
- [Spring Modulith verification](https://docs.spring.io/spring-modulith/reference/verification.html): what the build can check about cycles, published types and permitted dependencies.
- [PostgreSQL, Explicit Locking](https://www.postgresql.org/docs/18/explicit-locking.html): a consistent order of locks is the defense against deadlocks. It is the reason for rules 4 and 10.

## Already priced and declined

- From [ADR 0188](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0188-twelve-verticals-as-closed-modules-one-integration-framework.md): keep the open modules of that time.
  Also declined: one module for all integrations. Credentials, capture and copies would then change under one owner.
  Also declined: feedback in Reviews. Assessment and communication change for different reasons.
- From [ADR 0192](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0192-instance-is-a-low-module-and-other-owners-implement-its-report-contracts.md): Operations stays above the others and reads their rows.
  Also declined: Instance owns the interfaces that Workspaces reads.
  The choice of ADR 0192, Instance as a low module, ends too. After the settings have left it, no lower module needs Instance.
  As the highest module, it asks each owner for its figures.
