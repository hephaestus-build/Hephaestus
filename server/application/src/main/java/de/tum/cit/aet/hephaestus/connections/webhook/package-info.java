/**
 * The receiver for provider webhooks. It checks each delivery against the secret of its route and stores it in the inbox.
 *
 * <p>The settings bind to {@code hephaestus.webhook.*}. Work reads them to register hooks.
 */
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.connections.webhook;
