/**
 * The inbox for provider events: storage, claims, retries, dead letters and the registry of the message handlers.
 *
 * <p>It takes each stored event from its subject to the
 * {@link de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandler} of its provider. The
 * {@link de.tum.cit.aet.hephaestus.connections.inbox.SubjectParser} of the provider reads the subject.
 */
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.connections.inbox;
