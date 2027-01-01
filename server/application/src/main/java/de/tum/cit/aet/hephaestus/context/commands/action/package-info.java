/**
 * The shared outbox and its executor. The effect boundary is defined in
 * {@code docs/contributor/outbox.mdx#effect-boundary}.
 * A module that acts enqueues an {@link de.tum.cit.aet.hephaestus.context.commands.action.ActionRequest}
 * through {@link de.tum.cit.aet.hephaestus.context.commands.action.AgentActions} in its own transaction, and implements one
 * {@link de.tum.cit.aet.hephaestus.context.commands.action.ActionAdapter} for its kind. The domain lifecycle (a feedback, a
 * filing) stays on the domain row; this package owns only the delivery of the effect.
 */
@org.springframework.modulith.NamedInterface("action")
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.context.commands.action;
