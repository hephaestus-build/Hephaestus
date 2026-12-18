# ADR 0188: Twelve verticals as closed modules, one integration framework

**Status:** Proposed
**Date:** 2026-12-18
**Authors:** Hephaestus maintainers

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

| Module      | What it decides                                                          |
| ----------- | ------------------------------------------------------------------------ |
| Accounts    | Who signed in and which personal grant is still valid                    |
| Workspaces  | Membership, team access and adoption                                     |
| Connections | Installation, credential generation and available scope                  |
| Work        | Item identity, captured revision and evidence gaps                       |
| Practices   | Definition and version of a practice                                     |
| Reviews     | Admission, findings and trial results                                    |
| Mentor      | Guidance for the intended readers                                        |
| Calibration | Which candidates to compare and how to report the comparison             |
| Delivery    | Whether to attempt an authorized effect and how to reconcile its receipt |
| Agent Runs  | Which execution attempt is current                                       |
| AI Models   | Permission and metering for a model call                                 |
| Operations  | Instance controls and their audit records                                |

Expose a small API or a named interface from each owner. Keep its writes and invariants together.
Dependencies between closed modules form a directed acyclic graph.
Review event consumers for the same ownership rules. An event must not hide a second writer.

The owner defines the contract for each role. An adapter translates native facts.
The shared framework registers roles and checks their contracts.
Check the actual grant, scope and destination again at use. An advertised operation grants no permission.
A tool can supply selected evidence without a connection or a writer.
Keep one database and the migration history. Move one operation with its callers, failure tests and guard.

## Consequences

The architecture tier can reject a dependency on an internal type after compilation.
A move can require a new port and a test of the transaction across it.
Each open module needs explicit limits until its callers use only its contracts.

## Confirmation

`ModulithVerificationTest` verifies declared modules. `ProviderCouplingArchTest` counts provider names and item kinds.
`RepositoryOwnershipArchTest` and `TableOwnershipArchTest` check persistence boundaries.
`ScmMemberBoundaryArchTest` freezes caller and member type pairs across the open SCM boundary.
`vp run gate:architecture-debt` compares the debt lists against the branch base.
The [context map](../contributor/system-design.mdx) describes the current modules.
Full closure is not enforced yet. Review each remaining open module, event subscription and shared writer before closure.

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

## Revisit trigger

Reconsider an owner if a new reader needs changes to publication code, or if two owners must coordinate every write to enforce one invariant.

## Sources

- [Parnas, On the Criteria To Be Used in Decomposing Systems into Modules](https://experts.mcmaster.ca/scholarly-works/2169027) motivates keeping changeable storage decisions behind the responsible module.
- [Spring Modulith verification](https://docs.spring.io/spring-modulith/reference/verification.html) defines the checks for cycles, exposed interfaces and permitted dependencies.
- [Backstage extension points](https://backstage.io/docs/backend-system/architecture/extension-points/) show how the module being extended publishes a contract. Hephaestus can do this with ordinary Spring beans.
