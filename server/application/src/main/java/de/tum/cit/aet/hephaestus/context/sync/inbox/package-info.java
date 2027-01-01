/**
 * The inbox for provider events: storage, claims, retries, failed events and the registry of the event handlers.
 *
 * <p>It takes each stored event from its subject to the
 * {@link de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler} of its provider. The
 * {@link de.tum.cit.aet.hephaestus.context.sync.inbox.SubjectParser} of the provider reads the subject.
 */
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.context.sync.inbox;
