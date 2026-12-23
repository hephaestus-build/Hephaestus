package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;

/** Exact source registration, including providers that have never authenticated an account. */
public record PersonSourceNamespace(String providerType, String serverUrl) {
    /** The one GitHub instance. */
    public static final String GITHUB_DEFAULT_URL = "https://github.com";

    /** The one Slack instance. */
    public static final String SLACK_URL = "https://slack.com";

    public PersonSourceNamespace {
        var type = IdentityProviderType.valueOf(providerType);
        if (type == IdentityProviderType.OIDC
                || memberOnly(providerType)
                || type.sourceOrigin(serverUrl).isEmpty())
            throw new IllegalArgumentException("A source namespace requires its exact provider type and origin");
    }

    /** These identities belong to a person without a workspace source or a team key. */
    public static boolean memberOnly(String kind) {
        return "FIGMA".equals(kind);
    }
}
