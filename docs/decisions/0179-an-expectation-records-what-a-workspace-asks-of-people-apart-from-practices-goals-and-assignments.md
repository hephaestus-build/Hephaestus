# ADR 0179: An Expectation records what a workspace asks of people, apart from practices, goals and assignments

**Status:** Proposed
**Date:** 2026-12-06
**Authors:** Felix T.J. Dietrich

**Not built yet.** The accepted part requires a person to put an Expectation in force. The record type remains a proposal.
**Requirements decided:** Felix, 12-05 call (W2).
**Amended by:** the [amendment of 2026-12-07](#amendment-of-2026-12-07-the-smallest-expectation) (accepted, Felix 2026-12-07, voice): the smallest model, set by a person, with no grouping and no silent conversion.
**Amends (proposed):** [ADR 0162](0162-a-team-owns-its-growth-record-in-its-workspace.md) decision 2. It references [ADR 0196](0196-a-mentoring-plan-is-shared-and-hephaestus-writes-first-only-after-the-persons-yes.md).

## Context

A course states learning outcomes. A team agrees on how it works. A role carries expectations. Today Hephaestus has no record for any of them.
ADR 0162 decision 2 says that workspace admins "select the practices that express project expectations". A Mentoring Plan keeps one-off expectations as its milestones (ADR 0196).

A practice is a way of working, and a goal belongs to the person. Neither can hold a requirement that a workspace states. If a requirement is forced into a practice, it becomes a review criterion. If it is forced into a goal, the person's own aim is lost.

## Decision drivers

- One small concept across courses and teams. No separate engine for each setting, and no general policy engine.
- A team habit is not a team expectation. Only a person sets one.
- A requirement is never a score, a standing or a review criterion by itself.
- Some expectations cannot be observed by a machine. They still need a home.
- Reuse before duplication (ADR 0162, ADR 0196).

## Considered options

1. **Practices and goals only.** No new record. A requirement then becomes a review criterion or gets lost.
2. **A decorative label on a practice.** An expectation with no observable practice disappears, and the label says nothing about who set it.
3. **A general policy engine** with kinds, confirmation flows and contest rules for each setting. It is more than any real case needs.
4. **Extend the plan of ADR 0196 and ADR 0162's practice selection.** A plan fits a course but not a standing team. A practice selection holds practices, not the wording of an agreement.
5. **One small Expectation record, shown in the existing views (chosen).**

## Decision

1. **An Expectation is an explicit statement of what a team or course asks of people.** It records:
   - its wording
   - who set it. The setter can be outside the workspace, such as the owner of a syllabus or a client's brief.
   - where it applies: the workspace, a project, or a kind of work
   - why it exists: a short reason, or a link to the authoritative source
   - its version and its status: draft, in force or retired.
2. **Reuse the authoritative source.** A requirement can already exist elsewhere, such as in a syllabus, a brief or a contributing guide.
   The Expectation then links it and quotes only the passage that it needs. Nobody enters it a second time.
3. **A habit is not an expectation.** Hephaestus never derives an Expectation from observed behaviour.
   - Hephaestus can propose wording for a draft that a person started. It never establishes team policy by itself.
   - People with team access set, find and revise Expectations. Each Expectation names who set it.
4. **People find and revise it in the existing views.** Expectations appear in the project view and on the practice pages that they relate to. No separate area exists.
   - A meaningful change makes a new version: a change to what is asked, of whom, or its source. The people it applies to see the change.
   - A plain rewrite that keeps the meaning edits the same version, and the history records it.
   - Retire is the reverse of putting it in force.
5. **A mention says why.** Feedback or an answer that mentions an Expectation shows who set it, where it applies and why it is mentioned.
6. **An Expectation is never a review criterion by itself.** A Practice Review uses enabled practices only.
   - A link to a practice means "helps meet", never "proves met".
   - Whether an Expectation is met is a person's decision. Hephaestus never stores it, and it never scores a person against one.
7. **A display rule applies.** A view can show how common a behaviour is next to an Expectation. It must then also show the stated standard.
8. **A goal stays the person's.** A required Expectation is never shown as a self-chosen goal. A standard that a person sets for themselves is a goal.

**What this changes in other ADRs:** a practice that ADR 0162 decision 2 selects stays a selected practice. It becomes linked to an Expectation only when a person sets that Expectation and links it. A one-off expectation stays a milestone of a plan (ADR 0196).

The [amendment of 2026-12-07](#amendment-of-2026-12-07-the-smallest-expectation) decides grouping and the migration of existing practice selections. No hierarchy and no overrides exist until a real case needs inheritance.

## Amendment of 2026-12-07: the smallest Expectation

**Status of this amendment:** Accepted (Felix, 2026-12-07, voice). The rest of this ADR stays proposed.

- **The smallest model.** An Expectation has only the fields of decision 1. A person sets it explicitly.
- **AI proposes wording only.** Hephaestus can propose the wording of a draft. A person puts it in force.
- **Nothing becomes policy silently.** Neither an observed habit nor a selected practice becomes an Expectation by itself.
  - The migration converts no existing practice selection into an Expectation.
  - A selected practice stays a selected practice until a person sets an Expectation and links it.
- **No grouping.** Expectations are not grouped into sets until a real need appears.
- **What this settles:** grouping and the migration of existing practice selections, which were open before this amendment. Decision 3 and § What this changes in other ADRs already state these rules.

**Confirmation of this amendment:** a migration test shows that no existing practice selection creates an Expectation. § Confirmation holds the other checks.

## Consequences

- Good: a course and a team each get a home for what they ask. Practices stay ways of working, and goals stay the person's.
- Good: an expectation that a machine cannot observe still has a place, without a false claim.
- Bad: one more concept to learn. A written list may be read as surveillance. The display rule and the absence of any score limit that risk.
- Bad: a new workspace-owned table, scoped to the workspace from its first migration.

## Confirmation

Not enforced. The implementing issues add these checks, and none has run:

- A test fails when an Expectation, or a link to one, enters a Practice Review as a criterion.
- A test fails when a score, standing or "met" state is stored for an Expectation.
- A test fails when Hephaestus puts an Expectation in force without a person.
- A test fails when an Expectation is in force without a named setter.
- A test fails when a view shows a "how common" figure next to an Expectation without the stated standard.
- A vignette task checks that people can tell an Expectation from a goal and a practice. If they cannot, the concept folds back into option 4.

## Revisit trigger

- People cannot tell an Expectation from a goal or a practice in the vignette task.
- A real case needs inheritance between workspaces, or kinds with their own confirmation rules.

## Sources

- Biggs, "Enhancing teaching through constructive alignment", 1996, [doi:10.1007/BF00138871](https://doi.org/10.1007/BF00138871). Learning outcomes, teaching and assessment are aligned by the course's assessor. That is why a person, never Hephaestus, decides whether an Expectation is met.
- Cialdini, Reno and Kallgren 1990, [doi:10.1037/0022-3514.58.6.1015](https://doi.org/10.1037/0022-3514.58.6.1015).
  Behaviour follows the salient norm. That is the reason for the display rule.
- Kane 2013, [doi:10.1111/jedm.12000](https://doi.org/10.1111/jedm.12000).
  More ambitious claims need more support. A "helps meet" link makes no claim that the Expectation is met.
