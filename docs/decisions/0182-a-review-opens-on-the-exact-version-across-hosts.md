# ADR 0182: A review opens on the exact version across hosts

**Status:** Accepted
**Date:** 2026-12-06
**Authors:** Felix T.J. Dietrich
**Accepted by:** Felix, 12-05 call (W4.2 and cross-context)

**Builds on:** [ADR 0127](0127-every-record-and-route-resolves-to-concrete-readers.md), [ADR 0150](0150-an-outcome-renders-from-rows-as-an-item-card-or-a-citation-token.md) and [ADR 0166](https://github.com/hephaestus-build/Hephaestus/blob/ba0c7a3512ac1186e672b2d13d1f5766b6876f4d/docs/decisions/0166-an-editor-host-acts-for-one-team-project-through-a-typed-code-pairing-and-a-team-grant.md)

**Relates to:** [ADR 0131](0131-a-person-has-one-conversation-in-each-workspace-and-its-answers-stream.md) decision 3, [ADR 0121](0121-a-composer-on-a-shared-thread-writes-feedback-on-the-work-and-cannot-read-private-data.md) and [ADR 0167](0167-a-project-has-one-reviews-workflow.md)

## Context

A person can open a review in an editor, the browser extension or Hephaestus.
A link to the current work or to review history can open a different version.
Some hosts can reopen an exact location. Others can only link to the reviewed evidence.

## Decision drivers

- Keep the same review, version and state across surfaces.
- Preserve the authority of the reader and host.
- Let a host serve only the actions it supports.

## Considered options

1. **Link to the work or its history.** This is easy to support. The person must find the right version again.
2. **Require one interface and a live return in every host.** It gives one path but depends on host features that some adapters lack.
3. **Use a typed address and declare each host's actions (chosen).** The client can resolve the exact review and choose an available return.

## Decision

1. Each adapter declares the actions it supports.
   The typed address of a review identifies the workspace, the canonical review, the work and the reviewed version.
   A work version alone opens the work, not a review. Two reviews of one commit can pin different evidence (ADR 0167).
   When the person selects a Result, Problem or source location, the address includes that reference.
2. Resolve the address in the signed-in reader's scope.
   Apply the existing grant rules when a host acts.
   If the reviewed version is withdrawn, report its state and keep its identity.
3. When a person asks about work, carry the selected typed reference within the new turn's authorized scope.
   The turn pins that review as its subject. Other current Results stay readable as ADR 0131 decision 3 says, and the answer labels them as current.
   A private question and a public reply each use their own route.
4. If the host can restore the recorded location, offer that return.
   Else open the authorized evidence for the reviewed version if it exists. If it is unavailable, state that result.
   If an action is unsupported, report the refusal and keep its destination.
5. Each host may use its own interface. The server owns the record and its state.
6. **The host owns the editable artifact.** The canonical review records the exact host version and the follow-up state.
   - Figma can request a review and read it in context, with no second copy of Hephaestus in the host. GitLab, GitHub and Apollon can deliver where it is useful.
   - The review links the exact evidence. When the evidence is unavailable, it says so, and it never substitutes the current version.
   - Missing evidence reads **Could not check**, never **Not met**.

## Consequences

- A link can open the same review on desktop, mobile or a supported host.
- An adapter with limited support can open authorized evidence in Hephaestus.
- Adapters must state which actions they support and update their fixtures when those actions change.

## Confirmation

Not enforced. Review checks that each adapter names its supported actions and includes fixtures for the actions it serves.
Planned checks open the same version from the host and Hephaestus.
They also cover a copied file, a changed version and an expired or revoked grant where applicable.

## Revisit trigger

A supported host has a stable return address that can restore a location the current contract cannot represent.

## Sources

- [ADR 0127](0127-every-record-and-route-resolves-to-concrete-readers.md) gives the reader rule for each link.
- [ADR 0150](0150-an-outcome-renders-from-rows-as-an-item-card-or-a-citation-token.md) gives the canonical record for the trace and item card.
- [ADR 0166](https://github.com/hephaestus-build/Hephaestus/blob/ba0c7a3512ac1186e672b2d13d1f5766b6876f4d/docs/decisions/0166-an-editor-host-acts-for-one-team-project-through-a-typed-code-pairing-and-a-team-grant.md) gives the grant boundary for editor hosts.
