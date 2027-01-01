package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItemCopiedIdentity;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Whether a copy names a person whose erasure refuses new records about them. */
@Transactional(readOnly = true)
public interface SuppressedPeople extends Repository<ReviewItemCopiedIdentity, Long> {

    default boolean isSuppressed(List<PersonCopyIdentity> identities) {
        if (identities.isEmpty()) return false;
        var refused = refused(
                identities.stream().map(PersonCopyIdentity::subject).distinct().toArray(String[]::new),
                PersonCopyIdentity.PROVIDER_TYPES.toArray(String[]::new));
        return refused.stream()
                .map(person -> new PersonCopyIdentity(
                        person.getProviderType(), person.getServerUrl(), person.getSubject(), person.getTeamId()))
                .anyMatch(person -> identities.stream().anyMatch(identity -> names(person, identity)));
    }

    /** An Outline erasure without a team refuses each team. */
    private static boolean names(PersonCopyIdentity refused, PersonCopyIdentity identity) {
        return refused.providerType().equals(identity.providerType())
                && refused.providerOrigin().equals(identity.providerOrigin())
                && refused.subject().equals(identity.subject())
                && (Objects.equals(refused.teamId(), identity.teamId())
                        || (refused.providerType().equals("OUTLINE") && refused.teamId() == null));
    }

    @WorkspaceAgnostic("An erasure refuses new records about a person in every workspace; it reads no workspace data")
    @NativeQuery("""
            SELECT DISTINCT p.type AS "providerType", p.server_url AS "serverUrl", s.provider_user_key AS "subject",
                NULLIF(s.provider_team_id, '') AS "teamId"
            FROM person_view s JOIN integration_server_view p ON s.provider_id = p.id
            WHERE s.refuses_records AND s.provider_user_key = ANY(CAST(:subjects AS text[]))
                AND p.type = ANY(CAST(:types AS text[]))
            """)
    List<Refused> refused(String[] subjects, String[] types);

    interface Refused {
        String getProviderType();

        String getServerUrl();

        String getSubject();

        @Nullable
        String getTeamId();
    }
}
