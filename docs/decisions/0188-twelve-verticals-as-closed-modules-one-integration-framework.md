# ADR 0188: Twelve verticals as closed modules, one integration framework

**Status:** Proposed
**Date:** 2026-12-18 (amended 2026-12-20)
**Authors:** Hephaestus maintainers

**Amends:** [ADR 0138](0138-domain-modules-own-rows-and-rules-and-agent-modules-host-runs.md) rule 3

## Context

A verified event enters a shared inbox. Its receiver used to import routing keys from two adapters.
The adapters already depend on the inbox. Java inlines these strings, so a bytecode check can miss both reverse dependencies.
A package move alone would keep this cycle. Similar questions occur when two adapters write the same record.

## Decision drivers

- An owner must be able to change a stored fact and its acceptance rule together.
- A new reader must work without any ability to publish.
- A replacement must preserve in-flight work, permissions and the identity of an existing copy.

## Considered options

1. **Keep the present modules.** This avoids migration cost. An open module still lets a caller use a private repository.
2. **Give one module all integrations.** This centralizes credentials. It also brings capture, review admission and recovery of a published copy under the same change authority.
3. **Close modules by responsibility and share adapter contracts.** This requires an explicit owner for each current exception and tests at each handoff.

## Decision

Choose option 3. Use these target modules.

| Module | What it decides | May depend on |
| --- | --- | --- |
| Accounts    | Who signed in, which personal grant is still valid, and the record of who changed which setting | none of them |
| Workspaces  | Membership, team access and adoption | Accounts |
| Connections | Installation, credential generation and available scope | Accounts, Workspaces |
| Work        | Item identity, captured revision and evidence gaps | Accounts, Workspaces, Connections |
| Practices   | Definition and version of a practice | Accounts, Workspaces, Work |
| Reviews     | Admission, findings and trial results | Accounts, Workspaces, Connections, Work, Practices, Agent Runs |
| Mentor      | Guidance for the intended readers | Accounts, Workspaces, Connections, Work, Reviews, Delivery, Agent Runs |
| Calibration | Which candidates to compare and how to report the comparison | Accounts, Workspaces, Work, Practices, Reviews, Agent Runs |
| Delivery    | Whether to attempt an authorized effect and how to reconcile its receipt | Accounts, Workspaces, Connections, Work |
| Agent Runs  | Which execution attempt is current | Accounts, Workspaces, Work |
| AI Models   | Permission and metering for a model call | Accounts, Workspaces, Agent Runs |
| Operations  | Instance controls and their audit records | every other module |

Expose a small API or a named interface from each owner. Keep its writes and invariants together.
Dependencies between closed modules form a directed acyclic graph.
The last column is the target map. Every module may also use the platform, which depends on no module of the table.
The Mentor may use Connections because the Slack adapter is part of the Mentor.
A Slack message is a turn of a conversation, and its adapter needs the workspace's Slack credential and the inbox for provider events.
Review event consumers for the same ownership rules. An event must not hide a second writer.

The owner defines the contract for each role. An adapter translates native facts.
Connections registers the adapters and checks their contracts.
Check the actual grant, scope and destination again at use. An advertised operation grants no permission.
A tool can supply selected evidence without a connection or a writer.
The Mentor holds its rows, its rules and the code that hosts its runs. This replaces the split of ADR 0138 rule 3.
Two parts of that rule still hold. Outside `mentor.slack`, the Mentor names no provider adapter, and only the modules that `MentoringModules` lists may depend on it.
AI Models and Reviews are closed. Neither depends on the Mentor or on the other.
Keep one database and the migration history. Move one operation with its callers, failure tests and guard.

### The packages

Each module is one package below `de.tum.cit.aet.hephaestus`. The only other package there is `platform`, the technical base.
The root package holds the application class and the classes that wire the modules together.
An adapter is a folder of the module that uses it, such as `work.scm.github` and `delivery.scm.github`.
Thus `core`, `config`, `observability` and `integration` are no longer modules.

Eight classes are the one permanent exception. Released changelogs name these migration classes, so they keep their names in `core` and `integration`.
They are in their own source folder, `src/migrations/java`. A new migration class belongs to the module that owns the rows.

## Consequences

The architecture tier can reject a dependency on an internal type after compilation.
A move can require a new port and a test of the transaction across it.
The debt lists record callers that still use private types.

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
| `moved-spi-implementations.txt` | Empty. `AdvancedArchitectureTest` requires adapters for implementations of another module's SPI. |
| `moved-meter-names.txt` | Each class that names a meter of another module |
| `moved-mentor-packages.txt` | Each package and class that the moves brought into the Mentor |

The rules for the Mentor's own code, such as its telemetry and its clock, do not cover the entries of `moved-mentor-packages.txt`.
`split-foreign-keys.txt` holds each foreign key against a module edge that a move exposed. No such key touches the Mentor.
It also holds each key between two modules that declare each other, such as Connections and Workspaces, until the cycle closes.
A new key in this list needs its own reason. The list has fewer than 10 entries, so the gate refuses new keys.
Review each remaining event subscription and shared writer before removing its entry.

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

## Sources

- [Parnas, On the Criteria To Be Used in Decomposing Systems into Modules](https://experts.mcmaster.ca/scholarly-works/2169027) motivates keeping changeable storage decisions behind the responsible module.
- [Spring Modulith verification](https://docs.spring.io/spring-modulith/reference/verification.html) defines the checks for cycles, exposed interfaces and permitted dependencies.
- [Backstage extension points](https://backstage.io/docs/backend-system/architecture/extension-points/) show how the module being extended publishes a contract. Hephaestus can do this with ordinary Spring beans.
