package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

/** The login that a provider shows for a person now. It names the person's own namespace and proves no identity. */
public record ProviderLogin(long providerId, String login) {}
