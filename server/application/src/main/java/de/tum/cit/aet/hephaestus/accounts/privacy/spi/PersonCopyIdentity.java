package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Exact provider instance and native subject; no display attribution or account-subject inference.
 *
 * @param onlyNamed whether the copy names the person without their words or changes, as it names a merger. An identity
 *     that was stored without this fact counts as one with words.
 * @param madeChange whether the person made the change that the copy was allowed to read: they are the author, a
 *     committer or a co-author of a commit in it, or of a commit that was stored for the same work at that time. It can
 *     be true although the change could not be fetched. Null in an identity that was stored without this fact, which is
 *     not known then.
 */
public record PersonCopyIdentity(
        String providerType,
        String providerOrigin,
        String subject,
        @Nullable String teamId,

        @JsonInclude(JsonInclude.Include.NON_DEFAULT) @JsonSetter(nulls = Nulls.AS_EMPTY)
        boolean onlyNamed,

        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Boolean madeChange) {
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

    /** A person of whom the copy does not say whether they made the change. */
    public PersonCopyIdentity(
            String providerType, String providerOrigin, String subject, @Nullable String teamId, boolean onlyNamed) {
        this(providerType, providerOrigin, subject, teamId, onlyNamed, null);
    }

    /** The same person, whom the copy only names. */
    public PersonCopyIdentity named() {
        return new PersonCopyIdentity(providerType, providerOrigin, subject, teamId, true, madeChange);
    }

    /** The same person, whose words or changes the copy may hold. */
    public PersonCopyIdentity withWords() {
        return new PersonCopyIdentity(providerType, providerOrigin, subject, teamId, false, madeChange);
    }

    /** The same person, with this answer to whether they made the change that the copy was allowed to read. */
    public PersonCopyIdentity withMadeChange(@Nullable Boolean made) {
        return new PersonCopyIdentity(providerType, providerOrigin, subject, teamId, onlyNamed, made);
    }

    /** The person alone, without what one copy says about them. */
    public PersonCopyIdentity person() {
        return new PersonCopyIdentity(providerType, providerOrigin, subject, teamId);
    }

    /**
     * What this entry and another one say together about the same person. Words in one of them are words in both. For
     * the change, true comes before null, and null before false: only two entries that both know it say that the person
     * made no change.
     */
    public PersonCopyIdentity and(PersonCopyIdentity other) {
        Boolean made;
        if (Boolean.TRUE.equals(madeChange) || Boolean.TRUE.equals(other.madeChange)) made = true;
        else made = (madeChange == null || other.madeChange == null) ? null : false;
        return new PersonCopyIdentity(
                providerType, providerOrigin, subject, teamId, onlyNamed && other.onlyNamed, made);
    }

    /** Each person once, in the order of their first entry. */
    public static List<PersonCopyIdentity> eachOnce(Collection<PersonCopyIdentity> entries) {
        var people = new LinkedHashMap<PersonCopyIdentity, PersonCopyIdentity>();
        entries.forEach(entry -> people.merge(entry.person(), entry, PersonCopyIdentity::and));
        return List.copyOf(people.values());
    }
}
