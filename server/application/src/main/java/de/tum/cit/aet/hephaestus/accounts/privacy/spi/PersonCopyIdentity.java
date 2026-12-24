package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Exact provider instance and native subject; no display attribution or account-subject inference.
 *
 * @param onlyNamed whether the copy names the person without their words or changes, as it names a merger. An identity
 *     that was stored without this fact counts as one with words.
 */
public record PersonCopyIdentity(
        String providerType,
        String providerOrigin,
        String subject,
        @Nullable String teamId,

        @JsonInclude(JsonInclude.Include.NON_DEFAULT) @JsonSetter(nulls = Nulls.AS_EMPTY)
        boolean onlyNamed) {
    /** The provider types a capture copies words from. An OIDC sign-in issuer is none of them. */
    public static final Set<String> PROVIDER_TYPES = Set.of("GITHUB", "GITLAB", "SLACK", "OUTLINE");

    public PersonCopyIdentity {
        if (!PROVIDER_TYPES.contains(providerType)
                || providerOrigin.isBlank()
                || subject.isBlank()
                || subject.length() > 255
                || (teamId != null && teamId.isBlank())) {
            throw new IllegalArgumentException("A copy requires an exact provider instance and native subject");
        }
        providerOrigin = ScmOrigin.of(providerOrigin)
                .orElseThrow(() -> new IllegalArgumentException("A copy requires a valid provider origin"));
        if ((providerType.equals("SLACK") && teamId == null)
                || (!providerType.equals("SLACK") && !providerType.equals("OUTLINE") && teamId != null)) {
            throw new IllegalArgumentException("A Slack copy requires its native workspace key");
        }
    }

    /** A person whose words or changes were copied. */
    public PersonCopyIdentity(String providerType, String providerOrigin, String subject, @Nullable String teamId) {
        this(providerType, providerOrigin, subject, teamId, false);
    }

    /** The same person, whom the copy only names. */
    public PersonCopyIdentity named() {
        return new PersonCopyIdentity(providerType, providerOrigin, subject, teamId, true);
    }

    /** The same person, whose words or changes the copy may hold. */
    public PersonCopyIdentity withWords() {
        return new PersonCopyIdentity(providerType, providerOrigin, subject, teamId);
    }
}
