package de.tum.cit.aet.hephaestus.platform.privacy.spi;

/**
 * The login that a provider shows for a person now. It names the person's own namespace and proves no identity.
 *
 * @param providerUserKey the provider's ID of the account, which stays when the login changes
 */
public record ProviderLogin(long serverId, String providerUserKey, String login) {}
