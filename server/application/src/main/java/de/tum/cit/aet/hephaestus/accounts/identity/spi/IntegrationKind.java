package de.tum.cit.aet.hephaestus.accounts.identity.spi;

import java.util.Locale;

/**
 * Identifies a specific external system Hephaestus integrates with.
 *
 * <p>Each value belongs to exactly one {@link IntegrationFamily}. The family
 * narrowing lets cross-cutting code dispatch by family while vendor-specific code
 * dispatches by kind.
 *
 * <p>A sign-in issuer can exist without an integration. The identity provider registry
 * distinguishes those issuers from the systems listed here.
 */
public enum IntegrationKind {
    /** GitHub.com or GitHub Enterprise Server (host disambiguates). */
    GITHUB(IntegrationFamily.SCM),
    /** GitLab.com or self-hosted GitLab (host disambiguates). */
    GITLAB(IntegrationFamily.SCM),
    /** Slack workspace. */
    SLACK(IntegrationFamily.MESSAGING),
    /** Outline knowledge base (getoutline.com cloud or a self-hosted host). */
    OUTLINE(IntegrationFamily.DOCUMENTATION),
    /** Figma files linked to a team project. */
    FIGMA(IntegrationFamily.SUBMISSION);

    private final IntegrationFamily family;

    IntegrationKind(IntegrationFamily family) {
        this.family = family;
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
}
