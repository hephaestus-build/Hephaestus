package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** Exact source registration, including providers that have never authenticated an account. */
public record PersonSourceNamespace(String providerType, String serverUrl) {
    /** The one GitHub instance. */
    public static final String GITHUB_DEFAULT_URL = "https://github.com";

    /** The one Slack instance. */
    public static final String SLACK_URL = "https://slack.com";

    public PersonSourceNamespace {
        if (!Set.of("GITHUB", "GITLAB", "SLACK", "OUTLINE").contains(providerType)
                || IdentityProviderType.valueOf(providerType)
                        .sourceOrigin(serverUrl)
                        .isEmpty())
            throw new IllegalArgumentException("A source namespace requires its exact provider type and origin");
    }

    /** These identities belong to a person without a workspace source or a team key. */
    public static boolean memberOnly(String kind) {
        return "FIGMA".equals(kind);
    }

    public static Optional<PersonSourceNamespace> from(String kind, @Nullable String configuredUrl) {
        String url = switch (kind) {
            case "GITHUB", "GITLAB", "OUTLINE" -> configuredUrl;
            case "SLACK" -> SLACK_URL;
            default -> throw new IllegalArgumentException("Unsupported source provider type");
        };
        return Optional.ofNullable(url).map(value -> new PersonSourceNamespace(kind, value));
    }
}
