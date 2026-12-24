package de.tum.cit.aet.hephaestus.accounts.identity.spi;

import java.util.Locale;
import org.jspecify.annotations.Nullable;

/**
 * The integrations of Hephaestus: its support for GitHub, GitLab, Slack, Outline and Figma. A connection joins one
 * workspace to one account at such a provider, and it stores its kind.
 *
 * <p>Each value belongs to exactly one {@link IntegrationFamily}. The family
 * narrowing lets cross-cutting code dispatch by family while vendor-specific code
 * dispatches by kind.
 *
 * <p>Each kind names the {@link IdentityProviderType} of its identities, never the other way round: the type belongs to
 * Accounts, which depends on no other module (ADR 0188).
 *
 * <p>Never rename a value. Its name is authenticated with each stored credential. If it changes, no stored credential can
 * be read.
 */
public enum IntegrationKind {
    /** GitHub.com or GitHub Enterprise Server (host disambiguates). */
    GITHUB(IntegrationFamily.SCM, IdentityProviderType.GITHUB, "GitHub"),
    /** GitLab.com or self-hosted GitLab (host disambiguates). */
    GITLAB(IntegrationFamily.SCM, IdentityProviderType.GITLAB, "GitLab"),
    /** Slack workspace. */
    SLACK(IntegrationFamily.MESSAGING, IdentityProviderType.SLACK, "Slack"),
    /** Outline knowledge base (getoutline.com cloud or a self-hosted host). */
    OUTLINE(IntegrationFamily.DOCUMENTATION, IdentityProviderType.OUTLINE, "Outline"),
    /** Figma files linked to a team project. */
    FIGMA(IntegrationFamily.SUBMISSION, IdentityProviderType.FIGMA, "Figma");

    private final IntegrationFamily family;
    private final IdentityProviderType providerType;
    private final String displayName;

    IntegrationKind(IntegrationFamily family, IdentityProviderType providerType, String displayName) {
        this.family = family;
        this.providerType = providerType;
        this.displayName = displayName;
    }

    /** The integration that serves this provider. Null for an OIDC issuer, which is no integration. */
    public static @Nullable IntegrationKind of(IdentityProviderType type) {
        for (var kind : values()) {
            if (kind.providerType == type) return kind;
        }
        return null;
    }

    /**
     * The identity provider of a source-control integration.
     *
     * @throws IllegalArgumentException if this is not an SCM kind
     */
    public IdentityProviderType scmProviderType() {
        if (family != IntegrationFamily.SCM) {
            throw new IllegalArgumentException(
                    "IntegrationKind " + this + " is not an SCM kind and has no SCM identity provider");
        }
        return providerType;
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
