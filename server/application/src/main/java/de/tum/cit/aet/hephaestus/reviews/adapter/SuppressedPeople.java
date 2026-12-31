package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Component;

/** Whether a copy names a person whose erasure refuses new records about them. */
@Component
@RequiredArgsConstructor
public class SuppressedPeople {
    private final JdbcTemplate jdbc;

    public boolean isSuppressed(List<PersonCopyIdentity> identities) {
        return isSuppressed(identities, jdbc);
    }

    /** The same question on the connection that holds {@code admission}, so an erasure cannot start in between. */
    public boolean isSuppressed(List<PersonCopyIdentity> identities, PersonDataCopyFence.Lease admission) {
        return isSuppressed(identities, admission.jdbc());
    }

    private static boolean isSuppressed(List<PersonCopyIdentity> identities, JdbcOperations controls) {
        if (identities.isEmpty()) return false;
        return isSuppressed(identities, suppressionControls(identities, controls));
    }

    private static List<PersonCopyIdentity> suppressionControls(
            List<PersonCopyIdentity> identities, JdbcOperations controls) {
        return controls.query(
                """
                SELECT DISTINCT p.type,p.server_url,s.provider_user_key,NULLIF(s.provider_team_id,'')
                FROM person_view s JOIN identity_provider_view p ON s.provider_id=p.id
                WHERE s.refuses_records AND s.provider_user_key=ANY(?) AND p.type=ANY(?)
                """,
                (rs, row) -> new PersonCopyIdentity(
                        Objects.requireNonNull(rs.getString(1)), Objects.requireNonNull(rs.getString(2)),
                        Objects.requireNonNull(rs.getString(3)), rs.getString(4)),
                new SqlArrayValue(
                        "text",
                        identities.stream()
                                .map(PersonCopyIdentity::subject)
                                .distinct()
                                .toArray()),
                new SqlArrayValue("text", PersonCopyIdentity.PROVIDER_TYPES.toArray()));
    }

    private static boolean isSuppressed(List<PersonCopyIdentity> identities, List<PersonCopyIdentity> blocked) {
        return blocked.stream()
                .anyMatch(control -> identities.stream()
                        .anyMatch(identity -> control.providerType().equals(identity.providerType())
                                && control.providerOrigin().equals(identity.providerOrigin())
                                && control.subject().equals(identity.subject())
                                && (Objects.equals(control.teamId(), identity.teamId())
                                        || (control.providerType().equals("OUTLINE") && control.teamId() == null))));
    }
}
