package de.tum.cit.aet.hephaestus.accounts.identity.spi;

import java.util.Locale;

/**
 * The integrations of Hephaestus: its support for GitHub, GitLab, Slack, Outline and Figma. A connection joins one
 * workspace to one account at such a provider, and it stores its kind.
 *
 * <p>Each value belongs to exactly one {@link IntegrationFamily}. The family
 * narrowing lets cross-cutting code dispatch by family while vendor-specific code
 * dispatches by kind.
 *
 * <p>A sign-in issuer can exist without an integration. The identity provider registry
 * distinguishes those issuers from the systems listed here.
 *
 * <p>Never rename a value. Its name is authenticated with each stored credential. If it changes, no stored credential can
 * be read.
 */
public enum IntegrationKind {
    /** GitHub.com or GitHub Enterprise Server (host disambiguates). */
    GITHUB(IntegrationFamily.SCM, "GitHub"),
    /** GitLab.com or self-hosted GitLab (host disambiguates). */
    GITLAB(IntegrationFamily.SCM, "GitLab"),
    /** Slack workspace. */
    SLACK(IntegrationFamily.MESSAGING, "Slack"),
    /** Outline knowledge base (getoutline.com cloud or a self-hosted host). */
    OUTLINE(IntegrationFamily.DOCUMENTATION, "Outline"),
    /** Figma files linked to a team project. */
    FIGMA(IntegrationFamily.SUBMISSION, "Figma");

    private final IntegrationFamily family;
    private final String displayName;

    IntegrationKind(IntegrationFamily family, String displayName) {
        this.family = family;
        this.displayName = displayName;
    }

    /**
     * The name in webhook paths and event subjects. The delivery key includes this text in
     * {@code provider_event.provider}, so a provider must keep its name across upgrades.
     */
    public String path() {
        return name().toLowerCase(Locale.ROOT);
    }

    public IntegrationFamily family() {
        return family;
    }

    /** The name that a message to a person gives the tool. */
    public String displayName() {
        return displayName;
    }
}
