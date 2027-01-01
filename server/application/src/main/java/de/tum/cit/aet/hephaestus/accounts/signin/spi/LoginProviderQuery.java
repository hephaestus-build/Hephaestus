package de.tum.cit.aet.hephaestus.accounts.signin.spi;

import java.util.List;

/** What other modules may know about the login providers, without their secrets. */
public interface LoginProviderQuery {
    List<Provider> enabledProviders();

    /** Whether a login provider is stored, enabled or not. Each one holds a client secret. */
    boolean hasStoredProvider();

    record Provider(String registrationId, String displayName, String type, String serverUrl) {}
}
