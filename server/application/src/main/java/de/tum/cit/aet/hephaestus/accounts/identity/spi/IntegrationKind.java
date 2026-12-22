package de.tum.cit.aet.hephaestus.accounts.identity.spi;

import org.jspecify.annotations.Nullable;

/**
 * Identifies a specific external system Hephaestus integrates with.
 *
 * <p>Each value belongs to exactly one {@link IntegrationFamily}. The family
 * narrowing lets cross-cutting code dispatch by family while vendor-specific code
 * dispatches by kind.
 *
 * <p>Each kind names the {@link IdentityProviderType} of its identities. The type does not name the kind, because a
 * sign-in issuer can exist without an integration.
 */
public enum IntegrationKind {
    /** GitHub.com or GitHub Enterprise Server (host disambiguates). */
    GITHUB(IntegrationFamily.SCM, IdentityProviderType.GITHUB),
    /** GitLab.com or self-hosted GitLab (host disambiguates). */
    GITLAB(IntegrationFamily.SCM, IdentityProviderType.GITLAB),
    /** Slack workspace. */
    SLACK(IntegrationFamily.MESSAGING, IdentityProviderType.SLACK),
    /** Outline knowledge base (getoutline.com cloud or a self-hosted host). */
    OUTLINE(IntegrationFamily.DOCUMENTATION, IdentityProviderType.OUTLINE),
    /** Figma files linked to a team project. */
    FIGMA(IntegrationFamily.SUBMISSION, IdentityProviderType.FIGMA);

    private final IntegrationFamily family;
    private final IdentityProviderType providerType;

    IntegrationKind(IntegrationFamily family, IdentityProviderType providerType) {
        this.family = family;
        this.providerType = providerType;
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

    /** This build can read stored rows of these kinds but cannot install them or own a local mirror. */
    public boolean readerOnly() {
        return this == FIGMA;
    }

    public IntegrationFamily family() {
        return family;
    }
}
