# ADR 0193: Reviews judges, the Mentor speaks, and Delivery acts

**Status:** Accepted
**Date:** 2026-12-20
**Authors:** Hephaestus maintainers
**Accepted by:** a coordinator decision of 2026-12-20.

**Builds on:** [ADR 0188](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0188-twelve-verticals-as-closed-modules-one-integration-framework.md) (the Mentor owns feedback), [ADR 0151](0151-each-external-write-has-one-delivery-key-and-is-read-back-never-retried-blindly.md) (the delivery key)

## Context

The Mentor and Delivery share the lifecycle of a copy on the work. `FeedbackCopy` of the Mentor stores the state of the effect: its state, readback, last error, write key and provider references. Delivery stores the meaning of feedback: `delivery.scm.feedback`, `delivery.review` and the contracts `WorkCopyGenerations`, `ThreadResolutionWriter` and `WorkFeedbackThreadChangedEvent`.
In the module map of [ADR 0188](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0188-twelve-verticals-as-closed-modules-one-integration-framework.md), Delivery is below the Mentor.

## Decision drivers

- Each table has one module that writes it. One owner holds each invariant that a transaction keeps.
- A lower module never reads the rows of a higher module.

## Considered options

1. **Keep the shared lifecycle.** The Mentor stores the state of the effect, and Delivery stores the meaning of feedback. Each module changes when the other changes.
2. **Divide the copy by role.** The Mentor keeps the message, and Delivery keeps a neutral placement record. One migration moves the columns of the effect. **Chosen.**

## Decision

One rule divides the path from a result to a copy on the work:

1. Reviews judges. It decides what the work shows.
2. The Mentor speaks. It owns the message of each copy: its body, anchor (path and lines), kind, position and provenance. It also decides whether to send the copy.
3. Delivery acts. It owns a neutral placement record for each copy. The record holds what Delivery placed where, and for which owner key. It also holds the state, receipt, readback, drift, retries and provider identity of the posted copy. The generation of each placement lane (`work_copy_generation`) moves to Delivery.

The decision to withhold a copy and its reason stay with the Mentor. The states and stop reasons of the effect go to Delivery.
Delivery stores each placement in `comment_placement` because one leased send can write several comments and each receipt must outlive the lease.

Delivery names no feedback concept. A receipt goes up through a contract that Delivery owns and the Mentor implements.
The copy of the Mentor and its placement share the copy ID and workspace. The write keeps the delivery key of [ADR 0151](0151-each-external-write-has-one-delivery-key-and-is-read-back-never-retried-blindly.md).
The columns of the effect move from `feedback_copy` to the placement record of Delivery in one migration.
This change needs published interfaces and that migration. It needs no move window.

## Amendment of 2026-12-23: Work announces a changed review thread

Work owns the review threads, so it now answers whether a thread is resolved.
Work also announces a resolved or reopened thread directly to the Mentor.
`ReviewThreadChangedEvent` in `work.spi` replaces `WorkFeedbackThreadChangedEvent` of Delivery.

## Amendment of 2026-12-25: a message carries its place

The Mentor now asks `Evidence`, a contract of Work, for the place of a message in the version that the finding holds.
A place has the address of the work at its provider, and the base and head commits. The path, the side and the lines already travel with each note.
The Mentor gives the place to Delivery in `FeedbackTarget`.
Before a package, a change to a copy or a change to a thread, the Mentor asks again, because a repository can get a new path between the order and the write.
If Work has no place, Delivery writes nothing.
Delivery still finds the third commit of a GitLab line comment itself, because only GitLab gives that commit.

## Consequences

The split of `feedback_copy` for Delivery needs its own migration after the module move, and a rollback test for it.

## Confirmation

Not enforced.
Review catches a type of Delivery that names a feedback term of the [practice feedback language](../contributor/practice-feedback-language.mdx).
The migration that moves the columns of the effect to the placement record of Delivery adds a test that fails on such a name. Its debt list starts with the present names.

## Revisit trigger

Reconsider this decision if Delivery needs a feedback term to place or reconcile a copy.

## Sources

- [Parnas, decomposing systems into modules](https://experts.mcmaster.ca/scholarly-works/2169027): one module hides each storage decision that can change.
