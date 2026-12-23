/**
 * The receiver for provider webhooks. It checks each delivery against the secret of its route and stores it in the inbox.
 *
 * <p>Its own settings bind to {@code hephaestus.webhook.http}. Each adapter has the settings of its provider.
 */
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.connections.webhook;
