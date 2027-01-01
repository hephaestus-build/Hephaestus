/**
 * What we remove at a provider: webhooks, bots and installations. The row of a webhook exists before the webhook, so
 * that a lost answer leaves nothing behind. It stays until the provider confirms the removal. Our own data is erased in
 * {@code connection}.
 */
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.context.connections.cleanup;
