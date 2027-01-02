package de.tum.cit.aet.hephaestus.platform.privacy.spi;

import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;

/** Exact source registration, including providers that have never authenticated an account. */
public record PersonSourceNamespace(Source source, ServerAddress server) {
    /** The one GitHub instance. */
    public static final String GITHUB_DEFAULT_URL = "https://github.com";

    /** The one Slack instance. */
    public static final String SLACK_URL = "https://slack.com";

    public interface Source {
        String name();

        boolean acceptsSource(String serverUrl);
    }

    public String providerType() {
        return source.name();
    }

    public PersonSourceNamespace(Source source, String serverUrl) {
        this(source, ServerAddress.of(serverUrl));
    }

    public String serverUrl() {
        return server.value();
    }

    public PersonSourceNamespace {
        if (!source.acceptsSource(server.value()))
            throw new IllegalArgumentException("A source namespace requires its exact provider type and origin");
    }
}
