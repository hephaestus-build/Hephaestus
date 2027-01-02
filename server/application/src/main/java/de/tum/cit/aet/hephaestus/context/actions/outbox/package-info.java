/**
 * The shared outbox and its executor. The effect boundary is defined in
 * {@code docs/contributor/outbox.mdx#effect-boundary}.
 * A module that acts enqueues an {@link de.tum.cit.aet.hephaestus.context.actions.outbox.ActionRequest}
 * through {@link de.tum.cit.aet.hephaestus.context.actions.outbox.AgentActions} in its own transaction, and implements one
 * {@link de.tum.cit.aet.hephaestus.context.actions.outbox.ActionAdapter} for its kind. The domain owner keeps the lifecycle on its own row.
 * This package owns only the delivery of the effect.
 */
@org.springframework.modulith.NamedInterface("actions")
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.context.actions.outbox;
