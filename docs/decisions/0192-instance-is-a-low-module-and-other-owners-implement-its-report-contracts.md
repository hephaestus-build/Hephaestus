# ADR 0192: Instance is a low module, and other owners implement its report contracts

**Status:** Superseded by [ADR 0198](0198-the-server-has-ten-modules-and-each-rule-has-one-owner.md)
**Date:** 2026-12-20
**Authors:** Hephaestus maintainers
**Accepted by:** a coordinator decision of 2026-12-20.

**Builds on:** [ADR 0188](0188-twelve-verticals-as-closed-modules-one-integration-framework.md) (the module map)

## Context

Operations depended on ten of the other eleven modules. Its research export, public usage figures and reports about Hephaestus read the rows of other owners.
In the module map of [ADR 0188](0188-twelve-verticals-as-closed-modules-one-integration-framework.md), a lower module never reads the rows of a higher module.
A lower module that needs a fact of a higher module owns a port for it, and the higher module implements it.

## Decision drivers

- Each table has one module that writes it.
- A lower module never reads the rows of a higher module.

## Considered options

1. **Keep Operations above the other modules.** Operations depends on ten modules, so a change to the rows of any of them can break its reports.
2. **Instance owns the ports that Workspaces reads.** Workspaces and Instance would then depend on each other.
3. **Instance is a low module, and the other owners implement its report contracts.** Instance keeps two of its ten dependencies. Six owners implement its contracts. **Chosen.**

## Decision

Operations becomes Instance. Instance depends on Accounts and Workspaces only.

Workspaces reads two instance facts: the public activity policy and the operator statement.
Workspaces keeps the two ports for these facts (`workspaces.instance`), and Instance implements them.
If Instance owned these ports, Workspaces and Instance would depend on each other.
`PublicUsageLink` and `WebAppRelease` move into Instance, because only the root package and Instance use them.

A report about the instance can count the rows of other owners. It does this through a contract that Instance owns:

- **Research export.** `ResearchDatasetSource` becomes an interface. Reviews, the Mentor, Practices and Work each implement their part.
- **Public usage figures.** One counting contract of Instance. Each owner implements its counts and returns only aggregates.
- **Reports about Hephaestus.** Instance owns the report and the decision to file it. AI Models implements the drafting contract. Delivery implements the filing contract with its SCM adapters. The product-report types in AI Models and in `work.scm.spi` go away.

Support shares move to the Mentor because it owns the conversation turn that each share references. A share stores no message text ([ADR 0164](0164-staff-see-no-private-content-and-support-starts-with-the-person.md), decision 6).

Silent mode is an instance setting. Its query moves from `connections.egress` to a published interface of Instance, which Connections and the Mentor read.
The report types in Delivery (`ProductFeedbackNotificationQuery` and the `ProductFeedback*Event` types) become a published interface and events of Instance, which Delivery reads.

The recorders and metrics of browser faults and web vitals move to `platform.telemetry`. Their endpoints stay in Instance.
The generic part of the evaluation harness moves to `platform.evaluation`.
The grammar of an image reference (`ImageReference`) moves to the platform. Agent Runs and the release checks both use it.

## Consequences

Instance keeps two of its ten dependencies. In exchange, Reviews, the Mentor, Practices, Work, AI Models and Delivery implement contracts of Instance.

## Confirmation

`ModulithVerificationTest` verifies the declared dependencies of Instance against the module map of [ADR 0188](0188-twelve-verticals-as-closed-modules-one-integration-framework.md).
The platform test of ADR 0188 covers `platform.telemetry` and `platform.evaluation`.

## Revisit trigger

Reconsider this decision if Instance needs a dependency beyond Accounts and Workspaces.

## Sources

- [Spring Modulith verification](https://docs.spring.io/spring-modulith/reference/verification.html) defines the checks for cycles, exposed interfaces and permitted dependencies.

## Update — 2026-12-23: silent mode lies in the platform

The coordinator decided this update.

- **The query for silent mode lies in `platform.egress`,** not in an interface of Instance.
  Delivery reads silent mode before each send, and Instance still uses Delivery to file a report and to send its notification.
  An interface of Instance would close that circle.
- The questions about the public address of the instance lie beside it. Connections asks them before it changes a provider.
- Instance still owns these settings and answers the interfaces.
