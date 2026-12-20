# ADR 0188: Twelve verticals as closed modules, one integration framework

**Status:** Accepted
**Date:** 2026-12-18 (amended 2026-12-20)
**Authors:** Hephaestus maintainers
**Accepted by:** a coordinator decision of 2026-12-20.

**Amends:** [ADR 0138](0138-domain-modules-own-rows-and-rules-and-agent-modules-host-runs.md) rule 3

**Builds on:** [ADR 0160](0160-a-sealed-review-hands-off-to-the-mentor.md) (the Mentor decides what to say about a sealed review)

## Context

A verified event enters a shared inbox. Its receiver used to import routing keys from two adapters.
The adapters already depend on the inbox. Java inlines these strings, so a bytecode check can miss both reverse dependencies.
A package move alone would keep this cycle. Similar questions occur when two adapters write the same record.

The move of 2026-12-20 ([#7088](https://github.com/hephaestus-build/Hephaestus/pull/7088)) put every package below one of twelve owners.
The debt lists of the architecture tier then held about 1,100 entries.
Four seams held most of the entries in `hidden-types.txt`, `moved-entity-uses.txt` and `moved-repository-uses.txt`:

| Seam | Entries | Most used types |
| --- | --- | --- |
| Work to Connections | 231 | `Connection`, `ConnectionService`, `ConnectionConfig.GitLabConfig` |
| Mentor to Reviews | 167 | `ReviewJob`, `Result`, `Review`, `ResultRepository` |
| Reviews to Practices | 124 | `Practice`, `PracticeVersion`, `PracticeRepository` |
| Work to Accounts | 66 | `IdentityProvider` |

On 2026-12-20, Felix asked for a review of the modules against industry practice. He asked whether feedback can stay in the Mentor for the long term. These facts showed that the twelve owners were not yet right:

- Reviews and the Mentor read each other's tables in SQL. Reviews reads `feedback`, `feedback_basis`, `feedback_decision` and `feedback_copy` (22 entries) and three advice tables of the Mentor (3 entries). The Mentor reads tables of Reviews, mainly `review`, `result` and `result_mark` (35 entries). The module graph does not show this cycle.
- One transaction publishes a feedback package. It writes the feedback rows of the Mentor. It also sets the package digest and the times of preparation on the `review_job` row of Reviews. It sets the time of the public review on the `review` row too. Thus two owners take part in one invariant.
- Each module erases some rows of the other. Reviews deletes `feedback` rows, and the Mentor updates the `problem` and `result_mark` rows of Reviews. This is the revisit trigger of this ADR.
- The Mentor and Delivery share the lifecycle of a copy on the work. `FeedbackCopy` of the Mentor stores the state of the effect: its state, readback, last error, write key and provider references. Delivery stores the meaning of feedback: `delivery.scm.feedback`, `delivery.review` and the contracts `WorkCopyGenerations`, `ThreadResolutionWriter` and `WorkFeedbackThreadChangedEvent`.
- Operations depended on ten of the other eleven modules. Its research export, public usage figures and reports about Hephaestus read the rows of other owners.

## Decision drivers

- An owner must be able to change a stored fact and its acceptance rule together.
- A new reader must work without any ability to publish.
- A replacement must preserve in-flight work, permissions and the identity of an existing copy.
- Each table has one module that writes it. One owner holds each invariant that a transaction keeps.
- A lower module never reads the rows of a higher module.

## Considered options

1. **Keep the present modules.** This avoids migration cost. An open module still lets a caller use a private repository.
2. **Give one module all integrations.** This centralizes credentials. It also brings capture, review admission and recovery of a published copy under the same change authority.
3. **Close modules by responsibility and share adapter contracts.** This requires an explicit owner for each current exception and tests at each handoff.

For the owner of feedback, the amendment of 2026-12-20 compared three options.
All three keep [ADR 0160](0160-a-sealed-review-hands-off-to-the-mentor.md): Reviews assesses the work, and the Mentor decides what to say.

| Option | Who writes the feedback tables | Size | Result |
| --- | --- | --- | --- |
| F1. The Mentor owns feedback, and each cross read goes one way | The Mentor | No package move. One migration moves three columns of `review_job` and one column of `review` to the Mentor. A second migration splits `feedback_copy` for Delivery. Nine classes of Reviews stop reading feedback rows. | One owner for the transaction. Reviews stays the assessor. The responses, follow-ups and commitments stay in the module that holds the relationship. **Chosen.** |
| F2. Move feedback into Reviews | Reviews | About 186 classes (21,000 lines) move. No migration. | One owner for the transaction. Reviews grows to about 85,000 lines, and its use of Delivery grows from two imports to about 250. It then holds both the assessment and the communication of each result, which change for different reasons. |
| F3. A Feedback module between Reviews and the Mentor | Feedback | The same 186 classes move, and the same migration and reads change as in F1. | One owner for the transaction. Since every review goes through the Mentor, all three destinations are the Mentor's voice. A person's response, a follow-up and a commitment then cross a module edge at the Mentor's most active seam. The module would also fix the shape of the present pipeline. It would be a third owner of the lifecycle of a copy, beside the Mentor and Delivery. Rejected. |

## Decision

Choose option 3. Use these target modules. They are listed from the lowest to the highest.

| Module | What it decides | May depend on |
| --- | --- | --- |
| Accounts    | Who signed in, which personal grant is still valid, and the record of who changed which setting | none of them |
| Workspaces  | Membership, team access and adoption | Accounts |
| Instance    | Instance settings, operator statements, feature flags, release information, and the reports about the instance | Accounts, Workspaces |
| Connections | Installation, credential generation and available scope | Accounts, Workspaces |
| Work        | Item identity, captured revision and evidence gaps | Accounts, Workspaces, Connections |
| Practices   | Definition and version of a practice | Accounts, Workspaces, Work |
| Agent Runs  | Which execution attempt is current | Accounts, Workspaces, Work |
| AI Models   | Permission and metering for a model call | Accounts, Workspaces, Agent Runs |
| Delivery    | Whether to attempt an authorized effect and how to reconcile its receipt | Accounts, Workspaces, Connections, Work |
| Reviews     | Admission, findings and trial results | Accounts, Workspaces, Connections, Work, Practices, Delivery, Agent Runs |
| Calibration | Which candidates to compare and how to report the comparison | Accounts, Workspaces, Work, Practices, Reviews, Agent Runs |
| Mentor      | The relationship with each person: conversation, check-ins, contact and guidance. What to say about a sealed review, and all feedback on the work, on the practice page and in the conversation. | Accounts, Workspaces, Connections, Work, Practices, Reviews, Delivery, Agent Runs |

Expose a small API or a named interface from each owner. Keep its writes and invariants together.
Dependencies between closed modules form a directed acyclic graph.
The last column is the target map. Every module may also use the platform, which depends on no module of the table.

Every module above Workspaces may also use Instance. It reads the published interfaces and events of Instance, or it implements a contract that Instance owns.

The Mentor may use Connections because the Slack adapter is part of the Mentor.
A Slack message is a turn of a conversation, and its adapter needs the workspace's Slack credential and the inbox for provider events.
Review event consumers for the same ownership rules. An event must not hide a second writer.

A lower module can need a fact that a higher module decides.
Then the lower module owns a port for that fact, and the higher module implements it.
The lower module never reads the rows of the higher module.

The owner defines the contract for each role. An adapter translates native facts.
Connections registers the adapters and checks their contracts.
Check the actual grant, scope and destination again at use. An advertised operation grants no permission.
A tool can supply selected evidence without a connection or a writer.
The Mentor holds its rows, its rules and the code that hosts its runs. This replaces the split of ADR 0138 rule 3.
Two parts of that rule still hold. Outside `mentor.slack`, the Mentor names no provider adapter, and only the modules that `MentoringModules` lists may depend on it.
AI Models and Reviews are closed. Neither depends on the Mentor or on the other.
Keep one database and the migration history. Move one operation with its callers, failure tests and guard.

### Feedback in the Mentor

Feedback is the record of what Hephaestus said about a result, and where it said it.
It goes to three destinations: the reviewed work, the practice page and the conversation.
Every review goes through the Mentor ([ADR 0160](0160-a-sealed-review-hands-off-to-the-mentor.md)), so all three destinations speak with the Mentor's voice.
The response of a person, a follow-up and a commitment are part of the relationship. Thus the Mentor owns feedback.

The Mentor owns these tables: `feedback`, `feedback_basis`, `feedback_decision`, `feedback_copy`, `feedback_response`, `feedback_copied_identity`, `feedback_thread_resolution` and `card_command`.
The Mentor writes each of these tables. No other module writes them, and this includes erasure.
Reviews keeps each attempt of a review and the claim of its composition run.

Each cross read goes one way, from the Mentor down to Reviews:

- The publication of a package is one transaction of the Mentor. It writes the feedback rows and the composition record of the job.
  The composition record holds the package digest and the time when each destination was prepared.
  These three columns of `review_job` and the time of the public review (`review.public_review_at`) move to a table of the Mentor.
  Reviews then has no write in this transaction.
- The Mentor reads Reviews only through a published query interface of Reviews.
  It reads the admitted results under the lock of the job, in the same transaction as the publication.
- Reviews no longer reads feedback rows.
  Person data of feedback goes through the privacy contracts of Accounts, which the Mentor implements.
  In the same way, Reviews erases its own `problem` and `result_mark` rows. The Mentor no longer updates them.
  A view that shows a review with its feedback moves up into the Mentor.
  A decision of Reviews can need a fact about feedback. Then Reviews owns a port for it, and the Mentor implements the port.

The Mentor gets nested modules of Spring Modulith as its internal boundaries: `feedback`, `conversation`, `relationship` and `transports`.
Each nested module exposes named interfaces to the others, as a top-level module does. Each nested module declares its own allowed dependencies.
Another top-level module cannot use a type inside a nested module. Thus the published interfaces of the Mentor stay in its base package.

The checks of tables, entities and repositories cover nested modules too. Today they know only top-level modules.
The nesting change places every other package of the Mentor in one of them or in the Mentor's shared base.
The `feedback` nested module also holds the composition code. A feedback package cites raw observations, so this nested module holds the grant for the data that `RawObservationAccess` marks.
The `conversation` nested module still reads that data only through the assessment port of Reviews.

### Reviews judges, the Mentor speaks, Delivery acts

One rule divides the path from a result to a copy on the work:

1. Reviews judges. It decides what the work shows.
2. The Mentor speaks. It owns the message of each copy: its body, anchor (path and lines), kind, position and provenance. It also decides whether to send the copy.
3. Delivery acts. It owns a neutral placement record for each copy. The record holds what Delivery placed where, and for which owner key. It also holds the state, receipt, readback, drift, retries and provider identity of the posted copy. The generation of each placement lane (`work_copy_generation`) moves to Delivery.

The decision to withhold a copy and its reason stay with the Mentor. The states and stop reasons of the effect go to Delivery.
The change decides whether the placement record extends `agent_action`, which already holds the delivery key and the readback.

Delivery names no feedback concept. A receipt goes up through a contract that Delivery owns and the Mentor implements.
The copy of the Mentor refers to its placement by the delivery key of [ADR 0151](0151-each-external-write-has-one-delivery-key-and-is-read-back-never-retried-blindly.md).
The columns of the effect move from `feedback_copy` to the placement record of Delivery in one migration.
This change needs published interfaces and that migration. It needs no move window.

### Instance

Operations becomes Instance. Instance depends on Accounts and Workspaces only.

Workspaces reads two instance facts: the public activity policy and the operator statement.
Workspaces keeps the two ports for these facts (`workspaces.instance`), and Instance implements them.
If Instance owned these ports, Workspaces and Instance would depend on each other.
`PublicUsageLink` and `WebAppRelease` move into Instance, because only the root package and Instance use them.

A report about the instance can count the rows of other owners. It does this through a contract that Instance owns:

- **Research export.** `ResearchDatasetSource` becomes an interface. Reviews, the Mentor, Practices and Work each implement their part.
- **Public usage figures.** One counting contract of Instance. Each owner implements its counts and returns only aggregates.
- **Reports about Hephaestus.** Instance owns the report and the decision to file it. AI Models implements the drafting contract. Delivery implements the filing contract with its SCM adapters. The product-report types in AI Models and in `work.scm.spi` go away.

Support shares move to the Mentor, which owns the conversation that a share copies.

Silent mode is an instance setting. Its query moves from `connections.egress` to a published interface of Instance, which Connections and the Mentor read.
The report types in Delivery (`ProductFeedbackNotificationQuery` and the `ProductFeedback*Event` types) become a published interface and events of Instance, which Delivery reads.

The recorders and metrics of browser faults and web vitals move to `platform.telemetry`. Their endpoints stay in Instance.
The generic part of the evaluation harness moves to `platform.evaluation`.
The grammar of an image reference (`ImageReference`) moves to the platform. Agent Runs and the release checks both use it.

### Published interfaces

A named interface of a module holds records, interfaces, enumerations and exceptions.
It never holds an entity, a repository or a persistence projection.
A caller in another module reads facts as records through a query interface, and changes them through a command interface of the owner.

The four seams above go first: Connections for Work, Reviews for the Mentor, Practices for Reviews, and Accounts for Work.
Each seam changes in ordinary pull requests. Each pull request removes its entries from the debt lists.

### Platform

The platform holds mechanisms only.
It has no HTTP endpoint, and no type name in it is a product noun.
It maps a table only for a mechanism that its test lists, such as the event publication log and the sealed system secret.
It depends on no module.
`platform.tenancy` may name the workspace, because it enforces workspace isolation ([ADR 0084](0084-every-statement-on-workspace-data-binds-its-workspace.md)). Its dependency rule stays.

### The module view

The architecture tier writes the layered module view from the verified module model.
It writes the view into the contributor docs, as the database command writes `docs/contributor/erd/`.
A test fails when the committed view differs from the model.
The system design shows this view. No hand-drawn copy of the module graph stays.

### The packages

Each module is one package below `de.tum.cit.aet.hephaestus`. The only other package there is `platform`, the technical base.
The root package holds the application class and the classes that wire the modules together.
An adapter is a folder of the module that uses it, such as `work.scm.github` and `delivery.scm.github`.
Thus `core`, `config`, `observability` and `integration` are no longer modules.

Eight classes are the one permanent exception. Released changelogs name these migration classes, so they keep their names in `core` and `integration`.
They are in their own source folder, `src/migrations/java`. A new migration class belongs to the module that owns the rows.

Instance moves in one mechanical move.
The nested modules of the Mentor can enter the same window.
Changes that keep the behavior come first: the composition record, the reports of Instance and the reads of Reviews.

## Consequences

The architecture tier can reject a dependency on an internal type after compilation.
A move can require a new port and a test of the transaction across it.
The debt lists record callers that still use private types.

The move of three columns from `review_job` and one column from `review` needs a migration and its rollback test.
The split of `feedback_copy` for Delivery needs a second migration and its rollback test.
A view that combined a review and its feedback moves up to the Mentor, so its route can change owner.
Instance keeps two of its ten dependencies. In exchange, Reviews, the Mentor, Practices, Work, AI Models and Delivery implement contracts of Instance.

## Confirmation

`ModulithVerificationTest` verifies declared modules. `ProviderCouplingArchTest` counts provider names and item kinds.
`RepositoryOwnershipArchTest` and `TableOwnershipArchTest` check persistence boundaries.
`ScmMemberBoundaryArchTest` freezes caller and member type pairs across the source control boundary.
`vp run gate:architecture-debt` compares the debt lists against the branch base.
The [context map](../contributor/system-design.mdx) describes the current modules.
`IntegrationStructuralRulesTest` fails for a class outside the modules and the platform, and for a new class in the root package.
All twelve modules are closed. The gate checks the remaining exceptions against these lists.

| List | Content |
| --- | --- |
| `open-modules.txt` | Empty. No module may open. `ModulithVerificationTest` checks every module's declared dependencies on the Mentor. |
| `hidden-types.txt` | Each use of a type that its closed module does not expose. This list now covers all twelve verticals and can only shrink. |
| `moved-repository-uses.txt`, `moved-entity-uses.txt`, `moved-table-reads.txt` | Each use of another module's rows that the move exposed |
| `moved-jpql-reads.txt` | Each entity that a JPQL query of another module names |
| `moved-cycle-modules.txt` | Each closed module that shares a cycle with an open one. A module can enter only from `open-modules.txt`, in the change that closes it. |
| `moved-spi-implementations.txt` | Each class that implements another module's SPI outside an adapter package |
| `moved-meter-names.txt` | Each class that names a meter of another module |
| `moved-mentor-packages.txt` | Each package and class that the moves brought into the Mentor |

The rules for the Mentor's own code, such as its telemetry and its clock, do not cover the entries of `moved-mentor-packages.txt`.
`split-foreign-keys.txt` holds each foreign key against a module edge that a move exposed. No such key touches the Mentor.
It also holds each key between two modules that declare each other, such as Connections and Workspaces, until the cycle closes.
A new key in this list needs its own reason. The list has fewer than 10 entries, so the gate refuses new keys.
Review each remaining event subscription and shared writer before removing its entry.

The amendment of 2026-12-20 adds these checks:

- A test fails when a class outside its owner writes one of the owner's tables, also in native SQL.
- A test fails when a named interface holds an entity, a repository or a persistence projection.
- A platform test fails for a dependency on a module, an HTTP endpoint or a table outside its list. It also fails for an empty scan and for a product term in a type name. The product terms come from the practice feedback language.
- A test fails when the committed module view differs from the model.
- A test fails when a type of Delivery names a feedback term of the [practice feedback language](../contributor/practice-feedback-language.mdx). Its debt list starts with the present names.
- The table-writer test starts with a debt list of the present cross writes, such as the erasure of Reviews in `feedback`.

The design is complete when these lists are empty: `moved-table-reads.txt`, `moved-jpql-reads.txt`, `moved-entity-uses.txt` and `moved-repository-uses.txt`.
No module may then depend on all the others.

### Bytecode fixtures

We compiled pairs of small records with Java 25. We changed one nested type while the caller stayed the same.
We froze the first dependency with ArchUnit 1.5.1 and checked the second against it.

| Change | Result |
| --- | --- |
| Replace `Issue.UnstoredNotes` with `Issue.StateReason` in a record | Rejected |
| Make the same change in `Issue.@Nullable StateReason` | Rejected |
| Change a class literal in a declaration annotation with class retention | Rejected |
| Change a class literal in an annotation with source retention | Undetected |
| Read an inlined integer constant from the other nested type | Undetected |
| Change the class literal in `Issue.@Tag(Issue.StateReason.class) State` | Undetected |

The last fixture used a type annotation with class retention. The class file retained the annotation.
ArchUnit imported the declared type only. The first two undetected changes leave no reference to the member type in the caller.
We accept these limits. A separate source parser would have to resolve Java names and types a second time.
The module lists have the same limits. They also miss a use by a class in the root package, because that class belongs to no module.

## Revisit trigger

Reconsider an owner if a new reader needs changes to publication code, or if two owners must coordinate every write to enforce one invariant.
Reconsider a separate Feedback module if a second producer of feedback appears beside the Mentor. Also reconsider it if Reviews needs more than two ports for facts about feedback.

## Sources

- [Parnas, On the Criteria To Be Used in Decomposing Systems into Modules](https://experts.mcmaster.ca/scholarly-works/2169027) motivates keeping changeable storage decisions behind the responsible module.
- [Spring Modulith verification](https://docs.spring.io/spring-modulith/reference/verification.html) defines the checks for cycles, exposed interfaces and permitted dependencies.
- [Backstage extension points](https://backstage.io/docs/backend-system/architecture/extension-points/) show how the module being extended publishes a contract. Hephaestus can do this with ordinary Spring beans.
