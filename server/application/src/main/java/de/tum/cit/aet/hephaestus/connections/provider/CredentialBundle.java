package de.tum.cit.aet.hephaestus.connections.provider;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * Pure data — no closures, no Suppliers. JPA-persistable.
 *
 * <p>Polymorphism is explicit on the type so the credential converter can round-trip
 * the sealed type through Jackson (sealed-interface auto-detection is not yet a
 * Jackson default). A new record needs a {@link JsonSubTypes.Type} entry too. A missing entry
 * fails only when a credential is stored or read, not at compile time.
 *
 * <p>The encrypted JSON holds the type names and the field names. No migration can change them, because it has no key.
 * Rename a class or a component only if an annotation keeps its JSON name.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
    @JsonSubTypes.Type(value = CredentialBundle.BearerToken.class, name = "BEARER"),
    @JsonSubTypes.Type(value = CredentialBundle.AppInstallationCredential.class, name = "INSTALLATION_APP"),
})
@NamedInterface(name = "provider", propagate = false)
public sealed interface CredentialBundle {
    /**
     * Long-lived or short-lived bearer (PAT, Slack xoxb, OAuth access token).
     * {@link #toString()} redacts {@code token} so accidental log calls do not leak it.
     */
    @NamedInterface(name = "provider", propagate = false)
    record BearerToken(String token, @Nullable Instant expiresAt) implements CredentialBundle {
        @Override
        public String toString() {
            return "BearerToken[token=***, expiresAt=" + expiresAt + "]";
        }
    }

    /**
     * Installation-based app credential identity (e.g. GitHub App, future GitLab/Bitbucket
     * App). Carries the installation identifier and the issuer (the JWT-spec term for the
     * entity issuing tokens; for GitHub this is the App ID). Actual access tokens are
     * minted lazily by the adapter using these two fields plus the platform's
     * private signing key. Kept vendor-neutral so the SPI does not pin to "GitHub" by name.
     */
    record AppInstallationCredential(long installationId, String issuer) implements CredentialBundle {}
}
