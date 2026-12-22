/**
 * Vendor OAuth callback ingress. Validates HMAC-signed {@code state} and hands off to
 * the per-kind {@code RedirectConnectionStrategy.finalizeConnect}.
 */
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.connections.oauth;
